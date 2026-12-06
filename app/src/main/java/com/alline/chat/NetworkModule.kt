package com.alline.chat

import io.ktor.client.*
import io.ktor.client.call.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import io.socket.client.IO
import io.socket.client.Socket
import java.net.InetAddress
import java.net.URISyntaxException
import okhttp3.Dns
import okhttp3.OkHttpClient

@Serializable
data class AuthResponse(
    val success: Boolean = false,
    val error: String? = null,
    val user: UserInfo? = null,
    val token: String? = null
)

@Serializable
// `name` and `bio` are only populated by /search (viewing someone's profile);
// the login response omits them, hence the defaults.
data class UserInfo(
    val id: String,
    val username: String,
    val email: String? = null,
    val avatar: String? = null,
    /** The wide strip across the top of their profile; null when unset or hidden. */
    val banner: String? = null,
    val name: String? = null,
    val bio: String? = null,
    val profileMusic: ProfileMusicDto? = null,
    /** Their whole profile playlist, so a visitor's sheet isn't limited to one song. */
    val profilePlaylist: List<ProfileMusicDto> = emptyList()
)

/** The song shown on a profile. Carries a playable URL so viewers can hear it. */
@Serializable
data class ProfileMusicDto(
    val title: String = "",
    val artist: String = "",
    val url: String = "",
    val artUrl: String? = null
)

// A channel poll attached to a post (plaintext â€” the server tallies votes).
// `votes` on each option is the list of usernames who picked it.
@Serializable
data class PollOption(val text: String = "", val votes: List<String> = emptyList())
@Serializable
data class PollData(
    val question: String = "",
    val multiple: Boolean = false,
    val quiz: Boolean = false,
    val correct: Int = -1,
    val image: String? = null,
    val options: List<PollOption> = emptyList()
)

@Serializable
data class Message(
    val id: String,
    val sender: String,
    // Group messages carry no recipient (addressed by chatId), so default it.
    val recipient: String = "",
    val text: String,
    val timestamp: String,
    val chatId: String? = null,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val readAt: String? = null,
    // Channel-post extras (present on channel/group messages; default empty for DMs).
    val reactions: Map<String, List<String>> = emptyMap(),
    val poll: PollData? = null,
    val views: Int = 0,
    val commentCount: Int = 0,
    val commenters: List<String> = emptyList(),
    // Server-set call outcome. Present only on the system message written
    // when a call terminates; absent on every user-authored message.
    val callEvent: CallEventDto? = null,
    /**
     * Non-null on a server-written notice rather than a person's message —
     * currently only "disappearing". These render centred and are exempt from
     * the very timer they announce.
     */
    val system: String? = null,
    /** A bot message's buttons; each one runs its command when tapped. */
    val buttons: List<BotButtonDto> = emptyList()
)

/** One button under a bot message (server: bots.ts BotButton). */
@Serializable
data class BotButtonDto(val label: String = "", val command: String = "")

/** Wire shape of `Message.callEvent` — see the server's saveSystemMessage. */
@Serializable
data class CallEventDto(
    val outcome: String = "",
    val video: Boolean = true,
    val duration: Int = 0,
    val caller: String = ""
)

// A single channel-post comment (GET /comments). Comments are plaintext.
@Serializable
data class Comment(
    val id: String,
    val sender: String,
    val channelId: String = "",
    val postId: String = "",
    val text: String = "",
    val timestamp: String = "",
    val isComment: Boolean = true,
    val isDeleted: Boolean = false,
    val reactions: Map<String, List<String>> = emptyMap(),
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null
)

@Serializable
data class ChatRequest(
    val id: String,
    val sender: String,
    val text: String,
    val timestamp: String,
    val avatar: String? = null
)

@Serializable
data class CreateGroupRequest(
    val name: String,
    val members: List<String>,
    val avatar: String? = null,
    val visibility: String = "private",  // "public" or "private"
    val isChannel: Boolean = false
)

/**
 * A shared event living on a group.
 *
 * `at`/`endAt` are epoch millis as STRINGS, which is the existing convention
 * here: it avoids timezone drift and keeps the value exact across the wire.
 *
 * Every field past `createdBy` is optional and defaulted, so an event written
 * by an older client -- which only ever set id/title/at/createdBy -- still
 * deserialises instead of throwing.
 */
@Serializable
data class GroupEvent(
    val id: String,
    val title: String = "",
    val at: String = "",
    val createdBy: String = "",
    val endAt: String? = null,
    val description: String = "",
    val locationName: String = "",
    val locationAddress: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    /** "night" | "celebration" | "minimal" | "gradient" */
    val appearance: String = "gradient",
    val cancelled: Boolean = false,
    /** Server-computed: "upcoming" | "soon" | "live" | "ended" | "cancelled". */
    val status: String = "upcoming",
    /** Minutes before the start at which members are notified. */
    val reminders: List<Int> = emptyList(),
    /** The host's alarm for everyone participating, minutes before the start; null = none. */
    val alarm: Int? = null,
    /** username (lowercase) -> "going" | "maybe" | "cant". */
    val rsvp: Map<String, String> = emptyMap(),
    /** The creator's own questions, answered with the creator's own buttons. */
    val questions: List<EventQuestion> = emptyList(),
    /** username (lowercase) -> questionId -> chosen option ids. */
    val answers: Map<String, Map<String, List<String>>> = emptyMap(),
    val createdAt: String? = null,
    val updatedAt: String? = null
) {
    val startMs: Long get() = at.toLongOrNull() ?: 0L
    val endMs: Long? get() = endAt?.toLongOrNull()
    val hasLocation: Boolean get() = locationName.isNotBlank() || (lat != null && lon != null)

    fun rsvpOf(username: String): String? = rsvp[username.lowercase()]
    fun countOf(state: String): Int = rsvp.values.count { it == state }
    fun usersWith(state: String): List<String> =
        rsvp.entries.filter { it.value == state }.map { it.key }.sorted()

    fun answerOf(username: String, questionId: String): List<String> =
        answers[username.lowercase()]?.get(questionId) ?: emptyList()
    /** True when some answer button means participating / maybe / not — then the questions ARE the RSVP. */
    val hasMeaningButtons: Boolean get() = questions.any { q -> q.options.any { it.status != null } }
    fun isParticipating(username: String): Boolean = rsvpOf(username) == Rsvp.GOING
    /** How many of the questions this person hasn't answered yet. */
    fun unansweredBy(username: String): Int = questions.count { answerOf(username, it.id).isEmpty() }
    /** optionId -> who picked it, plus how many people answered at all. */
    fun tally(q: EventQuestion): Pair<Map<String, List<String>>, Int> {
        val who = q.options.associate { it.id to mutableListOf<String>() }
        var people = 0
        for ((user, perQ) in answers) {
            val picks = perQ[q.id] ?: continue
            if (picks.isEmpty()) continue
            people++
            for (p in picks) who[p]?.add(user)
        }
        return who.mapValues { it.value.sorted() } to people
    }
}

/**
 * One answer button. [status] is what picking it means for taking part —
 * [Rsvp.GOING] (participating), [Rsvp.MAYBE] or [Rsvp.CANT] (not
 * participating) — or null when it means nothing beyond the answer itself.
 */
@Serializable
data class EventQuestionOption(val id: String = "", val label: String = "", val status: String? = null)

@Serializable
data class EventQuestion(
    val id: String = "",
    val text: String = "",
    val options: List<EventQuestionOption> = emptyList(),
    val multi: Boolean = false
)

/** One of MY personal event alarms, with what's needed to ring it offline. */
@Serializable
data class EventAlarmInfo(
    val chatId: String = "",
    val eventId: String = "",
    val offset: Int = 0,
    val at: String = "",
    val endAt: String? = null,
    val title: String = "",
    val groupName: String = "",
    val appearance: String = "gradient",
    val locationName: String = "",
    val cancelled: Boolean = false,
    /** "shared": the host's alarm, which I follow; "custom": one of my own times. */
    val kind: String = "custom"
)

/**
 * My choices for one event's alarms: all off, whether I follow the host's
 * alarm (null = the default: yes while I'm participating), and my own times
 * in minutes before the start.
 */
@Serializable
data class EventAlarmPlan(
    val chatId: String = "",
    val eventId: String = "",
    val off: Boolean = false,
    val shared: Boolean? = null,
    val custom: List<Int> = emptyList()
) {
    /** Does the host's alarm ring for me? */
    fun followsHost(participating: Boolean): Boolean = !off && (shared ?: participating)
}

@Serializable
data class EventAlarmList(
    val alarms: List<EventAlarmInfo> = emptyList(),
    val plans: List<EventAlarmPlan> = emptyList()
)

/** RSVP states the server accepts. Absent from the map means no response yet. */
object Rsvp {
    const val GOING = "going"
    const val MAYBE = "maybe"
    const val CANT = "cant"
}

/** Reminder offsets the server accepts, in minutes before the start. */
object EventReminders {
    val OFFSETS = listOf(10080, 1440, 720, 180, 60, 30, 15, 5)
    fun label(mins: Int): String = when {
        mins % 10080 == 0 -> "1 week before"
        mins % 1440 == 0 -> (mins / 1440).let { if (it == 1) "1 day before" else it.toString() + " days before" }
        mins % 60 == 0 -> (mins / 60).let { if (it == 1) "1 hour before" else it.toString() + " hours before" }
        else -> mins.toString() + " minutes before"
    }
}

/** Full group detail returned by GET /groups/:id and the group-mutation endpoints. */
@Serializable
data class GroupDetails(
    val id: String,
    val name: String = "",
    val avatar: String? = null,
    val description: String = "",
    val creator: String = "",
    val participants: List<String> = emptyList(),
    val adminOnly: Boolean = false,
    val requireApproval: Boolean = false,
    val events: List<GroupEvent> = emptyList(),
    val eventBanner: String? = null,
    val visibility: String = "private",  // "public" or "private"
    val isChannel: Boolean = false,
    val inviteCode: String? = null,
    val admins: List<String> = emptyList(),  // secondary admins beyond creator
    // â”€â”€ Channel posting settings (owner-controlled; only meaningful when isChannel) â”€â”€
    val reactionsOn: Boolean = true,
    val commentsOn: Boolean = true,
    val commentsMedia: Boolean = true,
    val signMessages: Boolean = false,
    val silentPosts: Boolean = false,
    // Words that block a send in this group. Enforced on the sender's device
    // (see ChatScreen's send path): group messages are E2E-encrypted, so the
    // server never sees the plaintext to police it.
    val bannedKeywords: List<String> = emptyList(),
    // Invite-link switch and the owner's "Notify me of requests" choice.
    val allowJoinLink: Boolean = true,
    val notifyRequests: Boolean = true,
    // Permissions page (owner-controlled, enforced by the server).
    val membersCanInvite: Boolean = true,
    val membersCanEditInfo: Boolean = true,
    val sendPermission: String = "all",  // "all" or "owner"
    val slowModeSeconds: Int = 0,
    val onlyOwnerPins: Boolean = false,
    val bannedCount: Int = 0,
    val pinnedMessageId: String? = null,
    // Set only on a /groups/join reply for an approval-only group: the join
    // became a request, and the caller is NOT a member yet.
    val pending: Boolean = false,
    // ISO-8601 creation timestamp â€” drives a channel's "created since" stat.
    val createdAt: String? = null
)

/** Aggregate counts for a group/channel â€” powers the channel's stats card. */
@Serializable
data class GroupStats(
    val posts: Int = 0,
    val photos: Int = 0,
    val videos: Int = 0,
    val files: Int = 0,
    val links: Int = 0,
    val polls: Int = 0,
    val subscribers: Int = 0,
    val createdAt: String? = null
)

/** OpenGraph link preview returned by GET /link-preview. */
@Serializable
data class LinkPreview(
    val url: String = "",
    val title: String = "",
    val description: String = "",
    val image: String = "",
    val siteName: String = ""
)

@Serializable
data class RegisterRequest(val username: String, val email: String, val phoneNumber: String, val password: String)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class AcceptChatRequest(val chatId: String)

@Serializable
data class PresenceResponse(
    val username: String,
    val online: Boolean = false,
    // ISO-8601 timestamp. Null when the server doesn't track real
    // last-seen for normal users. Set to the Unix epoch
    // ("1970-01-01T00:00:00.000Z") when the requester has been blocked
    // by the target â€” the client maps that to "Last seen a long time
    // ago" without needing a dedicated "blocked" flag in the payload.
    val lastSeenAt: String? = null,
    // Their status (Do Not Disturb, Sleep or a custom one); null for plain
    // online / last seen. "Offline" is never sent — it just reads as offline.
    val status: kotlinx.serialization.json.JsonObject? = null
)

@Serializable
data class BlockRequest(val targetUsername: String)

@Serializable
data class BlockedListResponse(val blocked: List<String> = emptyList())

@Serializable
data class FcmRegisterRequest(val token: String)

object NetworkModule {
    // Production base URL. HTTPS is terminated at Cloudflare's edge â€”
    // origin is the Node app on ORIGIN_SERVER_IP (typically reached on
    // :5000 either directly or via a port-routed origin rule). For
    // local dev on an Android Emulator point at "http://10.0.2.2:3000".
    private var serverUrl = "https://allinechat.com"

    @Volatile private var authToken: String? = null
    @Volatile private var cachedSocket: Socket? = null
    @Volatile private var cachedSocketUserId: String? = null
    @Volatile private var cachedSocketUsername: String? = null

    /** Read-only accessors so receivers (e.g. notification-action broadcasts) can emit
     *  on the live socket without re-doing the auth/handshake dance. */
    fun activeSocket(): Socket? = cachedSocket
    fun activeUsername(): String? = cachedSocketUsername

    /**
     * Set when the server explicitly rejects our auth (connect_error: "Unauthorized" or HTTP 401).
     * MainActivity observes this and prompts the user to log in again. We avoid clearing on
     * generic network errors so the user stays logged in across transient connectivity blips.
     */
    @Volatile private var sessionInvalidListener: (() -> Unit)? = null
    fun onSessionInvalidated(cb: (() -> Unit)?) { sessionInvalidListener = cb }
    private fun fireSessionInvalidated() {
        sessionInvalidListener?.invoke()
    }
    /** Force the session-invalidated path â€” used when the server pushes
     *  session:signed_out (this session was revoked from another device). */
    fun invalidateSession() = fireSessionInvalidated()

