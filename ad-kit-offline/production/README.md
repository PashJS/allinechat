# Production

Two versions of the Nearby spot live here. **The motion-graphics film is the
current one.**

## 1 · "Offline messages": motion graphics (current)

| Deliverable | File |
|---|---|
| TikTok / Reels / Shorts, 1080×1920, 30 s | `out/alline-offline-messages-tiktok-9x16.mp4` |
| YouTube, 1920×1080, 30 s | `out/alline-offline-messages-youtube-16x9.mp4` |

An Apple-style product film: blue-black gradient, centred Inter type that
snaps to the 84 BPM grid, the app's UI rebuilt as vector components, and no
voiceover. Built by `mg/`:

| File | What it does |
|---|---|
| `mg/scene.html` | The whole film as a pure function of time (`seek(t)`), laid out for 9:16 and 16:9 |
| `mg/icons.json` | SF glyphs lifted from the app's `SFIcons.kt`: antenna.radiowaves, cellularbars, xmark, paperplane.fill, battery |
| `mg/render.js` | Headless Chromium renders every frame and pipes it to ffmpeg; also exports the sound cues |
| `mg/mg_audio.py` | The first cut's music palette re-cut from 0:00, plus sound design from the cue list |
| `mg/build.py` | Cues → soundtrack → frames → two-pass 7 Mbps H.264 |

```bash
python3 mg/build.py                      # both formats, ~8 min each
python3 mg/build.py --stills 2.9,14.3    # review frames only
```

**Storyboard** (bars of 2.86 s at 84 BPM):

| Time | Picture | Sound |
|---|---|---|
| 0:00 | Signal bars drop out one by one | a tick per bar |
| 0:02.9 | **No signal.** | low hit |
| 0:05 | The antenna icon builds: mast, then the arcs | ticks |
| 0:05.7 | Icon slides into the lockup **Offline messages**, then *No internet. No mobile data.* | whoosh + hit, piano enters |
| 0:08.6 | Two phones rise on the Nearby screen, find each other: *Connected* | the app's real pairing chirp |
| 0:11.4 | Camera into phone A; "Where are you?" is typed | key clicks |
| 0:13.6 | Sent; the message arcs across to phone B. **Phone to phone. Directly.** | send, panned flight, arrival pop |
| 0:15 | B replies "Right behind you." | same, right to left |
| 0:17.1 | Both switch to **Sound**, phones move together. **Even by sound.** | chip taps |
| 0:18.9 | "Here" leaves A, the wave swells, lands on B. *Same room.* | the app's real send and arrival chirps |
| 0:22.9 | **Offline messages**, *Built into Alline Chat.* | hit |
| 0:25.7 | Wordmark, one sweep, *Still a conversation.* allinechat.com | shimmer; music resolves, silent from 0:28.6 |

**The rebuilt UI follows the real Compose code** (`UltrasonicMessengerScreen.kt`):
the header, chips, blurb, 28-bar `SonicWave` formula, bubbles (18 dp radius,
`#007AFF` / `#15171F`), composer and send button. Status lines use the app's own
strings: *Searching for nearby devices…*, *Connected · …*, *Listening…*,
*Sending 1/4*. Three changes keep it inside `07-CLAIMS.md`:

