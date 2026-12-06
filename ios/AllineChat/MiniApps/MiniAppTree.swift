//
//  MiniAppTree.swift
//  AllineChat
//
//  Port of Android's `MiniAppTree.kt` — the Mini App UI tree.
//
//  A Mini App emits a patch stream (`create · prop · insert · remove ·
//  detach · listen`); this turns it into a tree of observable nodes that
//  `MiniAppContent` renders with real SwiftUI. The Mini App's JavaScript
//  never sees any of this — it named a registry tag, and Alline decided
//  what that means on iOS.
//
//  Everything arriving here is untrusted. The JS sandbox stops a Mini App
//  reaching the system, but nothing stops it sending malformed patches down
//  the one channel it has.
//

import Foundation
import Observation

/// Thrown when a batch is malformed. The host treats it as a protocol fault.
struct MiniAppProtocolError: Error, CustomStringConvertible {
    let message: String
    var description: String { message }
}

@MainActor
@Observable
final class MiniAppNode: Identifiable {
    let id: Int
    let tag: String
    /// Observable, so a prop write repaints exactly the node that changed.
    var props: [String: Any?] = [:]
    var children: [MiniAppNode] = []
    var listeners: Set<String> = []
    weak var parent: MiniAppNode?

    init(id: Int, tag: String) {
        self.id = id
        self.tag = tag
    }

    func str(_ name: String, fallback: String = "") -> String {
        switch props[name] ?? nil {
        case let v as String: return v
        case let v as NSNumber: return v.stringValue
        case let v as Bool: return v ? "true" : "false"
        default: return fallback
        }
    }

    func bool(_ name: String) -> Bool {
        (props[name] ?? nil) as? Bool ?? false
    }

    func int(_ name: String) -> Int? {
        ((props[name] ?? nil) as? NSNumber)?.intValue
    }

    /// A prop constrained to a known set — anything else falls back, so a
    /// bad value degrades instead of rendering something unintended.
    func oneOf(_ name: String, _ allowed: Set<String>, _ fallback: String) -> String {
        if case let v as String = (props[name] ?? nil), allowed.contains(v) { return v }
        return fallback
    }

    func strings(_ name: String) -> [String] {
        ((props[name] ?? nil) as? [Any])?.compactMap { $0 as? String } ?? []
    }
}

@MainActor
final class MiniAppTree {
    static let rootID = 0

    /// Node 0 is the root; it exists before the Mini App starts.
    let root: MiniAppNode
    private var nodes: [Int: MiniAppNode]

    init() {
        let r = MiniAppNode(id: Self.rootID, tag: "__root__")
        root = r
        nodes = [Self.rootID: r]
    }

    /// Apply a batch atomically.
    ///
    /// Validated in full first, then executed, so a batch containing one
    /// bad op leaves the tree exactly as it was — the guest's model and
    /// ours must not diverge.
    ///
    /// Validation walks the batch tracking ids AS THEY WILL EXIST, not as
    /// they exist now: one batch routinely creates a node and inserts it
    /// several ops later, because the guest coalesces a burst of calls into
    /// a single message. Checking against the current tree would reject
    /// that outright.
    func apply(_ ops: [[String: Any]]) throws {
        try validate(ops)
        for op in ops { exec(op) }
    }