    // â”€â”€â”€ DNS override â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // System resolvers (router/ISP/carrier caches) can hold the OLD A
    // record long after a domain's NS records flip to Cloudflare â€”
    // we've seen client devices stuck on Namecheap's parking IP for
    // hours after the migration. Bypassing the OS resolver for our
    // own hostname removes that whole class of problem. We hand
    // OkHttp a list of known-good Cloudflare edge IPs for
    // allinechat.com; lookups for any other hostname fall through to
    // the system resolver unchanged.
    //
    // The IPs here are the v4 anycast addresses Cloudflare returns for
    // this zone today. If Cloudflare ever rotates them this list goes
    // stale â€” at that point the right move is to remove this override
    // entirely (DNS propagation will have completed long since) or
    // refresh it from `dig +short allinechat.com @1.1.1.1`.
    private val cloudflareDns = object : Dns {
        private val pinned = mapOf(
            "allinechat.com" to listOf(
                "104.21.8.196",
                "172.67.157.212",
                "188.114.96.7",
                "188.114.97.7",
            ),
            "www.allinechat.com" to listOf(
                "104.21.8.196",
                "172.67.157.212",
                "188.114.96.7",
                "188.114.97.7",
            )
        )
        override fun lookup(hostname: String): List<InetAddress> {
            pinned[hostname]?.let { ips ->
                return ips.mapNotNull {
                    runCatching { InetAddress.getByName(it) }.getOrNull()
                }
            }
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    // Shared OkHttpClient â€” pins the Cloudflare-fronted hostnames and
    // is reused by ktor (HTTP API), socket.io (polling + WS), and any
    // other call factory we hand around. Building one client at
    // process start instead of per-request avoids the OkHttp warning
    // about ConnectionPool / Dispatcher leaks.
    /**
     * How every request to Alline's own server names itself.
     *
     * Without it OkHttp sends "okhttp/4.12.0" — byte-identical to any script —
     * and the server's edge guard cannot tell this app from a scraper. The
     * guard recognises the "AllineChat/" prefix. Sent to OUR host only: telling
     * a sticker CDN or a link-preview target that this person uses Alline is
     * nobody's business.
     */
    val USER_AGENT: String = "AllineChat/${BuildConfig.VERSION_NAME} (Android)"

    /**
     * The reference code of an edge-guard block, when the server refuses us.
     *
     * The server answers a blocked network with 403 and an `X-AIS-Ref` code
     * (AIS-XXXXXX) instead of an explanation — telling a scanner which rule
     * caught it would help it dodge. Without surfacing that code, a blocked
     * person just sees every request fail; with it, they can send the code to
     * support, and the admin panel turns it back into the full record.
     */
    val aisBlock = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** The code the person already dismissed, so the dialog doesn't nag. */
    @Volatile var aisDismissed: String? = null

    /** Adds [USER_AGENT] to requests bound for our own host. */
    val userAgentInterceptor = okhttp3.Interceptor { chain ->
        val req = chain.request()
        if (req.url.host.endsWith("allinechat.com")) {
            val res = chain.proceed(req.newBuilder().header("User-Agent", USER_AGENT).build())
            if (res.code == 403) {
                res.header("X-AIS-Ref")?.let { code -> if (code != aisDismissed) aisBlock.value = code }
            }
            res
        } else {
            chain.proceed(req)
        }
    }

    val sharedOkHttp: OkHttpClient = OkHttpClient.Builder()
        .dns(cloudflareDns)
        .addInterceptor(userAgentInterceptor)
        // Attach the session token to requests to our own server so Coil image
        // loads (which otherwise send no auth) pass the server's gated /images
        // route. The route now 403s any unauthenticated fetch of a chat image;
        // API calls already carry the header, so `.header` just re-affirms it.
        .addInterceptor { chain ->
            val req = chain.request()
            val tok = authToken
            if (tok != null && isAllineHost(req.url.host)) {
                chain.proceed(req.newBuilder().header("Authorization", "Bearer $tok").build())
            } else {
                chain.proceed(req)
            }
        }
        // Data & Storage policy + metering. One interceptor covers every media
        // fetch in the app â€” Coil images, ExoPlayer streams, file downloads â€”
        // so the auto-download toggles can't be bypassed by a call site that
        // forgot to check them.
        .addInterceptor { chain ->
            val req = chain.request()
            val ours = req.url.host.endsWith("allinechat.com")
            if (ours && !DataSettings.allowMediaFetch(req.url.encodedPath)) {
                // Withheld on a metered connection by the user's own setting.
                // 204 (rather than an exception) lets Coil/ExoPlayer show their
                // normal empty state instead of surfacing a crash-like error.
                return@addInterceptor okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(204)
                    .message("Withheld on mobile data")
                    .body(okhttp3.ResponseBody.create(null, ByteArray(0)))
                    .build()
            }
            val response = chain.proceed(req)
            if (ours) {
                // Byte counts for Settings â†’ Data & Storage â†’ Network usage.
                val up = req.body?.contentLength()?.coerceAtLeast(0L) ?: 0L
                val down = response.body?.contentLength()?.coerceAtLeast(0L) ?: 0L
                DataSettings.addTraffic(up, down)
            }
            response
        }
        .build()

    val ktorClient = HttpClient(OkHttp) {
        engine {
            preconfigured = sharedOkHttp
        }
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                prettyPrint = true
                isLenient = true
                coerceInputValues = true
            })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
    }

    fun setAuthToken(token: String?) {
        authToken = token
    }

    fun getAuthToken(): String? = authToken

    /** Exposed for unauthenticated calls like the update-version endpoint. */
    fun getServerUrl(): String = serverUrl

