//
//  MiniAppRegistry.swift
//  AllineChat
//
//  Hand-ported from Android's generated `MiniAppRegistry.kt`, which is itself
//  produced from `miniapps/sdk/src/registry.ts` by
//  `miniapps/tools/codegen-kotlin.ts`. There is no `codegen-swift.ts` yet, so
//  this file must be kept in sync by hand until one exists — but the VALUES
//  below are the single source of truth's current output, not invented.
//
//  This is iOS's half of the Mini App contract: which APIs exist, what each
//  one requires, which components can be drawn and what they accept. The
//  renderer and the permission checks read from here, so Swift and
//  TypeScript/Kotlin cannot disagree about the surface a Mini App may use.
//

import Foundation

enum MiniAppRegistry {

    /// SDK version this build renders. A bundle with a different MAJOR is refused.
    static let sdkVersion = "0.1.0"

    struct PermissionInfo {
        let title: String
        let prompt: String
        let detail: String
    }

    static let permissions: [String: PermissionInfo] = [
        "contacts": PermissionInfo(
            title: "Contacts",
            prompt: "See your Alline contacts",
            detail: "This Mini App will be able to see the names and usernames of people in your contacts."
        ),
        "notifications": PermissionInfo(
            title: "Notifications",
            prompt: "Send you notifications",
            detail: "This Mini App will be able to send you notifications from Alline."
        ),
        "storage": PermissionInfo(
            title: "Storage",
            prompt: "Save data on your device",
            detail: "This Mini App will be able to store its own data. It cannot read data belonging to Alline or to other Mini Apps."
        ),
        "media": PermissionInfo(
            title: "Photos & videos",
            prompt: "Access photos and videos you choose",
            detail: "This Mini App will be able to see photos and videos you pick for it. It cannot browse your gallery on its own."
        ),
        "camera": PermissionInfo(
            title: "Camera",
            prompt: "Use your camera",
            detail: "This Mini App will be able to take photos or video while you are using it."
        ),
        "microphone": PermissionInfo(
            title: "Microphone",
            prompt: "Use your microphone",
            detail: "This Mini App will be able to record audio while you are using it."
        ),
        "location": PermissionInfo(
            title: "Location",
            prompt: "See your location",
            detail: "This Mini App will be able to see where you are while you are using it."
        ),
        "chat": PermissionInfo(
            title: "Chats",
            prompt: "Work with chats you choose",
            detail: "This Mini App will be able to send to, or read from, chats you explicitly pick. It can never read your other conversations."
        ),
    ]

    /// Every callable API → the permission it needs, or `nil` for none.
    ///
    /// An API absent from this map DOES NOT EXIST and must be rejected
    /// outright — never treat a missing entry as "no permission required".
    /// `NSNull` is not used here: absence itself is the "doesn't exist"
    /// signal, and presence-with-nil is "exists, no permission".
    static let apiPermissions: [String: String?] = [
        "User.getUserId": nil,
        "User.getUsername": nil,
        "User.getDisplayName": nil,
        "User.getAvatar": nil,
        "User.getLanguage": nil,
        "User.getTheme": nil,
        "Storage.get": "storage",
        "Storage.set": "storage",
        "Storage.remove": "storage",
        "Storage.keys": "storage",
        "Notifications.throw": "notifications",
        "Contacts.getList": "contacts",
        "UI.alert": nil,
        "UI.confirm": nil,
        "UI.setTitle": nil,
        "UI.close": nil,
    ]

    /// Component tags the renderer may instantiate. Anything else is a
    /// tampered or version-mismatched bundle, and the whole patch batch is
    /// rejected.
    static let tags: Set<String> = [
        "text", "button", "field", "image", "chart", "dropdown",
        "card", "list", "row", "column", "modal", "back", "spacer",
    ]

    /// Tags that accept children.
    static let containers: Set<String> = ["card", "list", "row", "column", "modal"]

    /// Props each tag accepts. Anything else is dropped rather than drawn.
    static let props: [String: Set<String>] = [
        "text": ["text", "style", "align", "muted", "following"],
        "button": ["text", "style", "disabled", "loading"],
        "field": ["placeholder", "value", "label", "type", "maxLength", "disabled"],
        "image": ["src", "alt", "shape", "fit"],
        "chart": ["values", "labels", "type", "color", "title", "caption", "unit"],
        "dropdown": ["options", "selected", "placeholder"],
        "card": ["title"],
        "list": [],
        "row": ["gap", "align", "justify", "wrap"],
        "column": ["gap", "align", "justify"],
        "modal": ["title", "open"],
        "back": ["visible"],
        "spacer": ["size"],
    ]

    /// Events each tag can raise.
    static let events: [String: Set<String>] = [
        "text": [],
        "button": ["click"],
        "field": ["change", "submit"],
        "image": [],
        "chart": ["select"],
        "dropdown": ["select"],
        "card": [],
        "list": [],
        "row": [],
        "column": [],
        "modal": ["close"],
        "back": ["click"],
        "spacer": [],
    ]

    static func isContainer(_ tag: String) -> Bool { containers.contains(tag) }
    static func allowsProp(_ tag: String, _ name: String) -> Bool { props[tag]?.contains(name) == true }
    static func hasEvent(_ tag: String, _ event: String) -> Bool { events[tag]?.contains(event) == true }

    /// True when the API exists in this SDK version.
    static func exists(_ api: String) -> Bool { apiPermissions.keys.contains(api) }

    /// The permission `api` needs, or `nil` when it needs none. Call
    /// `exists` first — `nil` here means "no permission", not "unknown API".
    static func permission(for api: String) -> String? { apiPermissions[api] ?? nil }
}
