package com.alline.chat

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassToggle
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop

/** What this build is, for the "You're on Alline 4" sheet after an update. */
object ReleaseNotes {
    const val CODENAME = "Tide Beta"
    val HIGHLIGHTS = listOf(
        "Calls stop ringing the moment the caller hangs up, follow Do Not Disturb and your ringer, and group calls ring on the lock screen",
        "Bots: chat with @alline_bot for weather, a trivia quiz, cats, jokes and games. Tap the round menu button at the bottom-left to see what a bot can do",
        "Group calls, with a new call screen for every call: simple, animated, in Liquid Glass",
        "The video button opens Front, Back, Share screen and Both, your back camera with your face in a corner you can move",
        "Choose 1080p or 1440p during a call; the chip shows what is really being sent",
        "Your camera keeps going when you leave Alline, in a proper picture-in-picture window",
        "Calls say Calling… until they connect, and Call ended before they fade away",
    )
}

/** First paragraph of every beta feed's notes (publish_release.js --beta). */
private const val BETA_NOTICE = "Sent via btw.allinechat.com. If you didn't request this, don't install it if you want a guaranteed stable and reliable version of Alline Chat."

private fun mb(bytes: Long): String =
    if (bytes <= 0) "" else if (bytes >= 1_000_000) "%.0f MB".format(bytes / 1_000_000.0) else "%.0f KB".format(bytes / 1000.0)

/**
 * Mount once at app level. Checks on launch, re-checks permission on resume,
 * shows the update sheet and the "What's new" sheet, and opens Android's
 * confirmation when (and only when) Android asks for one.
 */
@Composable
fun AppUpdateHost() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { AppUpdates.onLaunch(context) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) AppUpdates.onResume(context) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // Started from here, with the Activity's context, so Android shows it in
    // front of Alline rather than refusing a launch from the background.
    val confirm = AppUpdates.pendingConfirm
    LaunchedEffect(confirm) {
        if (confirm != null) {
            AppUpdates.pendingConfirm = null
            try { context.startActivity(confirm.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e: Exception) { DebugState.log("Update", "confirm launch failed: ${e.message}") }
        }
    }

    if (AppUpdates.sheetVisible && AppUpdates.info != null) UpdateSheet()
    if (AppUpdates.justUpdatedFrom != null) WhatsNewSheet()
}

@Composable
private fun ReleaseArt(size: Int) {
    Image(
        painter = painterResource(R.drawable.alline_release_4_2),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        // A white icon on a white card needs an edge to exist at all.
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.3f).dp))
            .border(0.5.dp, AppTheme.textPrimary.copy(0.12f), RoundedCornerShape((size * 0.3f).dp))
    )
}

/** The big stacked pill buttons Alline's dialogs use: the action on top. */
@Composable
private fun Pill(text: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(if (primary) AppTheme.accent.copy(if (enabled) 1f else 0.45f) else AppTheme.textPrimary.copy(0.07f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, color = if (primary) Color.White else AppTheme.textPrimary,
            fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily
        )
    }
}

/** The state of an update in progress: bar, words, nothing to press. */
@Composable
private fun UpdateProgress() {
    val v = AppUpdates.info ?: return
    when (AppUpdates.phase) {
        AppUpdates.Phase.Downloading -> {
            LinearProgressIndicator(
                progress = { AppUpdates.progress },
                color = AppTheme.accent, trackColor = AppTheme.textPrimary.copy(0.08f),
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.height(8.dp))
            val total = if (v.size > 0) " of ${mb(v.size)}" else ""
            Text(
                "Downloading… ${(AppUpdates.progress * 100).toInt()}%  ·  ${mb(AppUpdates.downloadedBytes)}$total",
                color = AppTheme.textPrimary.copy(0.55f), fontSize = 13.sp, fontFamily = SFFontFamily
            )
        }
        AppUpdates.Phase.Verifying, AppUpdates.Phase.Installing -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = AppTheme.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                if (AppUpdates.phase == AppUpdates.Phase.Verifying) "Checking the download…"
                else "Installing… Alline will close and reopen updated.",
                color = AppTheme.textPrimary.copy(0.6f), fontSize = 13.sp, fontFamily = SFFontFamily
            )
        }
        else -> {}
    }
}

