# Capture checklist

**This is your job. Everything else in the folder is ready.**

Budget about an hour, with two Android phones. The Galaxy (`R5CXA048YLJ`) is
phone A; any recent Android works as phone B.

---

## Step 0 · Setup: both phones, before anything else

1. **Install the same build on both.** From the repo:
   ```bash
   gradlew :app:assembleDebug        # with JAVA_HOME set to Android Studio's JBR
   adb -s <SERIAL_A> install -r app/build/outputs/apk/debug/app-debug.apk
   adb -s <SERIAL_B> install -r app/build/outputs/apk/debug/app-debug.apk
   ```
   `adb devices` lists the serials.
2. **Sign both into demo accounts,** never your personal one. The Nearby
   screen itself shows no names, but the Chats screen behind it does.
3. **Grant permissions before recording.** Open Chats → the monitor icon →
   tap each chip once (**Sound**, then **Nearby**) and allow every prompt.
   Until you do, the app shows raw error text such as "Couldn't open the
   microphone" or "8029: MISSING_PERMISSION…" that must never be on camera.
4. **Airplane mode ON, then Bluetooth ON and Wi-Fi ON.** Don't join any Wi-Fi
   network. The status bar shows the airplane icon *and* the Bluetooth/Wi-Fi
   icons, which is the proof that nothing is going through the internet.
5. **Do Not Disturb ON, brightness max, battery above 50%** (or charging).
6. **Clean the screens.** Macro shots show everything.

## Step 1 · Test before you film

On both phones, open Nearby and pick the **Nearby** chip.

- [ ] Header changes from "Searching for nearby devices…" to
      **"Connected · Alline-xxxx"** on both phones. Allow up to 30 s.
- [ ] Send "test" from A, and it appears on B.
- [ ] Send "test" from B, and it appears on A.

Now pick the **Sound** chip on both, with the phones about 10 cm apart,
speakers facing each other, room quiet.

- [ ] Send **"Here"** from A. Within ~3 s it appears on B, and B makes a short
      bright chirp.
- [ ] If it doesn't arrive in three tries, **skip every `N4` shot.** Don't keep
      trying on camera.

> **Warning:** switching chips wipes the conversation on that phone. Pick the
> chip *first*, then record.

## Step 2 · Screen recordings

Start both recordings at the same moment. Leave 3 s of stillness at each end
for handles.

```bash
# phone A
adb -s <SERIAL_A> shell screenrecord --size 1080x2340 --bit-rate 16000000 /sdcard/recA.mp4
# phone B (second terminal)
adb -s <SERIAL_B> shell screenrecord --size 1080x2340 --bit-rate 16000000 /sdcard/recB.mp4
# Ctrl+C both when done, then:
adb -s <SERIAL_A> pull /sdcard/recA.mp4 ad-kit-offline/captures/N3-rec-A-take1.mp4
adb -s <SERIAL_B> pull /sdcard/recB.mp4 ad-kit-offline/captures/N3-rec-B-take1.mp4
```

| ID | Chip | What to do | Takes |
|---|---|---|---|
| `N3-rec-A/B` | **Nearby** | A types the first message *slowly* and sends; B replies (pairs in `03-SHOTLIST.md`) | 3 |
| `N4-rec-A/B` | **Sound** | A types **"Here"** and sends; wait until B shows it | 3 |

Type with a real thumb, not `adb input`: the keyboard animation and typing
rhythm read as human.

## Step 3 · Camera footage

Use a third phone or a camera. **Locked off** (tripod or propped); no handheld
wobble.

| ID | Frame | Notes |
|---|---|---|
| `N1` | Macro on the status bar: no bars, airplane icon | Focus on the icons, shallow depth. 5 s. |
| `N3-cam` | Both phones flat on a surface, side by side, from above at ~30° | Screens must be readable. Kill reflections: no window behind you. |
| `N4-cam` | Two hands holding the phones close, screens toward camera | **Record audio.** The chirps are the soundtrack of this beat. Quiet room. |

The best surface is whatever matches `W1`: dark stone for the ridge, a scuffed
café table for the city, a train seat for the metro.

## Step 4 · Stills

Nothing to shoot. The stills are generated plates with the real screenshots
from `assets/screenshots/` composited onto the screens (see `06-PROMPTS.md`,
section C). If your `N3` recordings are good, **grab a frame of the moment the
message arrives** and use that instead. It beats every screenshot in this
folder.

---

## Drop files here

`captures/`, named by shot ID, with `-take2` and `-take3` for extra takes:

```
N1-status-bar.mp4
N3-rec-A-take1.mp4
N3-rec-B-take1.mp4
N3-cam-take1.mp4
N4-rec-A-take1.mp4
N4-rec-B-take1.mp4
N4-cam-take1.mp4
```

## If you only have 20 minutes

`N1` · `N3-rec-A` · `N3-rec-B` · `N3-cam`, which is enough for the 15-second
cutdown on its own.
