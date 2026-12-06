package com.alline.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder

/**
 * Foreground service that puts profile music in the notification shade and on
 * the lock screen, with the system's own transport controls.
 *
 * It does NOT own the player — [ProfileMusic] still does. This exists for two
 * reasons the player can't cover on its own:
 *
 *  1. A [MediaSession] is the only way Android will surface a track in the
 *     shade, on the lock screen, and to Bluetooth/Wear/Auto controls.
 *  2. Foreground status keeps the process alive once the app is backgrounded,
 *     so playback doesn't get killed the moment the user leaves the app.
 */
class ProfileMusicService : Service() {

    companion object {
        private const val CHANNEL_ID = "alline_music"
        private const val NOTIF_ID = 4711

        const val ACTION_SYNC = "com.alline.chat.music.SYNC"
        const val ACTION_TOGGLE = "com.alline.chat.music.TOGGLE"
        const val ACTION_NEXT = "com.alline.chat.music.NEXT"
        const val ACTION_PREV = "com.alline.chat.music.PREV"
        const val ACTION_STOP = "com.alline.chat.music.STOP"

        /** Push the current [ProfileMusic] state into the shade. */
        fun sync(context: Context) {
            runCatching {
                val i = Intent(context, ProfileMusicService::class.java).setAction(ACTION_SYNC)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ProfileMusicService::class.java)) }
        }
    }

    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        session = MediaSession(this, "AllineProfileMusic").apply {
            setCallback(object : MediaSession.Callback() {
                // Routed through ProfileMusic so the in-app UI and the shade
                // can never disagree about what's playing.
                override fun onPlay() { ProfileMusic.togglePlayPause(); sync(this@ProfileMusicService) }
                override fun onPause() { ProfileMusic.togglePlayPause(); sync(this@ProfileMusicService) }
                override fun onSkipToNext() { ProfileMusic.step(forward = true) }
                override fun onSkipToPrevious() { ProfileMusic.step(forward = false) }
                override fun onSeekTo(pos: Long) { ProfileMusic.seekTo(pos.toInt()); sync(this@ProfileMusicService) }
                override fun onStop() { ProfileMusic.closeNowPlaying() }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> ProfileMusic.togglePlayPause()
            ACTION_NEXT -> ProfileMusic.step(forward = true)
            ACTION_PREV -> ProfileMusic.step(forward = false)
            ACTION_STOP -> {
                ProfileMusic.closeNowPlaying()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val track = ProfileMusic.selected
        if (track == null || !ProfileMusic.showNowPlaying) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        updateSession(track)
        startForeground(NOTIF_ID, buildNotification(track))
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { session?.isActive = false }
        runCatching { session?.release() }
        session = null
        super.onDestroy()
    }

    private fun artBitmap(track: ProfileTrack): android.graphics.Bitmap? =
        runCatching { track.artFile?.let { BitmapFactory.decodeFile(it.absolutePath) } }.getOrNull()

    private fun updateSession(track: ProfileTrack) {
        val s = session ?: return
        val art = artBitmap(track)
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, ProfileMusic.durationMs.toLong())
                .also { if (art != null) it.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art) }
                .build()
        )
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_STOP
                )
                // Reporting the real position + speed is what lets the system
                // run the lock-screen scrubber without us ticking it.
                .setState(
                    if (ProfileMusic.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    ProfileMusic.positionMs.toLong(),
                    if (ProfileMusic.playing) 1f else 0f
                )
                .build()
        )
    }

    private fun action(act: String): PendingIntent {
        val i = Intent(this, ProfileMusicService::class.java).setAction(act)
        return PendingIntent.getService(
            this, act.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(track: ProfileTrack): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)

        builder
            .setSmallIcon(R.drawable.newapplogo)
            .setContentTitle(track.title)
            .setContentText(track.artist)
            .setContentIntent(openApp)
            .setDeleteIntent(action(ACTION_STOP))
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(ProfileMusic.playing)

        artBitmap(track)?.let { builder.setLargeIcon(it) }

        builder.addAction(
            Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "Previous", action(ACTION_PREV)
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(
                    this,
                    if (ProfileMusic.playing) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play
                ),
                if (ProfileMusic.playing) "Pause" else "Play", action(ACTION_TOGGLE)
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "Next", action(ACTION_NEXT)
            ).build()
        )

        // MediaStyle + the session token is what turns this into the OS's
        // media card — the big artwork treatment in the shade, the centred
        // player on the lock screen, and the media output picker.
        session?.let { s ->
            builder.style = Notification.MediaStyle()
                .setMediaSession(s.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
        }
        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Music", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Profile music playback controls"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        }
    }
}
