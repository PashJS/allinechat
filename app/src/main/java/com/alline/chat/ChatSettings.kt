package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Persistent, reactive store for the app's **Chat Settings** page.
 *
 * Backed by SharedPreferences; every field is Compose snapshot state, so any
 * composable that reads one recomposes when it changes (the Chat Settings page
 * edits them, the chat screen / inbox read them). Initialised once from
 * [MainActivity.onCreate]; reads before init return the in-memory defaults.
 *
 * The public string titles match the control titles on the Chat Settings page
 * ([settingsPageContent] route "chat") so [SettingsDetailScreen] can seed and
 * persist values generically by title.
 */
object ChatSettings {
    private var prefs: SharedPreferences? = null

    // ── Messaging ──
    var enterIsSend by mutableStateOf(false); private set
    /** The user's switch. Only takes effect inside the btw beta ([Betas.richText]). */
    private var richChoice by mutableStateOf(false)
    val richerTextField: Boolean get() = richChoice && Betas.richText
    /** Incognito texting (Alline Plus). The server enforces it; this mirrors the choice. */
    var incognito by mutableStateOf(false); private set
    /** Only while the account has Plus: an expired plan quietly goes back to normal. */
    val incognitoActive: Boolean get() = incognito && PlusState.active
    var readReceipts by mutableStateOf(true); private set
    var typingIndicators by mutableStateOf(true); private set
    var linkPreviews by mutableStateOf(true); private set
    // ── Media ──
    var autoDownloadMedia by mutableStateOf(true); private set
    var saveToGallery by mutableStateOf(false); private set
    var hdPhotoUpload by mutableStateOf(false); private set
    // ── Appearance ──
    var messageTextSize by mutableStateOf(16f); private set
    var archiveReadChats by mutableStateOf(false); private set
    /** "" = default tiled pattern · "#RRGGBB" solid colour · "file://…" custom photo. */
    var wallpaper by mutableStateOf(""); private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("chat_settings", Context.MODE_PRIVATE)
        prefs = p
        enterIsSend = p.getBoolean(K_ENTER, enterIsSend)
        richChoice = p.getBoolean(K_RICH, richChoice)
        incognito = p.getBoolean(K_INCOGNITO, incognito)
        readReceipts = p.getBoolean(K_READ, readReceipts)
        typingIndicators = p.getBoolean(K_TYPING, typingIndicators)
        linkPreviews = p.getBoolean(K_LINK, linkPreviews)
        autoDownloadMedia = p.getBoolean(K_AUTODL, autoDownloadMedia)
        saveToGallery = p.getBoolean(K_GALLERY, saveToGallery)
        hdPhotoUpload = p.getBoolean(K_HD, hdPhotoUpload)
        messageTextSize = p.getFloat(K_TEXTSIZE, messageTextSize)
        archiveReadChats = p.getBoolean(K_ARCHIVE, archiveReadChats)
        wallpaper = p.getString(K_WALLPAPER, wallpaper) ?: ""
        // The built-in doodle patterns were removed (Telegram artwork). Anyone
        // still pointing at one would land on a blank surface with a settings
        // row naming a wallpaper that no longer exists, so send them home to
        // the default instead.
        if (wallpaper == "latenight" || wallpaper == "animals") {
            wallpaper = ""
            p.edit().putString(K_WALLPAPER, "").apply()
        }
    }

    /** Set a boolean control by its page title (no-op for unknown titles). */
    fun setToggle(title: String, value: Boolean) {
        when (title) {
            TITLE_ENTER -> { enterIsSend = value; putB(K_ENTER, value) }
            TITLE_RICH -> { richChoice = value; putB(K_RICH, value) }
            TITLE_INCOGNITO -> { incognito = value; putB(K_INCOGNITO, value) }
            TITLE_READ -> { readReceipts = value; putB(K_READ, value) }
            TITLE_TYPING -> { typingIndicators = value; putB(K_TYPING, value) }
            TITLE_LINK -> { linkPreviews = value; putB(K_LINK, value) }
            TITLE_AUTODL -> { autoDownloadMedia = value; putB(K_AUTODL, value) }
            TITLE_GALLERY -> { saveToGallery = value; putB(K_GALLERY, value) }
            TITLE_HD -> { hdPhotoUpload = value; putB(K_HD, value) }
            TITLE_ARCHIVE -> { archiveReadChats = value; putB(K_ARCHIVE, value) }
        }
    }

    fun setSlider(title: String, value: Float) {
        if (title == TITLE_TEXTSIZE) { messageTextSize = value; putF(K_TEXTSIZE, value) }
    }

    fun chooseWallpaper(value: String) { wallpaper = value; putS(K_WALLPAPER, value) }

    /**
     * The Alline doodle as a chosen wallpaper. It used to be what "" (the
     * default) drew; the default is now a plain page, because a pattern behind
     * the text is noise in a place made for reading.
     */
    const val WALLPAPER_DOODLE = "doodle"

    /** Current boolean values keyed by page title — seeds [SettingsDetailScreen]. */
    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_ENTER to enterIsSend,
        TITLE_RICH to richChoice,
        TITLE_INCOGNITO to incognito,
        TITLE_READ to readReceipts,
        TITLE_TYPING to typingIndicators,
        TITLE_LINK to linkPreviews,
        TITLE_AUTODL to autoDownloadMedia,
        TITLE_GALLERY to saveToGallery,
        TITLE_HD to hdPhotoUpload,
        TITLE_ARCHIVE to archiveReadChats
    )

    fun sliderSeed(): Map<String, Float> = mapOf(TITLE_TEXTSIZE to messageTextSize)

    /** Short label for the "Chat wallpaper" nav row's trailing value. */
    fun wallpaperLabel(): String = when {
        wallpaper.isEmpty() -> "Default"
        wallpaper.startsWith("#") -> "Color"
        wallpaper.startsWith("file") || wallpaper.startsWith("/") -> "Photo"
        else -> "Default"
    }

    private fun putB(k: String, v: Boolean) { prefs?.edit()?.putBoolean(k, v)?.apply() }
    private fun putF(k: String, v: Float) { prefs?.edit()?.putFloat(k, v)?.apply() }
    private fun putS(k: String, v: String) { prefs?.edit()?.putString(k, v)?.apply() }

    // Page-control titles (must match settingsPageContent("chat") exactly).
    const val TITLE_ENTER = "Enter is send"
    const val TITLE_RICH = "Richer text field"
    const val TITLE_INCOGNITO = "Incognito texting"
    const val TITLE_READ = "Read receipts"
    const val TITLE_TYPING = "Typing indicators"
    const val TITLE_LINK = "Link previews"
    const val TITLE_AUTODL = "Auto-download media"
    const val TITLE_GALLERY = "Save to gallery"
    const val TITLE_HD = "HD photo upload"
    const val TITLE_TEXTSIZE = "Message text size"
    const val TITLE_ARCHIVE = "Archive read chats"
    const val TITLE_WALLPAPER = "Chat wallpaper"

    private const val K_ENTER = "enterIsSend"
    private const val K_RICH = "richerTextField"
    private const val K_INCOGNITO = "incognito"
    private const val K_READ = "readReceipts"
    private const val K_TYPING = "typingIndicators"
    private const val K_LINK = "linkPreviews"
    private const val K_AUTODL = "autoDownloadMedia"
    private const val K_GALLERY = "saveToGallery"
    private const val K_HD = "hdPhotoUpload"
    private const val K_TEXTSIZE = "messageTextSize"
    private const val K_ARCHIVE = "archiveReadChats"
    private const val K_WALLPAPER = "wallpaper"
}
