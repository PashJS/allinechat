package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * "FOMO preview" — a demo/test mode that floods the UI with fake social activity
 * (busy stories row, an event reminder, badges on every tab, a pile of unread
 * chats) so we can screenshot / feel what a highly-active account looks like
 * WITHOUT any real data. Purely cosmetic and local; toggled from Settings →
 * Tests. Nothing here touches the network or real chats.
 */
object FomoState {
    private const val PREFS = "alline_fomo"
    private const val KEY = "enabled"
    private const val KEY_CHANNEL = "channel_enabled"

    var enabled by mutableStateOf(false)
        private set

    /** Channel FOMO preview — fake posts/reactions/comments in every channel. */
    var channelEnabled by mutableStateOf(false)
        private set

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled = p.getBoolean(KEY, false)
        channelEnabled = p.getBoolean(KEY_CHANNEL, false)
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        prefs?.edit()?.putBoolean(KEY, value)?.apply()
    }

    fun setChannelEnabled(context: Context, value: Boolean) {
        channelEnabled = value
        prefs?.edit()?.putBoolean(KEY_CHANNEL, value)?.apply()
    }

    // ── Fake data ──────────────────────────────────────────────────────────
    /** Names for the fake story circles (unseen → bright ring). */
    val storyNames = listOf(
        "Emma", "Liam", "Olivia", "Noah", "Ava", "Sophia", "Mia", "Lucas",
        "Isabella", "Ethan", "Zoe", "Leo", "Aria", "Mason", "Chloe", "Nora"
    )

    /** The reminder banner shown under the stories row. */
    val reminder = "🎉 Summer Design Jam starts in 15 min in Product Team"

    /** Unread badge counts per bottom tab: Chats, Contacts, Discover, Settings, You. */
    val tabBadges = listOf(23, 8, 47, 3, 12)

    data class FakeChat(
        val name: String,
        val message: String,
        val unread: Int,
        val time: String
    )

    /** Fake conversations injected at the top of the inbox. */
    val fakeChats = listOf(
        FakeChat("Design Team 🎨", "Sarah: are we still on for the review??", 12, "now"),
        FakeChat("Emma Wilson", "omg you HAVE to see this 😂😂😂", 5, "now"),
        FakeChat("Weekend Trip 🏔️", "Liam: I BOOKED THE CABIN!!! 🎉", 41, "1m"),
        FakeChat("Mom ❤️", "call me when you're free sweetie", 2, "3m"),
        FakeChat("Gaming Squad 🎮", "everyone's online rn — join!", 63, "4m"),
        FakeChat("Jackson", "missed call · tap to call back", 3, "7m"),
        FakeChat("Book Club 📚", "7 people are typing…", 24, "9m"),
        FakeChat("Alex Chen", "sent you 3 photos", 8, "12m"),
        FakeChat("Product Team", "🔴 LIVE: standup starting now", 17, "15m"),
        FakeChat("Sophia", "wait did you see the news?!", 6, "19m"),
        FakeChat("Neighborhood 🏡", "129 new messages", 129, "22m"),
        FakeChat("Noah", "🔥🔥 this is huge", 4, "28m"),
    )

    /** Total unread across fake chats — used for the Chats folder badge. */
    val totalUnread: Int get() = fakeChats.sumOf { it.unread }

    // ── Channel FOMO preview data ──────────────────────────────────────────

    /** Member count shown in a channel's header while the preview is on. */
    const val fakeMemberLabel = "124.5K members"

    /**
     * Encode a big reaction count without allocating N usernames: a single
     * "fomo:<n>" entry that [ReactionChips] decodes into the display count.
     */
    private fun fomoReactions(vararg pairs: Pair<String, Int>): Map<String, List<String>> =
        pairs.associate { (emoji, n) -> emoji to listOf("fomo:$n") }

    /** Five fake posts shown at the tail of every channel while the preview is on. */
    val fakeChannelPosts: List<ChatMessage> by lazy {
        listOf(
            ChatMessage(
                id = "fomo_post_photo", sender = "channel",
                text = "[IMAGE]https://picsum.photos/seed/alline1/900/600|900x600|behind the scenes of the next big drop 📸",
                timestamp = "2026-07-18T09:12:00.000Z",
                reactions = fomoReactions("👍" to 35_300, "❤️" to 3_400, "🔥" to 2_100, "😮" to 940),
                views = 297_400, commentCount = 1_243,
                commenters = listOf("emma", "liam", "zoe", "noah")
            ),
            ChatMessage(
                id = "fomo_post_text", sender = "channel",
                text = "ну как там с обновой? we've been quiet for a reason. the last three weeks were the hardest sprint this team has ever pulled off — a full rewrite of the sync engine, new media pipeline, and the thing you've all been asking for since day one. i can't say the word yet, but if you've been here since the beginning you already know. the beta list opens friday. only the first 500 get in. that's it. that's the post. 🤫",
                timestamp = "2026-07-18T10:31:00.000Z",
                reactions = fomoReactions("🤯" to 12_800, "👍" to 9_450, "❤️" to 4_120, "👀" to 3_030, "🎉" to 1_500),
                views = 245_800, commentCount = 3_407,
                commenters = listOf("mia", "lucas", "aria", "leo")
            ),
            ChatMessage(
                id = "fomo_post_file", sender = "channel",
                text = "[FILE]https://cdn.example.com/press/press_kit_2026.zip|Press_Kit_2026.zip|48234567||full press kit — wallpapers, logos, teaser renders. grab it before the embargo lifts",
                timestamp = "2026-07-18T12:05:00.000Z",
                reactions = fomoReactions("📦" to 8_900, "👍" to 6_240, "🔥" to 1_870),
                views = 189_300, commentCount = 862,
                commenters = listOf("sophia", "ethan", "nora")
            ),
            ChatMessage(
                id = "fomo_post_music", sender = "channel",
                text = "[VOICE]https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3|183000",
                timestamp = "2026-07-18T14:47:00.000Z",
                reactions = fomoReactions("🎵" to 15_600, "❤️" to 7_820, "😍" to 2_400, "🕺" to 1_100),
                views = 221_000, commentCount = 1_988,
                commenters = listOf("ava", "mason", "chloe", "isabella")
            ),
            ChatMessage(
                id = "fomo_post_hype", sender = "channel",
                text = "friday. 6pm. be there. 🚀",
                timestamp = "2026-07-18T18:00:00.000Z",
                reactions = fomoReactions("🚀" to 28_700, "🔥" to 11_300, "⏰" to 4_600, "❤️" to 3_900),
                views = 312_600, commentCount = 5_121,
                commenters = listOf("liam", "zoe", "emma", "leo")
            )
        )
    }

    /** Ten fake comments (with reactions) for any fake post's thread. */
    val fakeComments: List<ChatMessage> by lazy {
        val base = listOf(
            Triple("Emma", "NO WAY this is actually happening 😭😭", fomoReactions("❤️" to 234, "😂" to 41)),
            Triple("Liam", "first 500?? see you all at 5:59pm sharp", fomoReactions("😂" to 512, "💯" to 88)),
            Triple("Zoe", "the sync rewrite alone is worth it, the old one ate my drafts twice", fomoReactions("👍" to 96)),
            Triple("Noah", "called it in march. receipts in my bio", fomoReactions("👀" to 150, "😂" to 67)),
            Triple("Mia", "press kit wallpapers are INSANE, the purple one is my lockscreen now", fomoReactions("🔥" to 203)),
            Triple("Lucas", "will the beta be on web too or app only?", fomoReactions("👍" to 45)),
            Triple("Aria", "this channel never misses fr", fomoReactions("❤️" to 320, "💯" to 74)),
            Triple("Leo", "friday is my exam day. choices were made. i'll be there", fomoReactions("😂" to 689, "❤️" to 120)),
            Triple("Sophia", "the track at 1:14 goes so hard, who produced it??", fomoReactions("🎵" to 133)),
            Triple("Ethan", "500 spots and 124k of us. good luck everyone 🫡", fomoReactions("🫡" to 415, "😂" to 230))
        )
        base.mapIndexed { i, (sender, text, reactions) ->
            ChatMessage(
                id = "fomo_comment_$i", sender = sender, text = text,
                timestamp = "2026-07-18T19:%02d:00.000Z".format(i),
                reactions = reactions
            )
        }
    }
}