- the chip blurbs drop the unmeasured range numbers (*Auto BT+Wi‑Fi*, *Same room*);
- no *Sent*/*Delivered* status under outgoing bubbles;
- the phones are generic Android (centre punch-hole camera), with airplane mode in the status bar.

Because the screens are recreations, not captures, the film is a product
demo, not proof footage.

---

## 2 · "No signal": live-action cut (first version)

The spot from `02-SCRIPT.md`, built without the footage in `captures/`. Every
frame of the app is a real screenshot from `assets/screenshots/`. Higgsfield
supplied the world around the phones and the voice. Everything else is built
in code from the kit's own assets.

| Deliverable | File |
|---|---|
| TikTok / Reels / Shorts, 1080×1920, 30 s | `out/alline-nearby-tiktok-9x16.mp4` |
| YouTube, 1920×1080, 30 s | `out/alline-nearby-youtube-16x9.mp4` |

Both: H.264 High, 30 fps, two-pass 7 Mbps (~26 MB), AAC 256 kb/s 48 kHz,
mix at −16 LUFS integrated, true peak below −1 dBTP, silent from 0:28.

### Where each piece comes from

| Piece | Source | Rule it keeps |
|---|---|---|
| Ridge, basalt and hands backdrops | Higgsfield `gpt_image_2`, prompts from `06-PROMPTS.md` B1/C1/C2, screens generated **off** (`inputs/plates/`) | AI makes the world, never a screen. A gibberish jacket label on the 16:9 ridge is painted out (`manifest.json` → `retouch`) |
| Everything on a phone screen | `assets/screenshots/01`, `02`, `04`, corner-pinned onto the black glass | Real UI, only scaled/cropped, no grade |
| Voiceover | Higgsfield `seed_audio`, voice *Quinn*, one continuous take cut per line (`inputs/manifest.json` → `voiceover.edits`) | The 17 words of E2, nothing else |
| Sound-mode chirp | `audio.py` `nearby_chirp()`, a line-for-line port of `NearbyChirp.playScan()` | The only product sound, and it's the real one |
| Music | `audio.py` `build_music()`, section F: 84 BPM, low pulse, felt-piano A–E–D from 0:10, pad, resolves at 0:28 | No risers, no whooshes, silence after 0:28 |
| Wind, room tone | `audio.py` | — |
| Wave transitions | `video.py` `draw_wave()`, the app's `SonicWave` formula (28 bars, `sin(phase + i·0.5)`, 1.1 s) | Transitions only, gone before the end card |
| Type | Inter 600/800 from `assets/fonts/`, rasterised by Chromium (`render_assets.js`) | Left-aligned lower third, clear of the phones |
| End card | `assets/logo/alline-wordmark.svg`, untouched, one 35% sweep left to right | 06-PROMPTS D timings |

### Edit

| Time | Shot | VO | Type |
|---|---|---|---|
| 0:00–0:08.2 | Ridge at dawn, slow push, drifting haze, wind | "No signal." | caption |
| 0:07.25–0:08.55 | Dip to the Nearby ground; the wave swells | — | — |
| 0:08.2–0:11.8 | Two phones on basalt, both on the **Nearby** route | "Alline talks to the phone next to you." | caption |
| 0:11.8–0:16.6 | The Nearby screen itself (9:16 full frame; 16:9 on the dark ground) | "Directly." | `NO INTERNET · NO MOBILE DATA` |
| 0:16.6–0:23.4 | Two hands, phones close, **Sound** route. 0:18.2 the left screen goes from *Listening…* to *"Here"* leaving, with the real chirp | "Even by sound." | `SAME ROOM · BY SOUND` |
| 0:23.4–0:30 | Wordmark, one sweep, `allinechat.com` | "Alline. Still a conversation." | caption |

Music enters at 0:10, thins at 0:24 and stops at 0:28. The last two seconds
are silent.

### Rebuild

```bash
pip install numpy scipy pillow pyloudnorm imageio-ffmpeg
npm i -g playwright            # Chromium for type; any recent build works
python3 fetch_inputs.py        # plates + VO takes from Higgsfield
python3 build.py --stills      # both formats, plus contact sheets in build/
```

`fetch_inputs.py` needs HTTPS access to `d8j0ntlcm91z4.cloudfront.net`, and
the inputs it fetches are already committed in `inputs/`, so a rebuild works
offline. Retime anything in `timeline.py`. Swap a plate by replacing its PNG
in `inputs/plates/`, then re-measure its screen corners (`manifest.json` →
`screen_quads`) and adjust its crop (`framing`), which keeps the phones clear
of the lower-third type. When real footage arrives in `captures/`, it replaces the
basalt and hands shots. Those are stand-ins for `N3` and `N4`.

### Claims check (06-PROMPTS.md, section J)

Every word the audience sees or hears:

| Line | Result |
|---|---|
| "No signal." | PASS |
| "Alline talks to the phone next to you. Directly." | PASS: phone-to-phone, no server (✅ row 1) |
| "Even by sound." | PASS: shown with the one word "Here" |
| "Alline. Still a conversation." | PASS |
| `NO INTERNET · NO MOBILE DATA` | PASS (✅ row 2) |
| `SAME ROOM · BY SOUND` | PASS: "same room" is the sheet's approved range wording |
| `allinechat.com` | PASS |

Visuals: two Android-style phones only, no iPhone. No padlock or encryption
wording. No "Delivered" tick. No rescue, disaster or SOS imagery. No screen-off
receiving.

**Two things to know, both inside the real UI, so left untouched:**

1. **The app's own range estimate** ("~30–100 m" under the Nearby chip,
   "~1–3 m" under Sound) is visible on the pinned phone screens. It's small
   there, but it's a number the claims sheet says the ad must not state. The
   full-screen insert crops it out, but on the 16:9 basalt shot it is
   legible. The real fix is in the app: the labels come from
   `app/src/main/java/com/alline/chat/nearby/transport/OfflineTransport.kt`
   (lines 25 and 28). Drop or soften the unmeasured estimate there, then
   recapture the screenshots.
2. **The sender's status line** ("Sending…" under "Here") is visible, small,
   in the Sound beat. It isn't "Sent" or "Delivered", but the kit prefers the
   receiving phone. `N4-rec-B` footage, with "Here" arriving, fixes it.

### What still needs real footage

The kit's hero moment is a message **arriving on the second phone**
(`N3-rec-B`, `N4-rec-B`). No screenshot shows an arrival, so this cut shows
both phones on the feature and "Here" leaving by sound, never an arrival it
can't prove. When the captures exist, drop the arrival frame into the
basalt/hands shots and cut on it (`03-SHOTLIST.md`, "Assembly notes").

Generated plates are listed with their prompts in `inputs/manifest.json`.
Several platforms require an AI-content label on ads that use them.
