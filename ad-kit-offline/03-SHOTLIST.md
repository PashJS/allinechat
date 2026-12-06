# Shot list

Every shot in the 30-second spot, the asset that fills it, and where it comes
from. IDs match filenames in `captures/`.

- **REAL:** must be filmed or screen-recorded on real phones. No generation,
  ever.
- **GEN OK:** may be AI-generated with the prompts in `06-PROMPTS.md`, or
  filmed.

| ID | Beat | What | Source | Length | Priority | Rule |
|---|---|---|---|---|---|---|
| `N1` | 1 | Status bar macro: no bars, airplane icon | Phone camera macro, or screen-rec crop | 3 s | **REQUIRED** | REAL |
| `W1` | 2 | Dead zone: ridge / metro / crowd (pick one) | Generated or filmed | 5 s | **REQUIRED** | GEN OK, **no visible screens** |
| `N3-rec-A` | 3 | Screen rec, phone A: type + send | `adb screenrecord` | 9 s | **REQUIRED** | REAL |
| `N3-rec-B` | 3 | Screen rec, phone B: message arrives, reply | `adb screenrecord` | 9 s | **REQUIRED** | REAL |
| `N3-cam` | 3 | Camera: both phones side by side, thumb typing | Second phone or camera, locked off | 9 s | **REQUIRED** | REAL |
| `N4-rec-A` | 4 | Screen rec, phone A: Sound chip, "Here", wave swells | `adb screenrecord` | 5 s | OPTIONAL (gated) | REAL |
| `N4-rec-B` | 4 | Screen rec, phone B: "Here" arrives | `adb screenrecord` | 5 s | OPTIONAL (gated) | REAL |
| `N4-cam` | 4 | Camera: phones held close, audio recording ON | Camera with mic | 7 s | OPTIONAL (gated) | REAL |
| `G1` | 5 | Wordmark, one gradient sweep | `assets/logo/` + motion | 6 s | **REQUIRED** | Built from the real logo |
| `S1–S3` | Stills | Key visuals | Generated plate + real screenshot composite | — | REQUIRED | Screens = real screenshots only |

---

## Message pairs for `N3`

Match the pair to the place in `W1`. They're all ordinary on purpose. Each fits
the Nearby route; none of them fit Sound.

| `W1` location | Phone A sends | Phone B replies |
|---|---|---|
| Concert crowd | Where are you? | By the stage, left side |
| Mountain ridge | Where are you? | Just past the second cairn |
| Metro platform | Which carriage? | Last one, by the doors |

For `N4` (Sound), use **one word only: "Here"**. Longer messages don't arrive by
sound yet.

---

## Assembly notes

**`N3` is three layers, not one clip.** Open on `N3-cam` so the viewer sees two
physical phones and believes it. Cut into `N3-rec-A` full-screen for the
typing, then **cut to `N3-rec-B` on the exact frame the message appears.**
That cut is the whole spot. Finish back on `N3-cam` as the reply lands.

**Keep airplane mode visible.** Every screen recording must include the status
bar with the airplane icon. It's the evidence. Never crop it.

**`N4` audio comes from `N4-cam`**, not from the screen recordings. Screen
recordings don't capture the speaker. The two chirps (rising on send,
brighter on arrival) are the real sound of the feature.

**`W1` never shows a phone screen.** If a generated clip shows a glowing screen
with anything on it, **reject the clip.** Hands holding a phone with the screen
facing away are fine.

**`G1`:** one sweep, left to right, then stop. Hold the finished frame two
seconds so `allinechat.com` is readable on a phone.

---

## If a shot is missing

| Missing | Do this |
|---|---|
| `N4` (Sound didn't work on your phones) | Cut Beat 4. Beat 3 runs 0:08–0:22 with both message pairs back to back, then the close. |
| `N3-cam` | Use the two screen recordings side by side, split-screen, on the dark ground. Weaker, still honest. |
| `W1` | Open on `N1`, then go straight to `N3-cam`. The status bar alone sets the problem. |
| Second Android phone | **Stop.** There is no honest version of this ad with one phone. Borrow one, install the debug build, and follow the checklist. |