    private func validate(_ ops: [[String: Any]]) throws {
        var tags: [Int: String] = [:]
        for (id, node) in nodes { tags[id] = node.tag }

        for op in ops {
            guard let kind = op["op"] as? String else {
                throw MiniAppProtocolError(message: "patch is not an object")
            }
            switch kind {
            case "create":
                guard let id = (op["id"] as? NSNumber)?.intValue, id >= 0 else {
                    throw MiniAppProtocolError(message: "create with a bad id")
                }
                let tag = op["tag"] as? String ?? ""
                if tags[id] != nil {
                    throw MiniAppProtocolError(message: "node \(id) already exists")
                }
                if !MiniAppRegistry.tags.contains(tag) {
                    throw MiniAppProtocolError(message: "unknown component tag \"\(tag)\"")
                }
                tags[id] = tag
            case "insert":
                let id = (op["id"] as? NSNumber)?.intValue ?? -1
                let parent = (op["parent"] as? NSNumber)?.intValue ?? -1
                guard tags[id] != nil else {
                    throw MiniAppProtocolError(message: "insert of unknown node \(id)")
                }
                guard let parentTag = tags[parent] else {
                    throw MiniAppProtocolError(message: "insert into unknown parent \(parent)")
                }
                if parentTag != "__root__" && !MiniAppRegistry.isContainer(parentTag) {
                    throw MiniAppProtocolError(message: "\(parentTag) cannot contain children")
                }
            case "remove":
                if let id = (op["id"] as? NSNumber)?.intValue { tags.removeValue(forKey: id) }
            default:
                // detach keeps the node alive, so its id stays known.
                // prop/listen against an unknown node are tolerated: a patch
                // can legitimately race a removal the guest already performed.
                break
            }
        }
    }

    private func exec(_ op: [String: Any]) {
        guard let kind = op["op"] as? String else { return }
        switch kind {
        case "create":
            guard let id = (op["id"] as? NSNumber)?.intValue else { return }
            nodes[id] = MiniAppNode(id: id, tag: op["tag"] as? String ?? "")

        case "prop":
            guard let id = (op["id"] as? NSNumber)?.intValue, let node = nodes[id] else { return }
            guard let name = op["name"] as? String else { return }
            // Undeclared props are dropped, not fatal: the SDK already
            // throws at the call site for a typo, so anything arriving
            // here is a version mismatch, where ignoring it degrades
            // better than refusing to draw.
            guard MiniAppRegistry.allowsProp(node.tag, name) else { return }
            if op["value"] == nil || op["value"] is NSNull {
                node.props.removeValue(forKey: name)
            } else {
                node.props[name] = op["value"]
            }

        case "insert":
            guard let id = (op["id"] as? NSNumber)?.intValue, let node = nodes[id] else { return }
            guard let parentID = (op["parent"] as? NSNumber)?.intValue, let parent = nodes[parentID] else { return }
            node.parent?.children.removeAll { $0 === node }
            let beforeID = (op["before"] as? NSNumber)?.intValue
            let at = beforeID.flatMap { b in parent.children.firstIndex { $0.id == b } }
            if let at { parent.children.insert(node, at: at) } else { parent.children.append(node) }
            node.parent = parent

        case "remove":
            guard let id = (op["id"] as? NSNumber)?.intValue, let node = nodes[id] else { return }
            if node.id == Self.rootID { return }
            destroy(node)

        case "detach":
            guard let id = (op["id"] as? NSNumber)?.intValue, let node = nodes[id] else { return }
            node.parent?.children.removeAll { $0 === node }
            node.parent = nil

        case "listen":
            guard let id = (op["id"] as? NSNumber)?.intValue, let node = nodes[id] else { return }
            guard let event = op["event"] as? String else { return }
            guard MiniAppRegistry.hasEvent(node.tag, event) else { return }
            if (op["on"] as? Bool) == true { node.listeners.insert(event) } else { node.listeners.remove(event) }

        default:
            break
        }
    }

    private func destroy(_ node: MiniAppNode) {
        for child in node.children { destroy(child) }
        node.parent?.children.removeAll { $0 === node }
        node.parent = nil
        node.children.removeAll()
        nodes.removeValue(forKey: node.id)
    }

    /// Reflect a value the user produced back onto the node, so the guest
    /// and the rendered state agree without waiting for the round trip.
    func setLocal(_ id: Int, _ name: String, _ value: Any?) {
        guard let node = nodes[id], MiniAppRegistry.allowsProp(node.tag, name) else { return }
        node.props[name] = value
    }

    func node(_ id: Int) -> MiniAppNode? { nodes[id] }
}
