# Capture checklist

**This is your job. Everything else in this folder is done.**

Budget ~90 minutes. Work top to bottom; the list is ordered so you set up once and
capture in a single run.

---

## Step 0 · Stage the content first — do not skip

Every frame of this film will be seen by a jury, and the footage may be handed to
an external tool. **Do not record your real conversations.** Not blurred, not
cropped — real names and faces should never enter `captures/` at all.

Set up a demo cast on a second account:

| Contact | Avatar | Why |
|---|---|---|
| **Maria K.** | Any neutral photo you own the rights to | The main thread |
| **Design team** | Group, 4 members | Beat 4 |
| **Alline updates** | Channel | Beat 4 |

Write ~10 messages of plausible small talk into the Maria thread. Boring is good:
*"Did you get the photos from Saturday?"* beats anything clever. No real phone
numbers, no real addresses, no real last names.

Also on the phone before you start:

- **Battery above 80%**, or hide the status bar — a red battery icon on screen for
  75 seconds is all anyone will remember.
- **Do Not Disturb on.** One incoming WhatsApp banner ruins a take.
- **Clock set to a round time** if you can be bothered. 9:41 is the convention.
- **Brightness at maximum.** Screen recordings of a dimmed display look muddy.

---

## Step 1 · Android screen recordings

The phone is connected (`R5CXA048YLJ`) and running the current build. Record with:

```bash
adb shell screenrecord --size 1080x2340 --bit-rate 16000000 /sdcard/rec.mp4
# Ctrl+C to stop, then:
adb pull /sdcard/rec.mp4 ad-kit/captures/A1-send-message.mp4
```

Record each shot **separately** and name it by its shot ID. Give every take three
seconds of stillness at the start and end — the editor needs handles.

| ID | What to record | Hold for | Notes |
|---|---|---|---|
| `A1` | Type a message and send it | 6s | Let the send animation fully settle. This is the first frame of the film. |
| `A2` | Attach and send a photo | 5s | Use a landscape photo; it fills the bubble better. |
| `A3` | Hold to record a voice note, release to send | 6s | Get the waveform moving. |
| `A4` | The voice note's transcript appearing | 6s | **Hold until the text is readable.** This is Beat 2's payload. |
| `B1` | Receiving a call — the full-screen ringer | 6s | Have the web app call the phone. |
| `C1` | Scrolling a group chat | 4s | |
| `C2` | An event card with RSVPs and countdown | 6s | Create the event beforehand so the countdown is running. |
| `C3` | Opening a channel | 4s | |
| `C4` | Opening a mini app | 5s | |
| `D1` | **Settings → Appearance → tap a new accent colour** | 10s | **Record this 4 times.** The hero shot. Go blue → orange → green, slowly. |
| `E1` | Scrolling the security/privacy settings | 5s | Shows the boring-but-real depth. |
| `E2` | The safety-number verification screen | 5s | |

---

## Step 2 · Web + desktop recordings

Record at **1920×1080**, browser in fullscreen, no bookmarks bar, no extensions
visible. Use a clean browser profile.

| ID | What | Notes |
|---|---|---|
| `B2` | The same call from `B1`, answered in the browser | Match-cuts against `B1`. Critical shot. |
| `B3` | Starting a screen share mid-call | The web-only feature. |
| `F1a` | The web app, chat open | For the four-device shot. |

If the Windows and iOS builds will run, grab one still of each for `F1`. If they
won't, **say so** — Beat 7's line still works with the platform list on screen,
and a faked screenshot is not worth the risk of a juror spotting it.

---

## Step 3 · The four-device shot (`F1`)

Two ways, pick one:

1. **Real:** phone, laptop and a second screen physically arranged, one locked-off
   camera shot, all showing Alline. Most convincing. Needs decent light.
2. **Composited:** the editor arranges `F1a` plus device stills. Safer, faster,
   slightly less impressive.

Either way, every screen must show the *same account* — a juror will look.

---

## Step 4 · Stills

Already in `assets/logo/`:

- `alline-wordmark.svg` — vector, gradient intact, scales to any size
- `alline-app-icon.png` — 512px

Nothing else to shoot.

---

## Drop files here

`ad-kit/captures/`, named by shot ID:

```
A1-send-message.mp4
A4-voice-transcript.mp4
D1-accent-change-take3.mp4
```

Multiple takes: append `-take2`, `-take3`. Don't delete the extras — the editor
picks.

---

## If you only have one hour

Capture these six and nothing else. They carry the 60-second cutdown on their own:

**`A1` · `A4` · `B1`+`B2` · `D1` · `E1` · `F1`**