    /**
     * Mini App shared collections.
     *
     * One method for all three verbs because they differ only in shape, and a
     * Mini App must never reach the network any other way — this is the single
     * audited door, so it stays small enough to read in one sitting.
     *
     * The caller supplies a path this object did not build, so it is checked
     * here too: a Mini App that talked its host into passing "/../admin" would
     * otherwise get an authenticated request to somewhere it has no business.
     */
    suspend fun miniAppShared(method: String, path: String, body: org.json.JSONObject?): org.json.JSONObject {
        require(path.startsWith("/miniapps/") && !path.contains("..")) { "bad mini app path" }
        val url = "$serverUrl$path"
        val response: HttpResponse = when (method) {
            "POST" -> ktorClient.post(url) {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody((body ?: org.json.JSONObject()).toString())
            }
            "DELETE" -> ktorClient.delete(url) { authHeader() }
            else -> ktorClient.get(url) { authHeader() }
        }
        checkUnauthorized(response)
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val msg = runCatching { org.json.JSONObject(text).optString("error") }.getOrNull()
            throw IllegalStateException(msg?.takeIf { it.isNotBlank() } ?: "That did not work.")
        }
        return runCatching { org.json.JSONObject(text) }.getOrElse { org.json.JSONObject() }
    }

    private fun HttpRequestBuilder.authHeader() {
        authToken?.let { header(HttpHeaders.Authorization, "Bearer $it") }
    }

    // ── WatchTogether ────────────────────────────────────────────────────────

    /**
     * Turn a pasted link into something the player can play, BEFORE anyone is
     * invited (server: watch-resolve.ts). Returns the server's JSON —
     * `{ok:true, media}` or `{ok:false, reason}` — or null when offline.
     */
    suspend fun watchResolve(url: String): org.json.JSONObject? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/watch/resolve") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("url", url) }.toString())
        }
        checkUnauthorized(r)
        org.json.JSONObject(r.bodyAsText())
    } catch (_: Exception) { null }

    /** Your status and your saved custom statuses, from /me: {status, statuses}. */
    suspend fun getMyStatus(): org.json.JSONObject? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/me") { authHeader() }
        checkUnauthorized(r)
        if (r.status.value == 200) org.json.JSONObject(r.bodyAsText()) else null
    } catch (_: Exception) { null }

    /**
     * Set your status (POST /me/status) — and, when [statuses] is given, replace
     * your saved custom ones. Returns the server's {status, statuses}, or null.
     */
    suspend fun setMyStatus(status: org.json.JSONObject, statuses: org.json.JSONArray? = null): org.json.JSONObject? = try {
        val body = org.json.JSONObject().put("status", status)
        if (statuses != null) body.put("statuses", statuses)
        val r: HttpResponse = ktorClient.post("$serverUrl/me/status") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) org.json.JSONObject(r.bodyAsText()) else null
    } catch (_: Exception) { null }

    /** This account's chat folders as stored on the server: {folders:[{id,name,members}], updatedAt}. */
    suspend fun getChatFolders(): org.json.JSONObject? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/me/folders") { authHeader() }
        checkUnauthorized(r)
        if (r.status.value == 200) org.json.JSONObject(r.bodyAsText()) else null
    } catch (_: Exception) { null }

    /** Replace this account's folders on the server; every signed-in device gets them. */
    suspend fun putChatFolders(folders: org.json.JSONArray): Boolean = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/folders") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(org.json.JSONObject().put("folders", folders).toString())
        }
        checkUnauthorized(r)
        r.status.isSuccess()
    } catch (_: Exception) { false }

    /** The Clips mini-app's shared feed, newest first (each item's `value` is {title,url,kind}). */
    suspend fun clipsFeed(limit: Int = 50): org.json.JSONArray? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/miniapps/com.alline.clips/shared/clips?limit=$limit") { authHeader() }
        checkUnauthorized(r)
        if (r.status.value == 200) org.json.JSONObject(r.bodyAsText()).optJSONArray("items") else null
    } catch (_: Exception) { null }

    /** Decline an invite without a live socket — from the notification of a killed app. */
    suspend fun watchDecline(id: String): Boolean = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/watch/${java.net.URLEncoder.encode(id, "UTF-8")}/decline") { authHeader() }
        r.status.value == 200
    } catch (_: Exception) { false }

    private fun checkUnauthorized(response: HttpResponse) {
        if (response.status.value == 401) fireSessionInvalidated()
    }

    // â”€â”€â”€ Device key-proof (session hardening) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // The device's id + a signer that produces an RSA SHA256withRSA signature
    // over a server nonce using the AndroidKeyStore private key. Set once after
    // device registration (MainActivity has the CryptoKeyStore + context).
    @Volatile private var proofDeviceId: String? = null
    @Volatile private var proofSigner: ((String) -> String)? = null
    private val proofScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)

    fun setDeviceSigner(deviceId: String, signer: (nonce: String) -> String) {
        proofDeviceId = deviceId
        proofSigner = signer
        // The socket usually connects BEFORE this is known (a new account, a
        // fresh install), so its connect-time proof had nothing to sign with.
        // Prove now — for a session the server requires proof from, every send
        // is dropped until this happens.
        proveSocket()
    }

    /**
     * Prove again — called when this device has just been TRUSTED. Its
     * connect-time proof was refused while it was still pending, and nothing
     * else would retry it until the next reconnect: calls and WatchTogether
     * stayed refused as "untrusted" on a device that was trusted.
     */
    fun reproveSocket() = proveSocket()

    /** Send the device key-proof on the current socket, if it's connected and we can sign. */
    private fun proveSocket() {
        val s = cachedSocket ?: return
        if (!s.connected()) return
        proofScope.launch {
            val proof = buildSocketProof() ?: return@launch
            s.emit("device_proof", org.json.JSONObject(proof as Map<*, *>))
        }
    }

    /** This install's registered deviceId (null before device registration). */
    fun currentDeviceId(): String? = proofDeviceId

    private suspend fun fetchChallenge(path: String): String? {
        return try {
            val r: HttpResponse = ktorClient.post("$serverUrl$path") { authHeader() }
            if (r.status.isSuccess()) r.body<DeviceChallengeResponse>().nonce else null
        } catch (_: Exception) { null }
    }

    /** Build the socket key-proof payload (fresh nonce + signature), or null. */
    private suspend fun buildSocketProof(): Map<String, String>? {
        val id = proofDeviceId ?: return null
        val signer = proofSigner ?: return null
        val nonce = fetchChallenge("/socket/challenge") ?: return null
        val sig = runCatching { signer(nonce) }.getOrNull() ?: return null
        return mapOf("deviceId" to id, "nonce" to nonce, "signature" to sig)
    }

    /**
     * Produce an `X-Device-Proof: <nonce>.<signature>` value for a sensitive
     * REST mutation, or null if we can't sign. Fetch this BEFORE the request
     * (the ktor request block isn't suspend) and attach it as a header.
     */
    suspend fun deviceProof(): String? {
        val signer = proofSigner ?: return null
        val nonce = fetchChallenge("/devices/challenge") ?: return null
        val sig = runCatching { signer(nonce) }.getOrNull() ?: return null
        return "$nonce.$sig"
    }

    private fun HttpRequestBuilder.proofHeader(proof: String?) {
        proof?.let { header("X-Device-Proof", it) }
    }

    suspend fun register(username: String, email: String, phone: String, pass: String): AuthResponse {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/register") {
                contentType(ContentType.Application.Json)
                setBody(RegisterRequest(username, email, phone, pass))
            }
            val body = try { response.body<AuthResponse>() } catch (_: Exception) { null }
            if (response.status.isSuccess()) {
                body ?: AuthResponse(error = "Server Error: ${response.status.value}")
            } else {
                body ?: AuthResponse(error = "Server Error: ${response.status.value}")
            }
        } catch (e: Exception) {
            AuthResponse(error = "Network error: ${e.localizedMessage}")
        }
    }

    suspend fun login(email: String, pass: String): AuthResponse {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/login") {
                contentType(ContentType.Application.Json)
                setBody(LoginRequest(email, pass))
            }
            val body = try { response.body<AuthResponse>() } catch (_: Exception) { null }
            if (response.status.isSuccess()) {
                body ?: AuthResponse(error = "Login Failed: ${response.status.value}")
            } else {
                body ?: AuthResponse(error = "Login Failed: ${response.status.value}")
            }
        } catch (e: Exception) {
            AuthResponse(error = "Network error: ${e.localizedMessage}")
        }
    }

    suspend fun logout(): Boolean {
        val token = authToken ?: return true
        return try {
            ktorClient.post("$serverUrl/logout") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun getUsers(): List<UserInfo> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/users") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** The signed-in user's editable profile (GET /me). */
    @Serializable
    data class MeProfile(
        val id: String = "",
        val username: String = "",
        val name: String = "",
        val avatar: String? = null,
        /** The wide strip across the top of the profile. */
        val banner: String? = null,
        val bio: String = "",
        // Epoch ms when the next name/username change is allowed (0 = now).
        val nameChangeAllowedAt: Long = 0,
        val usernameChangeAllowedAt: Long = 0,
        // Own-account contact details â€” shown on the Account page.
        val email: String? = null,
        val phoneNumber: String? = null,
        // Security â†’ Maximum encryption. Server-authoritative; the client
        // mirrors it into SecuritySettings rather than deciding it locally.
        val maxEncryption: Boolean = false,
        /** btw betas this account joined; null from a server that predates btw. */
        val betas: List<String>? = null
    )

    /** Is this username free? true = available, false = taken, null = couldn't
     *  tell (offline / server error) so the UI stays neutral rather than
     *  claiming a name is free when it doesn't know. */
    suspend fun usernameAvailable(username: String): Boolean? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/search") {
            authHeader()
            parameter("username", username)
        }
        checkUnauthorized(r)
        when (r.status.value) {
            200 -> false      // found â†’ taken
            404 -> true       // nothing found â†’ free
            else -> null
        }
    } catch (_: Exception) { null }

    /**
     * Same question as [usernameAvailable], but during SIGN-UP — where there is
     * no token yet, so `/search` would 401 and the caller could never tell a
     * free name from a taken one.
     *
     * Uses `/api/username-free/:username`, which answers one boolean and
     * nothing else. It replaced `/api/u/:username`, which used to answer this
     * by 200-vs-404 but handed over the account's name, avatar, bio and posts
     * with it — an enumeration oracle. That endpoint now requires a session.
     */
    suspend fun usernameAvailablePublic(username: String): Boolean? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/api/username-free/${username.lowercase()}")
        if (r.status.value == 200) r.body<UsernameFreeResponse>().free else null
    } catch (_: Exception) { null }

    /**
     * QR sign-in: hands the browser waiting on [nonce] a session for THIS
     * account. Returns null on success, or a message to show the user.
     */
    suspend fun claimLinkCode(nonce: String): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/link/claim") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("nonce", nonce) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else when (r.status.value) {
            404 -> "Code expired — refresh the page"
            409 -> "That code was already used"
            else -> "Couldn't sign that browser in"
        }
    } catch (_: Exception) { "Network error — try again" }

    /** Account â†’ Username. Subject to a server-side cooldown; returns null on
     *  success or the server's message (e.g. "Username is taken"). */
    suspend fun changeUsername(username: String): String? = try {
        val proof = deviceProof()
        val r: HttpResponse = ktorClient.post("$serverUrl/me/username") {
            authHeader(); proofHeader(proof)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("username", username) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't save"
    } catch (_: Exception) { "Network error" }

    /** Account â†’ Email. Empty string clears it. Returns null on success, else
     *  the server's error message so the UI can show exactly what went wrong. */
    suspend fun setEmail(email: String): String? = try {
        val proof = deviceProof()
        val r: HttpResponse = ktorClient.post("$serverUrl/me/email") {
            authHeader(); proofHeader(proof)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't save"
    } catch (_: Exception) { "Network error" }

    /** Account â†’ Phone. Empty string clears it. */
    suspend fun setPhone(phone: String): String? = try {
        val proof = deviceProof()
        val r: HttpResponse = ktorClient.post("$serverUrl/me/phone") {
            authHeader(); proofHeader(proof)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("phoneNumber", phone) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't save"
    } catch (_: Exception) { "Network error" }

    /** What POST /calls/token answered: where to dial and with what, or why not. */
    data class GroupCallCreds(val url: String?, val token: String?, val error: String?)

    /** A room-scoped LiveKit token for a group's call. The server checks membership. */
    suspend fun groupCallToken(chatId: String): GroupCallCreds = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/calls/token") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("chatId", chatId) }.toString())
        }
        checkUnauthorized(r)
        val body = r.bodyAsText()
        if (r.status.isSuccess()) GroupCallCreds(jsonField(body, "url"), jsonField(body, "token"), null)
        else GroupCallCreds(null, null, jsonField(body, "error") ?: "Group calling isn't available right now.")
    } catch (_: Exception) {
        GroupCallCreds(null, null, "No connection. Check your internet and try again.")
    }

    /** Fetch the signed-in user's full profile. */
    suspend fun getMe(): MeProfile? {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/me") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Update avatar / bio (POST /me/profile). Only non-null args are sent; an
     * empty string clears bio, and passing "" for avatar clears it. Returns
     * true on success.
     */
    suspend fun updateProfile(
        avatar: String? = null,
        /** New banner image URL. Null leaves it alone; see [clearBanner]. */
        banner: String? = null,
        /** Pass true to remove the banner. */
        clearBanner: Boolean = false,
        bio: String? = null,
        profileMusic: ProfileMusicDto? = null,
        /** Pass true to clear the profile song (distinct from "leave it alone"). */
        clearProfileMusic: Boolean = false,
        /** The whole published playlist. Null leaves it alone; empty clears it. */
        profilePlaylist: List<ProfileMusicDto>? = null
    ): Boolean {
        val proof = deviceProof()
        fun song(m: ProfileMusicDto) = buildJsonObject {
            put("title", m.title)
            put("artist", m.artist)
            put("url", m.url)
            put("artUrl", m.artUrl ?: "")
        }
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/me/profile") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    if (avatar != null) put("avatar", avatar)
                    if (clearBanner) put("banner", kotlinx.serialization.json.JsonNull)
                    else if (banner != null) put("banner", banner)
                    if (bio != null) put("bio", bio)
                    if (clearProfileMusic) put("profileMusic", kotlinx.serialization.json.JsonNull)
                    else if (profileMusic != null) put("profileMusic", song(profileMusic))
                    if (profilePlaylist != null) put(
                        "profilePlaylist",
                        kotlinx.serialization.json.JsonArray(profilePlaylist.map { song(it) })
                    )
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Change the display name (POST /me/name; once per 7 days). Returns null on
     * success, or a human-readable error message (e.g. the cooldown notice) on
     * failure.
     */
    suspend fun setDisplayName(name: String): String? {
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/me/name") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("name", name) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) null
            else {
                val body = runCatching { response.body<Map<String, kotlinx.serialization.json.JsonElement>>() }.getOrNull()
                val err = (body?.get("error") as? kotlinx.serialization.json.JsonPrimitive)?.content
                err ?: "Couldn't change your name"
            }
        } catch (_: Exception) {
            "Couldn't change your name"
        }
    }

    // â”€â”€â”€ Stories (24h ephemeral) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    @Serializable
    data class StoryComment(
        val id: String,
        val sender: String = "",
        val text: String = "",
        val at: String = "",
        val likes: Int = 0,
        val myLiked: Boolean = false
    )
    @Serializable
    data class Story(
        val id: String,
        val username: String = "",
        val mediaUrl: String = "",
        val mediaType: String = "image",
        val createdAt: String = "",
        val likes: Int = 0,
        val myLiked: Boolean = false,
        val comments: List<StoryComment> = emptyList()
    )
    @Serializable
    private data class StoriesResponse(val username: String = "", val stories: List<Story> = emptyList())
    @Serializable
    data class LikeResult(val liked: Boolean = false, val likes: Int = 0)

    /** Active (unexpired) stories for a user. */
    suspend fun getStories(username: String): List<Story> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/stories/$username") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<StoriesResponse>().stories else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Batch "who has an active story" feed for building rings everywhere + the
    // inbox stories row. Includes the caller's own status (`me`).
    @Serializable
    data class StoryFeedEntry(
        val username: String = "",
        val displayName: String = "",
        val avatar: String? = null,
        val count: Int = 0,
        val latestAt: String = ""
    )
    @Serializable
    data class StoryFeedMe(
        val username: String = "",
        val displayName: String = "",
        val avatar: String? = null,
        val hasStory: Boolean = false,
        val count: Int = 0,
        val latestAt: String = ""
    )
    @Serializable
    data class StoryFeedResponse(val feed: List<StoryFeedEntry> = emptyList(), val me: StoryFeedMe = StoryFeedMe())

    /**
     * Fetch, in one call, which of [candidates] have an active story (plus the
     * caller's own status). Pass the union of the user's chat peers + contact
     * usernames; the server returns only those with active stories.
     */
    suspend fun getStoriesFeed(candidates: List<String>): StoryFeedResponse {
        return try {
            val arr = buildJsonArray { candidates.forEach { add(it) } }
            val response: HttpResponse = ktorClient.post("$serverUrl/stories/feed") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("usernames", arr) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<StoryFeedResponse>() else StoryFeedResponse()
        } catch (_: Exception) {
            StoryFeedResponse()
        }
    }

    /** Post a 24h story (mediaType "image" | "video"). */
    suspend fun addStory(mediaUrl: String, mediaType: String = "image"): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/stories") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("mediaUrl", mediaUrl); put("mediaType", mediaType) }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) { false }
    }

    /** Toggle my like on a story. Returns the new (liked, count) or null. */
    suspend fun likeStory(id: String): LikeResult? {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/stories/$id/like") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<LikeResult>() else null
        } catch (_: Exception) { null }
    }

    /** Comment on a story (plaintext, visible to every viewer). */
    suspend fun addStoryComment(storyId: String, text: String): StoryComment? {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/stories/$storyId/comments") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("text", text) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<StoryComment>() else null
        } catch (_: Exception) { null }
    }

    /** Toggle my like on one story comment. */
    suspend fun likeStoryComment(storyId: String, commentId: String): LikeResult? {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/stories/$storyId/comments/$commentId/like") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<LikeResult>() else null
        } catch (_: Exception) { null }
    }

    /** Delete one of your stories before it expires. */
    suspend fun deleteStory(id: String): Boolean {
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/stories/$id/delete") { authHeader(); proofHeader(proof) }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) { false }
    }

    // â”€â”€â”€ Posts (permanent profile posts) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    @Serializable
    data class Post(
        val id: String,
        val username: String = "",
        val text: String = "",
        val mediaUrl: String? = null,
        val mediaType: String? = null,
        val createdAt: String = "",
        val editedAt: String? = null,
        val likes: Int = 0,
        val myReaction: String? = null
    )
    @Serializable
    private data class PostsResponse(val username: String = "", val posts: List<Post> = emptyList())

    /** A user's posts, newest first. */
    suspend fun getPosts(username: String): List<Post> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/posts/$username") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<PostsResponse>().posts else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Create a post (text and/or media). */
    suspend fun addPost(text: String, mediaUrl: String? = null, mediaType: String? = null): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/posts") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("text", text)
                    if (mediaUrl != null) put("mediaUrl", mediaUrl)
                    if (mediaType != null) put("mediaType", mediaType)
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) { false }
    }

    /** Like / dislike / clear a post (reaction: "like" | "dislike" | "none"). */
    suspend fun reactPost(id: String, reaction: String): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/posts/$id/react") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("reaction", reaction) }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) { false }
    }

    /** Delete your own post. */
    suspend fun deletePost(id: String): Boolean {
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/posts/$id/delete") { authHeader(); proofHeader(proof) }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) { false }
    }

    suspend fun getMessages(user1: String, user2: String): List<Message> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/messages") {
                authHeader()
                parameter("user1", user1)
                parameter("user2", user2)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /// A group thread's history (GET /messages?chatId=<groupId>).
    suspend fun getGroupMessages(chatId: String): List<Message> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/messages") {
                authHeader()
                parameter("chatId", chatId)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /// A channel post's comments (GET /comments?channelId=&postId=). Includes
    /// soft-deleted comments (isDeleted=true) â€” the UI filters them out.
    suspend fun getComments(channelId: String, postId: String): List<Comment> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/comments") {
                authHeader()
                parameter("channelId", channelId)
                parameter("postId", postId)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /// Create a group (creator + the given members; needs >=2 real users).
    /// Returns the created group as a ChatPreview, or null on failure.
    suspend fun createGroup(
        name: String,
        members: List<String>,
        avatar: String?,
        visibility: String = "private",
        isChannel: Boolean = false
    ): ChatPreview? {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(CreateGroupRequest(name = name, members = members, avatar = avatar, visibility = visibility, isChannel = isChannel))
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Create a channel (broadcast space, no members picked â€” people join by
     * invite link). Returns the full GroupDetails including the freshly-minted
     * inviteCode so the caller can show its QR / share link. POSTs /groups with
     * isChannel=true, the same endpoint the web hub uses.
     */
    suspend fun createChannel(
        name: String,
        description: String?,
        avatar: String?,
        visibility: String = "public"
    ): GroupDetails? {
        if (name.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("name", name)
                    put("isChannel", true)
                    put("visibility", visibility)
                    put("members", kotlinx.serialization.json.buildJsonArray { })
                    if (description != null) put("description", description)
                    if (avatar != null) put("avatar", avatar)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun searchUser(username: String): AuthResponse {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/search") {
                authHeader()
                parameter("username", username)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                response.body()
            } else if (response.status.value == 404) {
                AuthResponse(success = false, error = "Nothing found")
            } else {
                try { response.body() } catch (_: Exception) { AuthResponse(error = "Server error ${response.status.value}") }
            }
        } catch (e: Exception) {
            AuthResponse(error = "Network error: ${e.localizedMessage}")
        }
    }

    /**
     * Returns a single cached socket per logged-in user. Calling again with the same userId
     * returns the same instance; calling with a different userId disconnects the previous
     * socket and creates a new one. Caller is responsible for `connect()` once obtained.
     */
    @Synchronized
    fun getSocket(userId: String, username: String): Socket? {
        val token = authToken ?: return null
        val existing = cachedSocket
        if (existing != null && cachedSocketUserId == userId) {
            return existing
        }
        // Different user â€” drop the old one.
        existing?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.off() } catch (_: Exception) {}
        }
        return try {
            val opts = IO.Options()
            opts.query = "userId=$userId&username=$username"
            opts.auth = mapOf("token" to token)
            opts.reconnection = true
            // Bypass Socket.IO Java's static cache â€” otherwise switching users
            // returns the previous user's Socket instance with stale auth.
            opts.forceNew = true
            // Use the shared OkHttp client so socket.io's polling AND
            // WebSocket transports both go through our pinned-DNS
            // resolver. Without this, the engine.io polling XHR uses
            // a fresh default OkHttpClient that goes through the
            // system resolver â€” which is what bit us during DNS
            // propagation.
            opts.callFactory = sharedOkHttp
            opts.webSocketFactory = sharedOkHttp
            val s = IO.socket(serverUrl, opts)
            // Surface auth/transport errors so we can debug "messages not arriving" issues.
            s.on(Socket.EVENT_CONNECT_ERROR) { args ->
                val err = args.firstOrNull()
                // EngineIOException's toString is just "xhr poll error" â€”
                // useless. The real failure is the wrapped cause (TLS
                // handshake, DNS, OkHttp IOException, etc.). Log both
                // the exception AND its cause chain with a stack trace
                // so it ends up in logcat under AllineSocket.
                val thr = err as? Throwable
                android.util.Log.e("AllineSocket", "connect_error: $err", thr)
                var cause: Throwable? = thr?.cause
                var depth = 0
                while (cause != null && depth < 5) {
                    android.util.Log.e(
                        "AllineSocket",
                        "  cause[$depth]: ${cause.javaClass.simpleName}: ${cause.message}",
                        cause
                    )
                    cause = cause.cause
                    depth++
                }
                DebugState.log(
                    "Socket",
                    "connect_error: $err cause=${thr?.cause?.javaClass?.simpleName}:${thr?.cause?.message}"
                )
                // If the server explicitly rejects our token, prompt the user to log back in.
                val msg = err?.toString().orEmpty()
                if (msg.contains("Unauthorized", ignoreCase = true)) {
                    fireSessionInvalidated()
                }
            }
            s.on(Socket.EVENT_CONNECT) {
                android.util.Log.d("AllineSocket", "connected as $username")
                DebugState.log("Socket", "connected as $username")
                // Prove possession of the device key so we're allowed to send.
                // Re-runs on every (re)connect with a fresh nonce â€” this is what
                // makes a STOLEN TOKEN unable to send without the private key.
                proofScope.launch {
                    val proof = buildSocketProof()
                    if (proof != null) {
                        s.emit("device_proof", org.json.JSONObject(proof as Map<*, *>))
                    }
                }
            }
            // A new build pushed from the VS Code extension. The event carries the
            // whole app, so the chat list updates as the developer saves — no
            // refresh, no reinstall.
            s.on("debug_app") { args ->
                val payload = args.firstOrNull() as? org.json.JSONObject
                if (payload != null) {
                    com.alline.chat.miniapp.DebugMiniAppStore.apply(payload)
                }
            }
            s.on("device_proof_ok") { DeviceTrustState.socketProven = true }
            s.on("device_proof_failed") { DeviceTrustState.socketProven = false }
            // The server refused a write because this socket hasn't proven the
            // device key yet: prove, so the next send goes through.
            s.on("device_untrusted") {
                DebugState.log("Socket", "server says untrusted — proving")
                DeviceTrustState.socketProven = false
                proveSocket()
            }
            s.on(Socket.EVENT_DISCONNECT) { args ->
                android.util.Log.w("AllineSocket", "disconnected: ${args.firstOrNull()}")
                DebugState.log("Socket", "disconnected ${args.firstOrNull()}")
            }
            cachedSocket = s
            cachedSocketUserId = userId
            cachedSocketUsername = username
            s
        } catch (_: URISyntaxException) {
            null
        }
    }

    /**
     * Encrypts [plaintext] for [peer] and sends it as a normal 1:1 message,
     * from outside a chat screen. Same choke point as every other send path
     * (`E2EEncrypt.encryptForDevices`); falls back to plaintext only when
     * neither side has published a device key, matching the chat behaviour.
     * Returns true if it reached the socket.
     */
    suspend fun sendMessageTo(
        context: android.content.Context,
        selfUsername: String,
        peer: String,
        plaintext: String
    ): Boolean {
        val s = cachedSocket ?: return false
        if (!s.connected()) return false
        // The one sealing policy (E2E3 when possible, never plaintext).
        val payload = (SecureSend.sealDirect(context, selfUsername, peer, plaintext, false)
            as? SecureSend.Result.Ok)?.wire ?: return false
        return runCatching {
            s.emit("send_message", org.json.JSONObject().apply {
                put("sender", selfUsername)
                put("recipient", peer)
                put("text", payload)
            })
            true
        }.getOrDefault(false)
    }

    /**
     * One live-location position.
     *
     * Encrypted exactly like a message — same device keys, same helper — so the
     * server relays an opaque blob. It goes out on its own event rather than as
     * a message because it must NOT be stored: only the newest point matters,
     * and a stored trail is a movement history nobody agreed to.
     */
    suspend fun sendLiveLocation(
        context: android.content.Context,
        peer: String,
        sessionId: String,
        endsAt: Long,
        lat: Double,
        lon: Double,
        label: String
    ): Boolean {
        val s = cachedSocket
        if (s == null) { DebugState.log("LiveLoc", "emit skipped: no socket"); return false }
        if (!s.connected()) { DebugState.log("LiveLoc", "emit skipped: socket disconnected"); return false }
        val self = SessionManager.getUser(context)?.username
        if (self == null) { DebugState.log("LiveLoc", "emit skipped: no session user"); return false }
        val plain = LocationShare.encode(lat, lon, label)
        // A location in the clear is exactly what must never happen.
        val payload = (SecureSend.sealDirect(context, self, peer, plain, false) as? SecureSend.Result.Ok)?.wire
            ?: run { DebugState.log("LiveLoc", "emit skipped: couldn't seal"); return false }
        return runCatching {
            s.emit("live_location", org.json.JSONObject().apply {
                put("recipient", peer)
                put("sessionId", sessionId)
                put("endsAt", endsAt)
                put("text", payload)
            })
            true
        }.getOrDefault(false)
    }

    /** Sharing ended. Best-effort: the receiver also expires it on its own clock. */
    fun sendLiveLocationStop(peer: String, sessionId: String) {
        val s = cachedSocket ?: return
        if (!s.connected()) return
        runCatching {
            s.emit("live_location_stop", org.json.JSONObject().apply {
                put("recipient", peer)
                put("sessionId", sessionId)
            })
        }
    }

    /** Is there a socket AND is it connected? A socket object exists long
     *  before its handshake completes, so a caller about to emit needs this
     *  rather than a null check. */
    fun isSocketConnected(): Boolean = cachedSocket?.connected() == true

    @Synchronized
    fun clearSocket() {
        cachedSocket?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.off() } catch (_: Exception) {}
        }
        cachedSocket = null
        cachedSocketUserId = null
        cachedSocketUsername = null
    }

    suspend fun getChats(username: String): List<ChatPreview> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/chats") {
                authHeader()
                parameter("username", username)
            }
            checkUnauthorized(response)
            // A non-2xx used to return an empty inbox SILENTLY, which is
            // indistinguishable from "you have no chats" and sends every
            // investigation to the wrong place. Say what happened.
            if (!response.status.isSuccess()) {
                DebugState.log("Chats", "load rejected: HTTP ${response.status.value}")
            }
            val chats: List<ChatPreview> =
                if (response.status.isSuccess()) response.body() else emptyList()
            // Feed the shared badge registry from the one call every client
            // makes on launch, so âœ¦ is right everywhere without extra requests.
            //
            // Isolated in its own try/catch ON PURPOSE: this is a cosmetic
            // badge, and it sits inside the function that loads the entire
            // inbox. Without this, ANY failure here would fall through to the
            // outer catch and return an empty list â€” a decoration bug would
            // present as "my chats don't load".
            try {
                chats.forEach { if (!it.isGroup) PlusBadgeState.note(it.name, it.plus) }
            } catch (e: Exception) {
                DebugState.log("PlusBadge", "registry update failed: ${e.message}")
            }
            chats
        } catch (e: Exception) {
            DebugState.log("Chats", "load failed: ${e::class.simpleName}: ${e.message}")
            emptyList()
        }
    }

    /**
     * Delete a chat thread. `alsoForPeer = true` requests a two-sided delete
     * (the conversation disappears for the other party as well). The server is
     * expected to honor or reject that flag based on its own policy.
     */
    suspend fun deleteChat(chatId: String, alsoForPeer: Boolean): Boolean {
        if (chatId.isBlank()) return false
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/chats/delete") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("chatId", chatId)
                    put("alsoForPeer", alsoForPeer)
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Leave a group: removes the current user from the group's participant
     * list server-side. The server stops fanning new messages to us and emits
     * `chat_deleted` so the row drops off our inbox. Returns true on success.
     */
    suspend fun leaveGroup(groupId: String): Boolean {
        if (groupId.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/leave") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("groupId", groupId) }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Mute / unmute push notifications for a chat (group or 1:1). The server
     * records us in the chat's `mutedBy` set and skips the FCM push to us for
     * future messages there. The on-device label is driven by [MuteStore];
     * this just makes the suppression real. Returns true on success.
     */
    /**
     * Set the disappearing-message timer on a thread. [ttlMs] of 0 turns it off.
     *
     * Pass [chatId] for a group or secret thread, [peer] for an ordinary 1:1 —
     * a direct chat may not have a server record yet, and the route creates one
     * from the pair rather than failing.
     */
    suspend fun setDisappearing(peer: String?, chatId: String?, ttlMs: Long): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/chats/disappearing") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    if (!chatId.isNullOrBlank()) put("chatId", chatId)
                    else if (!peer.isNullOrBlank()) put("peer", peer)
                    put("ttlMs", ttlMs)
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (e: Exception) {
            DebugState.log("Net", "setDisappearing failed: ${e.message}")
            false
        }
    }

    suspend fun setChatMuted(chatId: String, muted: Boolean): Boolean {
        if (chatId.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/chats/mute") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("chatId", chatId)
                    put("muted", muted)
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Secret chats. [action] is "request", "approve", "decline" or "off" — one
     * helper rather than four near-identical ones, since the body and the
     * response shape are the same for all of them.
     */
    suspend fun secretChat(action: String, peer: String): Boolean {
        if (peer.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/chats/secret/$action") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("peer", peer.lowercase()) }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    // Link-preview cache (url â†’ preview). Avoids refetching for every bubble
    // recomposition / repeated views of the same link.
    private val linkPreviewCache = java.util.concurrent.ConcurrentHashMap<String, LinkPreview>()

    /** Synchronous cache peek â€” lets composables seed instantly without a fetch. */
    fun cachedLinkPreview(url: String): LinkPreview? = linkPreviewCache[url]

    /** Fetch (or return cached) OpenGraph preview for a URL. */
    suspend fun getLinkPreview(url: String): LinkPreview? {
        if (url.isBlank()) return null
        linkPreviewCache[url]?.let { return it }
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/link-preview") {
                authHeader()
                parameter("url", url)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                val p = response.body<LinkPreview>()
                linkPreviewCache[url] = p
                p
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /** Fetch the full detail for a group (name/photo/description/owner/members/settings). */
    suspend fun getGroupDetails(groupId: String): GroupDetails? {
        if (groupId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/groups/$groupId") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Aggregate stats for a group/channel (posts, media, polls, subscribers, createdAt). */
    suspend fun getGroupStats(groupId: String): GroupStats? {
        if (groupId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/groups/$groupId/stats") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Update a group's name / description / photo. Returns the fresh detail, or null. */
    suspend fun updateGroup(
        groupId: String,
        name: String? = null,
        description: String? = null,
        avatar: String? = null,
        eventBanner: String? = null
    ): GroupDetails? {
        if (groupId.isBlank()) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/update") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    if (name != null) put("name", name)
                    if (description != null) put("description", description)
                    if (avatar != null) put("avatar", avatar)
                    if (eventBanner != null) put("eventBanner", eventBanner)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Add registered users to a group. Returns the fresh detail, or null. */
    suspend fun addGroupMembers(groupId: String, members: List<String>): GroupDetails? {
        if (groupId.isBlank() || members.isEmpty()) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/members/add") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put(
                        "members",
                        kotlinx.serialization.json.JsonArray(
                            members.map { kotlinx.serialization.json.JsonPrimitive(it) }
                        )
                    )
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Remove a member (owner only). Returns the fresh detail, or null. */
    suspend fun removeGroupMember(groupId: String, member: String, ban: Boolean = false): GroupDetails? {
        if (groupId.isBlank() || member.isBlank()) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/members/remove") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("member", member)
                    if (ban) put("ban", true)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Create an event. The server re-validates every field and decides whether
     * the caller is allowed to create one, so this only avoids sending junk.
     */
    suspend fun addGroupEvent(
        groupId: String,
        title: String,
        at: String,
        endAt: String? = null,
        description: String = "",
        locationName: String = "",
        locationAddress: String = "",
        lat: Double? = null,
        lon: Double? = null,
        appearance: String = "gradient",
        reminders: List<Int> = emptyList(),
        questions: List<EventQuestion>? = null,
        alarm: Int? = null
    ): GroupDetails? {
        if (groupId.isBlank() || title.isBlank() || at.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/add") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(eventBody(groupId, null, title, at, endAt, description,
                    locationName, locationAddress, lat, lon, appearance, reminders, questions, alarm))
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Edit an event (creator, group owner, or any member of an open group). */
    suspend fun updateGroupEvent(
        groupId: String,
        eventId: String,
        title: String,
        at: String,
        endAt: String? = null,
        description: String = "",
        locationName: String = "",
        locationAddress: String = "",
        lat: Double? = null,
        lon: Double? = null,
        appearance: String = "gradient",
        reminders: List<Int> = emptyList(),
        questions: List<EventQuestion>? = null,
        alarm: Int? = null
    ): GroupDetails? {
        if (groupId.isBlank() || eventId.isBlank() || title.isBlank() || at.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/update") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(eventBody(groupId, eventId, title, at, endAt, description,
                    locationName, locationAddress, lat, lon, appearance, reminders, questions, alarm))
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Cancel an event. It stays in the group, marked cancelled. */
    suspend fun cancelGroupEvent(groupId: String, eventId: String): GroupDetails? {
        if (groupId.isBlank() || eventId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/cancel") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("eventId", eventId)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Set MY RSVP; pass null to clear it. The server takes the username from
     * the session and ignores anything in the body, so this cannot RSVP for
     * somebody else.
     */
    suspend fun rsvpGroupEvent(groupId: String, eventId: String, status: String?): GroupDetails? {
        if (groupId.isBlank() || eventId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/rsvp") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("eventId", eventId)
                    put("status", status ?: "none")
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Shared body builder: add and update take identical fields. */
    private fun eventBody(
        groupId: String, eventId: String?, title: String, at: String, endAt: String?,
        description: String, locationName: String, locationAddress: String,
        lat: Double?, lon: Double?, appearance: String, reminders: List<Int>,
        questions: List<EventQuestion>? = null, alarm: Int? = null
    ): String = buildJsonObject {
        put("groupId", groupId)
        if (eventId != null) put("eventId", eventId)
        put("title", title)
        put("at", at)
        // An empty endAt clears it on an edit; omitting it would keep the old one.
        put("endAt", endAt ?: "")
        put("description", description)
        put("locationName", locationName)
        put("locationAddress", locationAddress)
        // null clears a pin on an edit (the server treats null as "no pin").
        if (lat != null && lon != null) { put("lat", lat); put("lon", lon) }
        else { put("lat", kotlinx.serialization.json.JsonNull); put("lon", kotlinx.serialization.json.JsonNull) }
        put("appearance", appearance)
        // The host's alarm for participants; null switches it off.
        if (alarm != null) put("alarm", alarm) else put("alarm", kotlinx.serialization.json.JsonNull)
        // null = leave the questions as they are; a list (even empty) replaces them.
        if (questions != null) put("questions", kotlinx.serialization.json.JsonArray(questions.map { q ->
            buildJsonObject {
                if (q.id.isNotBlank()) put("id", q.id)
                put("text", q.text)
                put("multi", q.multi)
                put("options", kotlinx.serialization.json.JsonArray(q.options.map { o ->
                    buildJsonObject {
                        if (o.id.isNotBlank()) put("id", o.id)
                        put("label", o.label)
                        // Always sent: "" clears a meaning (leaving it out keeps the old one).
                        put("status", o.status ?: "")
                    }
                }))
            }
        }))
        put("reminders", kotlinx.serialization.json.JsonArray(
            reminders.map { kotlinx.serialization.json.JsonPrimitive(it) }
        ))
    }.toString()

    /** Answer one of an event's questions; an empty list clears my answer. */
    suspend fun answerEventQuestion(groupId: String, eventId: String, questionId: String, optionIds: List<String>): GroupDetails? {
        if (groupId.isBlank() || eventId.isBlank() || questionId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/answer") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("eventId", eventId)
                    put("questionId", questionId)
                    put("optionIds", kotlinx.serialization.json.JsonArray(optionIds.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** My event alarms (every time that rings) and my choices per event. Null on failure. */
    suspend fun getEventAlarms(): EventAlarmList? {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/events/alarms") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<EventAlarmList>() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Save my alarm choices for one event; the server answers with all my alarms. */
    suspend fun setEventAlarmPlan(groupId: String, eventId: String, plan: EventAlarmPlan): EventAlarmList? {
        if (groupId.isBlank() || eventId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/events/alarm") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("eventId", eventId)
                    put("plan", buildJsonObject {
                        put("off", plan.off)
                        if (plan.shared != null) put("shared", plan.shared) else put("shared", kotlinx.serialization.json.JsonNull)
                        put("custom", kotlinx.serialization.json.JsonArray(plan.custom.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                    })
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<EventAlarmList>() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Remove an event (creator or owner). */
    suspend fun removeGroupEvent(groupId: String, eventId: String): GroupDetails? {
        if (groupId.isBlank() || eventId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/events/remove") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("eventId", eventId)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Update group settings. Owner only; null fields are left as they are. */
    suspend fun setGroupSettings(
        groupId: String,
        adminOnly: Boolean? = null,
        requireApproval: Boolean? = null,
        bannedKeywords: List<String>? = null,
        allowJoinLink: Boolean? = null,
        notifyRequests: Boolean? = null,
        membersCanInvite: Boolean? = null,
        membersCanEditInfo: Boolean? = null,
        sendPermission: String? = null,
        slowModeSeconds: Int? = null,
        onlyOwnerPins: Boolean? = null
    ): GroupDetails? {
        if (groupId.isBlank()) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/settings") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    if (adminOnly != null) put("adminOnly", adminOnly)
                    if (requireApproval != null) put("requireApproval", requireApproval)
                    if (allowJoinLink != null) put("allowJoinLink", allowJoinLink)
                    if (notifyRequests != null) put("notifyRequests", notifyRequests)
                    if (membersCanInvite != null) put("membersCanInvite", membersCanInvite)
                    if (membersCanEditInfo != null) put("membersCanEditInfo", membersCanEditInfo)
                    if (sendPermission != null) put("sendPermission", sendPermission)
                    if (slowModeSeconds != null) put("slowModeSeconds", slowModeSeconds)
                    if (onlyOwnerPins != null) put("onlyOwnerPins", onlyOwnerPins)
                    if (bannedKeywords != null) put("bannedKeywords", buildJsonArray {
                        bannedKeywords.forEach { add(it) }
                    })
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetch the public community directory â€” the same `GET /discover` the web
     * client uses. Returns every public group/channel (server-sorted by member
     * count, capped at 100). Filtering by query is done client-side, exactly
     * like the web hub, so this ignores its argument beyond back-compat.
     */
    suspend fun getPublicGroups(query: String = ""): List<GroupPreview> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/discover") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                response.body<DiscoverResponse>().spaces.also {
                    android.util.Log.i("AllineDiscover", "GET /discover → ${it.size} space(s)")
                }
            } else {
                android.util.Log.w("AllineDiscover", "GET /discover → HTTP ${response.status.value}")
                emptyList()
            }
        } catch (e: Exception) {
            android.util.Log.w("AllineDiscover", "GET /discover failed", e)
            emptyList()
        }
    }

    /** Envelope for GET /discover â€” `{ "spaces": [...] }`. */
    @Serializable
    data class DiscoverResponse(val spaces: List<GroupPreview> = emptyList())

    /** A public space (group or channel) in the discovery directory. */
    @Serializable
    data class GroupPreview(
        val id: String,
        val name: String = "",
        val avatar: String? = null,
        val description: String = "",
        val memberCount: Int = 0,
        val isChannel: Boolean = false,
        val visibility: String = "public",
        val inviteCode: String? = null,
        // True when the caller is already a participant â€” the row shows "Open"
        // instead of "Join".
        val joined: Boolean = false
    )

    /**
     * Join a public space by its invite code â€” POST /groups/join { inviteCode },
     * the same call the web hub and the u.allinechat.com/join/<code> deep link
     * use. Returns the joined group's details (participants include us on
     * success), or null on a bad/expired code.
     */
    suspend fun joinGroupByCode(code: String): GroupDetails? {
        if (code.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/join") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("inviteCode", code) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Generate or reset an invite code for a group (owner only). */
    suspend fun resetInviteCode(groupId: String): String? {
        if (groupId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/$groupId/invite-link/reset") {
                authHeader()
                contentType(ContentType.Application.Json)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                val body = response.body<Map<String, String>>()
                body["inviteCode"]
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /** Set group visibility (public/private) and other settings. Owner only. */
    suspend fun setGroupVisibility(
        groupId: String,
        visibility: String = "private",
        isChannel: Boolean? = null
    ): GroupDetails? {
        if (groupId.isBlank() || visibility !in listOf("public", "private")) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/update") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    put("visibility", visibility)
                    if (isChannel != null) put("isChannel", isChannel)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Update a channel's posting settings (owner only). Mirrors the web's
     * channel gear popover: signed posts, comments, reactions, silent posts.
     * Only non-null fields are sent. Returns fresh GroupDetails, or null.
     */
    suspend fun setChannelSettings(
        groupId: String,
        signMessages: Boolean? = null,
        commentsOn: Boolean? = null,
        reactionsOn: Boolean? = null,
        silentPosts: Boolean? = null
    ): GroupDetails? {
        if (groupId.isBlank()) return null
        val proof = deviceProof()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/channel-settings") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("groupId", groupId)
                    if (signMessages != null) put("signMessages", signMessages)
                    if (commentsOn != null) put("commentsOn", commentsOn)
                    if (reactionsOn != null) put("reactionsOn", reactionsOn)
                    if (silentPosts != null) put("silentPosts", silentPosts)
                }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Get list of pending join requests for a group (owner/admin only). */
    suspend fun getPendingRequests(groupId: String): List<MemberRequest> {
        if (groupId.isBlank()) return emptyList()
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/groups/$groupId/requests") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** A pending join request, with the requester's profile for display. */
    @Serializable
    data class MemberRequest(
        val username: String,
        val name: String = "",
        val avatar: String? = null,
        val requestedAt: String = ""
    ) {
        val displayName: String get() = name.ifBlank { username }
    }

    /** Someone removed and banned from a group. */
    @Serializable
    data class BannedMember(
        val username: String,
        val name: String = "",
        val avatar: String? = null,
        val bannedAt: String = ""
    ) {
        val displayName: String get() = name.ifBlank { username }
    }

    /** People banned from a group (owner only). Null when it couldn't load. */
    suspend fun getGroupBans(groupId: String): List<BannedMember>? {
        if (groupId.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/groups/$groupId/bans") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Lift a ban (owner only). Returns the remaining bans, or null on failure. */
    suspend fun unbanGroupMember(groupId: String, username: String): List<BannedMember>? {
        if (groupId.isBlank() || username.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/$groupId/bans/remove") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("username", username) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /** Approve pending join requests (owner only). True when the server took it. */
    suspend fun approveMemberRequests(groupId: String, usernames: List<String>): Boolean =
        settleMemberRequests(groupId, usernames, "approve")

    /** Decline pending join requests (owner only). True when the server took it. */
    suspend fun denyMemberRequests(groupId: String, usernames: List<String>): Boolean =
        settleMemberRequests(groupId, usernames, "deny")

    private suspend fun settleMemberRequests(groupId: String, usernames: List<String>, action: String): Boolean {
        if (groupId.isBlank() || usernames.isEmpty()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/groups/$groupId/requests/$action") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("usernames", buildJsonArray { usernames.forEach { add(it) } })
                }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Upload this device's RSA public key to the server's `/keys` directory
     * so peers can encrypt outgoing messages to us. Idempotent â€” repeated
     * calls with the same key are cheap. Called once after login and on
     * every cold start to recover from key rotations.
     */
    suspend fun uploadPublicKey(publicKey: String): Boolean {
        if (publicKey.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/keys") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("publicKey", publicKey) }.toString())
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    @kotlinx.serialization.Serializable
    private data class PublicKeyResponse(val username: String, val publicKey: String)

    /**
     * Fetch a peer's published RSA public key by username. Returns null when
     * the peer hasn't uploaded a key (legacy account, fresh signup mid-
     * roll-out) â€” ChatScreen treats that as "encryption not available yet"
     * and falls back to plaintext for the transitional window.
     */
    suspend fun getPublicKey(username: String): String? {
        if (username.isBlank()) return null
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/keys/$username") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<PublicKeyResponse>().publicKey else null
        } catch (_: Exception) {
            null
        }
    }

    // â”€â”€â”€ Multi-device E2E â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    @kotlinx.serialization.Serializable
    data class DeviceRegisterRequest(
        val deviceId: String,
        val publicKey: String,
        val label: String,
        val nonce: String,
        val signature: String
    )

    @kotlinx.serialization.Serializable
    private data class UsernameFreeResponse(val free: Boolean = false)

    @kotlinx.serialization.Serializable
    private data class DeviceChallengeResponse(
        val nonce: String,
        val expiresAt: Long
    )

    @kotlinx.serialization.Serializable
    data class DeviceRegisterResponse(
        val success: Boolean,
        val status: String,        // "trusted" | "pending" | "revoked"
        val fingerprint: String,
        val deviceId: String,
        // Revoke-event metadata, populated only when status is "revoked".
        // Default-empty so older server responses (no metadata) still
        // deserialise cleanly.
        val revokedBy: String = "",
        val revokedAt: Long = 0L,
        val revokedLocation: String = ""
    )

    @kotlinx.serialization.Serializable
    data class TrustedDeviceDTO(
        val deviceId: String,
        val publicKey: String,
        val label: String,
        val addedAt: Long,
        val fingerprint: String,
        /** 3 once the device has published E2E3 keys; senders need ALL devices at 3. */
        val e2e: Int = 2,
        val ikDh: String? = null,
        val ikSign: String? = null,
        /** Publishes ML-KEM prekeys (and the key log says so). */
        val pq: Boolean = false,
    )

    @kotlinx.serialization.Serializable
    data class TrustedDevicesResponse(
        val username: String,
        val devices: List<TrustedDeviceDTO>
    )

    @kotlinx.serialization.Serializable
    data class MyDeviceDTO(
        val deviceId: String,
        val label: String,
        val status: String,
        val addedAt: Long,
        val fingerprint: String,
        val isThisDevice: Boolean,
        val revokedBy: String = "",
        val revokedAt: Long = 0L,
        val revokedLocation: String = "",
        /** 3 = can receive E2E3. Chats use E2E3 only when EVERY device is at 3. */
        val e2e: Int = 2,
        /** Newest activity the server has seen from this device (0 = unknown). */
        val lastActiveAt: Long = 0L,
        /** Trusted, not this device, idle 90+ days. Flagged, never auto-revoked. */
        val stale: Boolean = false,
        // Key transparency: approvers sign the device's keys, so they need them.
        val publicKey: String = "",
        val ikSign: String? = null,
        val ikDh: String? = null,
        val pq: Boolean = false
    )

    @kotlinx.serialization.Serializable
    data class MyDevicesResponse(
        val username: String,
        val devices: List<MyDeviceDTO>
    )

    /**
     * Register this install as a device on the caller's account. First
     * device ever registered for the account is auto-trusted (TOFU); every
     * subsequent device returns `status="pending"` and must be approved by
     * an existing trusted device through [approveDevice]. Idempotent:
     * re-registering the same deviceId + publicKey is a no-op echo.
     *
     * Proof-of-possession: this function does the two-step challenge dance
     * (POST /devices/challenge â†’ sign nonce â†’ POST /devices/register with
     * signature). The signing operation is delegated to [signNonce] so a
     * Keystore-backed implementation can run it without exposing the
     * private key bytes; the default caller is [CryptoKeyStore].
     */
    suspend fun registerDevice(
        deviceId: String,
        publicKey: String,
        label: String,
        signNonce: (String) -> String
    ): DeviceRegisterResponse? {
        return try {
            // Step 1: ask the server for a nonce bound to our auth token.
            val challengeResp: HttpResponse = ktorClient.post("$serverUrl/devices/challenge") {
                authHeader()
            }
            checkUnauthorized(challengeResp)
            if (!challengeResp.status.isSuccess()) return null
            val nonce = challengeResp.body<DeviceChallengeResponse>().nonce

            // Step 2: sign the nonce with our private key. The signature
            // closes the same-key adoption hole: any token-holder could
            // submit ANY publicKey, but only a holder of the matching
            // private key can produce a valid signature over a random
            // server-issued nonce.
            val signature = signNonce(nonce)

            val response: HttpResponse = ktorClient.post("$serverUrl/devices/register") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(DeviceRegisterRequest(deviceId, publicKey, label, nonce, signature))
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetch a peer's TRUSTED devices â€” the set we wrap outgoing AES keys
     * against. Pending/revoked devices are never returned here, so a rogue
     * registration can't race the approval window. Falls back to the
     * legacy /keys path internally (via [TrustedDeviceKeysCache]); this
     * call returns the raw list as it sits on the server.
     */
    suspend fun getTrustedDevices(username: String): List<TrustedDevice> {
        if (username.isBlank()) return emptyList()
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/devices/$username") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                val dtos = response.body<TrustedDevicesResponse>().devices
                // Every fetched list feeds E2E3's device registry (owner, protocol,
                // identity) — decrypt runs synchronously and can't fetch.
                appContext?.let { runCatching { E2E3Android.noteDevices(it, username, dtos) } }
                dtos.mapNotNull { dto ->
                    runCatching {
                        TrustedDevice(
                            deviceId = dto.deviceId,
                            publicKey = E2EEncrypt.decodePublicKey(dto.publicKey),
                            label = dto.label,
                            addedAt = dto.addedAt,
                            fingerprint = dto.fingerprint
                        )
                    }.getOrNull()
                }
            } else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Raw trusted-device list (with E2E3 fields); also feeds the registry. */
    suspend fun getTrustedDeviceDtos(username: String): List<TrustedDeviceDTO> {
        if (username.isBlank()) return emptyList()
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/devices/$username") { authHeader() }
            checkUnauthorized(response)
            if (!response.status.isSuccess()) return emptyList()
            val dtos = response.body<TrustedDevicesResponse>().devices
            appContext?.let { runCatching { E2E3Android.noteDevices(it, username, dtos) } }
            dtos
        } catch (_: Exception) { emptyList() }
    }

    // ── E2E3 prekeys. Bodies are built with E2E3P.Json (ordered, exact). ──

    private suspend fun e2e3Post(path: String, body: Map<String, Any?>): HttpResponse =
        ktorClient.post("$serverUrl$path") {
            authHeader()
            setBody(io.ktor.http.content.TextContent(E2E3P.Json.stringify(body), ContentType.Application.Json))
        }

    /** Publish identity + signed prekey + one-time prekeys, with the device's RSA proof. */
    suspend fun e2e3PublishPrekeys(body: Map<String, Any?>, signNonce: (String) -> String): Boolean {
        return try {
            val nonce = fetchChallenge("/devices/challenge") ?: return false
            val full = LinkedHashMap(body)
            full["nonce"] = nonce
            full["signature"] = signNonce(nonce)
            val r = e2e3Post("/devices/prekeys", full)
            checkUnauthorized(r)
            if (!r.status.isSuccess()) android.util.Log.w("E2E3", "publish refused: ${r.status} ${r.bodyAsText()}")
            r.status.isSuccess()
        } catch (_: Exception) { false }
    }

    suspend fun e2e3PrekeyCount(): Int? = e2e3PrekeyStatus()?.let { (it["remaining"] as? Number)?.toInt() }

    /** The whole /devices/prekeys/count answer (remaining, pq, pqRemaining…). */
    suspend fun e2e3PrekeyStatus(): Map<String, Any?>? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/devices/prekeys/count") { authHeader() }
        @Suppress("UNCHECKED_CAST")
        if (r.status.isSuccess()) E2E3P.Json.parse(r.bodyAsText()) as Map<String, Any?> else null
    } catch (_: Exception) { null }

    suspend fun e2e3RotateSignedPreKey(spk: String, spkSig: String, pqLast: Map<String, Any?>? = null): Boolean = try {
        val body = linkedMapOf<String, Any?>("spk" to spk, "spkSig" to spkSig)
        if (pqLast != null) body["pqLast"] = pqLast
        e2e3Post("/devices/prekeys/rotate", body).status.isSuccess()
    } catch (_: Exception) { false }

    // ── Key transparency (public endpoints — anyone can audit the log) ──

    /** (sth string, signature) — verified by the caller against the pinned key. */
    suspend fun ktSignedHead(): Pair<String, String>? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/kt/sth")
        if (!r.status.isSuccess()) null else {
            @Suppress("UNCHECKED_CAST")
            val o = E2E3P.Json.parse(r.bodyAsText()) as Map<String, Any?>
            (o["sth"] as String) to (o["sig"] as String)
        }
    } catch (_: Exception) { null }

    suspend fun ktEntries(from: Int, limit: Int): List<String>? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/kt/entries?from=$from&limit=$limit")
        if (!r.status.isSuccess()) null else {
            @Suppress("UNCHECKED_CAST")
            ((E2E3P.Json.parse(r.bodyAsText()) as Map<String, Any?>)["entries"] as List<String>)
        }
    } catch (_: Exception) { null }

    /** A session bundle for one device; pops one of its one-time prekeys. */
    suspend fun e2e3Bundle(username: String, deviceId: String): Map<String, Any?>? = try {
        val r: HttpResponse = ktorClient.get(
            "$serverUrl/devices/${java.net.URLEncoder.encode(username, "UTF-8")}/${java.net.URLEncoder.encode(deviceId, "UTF-8")}/bundle"
        ) { authHeader() }
        @Suppress("UNCHECKED_CAST")
        if (r.status.isSuccess()) E2E3P.Json.parse(r.bodyAsText()) as Map<String, Any?> else null
    } catch (_: Exception) { null }

    /** Caller's own device list (incl. pending/revoked) for the Devices UI. */
    suspend fun getMyDevices(): List<MyDeviceDTO> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/devices/me") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) {
                response.body<MyDevicesResponse>().devices
            } else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Flip a pending or revoked device to trusted. Caller must itself be a
     * trusted device. The [password] is REQUIRED when the target device is
     * currently revoked (unrevoke path) and IGNORED when it's pending
     * (normal approval â€” fingerprint comparison is the auth there). The
     * client always sends whatever it has so the server can decide.
     */
    suspend fun approveDevice(deviceId: String, password: String? = null): Boolean {
        if (deviceId.isBlank()) return false
        // Key transparency: sign WHAT is being approved — this device id and its
        // keys. The signature goes into the public log, where the account's
        // other devices check that every addition came from one of them.
        val ktSig = runCatching {
            val r: HttpResponse = ktorClient.get("$serverUrl/devices/me") { authHeader() }
            if (!r.status.isSuccess()) return@runCatching null
            val me = r.body<MyDevicesResponse>()
            val d = me.devices.firstOrNull { it.deviceId == deviceId } ?: return@runCatching null
            if (d.publicKey.isBlank()) return@runCatching null
            val hash = KtVerify.keyHash(KtVerify.Keys(d.publicKey, d.ikSign, d.ikDh, d.pq))
            val msg = "AllineKT v1 add|" + me.username.lowercase() + "|" + deviceId + "|" + hash
            proofSigner?.invoke(E2E3P.b64(msg.toByteArray(Charsets.UTF_8)))
        }.getOrNull()
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/devices/$deviceId/approve") {
                authHeader()
                val body = linkedMapOf<String, Any?>()
                if (!password.isNullOrEmpty()) body["password"] = password
                if (ktSig != null) body["ktSig"] = ktSig
                if (body.isNotEmpty()) {
                    setBody(io.ktor.http.content.TextContent(E2E3P.Json.stringify(body), ContentType.Application.Json))
                }
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Mark a device as revoked. Caller must itself be a trusted device.
     * The [password] is REQUIRED when the target is currently trusted â€”
     * gate against "I grabbed your unlocked phone, let me lock you out of
     * your other devices" â€” and IGNORED when the target is still pending
     * (declining a fresh registration through the approval dialog). The
     * client always sends what it has and lets the server decide.
     */
    /**
     * Revoke every trusted device (other than this one) unused for [days]+ days,
     * behind one password check. Returns how many were revoked, or -1 on a wrong
     * password / failure.
     */
    suspend fun revokeIdleDevices(password: String, days: Int = 30): Int = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/devices/revoke-idle") {
            authHeader()
            setBody(io.ktor.http.content.TextContent(
                E2E3P.Json.stringify(linkedMapOf("password" to password, "days" to days)),
                ContentType.Application.Json
            ))
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) {
            @Suppress("UNCHECKED_CAST")
            ((E2E3P.Json.parse(r.bodyAsText()) as Map<String, Any?>)["revoked"] as Number).toInt()
        } else -1
    } catch (_: Exception) { -1 }

    suspend fun revokeDevice(deviceId: String, password: String? = null): Boolean {
        if (deviceId.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/devices/$deviceId/revoke") {
                authHeader()
                if (!password.isNullOrEmpty()) {
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("password", password) }.toString())
                }
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    // â”€â”€â”€ Sessions (active logins) + password â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    @Serializable
    data class Session(
        // Defaulted, not required: a single legacy row without one used to make
        // the ENTIRE list fail to parse, which surfaced as "no sessions".
        val tokenId: String = "",
        val deviceId: String = "",
        val deviceLabel: String = "",
        val deviceStatus: String? = null,
        val isMain: Boolean = false,
        val status: String = "offline",   // "displaying" | "background" | "offline"
        val location: String = "",
        val ip: String? = null,
        val ua: String? = null,
        val createdAt: Long = 0,
        val lastSeenAt: Long = 0,
        val expiresAt: Long? = null,
        val current: Boolean = false
    )
    @Serializable
    private data class SessionsResponse(val sessions: List<Session> = emptyList())

    /** List the account's active sessions (never the secret token). */
    /** Why the last [getSessions] call came back empty. Null when it succeeded. */
    @Volatile var lastSessionsError: String? = null
        private set

    suspend fun getSessions(): List<Session> {
        return try {
            val r: HttpResponse = ktorClient.get("$serverUrl/sessions") { authHeader() }
            checkUnauthorized(r)
            if (!r.status.isSuccess()) {
                lastSessionsError = "Server said ${r.status.value}"
                return emptyList()
            }
            val list = r.body<SessionsResponse>().sessions
            lastSessionsError = null
            list
        } catch (e: Exception) {
            // This used to swallow everything into an empty list, so a timeout,
            // a 401 and a parse failure all looked identical to "no sessions".
            lastSessionsError = "${e::class.simpleName}: ${e.message?.take(120)}"
            DebugState.log("Sessions", "load failed: $lastSessionsError")
            emptyList()
        }
    }

    /** Revoke one session by its non-secret tokenId. */
    suspend fun revokeSession(tokenId: String): Boolean {
        val proof = deviceProof()
        return try {
            val r: HttpResponse = ktorClient.post("$serverUrl/sessions/$tokenId/revoke") {
                authHeader(); proofHeader(proof)
            }
            checkUnauthorized(r)
            r.status.isSuccess()
        } catch (_: Exception) { false }
    }

    /** Sign out everywhere (keeps the current session). Password-gated. */
    suspend fun revokeAllSessions(password: String): Boolean {
        val proof = deviceProof()
        return try {
            val r: HttpResponse = ktorClient.post("$serverUrl/sessions/revoke-all") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("password", password); put("keepCurrent", true) }.toString())
            }
            checkUnauthorized(r)
            r.status.isSuccess()
        } catch (_: Exception) { false }
    }

    /** Change the account password. Returns null on success, else an error message. */
    suspend fun changePassword(current: String, newPassword: String): String? {
        val proof = deviceProof()
        return try {
            val r: HttpResponse = ktorClient.post("$serverUrl/me/password") {
                authHeader(); proofHeader(proof)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("currentPassword", current); put("newPassword", newPassword) }.toString())
            }
            checkUnauthorized(r)
            if (r.status.isSuccess()) null
            else {
                val body = runCatching { r.body<Map<String, kotlinx.serialization.json.JsonElement>>() }.getOrNull()
                (body?.get("error") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Couldn't change password"
            }
        } catch (_: Exception) { "Couldn't change password" }
    }

    suspend fun getRequests(username: String): List<ChatRequest> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/requests") {
                authHeader()
                parameter("username", username)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getPresence(username: String): Boolean {
        return getPresenceDetails(username)?.online ?: false
    }

    /**
     * Full presence payload â€” exposes `lastSeenAt` so the UI can show
     * "Last seen a long time ago" when the server hands back the Unix
     * epoch (its shadow-ban marker for "the target has blocked you").
     * Returns null on transport failure.
     */
    suspend fun getPresenceDetails(username: String): PresenceResponse? {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/presence") {
                authHeader()
                parameter("username", username)
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<PresenceResponse>().also { p ->
                PeerStatuses.set(username, p.status?.let { org.json.JSONObject(it.toString()) })
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Block a user. After this returns success, the server drops the
     * target's messages to me (their UI sees "Queued" forever),
     * rejects their calls to me with `call_unavailable`, and reports
     * me as offline-forever to them. One-directional: I'm not
     * restricted from interacting with them.
     */
    suspend fun blockUser(target: String): Boolean {
        if (target.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/block") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(BlockRequest(target))
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /** Lift a previously-applied block. */
    suspend fun unblockUser(target: String): Boolean {
        if (target.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/unblock") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(BlockRequest(target))
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /** List the usernames I've blocked. Empty list on transport failure. */
    suspend fun getBlockedUsers(): List<String> {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/blocked") {
                authHeader()
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<BlockedListResponse>().blocked
            else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun registerFcmToken(token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/fcm/register") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(FcmRegisterRequest(token))
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    suspend fun unregisterFcmToken(): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/fcm/unregister") {
                authHeader()
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Upload a recorded voice message to the server. Returns the absolute URL the
     * recipient can play from, or null on failure. The server expects a raw audio
     * stream â€” no multipart wrapper â€” with Content-Type: audio/mp4.
     */
    suspend fun uploadVoiceMessage(file: java.io.File): String? {
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/upload/audio") {
                authHeader()
                uploadTimeout()
                contentType(ContentType.parse("audio/mp4"))
                setBody(file.readBytes())
            }
            checkUnauthorized(response)
            checkStorageFull(response)
            if (!response.status.isSuccess()) return null
            val body = response.bodyAsText()
            // Server returns {"url":"/audio/xxx.m4a"} â€” pull out the url field.
            val urlRegex = "\"url\"\\s*:\\s*\"([^\"]+)\"".toRegex()
            val match = urlRegex.find(body) ?: return null
            val path = match.groupValues[1]
            if (path.startsWith("http")) path else "$serverUrl$path"
        } catch (_: Exception) {
            null
        }
    }

    /** Alline's own servers: the only hosts that may ever see the session token. */
    fun isAllineHost(host: String): Boolean =
        host == "allinechat.com" || host.endsWith(".allinechat.com")

    fun absoluteUrl(pathOrUrl: String): String {
        // Rewrite legacy IP-prefixed URLs (baked into message payloads
        // BEFORE the domain switch) so they go via Cloudflare HTTPS now.
        // Without this, every old [IMAGE] / [VIDEO] / avatar URL would
        // still point at http://ORIGIN_SERVER_IP:5000 and either fail (if
        // cleartext is blocked) or bypass TLS.
        val legacyPrefix = "http://ORIGIN_SERVER_IP:5000"
        if (pathOrUrl.startsWith(legacyPrefix)) {
            return serverUrl + pathOrUrl.removePrefix(legacyPrefix)
        }
        // Local files (offline media received phone-to-phone) are already absolute.
        if (pathOrUrl.startsWith("file:") || pathOrUrl.startsWith("content:")) return pathOrUrl
        return if (pathOrUrl.startsWith("http")) pathOrUrl else "$serverUrl$pathOrUrl"
    }

    /** Hard cap on any individual media upload. Matches the call-site check in
     *  `sendImage` (which shows the user-facing Toast). Keep these in sync.
     */
    const val MAX_UPLOAD_BYTES: Long = 100L * 1024L * 1024L

    /**
     * Timeout policy for uploads. There is deliberately NO overall request
     * deadline â€” how long a transfer legitimately takes depends on the file and
     * the connection, and a fixed cap just fails big files on slow links. The
     * global 15s requestTimeout meant anything over ~9 MB timed out on a
     * typical mobile uplink. What we enforce instead is PROGRESS: 45s without a
     * byte moving is a dead connection, and that still fails fast.
     */
    private fun io.ktor.client.request.HttpRequestBuilder.uploadTimeout() {
        timeout {
            requestTimeoutMillis = io.ktor.client.plugins.HttpTimeout.INFINITE_TIMEOUT_MS
            socketTimeoutMillis = 45_000
            connectTimeoutMillis = 15_000
        }
    }

    // â”€â”€â”€ Storage quota (10 GB free per account) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    /** Set once from MainActivity so upload failures can toast app-wide. */
    @Volatile var appContext: android.content.Context? = null

    /** Server said 413 storage_full â€” tell the user why their media won't send. */
    private fun notifyStorageFull() {
        val ctx = appContext ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(
                ctx,
                "Storage full â€” free up space in Settings â†’ Data & Storage",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Check an upload response for the storage-full rejection. */
    private fun checkStorageFull(response: HttpResponse) {
        if (response.status.value == 413) notifyStorageFull()
    }

    @Serializable
    data class StorageItem(val url: String = "", val bytes: Long = 0, val at: Long = 0, val kind: String = "file")
    @Serializable
    data class StorageInfo(val quota: Long = 0, val used: Long = 0, val items: List<StorageItem> = emptyList())
    @Serializable
    data class StorageCleanResult(val freed: Long = 0, val used: Long = 0, val quota: Long = 0)

    /** The caller's usage + every uploaded file, largest first. */
    suspend fun getStorage(): StorageInfo? {
        return try {
            val response: HttpResponse = ktorClient.get("$serverUrl/storage") { authHeader() }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<StorageInfo>() else null
        } catch (_: Exception) { null }
    }

    /** Delete a batch of the caller's own media (auto-clean / manual). */
    suspend fun cleanStorage(urls: List<String>): StorageCleanResult? {
        if (urls.isEmpty()) return null
        return try {
            val arr = buildJsonArray { urls.forEach { add(it) } }
            val response: HttpResponse = ktorClient.post("$serverUrl/storage/clean") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("urls", arr) }.toString())
            }
            checkUnauthorized(response)
            if (response.status.isSuccess()) response.body<StorageCleanResult>() else null
        } catch (_: Exception) { null }
    }

    // â”€â”€â”€ Alline Plus billing (unified /billing/v1 subscription service) â”€â”€â”€â”€â”€
    // Entitlement is SERVER-decided only: the client sends store credentials
    // (Play purchase token) or opens Paddle checkout, then reads back verified
    // status. Live changes arrive via the 'plus:status' socket event.

    @Serializable
    data class PlusStatus(
        val plus: Boolean = false,
        val tier: String? = null,
        val state: String = "none",
        val provider: String? = null,
        val until: Long = 0,
        val willRenew: Boolean = false,
        val platform: String? = null,
        /** "256", "512" or "1tb" while Plus is active. */
        val plan: String? = null,
        /** "month" or "year" while Plus is active. */
        val interval: String? = null,
        /** Set when Plus comes with a developer plan, e.g. "Developer Max". */
        val includedWith: String? = null
    )

    /** Which Plus plans can be bought: plan id → (monthly, yearly). Null when
     *  the server couldn't be asked; callers then block nothing. */
    suspend fun plusPlanAvailability(): Map<String, Pair<Boolean, Boolean>>? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/billing/v1/config")
        if (!r.status.isSuccess()) null else {
            val plans = org.json.JSONObject(r.bodyAsText())
                .optJSONObject("tiers")?.optJSONObject("plus")?.optJSONArray("plans")
            if (plans == null || plans.length() == 0) null
            else (0 until plans.length()).mapNotNull { i ->
                plans.optJSONObject(i)?.let { p ->
                    p.optString("id") to (p.optBoolean("available") to p.optBoolean("yearAvailable"))
                }
            }.toMap()
        }
    } catch (_: Exception) { null }

    private fun jsonField(body: String, name: String): String? =
        "\"$name\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body)?.groupValues?.get(1)

    /** Server-verified subscription status â€” the only entitlement source. */
    suspend fun getPlusStatus(): PlusStatus? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/billing/v1/subscription") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<PlusStatus>() else null
    } catch (_: Exception) { null }

    /** Create a Paddle checkout session â†’ (url, errorCode). Used when Play
     *  Billing isn't available (direct-APK installs). */
    suspend fun startPaddleCheckout(plan: String = "1tb", interval: String = "month"): Pair<String?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/paddle/checkout") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("platform", "android"); put("plan", plan); put("interval", interval) }.toString())
        }
        checkUnauthorized(r)
        val body = r.bodyAsText()
        if (r.status.isSuccess()) {
            val url = jsonField(body, "url")
            Pair(url, if (url == null) "bad_response" else null)
        } else Pair(null, jsonField(body, "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    /** Server-side verification of a Play purchase â†’ (status, errorCode).
     *  The server also acknowledges the purchase with Google. */
    suspend fun verifyGooglePurchase(purchaseToken: String, productId: String): Pair<PlusStatus?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/google/verify") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("purchaseToken", purchaseToken)
                put("productId", productId)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) Pair(r.body<PlusStatus>(), null)
        else Pair(null, jsonField(r.bodyAsText(), "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    /** Restore purchases: re-verify a Play token, or re-sync Paddle state. */
    suspend fun restorePlus(purchaseToken: String? = null, productId: String? = null): PlusStatus? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/restore") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                if (purchaseToken != null) put("purchaseToken", purchaseToken)
                if (productId != null) put("productId", productId)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<PlusStatus>() else null
    } catch (_: Exception) { null }

    /**
     * Persist "Who Can Call Me". The server ENFORCES this on start_call, so
     * this is not a client-side courtesy â€” a modified app cannot bypass it.
     */
    suspend fun setCallPrivacy(mode: String): Boolean = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/call-privacy") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("mode", mode) }.toString())
        }
        checkUnauthorized(r)
        r.status.isSuccess()
    } catch (_: Exception) { false }

    /**
     * Alline Plus â€” TURBO UPLOAD.
     *
     * Splits the payload and pushes chunks over several connections at once.
     * A single upload stream is limited by TCP slow-start and per-connection
     * loss recovery; on a mobile link four parallel streams routinely beat one,
     * and a hiccup costs one 2 MB chunk instead of the whole transfer.
     *
     * Returns the absolute URL, or null to mean "not available" â€” every caller
     * falls back to the ordinary single-shot upload, so a non-Plus account, an
     * older server, or a mid-flight failure all degrade quietly.
     */
    suspend fun uploadTurbo(bytes: ByteArray, kind: String, ext: String): String? {
        if (bytes.isEmpty() || !PlusState.active) return null
        return try {
            // 1. Reserve a session (also where the server checks quota + Plus).
            val initRes: HttpResponse = ktorClient.post("$serverUrl/upload/turbo/init") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("kind", kind); put("ext", ext); put("size", bytes.size)
                }.toString())
            }
            checkUnauthorized(initRes)
            checkStorageFull(initRes)
            if (!initRes.status.isSuccess()) return null
            val initBody = initRes.bodyAsText()
            val uploadId = jsonField(initBody, "uploadId") ?: return null
            val chunkSize = "\"chunkSize\"\\s*:\\s*(\\d+)".toRegex()
                .find(initBody)?.groupValues?.get(1)?.toIntOrNull() ?: (2 * 1024 * 1024)
            val parts = (bytes.size + chunkSize - 1) / chunkSize

            // 2. Push the chunks concurrently, bounded so we don't open a
            //    socket per chunk on a 100 MB file.
            val ok = kotlinx.coroutines.coroutineScope {
                // Battery saver halves the fan-out: parallel radio streams are
                // the expensive part, and a slower upload beats a dead phone.
                val gate = kotlinx.coroutines.sync.Semaphore(
                    BatterySettings.turboParallelism(TURBO_PARALLELISM)
                )
                (0 until parts).map { i ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val from = i * chunkSize
                            val to = minOf(from + chunkSize, bytes.size)
                            val slice = bytes.copyOfRange(from, to)
                            var attempt = 0
                            while (attempt < 3) {
                                val r: HttpResponse = ktorClient.post(
                                    "$serverUrl/upload/turbo/part?id=$uploadId&i=$i"
                                ) {
                                    authHeader()
                                    uploadTimeout()
                                    contentType(ContentType.Application.OctetStream)
                                    setBody(slice)
                                }
                                if (r.status.isSuccess()) return@withPermit true
                                attempt++
                            }
                            false
                        }
                    }
                }.awaitAll().all { it }
            }
            if (!ok) return null

            // 3. Assemble. The server verifies every part arrived and that the
            //    reassembled size matches what we declared.
            val doneRes: HttpResponse = ktorClient.post("$serverUrl/upload/turbo/complete") {
                authHeader()
                uploadTimeout()
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("uploadId", uploadId) }.toString())
            }
            checkStorageFull(doneRes)
            if (!doneRes.status.isSuccess()) return null
            val url = jsonField(doneRes.bodyAsText(), "url") ?: return null
            if (url.startsWith("http")) url else "$serverUrl$url"
        } catch (e: Exception) {
            DebugState.log("Turbo", "failed, falling back: ${e.message}")
            null
        }
    }

    /** Parallel streams for turbo uploads. Four is the sweet spot on mobile:
     *  enough to beat single-stream slow-start, few enough to avoid thrashing a
     *  weak radio or tripping per-IP connection limits. */
    private const val TURBO_PARALLELISM = 4

    /** Alline Plus: show/hide the âœ¦ badge next to your name. Account-level â€”
     *  it governs what other people see, so it lives on the server, not in
     *  device prefs. Returns the resulting state, or null on failure. */
    // ── Alline Sparks + Paid messages (server/src/sparks.ts) ──

    @Serializable
    data class SparkPack(val sparks: Int, val usd: Double)

    @Serializable
    data class SparkTx(
        val id: String = "",
        val at: Long = 0,
        val delta: Int = 0,
        val kind: String = "",
        val other: String? = null,
        val test: Boolean = false
    )

    @Serializable
    data class SparksInfo(
        val balance: Int = 0,
        val usdPerSpark: Double = 0.01,
        val testMode: Boolean = true,
        val packs: List<SparkPack> = emptyList(),
        val history: List<SparkTx> = emptyList()
    )

    @Serializable
    data class PaidMessagesInfo(
        val enabled: Boolean = false,
        val fee: Int = 0,
        val plus: Boolean = false,
        val min: Int = 1,
        val max: Int = 100_000
    )

    @Serializable
    data class MessageFee(val fee: Int = 0, val balance: Int = 0)

    /** A bot's public face (GET /bots/info/:username) — see server/src/bots.ts. */
    @Serializable
    data class BotCommand(val command: String = "", val description: String = "")
    @Serializable
    data class BotInfo(
        val username: String = "",
        val name: String = "",
        val avatar: String? = null,
        val about: String = "",
        val description: String = "",
        val commands: List<BotCommand> = emptyList(),
        /** False while it waits for Alline's review (only its developer can use it). */
        val available: Boolean = false,
        /** The viewer is the developer and it isn't approved yet. */
        val testing: Boolean = false
    )

    /** Null when [username] isn't a bot (404) or the request failed. */
    suspend fun botInfo(username: String): BotInfo? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/bots/info/${username.lowercase().encodeURLPathPart()}") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<BotInfo>().takeIf { it.username.isNotEmpty() } else null
    } catch (_: Exception) { null }

    suspend fun getSparks(): SparksInfo? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/sparks") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<SparksInfo>() else null
    } catch (_: Exception) { null }

    /** Test mode: credits a pack without payment. Returns the new balance, or null. */
    suspend fun testPurchaseSparks(amount: Int): Int? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/sparks/test-purchase") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("sparks", amount) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) {
            Json { ignoreUnknownKeys = true }.parseToJsonElement(r.bodyAsText())
                .jsonObject["balance"]?.jsonPrimitive?.intOrNull
        } else null
    } catch (_: Exception) { null }

    suspend fun getPaidMessages(): PaidMessagesInfo? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/paid-messages") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<PaidMessagesInfo>() else null
    } catch (_: Exception) { null }

    /** Returns (enabled, fee) as the server saved it, or the error code. */
    suspend fun setPaidMessages(enabled: Boolean, fee: Int?): Pair<PaidMessagesInfo?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/paid-messages") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("enabled", enabled)
                if (fee != null) put("fee", fee)
            }.toString())
        }
        checkUnauthorized(r)
        val body = r.bodyAsText()
        if (r.status.isSuccess()) Json { ignoreUnknownKeys = true }.decodeFromString(PaidMessagesInfo.serializer(), body) to null
        else null to (Json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull ?: "error")
    } catch (_: Exception) { null to "network" }

    /** What starting a conversation with [username] costs me now (0 = free). */
    suspend fun messageFee(username: String): MessageFee? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/paid-messages/fee/${username.encodeURLPathPart()}") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<MessageFee>() else null
    } catch (_: Exception) { null }

    suspend fun setPlusBadge(enabled: Boolean): Boolean? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/badge") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("enabled", enabled) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.bodyAsText().contains("\"plusBadge\":true") else null
    } catch (_: Exception) { null }

    /** Alline Plus: transcribe a voice message. `audioUrl` is the relative
     *  "/audio/<id>.m4a" from the [VOICE] payload. The server caches per file,
     *  so repeat calls are free and fast. Returns (text, errorCode). */
    suspend fun transcribeVoice(audioUrl: String): Pair<String?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/voice/transcribe") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("url", audioUrl) }.toString())
        }
        checkUnauthorized(r)
        val body = r.bodyAsText()
        if (r.status.isSuccess()) Pair(jsonField(body, "text") ?: "", null)
        else Pair(null, jsonField(body, "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    /** "Opposite day" â€” ask the server to grant this account Plus for free.
     *  Only works for accounts on the server's DEV_PLUS_USERS allowlist; every
     *  other caller gets 403, so shipping this is harmless. `grant=false`
     *  revokes again, for testing the free-tier paths.
     *  Returns (status, errorCode). */
    suspend fun devPlus(grant: Boolean): Pair<PlusStatus?, String?> = try {
        val path = if (grant) "grant" else "revoke"
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/dev/$path") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) Pair(r.body<PlusStatus>(), null)
        else Pair(null, jsonField(r.bodyAsText(), "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    // â”€â”€ Age assurance (see AgeVerification.kt / server/src/age.ts) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // Note what is NOT sent: no birthdate, no document, no image. Only the
    // band boundaries the app store itself reported.

    /** The account's current adult verdict. Null on any failure. */
    suspend fun ageStatus(): AgeStatus? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/age/v1/status") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<AgeStatus>() else null
    } catch (_: Exception) { null }

    /** Report the Play Store's age band; returns the updated verdict. */
    suspend fun postAgePlatformSignal(
        ageLower: Int?,
        ageUpper: Int?,
        sharedAdult: Boolean,
        source: String
    ): AgeStatus? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/age/v1/platform-signal") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    if (ageLower != null) put("ageLower", ageLower)
                    if (ageUpper != null) put("ageUpper", ageUpper)
                    put("sharedAdult", sharedAdult)
                    put("source", source)
                }.toString()
            )
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<AgeStatus>() else null
    } catch (_: Exception) { null }

    /** Drop the adult claim for this account (re-covers 18+ media everywhere). */
    suspend fun ageReset(): AgeStatus? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/age/v1/reset") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<AgeStatus>() else null
    } catch (_: Exception) { null }

    /**
     * Which of these media URLs the server classified 18+. The adult verdict
     * rides along so a client can never uncover on stale local state.
     */
    suspend fun mediaFlags(urls: List<String>): Pair<Set<String>, Boolean>? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/media/flags") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("urls", kotlinx.serialization.json.JsonArray(urls.map {
                        kotlinx.serialization.json.JsonPrimitive(it)
                    }))
                }.toString()
            )
        }
        checkUnauthorized(r)
        if (!r.status.isSuccess()) null
        else {
            val body = r.body<MediaFlagsResponse>()
            Pair(body.sensitive.toSet(), body.ageVerified)
        }
    } catch (_: Exception) { null }

    // â”€â”€ Parental controls (see FamilyLink.kt / server/src/family.ts) â”€â”€â”€â”€â”€â”€â”€â”€

    suspend fun familyLinks(): FamilySummary? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/family/v1/links") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<FamilySummary>() else null
    } catch (_: Exception) { null }

    /**
     * Ask to supervise an existing account. The credentials prove the parent
     * knows them; the link stays pending until the child accepts on their own
     * device. Returns null on success, or a message to show.
     */
    suspend fun familyLinkRequest(username: String, email: String, password: String): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/link/request") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("username", username); put("email", email); put("password", password)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't send the request."
    } catch (_: Exception) { "Network error." }

    /** Child side: accept a pending guardian request. Null on success. */
    suspend fun familyAccept(parent: String, password: String): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/link/accept") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("parent", parent); put("password", password) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't accept."
    } catch (_: Exception) { "Network error." }

    suspend fun familyDecline(parent: String): Boolean = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/link/decline") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("parent", parent) }.toString())
        }
        checkUnauthorized(r)
        r.status.isSuccess()
    } catch (_: Exception) { false }

    /** Create a brand-new supervised account. Returns null on success. */
    suspend fun familyCreateChild(username: String, email: String, password: String): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/child/create") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("username", username); put("email", email); put("password", password)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't create the account."
    } catch (_: Exception) { "Network error." }

    suspend fun familyUnlink(username: String): Boolean = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/unlink") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("username", username) }.toString())
        }
        checkUnauthorized(r)
        r.status.isSuccess()
    } catch (_: Exception) { false }

    // â”€â”€ Maximum encryption (see SecuritySettings.kt) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    /**
     * Turn the cascade + single-device rule on or off. The password is
     * re-verified server-side; on enable the server also revokes every other
     * device atomically with the flag.
     *
     * Returns null on success, or a message to show.
     */
    suspend fun setMaxEncryption(enabled: Boolean, password: String): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/max-encryption") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("enabled", enabled)
                put("password", password)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null
        else jsonField(r.bodyAsText(), "error") ?: "Couldn't change that setting."
    } catch (_: Exception) { "Network error." }

    // â”€â”€ Privacy audiences (see PrivacySettings.kt) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    suspend fun getPrivacy(): PrivacyPrefs? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/me/privacy") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<PrivacyPrefs>() else null
    } catch (_: Exception) { null }

    /** Returns the server's accepted state, or null on failure (caller reverts). */
    suspend fun setPrivacy(p: PrivacyPrefs): PrivacyPrefs? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/privacy") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("lastSeen", p.lastSeen)
                put("profilePhoto", p.profilePhoto)
                put("about", p.about)
                put("readReceipts", p.readReceipts)
                put("silenceUnknown", p.silenceUnknown)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<PrivacyPrefs>() else null
    } catch (_: Exception) { null }

    // â”€â”€ In-app support chat (see SupportChatState.kt) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // The "Alline Advice" row in the chat list â€” one continuous thread, found
    // server-side by username rather than a client-remembered id.

    suspend fun getSupportChat(): SupportChatDto? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/support/chat/messages") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<SupportChatDto>() else null
    } catch (_: Exception) { null }

    suspend fun sendSupportChat(text: String): SupportChatDto? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/support/chat/send") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("text", text) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<SupportChatDto>() else null
    } catch (_: Exception) { null }

    // â”€â”€ Screen time (see ScreenTimeState.kt) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    // `target` null = my own account; otherwise a child I supervise.

    suspend fun screenTime(target: String?): ScreenTimePolicy? = try {
        val q = if (target.isNullOrBlank()) "" else "?user=$target"
        val r: HttpResponse = ktorClient.get("$serverUrl/family/v1/screentime$q") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<ScreenTimePolicy>() else null
    } catch (_: Exception) { null }

    suspend fun screenTimeAdd(rule: ScreenTimeRule, target: String?): ScreenTimePolicy? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/screentime") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                if (!target.isNullOrBlank()) put("target", target)
                put("kind", rule.kind)
                put("startMin", rule.startMin)
                put("endMin", rule.endMin)
                put("durationMin", rule.durationMin)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<ScreenTimePolicy>() else null
    } catch (_: Exception) { null }

    suspend fun screenTimeRemove(id: String, target: String?): ScreenTimePolicy? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/family/v1/screentime/remove") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                if (!target.isNullOrBlank()) put("target", target)
                put("id", id)
            }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) r.body<ScreenTimePolicy>() else null
    } catch (_: Exception) { null }

    /** Paddle customer-portal URL (payment method, invoices, cancel). */
    suspend fun paddlePortalUrl(): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/paddle/portal") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) jsonField(r.bodyAsText(), "url") else null
    } catch (_: Exception) { null }

    /** Cancel: Paddle cancels server-side at period end; store subscriptions
     *  return the store's manage URL â†’ (status, manageUrl). */
    suspend fun cancelPlus(): Pair<PlusStatus?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/cancel") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) {
            val body = r.bodyAsText()
            val st = try {
                Json { ignoreUnknownKeys = true }.decodeFromString(PlusStatus.serializer(), body)
            } catch (_: Exception) { null }
            Pair(st, jsonField(body, "url"))
        } else Pair(null, null)
    } catch (_: Exception) { Pair(null, null) }

    /** Redeem a promo code â†’ (status, errorCode). */
    /** Incognito texting (Alline Plus): the server stops sending this account's reads and typing. */
    suspend fun setIncognito(on: Boolean): String? = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/me/incognito") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("enabled", on) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) null else jsonField(r.bodyAsText(), "error") ?: "http_${r.status.value}"
    } catch (_: Exception) { "network" }

    /** Gift Alline Plus: the codes this subscriber made, and how many are left this month. */
    data class PlusGift(val code: String, val redeemed: Boolean, val expiresAt: Long)
    data class PlusGifts(val canGift: Boolean, val remaining: Int, val days: Int, val gifts: List<PlusGift>)

    private fun parseGifts(body: String): PlusGifts {
        val o = org.json.JSONObject(body)
        val arr = o.optJSONArray("gifts") ?: org.json.JSONArray()
        return PlusGifts(
            canGift = o.optBoolean("canGift", false),
            remaining = o.optInt("remaining", 0),
            days = o.optInt("days", 7),
            gifts = (0 until arr.length()).map { i ->
                val g = arr.getJSONObject(i)
                PlusGift(g.optString("code"), g.optBoolean("redeemed", false), g.optLong("expiresAt", 0L))
            }
        )
    }

    suspend fun getPlusGifts(): PlusGifts? = try {
        val r: HttpResponse = ktorClient.get("$serverUrl/billing/v1/gifts") { authHeader() }
        checkUnauthorized(r)
        if (r.status.isSuccess()) parseGifts(r.bodyAsText()) else null
    } catch (_: Exception) { null }

    suspend fun createPlusGift(): Pair<PlusGifts?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/gifts") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) Pair(parseGifts(r.bodyAsText()), null)
        else Pair(null, jsonField(r.bodyAsText(), "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    suspend fun redeemPromo(code: String): Pair<PlusStatus?, String?> = try {
        val r: HttpResponse = ktorClient.post("$serverUrl/billing/v1/promo/redeem") {
            authHeader()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("code", code) }.toString())
        }
        checkUnauthorized(r)
        if (r.status.isSuccess()) Pair(r.body<PlusStatus>(), null)
        else Pair(null, jsonField(r.bodyAsText(), "error") ?: "http_${r.status.value}")
    } catch (_: Exception) { Pair(null, "network") }

    /**
     * Upload an image â€” JPEG / PNG / WEBP â€” and return the absolute URL for embedding
     * in the chat message text (`[IMAGE]<url>|<w>x<h>|<caption?>`).
     */
    suspend fun uploadImage(bytes: ByteArray, mimeType: String): String? {
        if (bytes.isEmpty()) return null
        if (bytes.size > MAX_UPLOAD_BYTES) {
            DebugState.log("Upload", "image rejected: ${bytes.size} > $MAX_UPLOAD_BYTES")
            return null
        }
        // Plus: try the parallel path first; null means "unavailable" and we
        // fall through to the ordinary single-request upload below.
        val ext = when {
            mimeType.contains("png") -> "png"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("gif") -> "gif"
            else -> "jpg"
        }
        uploadTurbo(bytes, "image", ext)?.let { return it }
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/upload/image") {
                authHeader()
                uploadTimeout()
                contentType(ContentType.parse(mimeType.ifBlank { "image/jpeg" }))
                setBody(bytes)
            }
            checkUnauthorized(response)
            checkStorageFull(response)
            if (!response.status.isSuccess()) return null
            val body = response.bodyAsText()
            val match = "\"url\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body) ?: return null
            val path = match.groupValues[1]
            if (path.startsWith("http")) path else "$serverUrl$path"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Upload an arbitrary file. `ext` is the original extension (e.g. "pdf") so the
     * stored file opens correctly when downloaded. Returns the absolute URL or null.
     */
    suspend fun uploadFile(bytes: ByteArray, ext: String): String? {
        if (bytes.isEmpty() || bytes.size > MAX_UPLOAD_BYTES) return null
        val turboExt = ext.lowercase().filter { it.isLetterOrDigit() }.take(8)
        uploadTurbo(bytes, "file", turboExt)?.let { return it }
        return try {
            val cleanExt = turboExt
            val response: HttpResponse = ktorClient.post("$serverUrl/upload/file") {
                authHeader()
                uploadTimeout()
                parameter("ext", cleanExt)
                contentType(ContentType.parse("application/octet-stream"))
                setBody(bytes)
            }
            checkUnauthorized(response)
            checkStorageFull(response)
            if (!response.status.isSuccess()) return null
            val body = response.bodyAsText()
            val match = "\"url\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body) ?: return null
            val path = match.groupValues[1]
            if (path.startsWith("http")) path else "$serverUrl$path"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Upload a video, returning the absolute URL or null on failure. Tries several
     * (endpoint, Content-Type) combinations because most backend rejections happen
     * for one of two reasons: the route doesn't exist (404), or a MIME filter on
     * the existing `/upload/image` endpoint refuses anything that isn't an image.
     * Each attempt's HTTP status + a snippet of the response body is logged through
     * `DebugState` so the user can see exactly why it failed in the in-app overlay.
     */
    /**
     * WatchTogether: upload a video from this phone and return a signed link to
     * it (good for a day) that every member's player can fetch without signing in.
     */
    suspend fun uploadWatchVideo(bytes: ByteArray, mimeType: String): String? {
        if (bytes.isEmpty() || bytes.size > MAX_UPLOAD_BYTES) return null
        return try {
            val r: HttpResponse = ktorClient.post("$serverUrl/upload/video") {
                authHeader()
                uploadTimeout()
                contentType(ContentType.parse(mimeType.takeIf { it.startsWith("video/") } ?: "video/mp4"))
                setBody(bytes)
            }
            checkUnauthorized(r)
            checkStorageFull(r)
            if (!r.status.isSuccess()) return null
            val signed = org.json.JSONObject(r.bodyAsText()).optString("signed")
            if (signed.startsWith("/videos/")) serverUrl + signed else null
        } catch (_: Exception) { null }
    }

    suspend fun uploadVideo(bytes: ByteArray, mimeType: String): String? {
        if (bytes.isEmpty()) {
            DebugState.log("Video", "upload skipped: empty bytes")
            return null
        }
        if (bytes.size > MAX_UPLOAD_BYTES) {
            DebugState.log("Video", "upload rejected: ${bytes.size} > $MAX_UPLOAD_BYTES")
            return null
        }
        DebugState.log("Video", "upload starting: ${bytes.size} bytes, mime=$mimeType")
        // Plus turbo first â€” the biggest win is here, since video is where the
        // old 15s cap failed hardest.
        uploadTurbo(bytes, "video", if (mimeType.contains("quicktime")) "mov" else "mp4")?.let {
            DebugState.log("Video", "turbo upload ok: $it")
            return it
        }
        val effectiveMime = mimeType.ifBlank { "video/mp4" }

        // Strategy: tries a mix of raw-body POSTs and multipart/form-data POSTs at
        // both `/upload/video` and `/upload/image`. Most servers fall into one of
        // three buckets:
        //   (a) image/* only on `/upload/image` (raw POST) â†’ covered by the
        //       image/jpeg "lie" variant.
        //   (b) multipart/form-data with a `file` form field (Flask, Express,
        //       Rails, ...) â†’ covered by the multipart variants.
        //   (c) raw POST to `/upload/video` with `video/mp4` content type.
        // Each variant logs its HTTP status, so the debug overlay shows which one
        // your backend actually accepts.
        suspend fun rawPost(path: String, ct: String): String? = runCatching {
            val response: HttpResponse = ktorClient.post("$serverUrl$path") {
                authHeader()
                uploadTimeout()
                contentType(ContentType.parse(ct))
                setBody(bytes)
            }
            checkUnauthorized(response)
            checkStorageFull(response)
            val body = runCatching { response.bodyAsText() }.getOrDefault("")
            DebugState.log(
                "Video",
                "RAW POST $path ct=$ct â†’ ${response.status.value} ${response.status.description} | ${body.take(160).replace("\n", " ")}"
            )
            if (!response.status.isSuccess()) return@runCatching null
            val match = "\"url\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body) ?: return@runCatching null
            val resolved = match.groupValues[1]
            if (resolved.startsWith("http")) resolved else "$serverUrl$resolved"
        }.getOrElse {
            DebugState.log("Video", "RAW POST $path ct=$ct threw: ${it.message}")
            null
        }

        suspend fun multipartPost(path: String, field: String, filename: String, ct: String): String? = runCatching {
            val multipart = MultiPartFormDataContent(
                formData {
                    append(field, bytes, Headers.build {
                        append(HttpHeaders.ContentType, ct)
                        append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                    })
                }
            )
            val response: HttpResponse = ktorClient.post("$serverUrl$path") {
                authHeader()
                uploadTimeout()
                setBody(multipart)
            }
            checkUnauthorized(response)
            val body = runCatching { response.bodyAsText() }.getOrDefault("")
            DebugState.log(
                "Video",
                "MULTIPART POST $path field=$field ct=$ct â†’ ${response.status.value} ${response.status.description} | ${body.take(160).replace("\n", " ")}"
            )
            if (!response.status.isSuccess()) return@runCatching null
            val match = "\"url\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body) ?: return@runCatching null
            val resolved = match.groupValues[1]
            if (resolved.startsWith("http")) resolved else "$serverUrl$resolved"
        }.getOrElse {
            DebugState.log("Video", "MULTIPART POST $path field=$field threw: ${it.message}")
            null
        }

        // Log-driven ordering. From debug captures, the only variant the current
        // backend accepts is RAW POST /upload/image with `image/jpeg` (the body
        // parser is image-only; multipart/form-data parses to an empty body; the
        // /upload/video route doesn't exist). Put the known-working attempt first
        // so a typical send takes one network roundtrip, not eight. The other two
        // entries are forward-compat shots so we don't have to ship a new client
        // the day the server gains a real /upload/video or starts accepting
        // multipart â€” if either ever returns 2xx, we'll prefer it next time.
        val attempts: List<suspend () -> String?> = listOf(
            { rawPost("/upload/image", "image/jpeg") },
            { rawPost("/upload/video", effectiveMime) },
            { multipartPost("/upload/video", "file", "video.mp4", effectiveMime) }
        )

        // Two outer rounds: a transient 400 on the first try (cold container, etc.)
        // often clears on a retry a moment later.
        for (innerRound in 0 until 2) {
            if (innerRound > 0) {
                DebugState.log("Video", "uploadVideo inner retry after 400ms")
                kotlinx.coroutines.delay(400L)
            }
            for (attempt in attempts) {
                val result = attempt()
                if (result != null) return result
            }
        }
        DebugState.log("Video", "all upload attempts failed â€” falling back to still image")
        return null
    }

    suspend fun acceptChat(chatId: String): Boolean {
        return try {
            val response: HttpResponse = ktorClient.post("$serverUrl/accept_chat") {
                authHeader()
                contentType(ContentType.Application.Json)
                setBody(AcceptChatRequest(chatId))
            }
            checkUnauthorized(response)
            response.status.isSuccess()
        } catch (_: Exception) {
            false
        }
    }
}
