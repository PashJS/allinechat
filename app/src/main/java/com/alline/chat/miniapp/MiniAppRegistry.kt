package com.alline.chat.miniapp

import androidx.compose.ui.graphics.vector.ImageVector
import com.alline.chat.SFIcons

/**
 * GENERATED FILE — DO NOT EDIT.
 *
 * Produced from miniapps/sdk/src/registry.ts by miniapps/tools/codegen-kotlin.ts.
 * Run `npm run codegen` in miniapps/ after changing the registry.
 *
 * This is the Android half of the Mini App contract: which APIs exist, what each one
 * requires, which components can be drawn and what they accept. The renderer and the
 * permission checks read from here, so Kotlin and TypeScript cannot disagree about
 * the surface a Mini App is allowed to use.
 */
object MiniAppRegistry {

    /** SDK version this build renders. A bundle with a different MAJOR is refused. */
    const val SDK_VERSION = "0.3.0"

    /** User-facing copy for a permission prompt. Alline draws it; the app never can. */
    data class PermissionInfo(val title: String, val prompt: String, val detail: String)

    val PERMISSIONS: Map<String, PermissionInfo> = mapOf(
        "contacts" to PermissionInfo(
            title = "Contacts",
            prompt = "See your Alline contacts",
            detail = "This Mini App will be able to see the names and usernames of people in your contacts."
        ),
        "notifications" to PermissionInfo(
            title = "Notifications",
            prompt = "Send you notifications",
            detail = "This Mini App will be able to send you notifications from Alline."
        ),
        "storage" to PermissionInfo(
            title = "Storage",
            prompt = "Save data on your device",
            detail = "This Mini App will be able to store its own data. It cannot read data belonging to Alline or to other Mini Apps."
        ),
        "media" to PermissionInfo(
            title = "Photos & videos",
            prompt = "Access photos and videos you choose",
            detail = "This Mini App will be able to see photos and videos you pick for it. It cannot browse your gallery on its own."
        ),
        "camera" to PermissionInfo(
            title = "Camera",
            prompt = "Use your camera",
            detail = "This Mini App will be able to take photos or video while you are using it."
        ),
        "microphone" to PermissionInfo(
            title = "Microphone",
            prompt = "Use your microphone",
            detail = "This Mini App will be able to record audio while you are using it."
        ),
        "location" to PermissionInfo(
            title = "Location",
            prompt = "See your location",
            detail = "This Mini App will be able to see where you are while you are using it."
        ),
        "chat" to PermissionInfo(
            title = "Chats",
            prompt = "Work with chats you choose",
            detail = "This Mini App will be able to send to, or read from, chats you explicitly pick. It can never read your other conversations."
        ),
    )

    /**
     * Every callable API → the permission it needs, or null for none.
     *
     * An API absent from this map DOES NOT EXIST and must be rejected outright —
     * never treat a missing entry as "no permission required".
     */
    val API_PERMISSIONS: Map<String, String?> = mapOf(
        "User.getUserId" to null,
        "User.getUsername" to null,
        "User.getDisplayName" to null,
        "User.getAvatar" to null,
        "User.getLanguage" to null,
        "User.getTheme" to null,
        "Storage.get" to "storage",
        "Storage.set" to "storage",
        "Storage.remove" to "storage",
        "Storage.keys" to "storage",
        "Notifications.throw" to "notifications",
        "Contacts.getList" to "contacts",
        "UI.alert" to null,
        "UI.confirm" to null,
        "UI.setTitle" to null,
        "UI.close" to null,
        "Media.pickImage" to "media",
        "Media.pickVideo" to "media",
        "Media.upload" to "media",
        "Shared.add" to null,
        "Shared.list" to null,
        "Shared.remove" to null,
        "Music.search" to null,
        "Music.lookup" to null,
        "Music.charts" to null,
        "Music.play" to null,
        "Music.pause" to null,
        "Music.resume" to null,
        "Music.next" to null,
        "Music.previous" to null,
        "Music.stop" to null,
        "Music.open" to null,
        "Chat.share" to "chat",
        "Watch.start" to null,
    )

    /** Component tags the renderer may instantiate. Anything else is a tampered or
     *  version-mismatched bundle, and the whole patch batch is rejected. */
    val TAGS: Set<String> = setOf("text", "button", "field", "image", "chart", "dropdown", "card", "list", "row", "column", "grid", "chips", "icon", "avatar", "modal", "musicprogress", "back", "footer", "video", "spacer", "empty")

    /** Tags that accept children. */
    val CONTAINERS: Set<String> = setOf("card", "list", "row", "column", "grid", "modal", "footer", "empty")

