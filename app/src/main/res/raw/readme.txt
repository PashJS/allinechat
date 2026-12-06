Drop your message-notification sound at:
  notification.wav  (or .mp3 / .ogg)

The filename matters — it must be exactly `notification.<ext>` (lowercase, no spaces,
no hyphens). Notifications.kt looks it up by name. Anything else and the app falls back
to the system default notification sound.

Keep it short (<2s) and quiet — it plays every time a message arrives.