@Composable
private fun UpdateSheet() {
    val context = LocalContext.current
    val v = AppUpdates.info ?: return
    val busy = AppUpdates.phase in setOf(AppUpdates.Phase.Downloading, AppUpdates.Phase.Verifying, AppUpdates.Phase.Installing)
    Dialog(
        onDismissRequest = { if (!busy) AppUpdates.later(context) else AppUpdates.sheetVisible = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(AppTheme.card)
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReleaseArt(84)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("App Update", color = AppTheme.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                    Text(AppUpdates.displayName(v), color = AppTheme.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, fontFamily = SFFontFamily)
                    Text(
                        "Version ${v.versionName}" + (if (v.size > 0) " · ${mb(v.size)}" else ""),
                        color = AppTheme.textPrimary.copy(0.5f), fontSize = 13.sp, fontFamily = SFFontFamily
                    )
                }
            }
            if (v.beta) {
                // A beta is only offered because of a choice made on btw, so
                // say where it came from and how to stay on the stable app.
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .background(Color(0xFFFF9500).copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    androidx.compose.material3.Icon(
                        painterResource(R.drawable.ic_sf_exclamationmark_triangle), contentDescription = null,
                        tint = Color(0xFFFF9500), modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Sent via btw.allinechat.com", color = AppTheme.textPrimary, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                        Text(
                            "If you didn't request this, don't install it if you want a guaranteed stable and reliable version of Alline Chat.",
                            color = AppTheme.textPrimary.copy(0.7f), fontSize = 13.sp, lineHeight = 18.sp, fontFamily = SFFontFamily,
                        )
                    }
                }
            }
            // The beta feed's notes open with the same warning as text, for
            // builds that predate the box above; skip it when the box shows.
            val notes = if (v.beta) v.releaseNotes?.removePrefix(BETA_NOTICE)?.trimStart() else v.releaseNotes
            if (!notes.isNullOrBlank()) {
                Spacer(Modifier.height(14.dp))
                Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                    Text(notes, color = AppTheme.textPrimary.copy(0.75f), fontSize = 14.sp, lineHeight = 20.sp, fontFamily = SFFontFamily)
                }
            }
            Spacer(Modifier.height(16.dp))
            UpdateProgress()
            when (AppUpdates.phase) {
                AppUpdates.Phase.NeedsPermission -> {
                    Text(
                        "Allow Alline to install its own updates — one switch, once. Android asks for this for any app that installs software.",
                        color = AppTheme.textPrimary.copy(0.7f), fontSize = 13.sp, fontFamily = SFFontFamily
                    )
                    Spacer(Modifier.height(14.dp))
                }
                AppUpdates.Phase.Failed -> {
                    Text(AppUpdates.error.orEmpty(), color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily)
                    Spacer(Modifier.height(14.dp))
                }
                else -> AppUpdates.error?.let {
                    Text(it, color = AppTheme.textPrimary.copy(0.6f), fontSize = 13.sp, fontFamily = SFFontFamily)
                    Spacer(Modifier.height(14.dp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (AppUpdates.phase) {
                    AppUpdates.Phase.Available -> {
                        Pill("Download now", primary = true) { AppUpdates.downloadAndInstall(context) }
                        Pill("Later", primary = false) { AppUpdates.later(context) }
                    }
                    AppUpdates.Phase.NeedsPermission -> {
                        Pill("Open settings", primary = true) { AppUpdates.openInstallPermission(context) }
                        Pill("Later", primary = false) { AppUpdates.later(context) }
                    }
                    AppUpdates.Phase.Failed -> {
                        Pill("Try again", primary = true) { AppUpdates.downloadAndInstall(context) }
                        Pill("Close", primary = false) { AppUpdates.later(context) }
                    }
                    AppUpdates.Phase.Downloading -> {
                        Spacer(Modifier.height(6.dp))
                        Pill("Continue in background", primary = false) { AppUpdates.sheetVisible = false }
                    }
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun WhatsNewSheet() {
    Dialog(onDismissRequest = { AppUpdates.justUpdatedFrom = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(AppTheme.card)
                .padding(start = 22.dp, end = 22.dp, top = 26.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ReleaseArt(96)
            Spacer(Modifier.height(16.dp))
            Text("You're on " + AppUpdates.displayName(BuildConfig.VERSION_NAME, ReleaseNotes.CODENAME), color = AppTheme.textPrimary, fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold, fontFamily = SFFontFamily, textAlign = TextAlign.Center)
            Text("Updated from ${AppUpdates.justUpdatedFrom}", color = AppTheme.textPrimary.copy(0.5f), fontSize = 13.sp, fontFamily = SFFontFamily)
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ReleaseNotes.HIGHLIGHTS.forEach { line ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 7.dp).size(6.dp).clip(RoundedCornerShape(3.dp)).background(AppTheme.accent))
                        Spacer(Modifier.width(10.dp))
                        Text(line, color = AppTheme.textPrimary.copy(0.8f), fontSize = 14.sp, lineHeight = 19.sp, fontFamily = SFFontFamily)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Pill("Continue", primary = true) { AppUpdates.justUpdatedFrom = null }
        }
    }
}

/**
 * Settings → App Update. Built on the same scaffold as every other Settings
 * page (pinned glass header, 20 dp margins, 24 dp cards, 16 sp rows), laid out
 * like the system's own software-update page.
 */
@Composable
fun SoftwareUpdateScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { onBack() }
    val v = AppUpdates.info
    val phase = AppUpdates.phase
    val busy = phase in setOf(AppUpdates.Phase.Checking, AppUpdates.Phase.Downloading, AppUpdates.Phase.Verifying, AppUpdates.Phase.Installing)
    // Opening the page checks, the way the system page does.
    LaunchedEffect(Unit) { if (!busy && !AppUpdates.hasUpdate) AppUpdates.check(context, manual = true) }

    // Same capture-layer pattern as SettingsDetailScreen: the header glass
    // samples only the scrolling content.
    val contentBackdrop = rememberGlassBackdrop()
    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 60.dp)
        ) {
            // ── Automatic Updates ──
            SettingsCard {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Automatic Updates", fontSize = 16.sp, color = AppTheme.textPrimary)
                        Text("Download and install new versions as soon as they're out.", fontSize = 12.sp,
                            color = AppTheme.textPrimary.copy(0.45f), modifier = Modifier.padding(top = 2.dp))
                    }
                    GlassToggle(
                        checked = AppUpdates.autoUpdate,
                        onCheckedChange = { AppUpdates.setAuto(context, it) },
                        backdrop = masterBackdrop,
                        accent = AppTheme.accent
                    )
                }
            }
            Spacer(Modifier.height(26.dp))

            // ── The release ──
            val showing = if (v != null && AppUpdates.hasUpdate) v else null
            SettingsCard {
                Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ReleaseArt(58)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(
                                if (showing != null) AppUpdates.displayName(showing)
                                else AppUpdates.displayName(BuildConfig.VERSION_NAME, ReleaseNotes.CODENAME),
                                fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AppTheme.textPrimary, fontFamily = SFFontFamily
                            )
                            Text(
                                if (showing != null) "Version ${showing.versionName}" + (if (showing.size > 0) " · ${mb(showing.size)}" else "")
                                else "Version ${BuildConfig.VERSION_NAME}",
                                fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f), fontFamily = SFFontFamily
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    when {
                        showing != null -> Text(
                            showing.releaseNotes?.takeIf { it.isNotBlank() } ?: "A new version of Alline is available.",
                            fontSize = 15.sp, lineHeight = 21.sp, color = AppTheme.textPrimary.copy(0.85f), fontFamily = SFFontFamily
                        )
                        phase == AppUpdates.Phase.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = AppTheme.accent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Checking for updates…", fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.6f), fontFamily = SFFontFamily)
                        }
                        phase == AppUpdates.Phase.Failed -> Text(AppUpdates.error ?: "Couldn't check for updates.",
                            fontSize = 15.sp, color = Color(0xFFFF3B30), fontFamily = SFFontFamily)
                        else -> Text("Alline is up to date.", fontSize = 15.sp,
                            color = AppTheme.textPrimary.copy(0.85f), fontFamily = SFFontFamily)
                    }
                }
                if (showing != null) {
                    androidx.compose.material3.HorizontalDivider(color = AppTheme.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 18.dp))
                    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp)) {
                        UpdateProgress()
                        when (phase) {
                            AppUpdates.Phase.Available -> {
                                Pill("Update Now", primary = true) { AppUpdates.downloadAndInstall(context) }
                                TextAction("Update Later") { AppUpdates.later(context); onBack() }
                            }
                            AppUpdates.Phase.NeedsPermission -> {
                                Text("Allow Alline to install its own updates, then come back.",
                                    color = AppTheme.textPrimary.copy(0.7f), fontSize = 13.sp, fontFamily = SFFontFamily)
                                Spacer(Modifier.height(12.dp))
                                Pill("Open Settings", primary = true) { AppUpdates.openInstallPermission(context) }
                            }
                            AppUpdates.Phase.Failed -> {
                                Text(AppUpdates.error.orEmpty(), color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily)
                                Spacer(Modifier.height(12.dp))
                                Pill("Try Again", primary = true) { AppUpdates.downloadAndInstall(context) }
                            }
                            else -> {}
                        }
                    }
                }
            }
            Spacer(Modifier.height(26.dp))

            // ── Check for Updates ──
            SettingsCard {
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !busy) { AppUpdates.check(context, manual = true) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Check for Updates", fontSize = 16.sp,
                        color = if (busy) AppTheme.textPrimary.copy(0.35f) else AppTheme.accent, modifier = Modifier.weight(1f))
                    val last = AppUpdates.lastChecked
                    if (last > 0) Text(
                        DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                        fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.4f)
                    )
                }
            }
            Text(
                "This phone only receives versions signed for it" +
                    (if (AppUpdates.channel == "dev") " — developer builds." else "."),
                fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f),
                modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp)
            )
        }

        // Pinned header — identical to every other Settings page.
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()) {
            Box(Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "App Update",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).padding(vertical = 4.dp)
    ) { content() }
}

/** The plain blue text button under a primary pill ("Update Later"). */
@Composable
private fun TextAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = AppTheme.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
    }
}