    /** Props each tag accepts. Anything else is dropped rather than drawn. */
    val PROPS: Map<String, Set<String>> = mapOf(
        "text" to setOf("text", "style", "align", "muted", "weight", "following"),
        "button" to setOf("text", "label", "style", "disabled", "loading", "icon", "size"),
        "field" to setOf("placeholder", "value", "label", "type", "maxLength", "disabled", "shape", "focused"),
        "image" to setOf("src", "alt", "shape", "fit", "size"),
        "chart" to setOf("values", "labels", "type", "color", "title", "caption", "unit"),
        "dropdown" to setOf("options", "selected", "placeholder"),
        "card" to setOf("title"),
        "list" to emptySet(),
        "row" to setOf("gap", "align", "justify", "wrap"),
        "column" to setOf("gap", "align", "justify", "narrow", "line", "branch", "rail"),
        "grid" to setOf("columns", "gap"),
        "chips" to setOf("options", "selected"),
        "icon" to setOf("name", "size", "muted"),
        "avatar" to setOf("src", "name", "size"),
        "modal" to setOf("title", "open", "size", "ambient"),
        "musicprogress" to setOf("song", "durationMs"),
        "back" to setOf("visible", "placement", "icon", "label", "style"),
        "footer" to setOf("options", "icons", "selected"),
        "video" to setOf("src", "poster", "title", "autoplay", "loop", "muted", "shape", "thumbnail"),
        "spacer" to setOf("size"),
        "empty" to setOf("title", "message", "icon", "loading"),
    )

    /** Events each tag can raise. */
    val EVENTS: Map<String, Set<String>> = mapOf(
        "text" to emptySet(),
        "button" to setOf("click"),
        "field" to setOf("change", "submit"),
        "image" to emptySet(),
        "chart" to setOf("select"),
        "dropdown" to setOf("select"),
        "card" to emptySet(),
        "list" to emptySet(),
        "row" to setOf("click"),
        "column" to emptySet(),
        "grid" to emptySet(),
        "chips" to setOf("change"),
        "icon" to emptySet(),
        "avatar" to emptySet(),
        "modal" to setOf("close"),
        "musicprogress" to emptySet(),
        "back" to setOf("click"),
        "footer" to setOf("change"),
        "video" to setOf("play", "ended", "click"),
        "spacer" to emptySet(),
        "empty" to emptySet(),
    )

    /** Icon names a Mini App may use → the SF Symbol drawn for each. Lazy: the
     *  vectors are only built once a Mini App actually shows an icon. */
    val ICONS: Map<String, ImageVector> by lazy {
        mapOf(
        "home" to SFIcons.HouseFill,
        "chat" to SFIcons.BubbleLeft,
        "search" to SFIcons.Magnifyingglass,
        "discover" to SFIcons.Magnifyingglass,
        "person" to SFIcons.PersonFill,
        "account" to SFIcons.PersonFill,
        "people" to SFIcons.Person2Fill,
        "settings" to SFIcons.Gear,
        "history" to SFIcons.Clock,
        "clock" to SFIcons.Clock,
        "star" to SFIcons.Star,
        "star-fill" to SFIcons.StarFill,
        "heart" to SFIcons.Heart,
        "heart-fill" to SFIcons.HeartFill,
        "bookmark" to SFIcons.BookmarkFill,
        "add" to SFIcons.Plus,
        "play" to SFIcons.PlayFill,
        "pause" to SFIcons.PauseFill,
        "backward" to SFIcons.Backward,
        "forward" to SFIcons.Forward,
        "video" to SFIcons.VideoFill,
        "film" to SFIcons.Film,
        "photo" to SFIcons.Photo,
        "camera" to SFIcons.Camera,
        "share" to SFIcons.SquareAndArrowUp,
        "upload" to SFIcons.SquareAndArrowUp,
        "download" to SFIcons.SquareAndArrowDown,
        "bell" to SFIcons.Bell,
        "trash" to SFIcons.Trash,
        "link" to SFIcons.Link,
        "refresh" to SFIcons.ArrowClockwise,
        "close" to SFIcons.Xmark,
        "check" to SFIcons.Checkmark,
        "edit" to SFIcons.Pencil,
        "more" to SFIcons.Ellipsis,
        "send" to SFIcons.PaperplaneFill,
        "globe" to SFIcons.Globe,
        "lock" to SFIcons.Lock,
        "flag" to SFIcons.Flag,
        "sparkles" to SFIcons.Sparkles,
        "music" to SFIcons.MusicNote,
        "folder" to SFIcons.Folder,
        "filter" to SFIcons.Line3HorizontalDecrease,
        "list" to SFIcons.ListBullet,
        "chart" to SFIcons.ChartBar,
        "eye" to SFIcons.Eye,
        "gift" to SFIcons.Gift,
        "tag" to SFIcons.Tag,
        )
    }

    fun isContainer(tag: String): Boolean = tag in CONTAINERS
    fun allowsProp(tag: String, name: String): Boolean = PROPS[tag]?.contains(name) == true
    fun hasEvent(tag: String, event: String): Boolean = EVENTS[tag]?.contains(event) == true

    /** True when the API exists in this SDK version. */
    fun exists(api: String): Boolean = API_PERMISSIONS.containsKey(api)

    /** The permission [api] needs, or null when it needs none. Call [exists] first —
     *  a null here means "no permission", not "unknown API". */
    fun permissionFor(api: String): String? = API_PERMISSIONS[api]
}
