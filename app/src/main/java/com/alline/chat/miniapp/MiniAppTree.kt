package com.alline.chat.miniapp

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Mini App UI tree, in Kotlin.
 *
 * A Mini App emits a patch stream (`create · prop · insert · remove · detach`); this
 * turns it into a tree of Compose state that [MiniAppContent] renders with real
 * Compose components. The Mini App's JavaScript never sees any of this — it named a
 * registry tag, and Alline decided what that means on Android.
 *
 * Everything arriving here is untrusted. The JS sandbox stops a Mini App reaching the
 * system, but nothing stops it sending malformed patches down the one channel it has.
 */
class MiniAppNode(
    val id: Int,
    val tag: String
) {
    /** Compose-observable, so a prop write repaints exactly the node that changed. */
    val props = mutableStateMapOf<String, Any?>()
    val children = mutableStateListOf<MiniAppNode>()
    val listeners = mutableSetOf<String>()
    var parent: MiniAppNode? = null

    fun str(name: String, fallback: String = ""): String = when (val v = props[name]) {
        is String -> v
        is Number, is Boolean -> v.toString()
        else -> fallback
    }

    fun bool(name: String): Boolean = props[name] == true

    fun int(name: String): Int? = (props[name] as? Number)?.toInt()

    /** A prop constrained to a known set — anything else falls back, so a bad value
     *  degrades instead of throwing mid-composition. */
    fun oneOf(name: String, allowed: Set<String>, fallback: String): String {
        val v = props[name]
        return if (v is String && v in allowed) v else fallback
    }

    fun strings(name: String): List<String> {
        val v = props[name]
        return if (v is List<*>) v.mapNotNull { it as? String } else emptyList()
    }
}

/** Thrown when a batch is malformed. The host treats it as a protocol fault. */
class MiniAppProtocolError(message: String) : RuntimeException(message)

class MiniAppTree {

    /** Node 0 is the root; it exists before the Mini App starts. */
    val root = MiniAppNode(ROOT_ID, "__root__")

    private val nodes = HashMap<Int, MiniAppNode>().apply { put(ROOT_ID, root) }

    /**
     * Apply a batch atomically.
     *
     * Validated in full first, then executed, so a batch containing one bad op leaves
     * the tree exactly as it was — the guest's model and ours must not diverge.
     *
     * Validation walks the batch tracking ids AS THEY WILL EXIST, not as they exist
     * now: one batch routinely creates a node and inserts it several ops later,
     * because the guest coalesces a burst of calls into a single message. Checking
     * against the current tree would reject that outright. (The DOM renderer shipped
     * with exactly that bug and closed every Mini App on its first frame.)
     */
    fun apply(ops: JSONArray) {
        validate(ops)
        // One snapshot for the whole batch, so Compose sees a finished frame rather
        // than recomposing partway through a half-built tree.
        Snapshot.withMutableSnapshot {
            for (i in 0 until ops.length()) exec(ops.optJSONObject(i) ?: continue)
        }
    }

    private fun validate(ops: JSONArray) {
        // id → tag, seeded with what already exists.
        val tags = HashMap<Int, String>(nodes.size * 2)
        for ((id, node) in nodes) tags[id] = node.tag

        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: throw MiniAppProtocolError("patch $i is not an object")
            when (op.optString("op")) {
                "create" -> {
                    val id = op.optInt("id", -1)
                    val tag = op.optString("tag")
                    if (id < 0) throw MiniAppProtocolError("create with a bad id")
                    if (tags.containsKey(id)) throw MiniAppProtocolError("node $id already exists")
                    if (tag !in MiniAppRegistry.TAGS) throw MiniAppProtocolError("unknown component tag \"$tag\"")
                    tags[id] = tag
                }
                "insert" -> {
                    val id = op.optInt("id", -1)
                    val parent = op.optInt("parent", -1)
                    if (!tags.containsKey(id)) throw MiniAppProtocolError("insert of unknown node $id")
                    val parentTag = tags[parent] ?: throw MiniAppProtocolError("insert into unknown parent $parent")
                    if (parentTag != "__root__" && !MiniAppRegistry.isContainer(parentTag)) {
                        throw MiniAppProtocolError("$parentTag cannot contain children")
                    }
                }
                "remove" -> tags.remove(op.optInt("id", -1))
                // detach keeps the node alive, so its id stays known.
                // prop/listen against an unknown node are tolerated: a patch can
                // legitimately race a removal the guest already performed.
            }
        }
    }

    private fun exec(op: JSONObject) {
        when (op.optString("op")) {
            "create" -> {
                val id = op.optInt("id")
                nodes[id] = MiniAppNode(id, op.optString("tag"))
            }
            "prop" -> {
                val node = nodes[op.optInt("id")] ?: return
                val name = op.optString("name")
                // Undeclared props are dropped, not fatal: the SDK already throws at
                // the call site for a typo, so anything arriving here is a version
                // mismatch, where ignoring it degrades better than refusing to draw.
                if (!MiniAppRegistry.allowsProp(node.tag, name)) return
                if (op.isNull("value")) node.props.remove(name) else node.props[name] = decode(op.opt("value"))
            }
            "insert" -> {
                val node = nodes[op.optInt("id")] ?: return
                val parent = nodes[op.optInt("parent")] ?: return
                node.parent?.children?.remove(node)
                val beforeId = if (op.isNull("before")) null else op.optInt("before")
                val at = beforeId?.let { b -> parent.children.indexOfFirst { it.id == b } } ?: -1
                if (at >= 0) parent.children.add(at, node) else parent.children.add(node)
                node.parent = parent
            }
            "remove" -> {
                val node = nodes[op.optInt("id")] ?: return
                if (node.id == ROOT_ID) return
                destroy(node)
            }
            "detach" -> {
                // Out of the tree, still alive — the guest may insert it again.
                val node = nodes[op.optInt("id")] ?: return
                node.parent?.children?.remove(node)
                node.parent = null
            }
            "listen" -> {
                val node = nodes[op.optInt("id")] ?: return
                val event = op.optString("event")
                if (!MiniAppRegistry.hasEvent(node.tag, event)) return
                if (op.optBoolean("on")) node.listeners.add(event) else node.listeners.remove(event)
            }
        }
    }

    private fun destroy(node: MiniAppNode) {
        for (child in node.children.toList()) destroy(child)
        node.parent?.children?.remove(node)
        node.parent = null
        node.children.clear()
        nodes.remove(node.id)
    }

    /** Reflect a value the user produced back onto the node, so the guest and the
     *  rendered state agree without waiting for the round trip. */
    fun setLocal(id: Int, name: String, value: Any?) {
        nodes[id]?.let { if (MiniAppRegistry.allowsProp(it.tag, name)) it.props[name] = value }
    }

    fun node(id: Int): MiniAppNode? = nodes[id]

    /** JSON → plain Kotlin, so the renderer never handles org.json types. */
    private fun decode(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONArray -> (0 until v.length()).map { decode(v.opt(it)) }
        is JSONObject -> v.keys().asSequence().associateWith { decode(v.opt(it)) }
        else -> v
    }

    companion object {
        const val ROOT_ID = 0
    }
}
