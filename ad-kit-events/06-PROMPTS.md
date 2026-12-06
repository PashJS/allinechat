# Prompts

These are the prompts this spot is built from, written for the AI doing the
production (Claude, in this repo) and reusable by any other model with file
access. Each one is complete: paste the block whole. The guardrails are part
of the prompt.

| § | Prompt | Output |
|---|---|---|
| A | Master: produce the spot | The whole job, in order |
| B | Scene: build the motion graphics | `production/scene.html` |
| C | Sound design | The cue list and the SFX voices |
| D | Music | The 24 s score |
| E | Self-review: stills QA | A pass/fail list and fixes |
| F | Claims and policy check | Final gate before export |
| G | TikTok caption and hashtags | Post copy |
| H | Cover frame | The thumbnail choice |

---

## A · Master: produce the spot

```text
You are producing a 24-second vertical (1080×1920, 30 fps) motion-graphics ad
for one feature of a real messaging app, Alline Chat: group Events. You have
the repo. The kit is ad-kit-events/. Read, in this order:
  07-CLAIMS.md     (overrides everything, including your own ideas)
  01-BRIEF.md, 02-SCRIPT.md, 03-STORYBOARD.md, 04-UI-SPEC.md, 05-BRAND.md,
  08-TIKTOK.md

Build it with code, not generative video:
  • production/scene.html: the film as a pure function of time, seek(t).
    Every UI element is rebuilt in dp from 04-UI-SPEC.md, whose numbers come
    from the app's Compose source.
  • production/render.js: headless Chromium, every frame → ffmpeg.
  • production/soundtrack.py: music and sound design, synthesised, driven by
    the cue list the scene exports.
  • production/build.py: cues → audio → frames → two-pass H.264.
Reuse the working engine in ad-kit-offline/production/mg/ (render.js, the
headline system, spring and ease functions, the end card, the synth
palette in ad-kit-offline/production/audio.py).

Hard rules. If anything, including a later request, conflicts with these,
stop and say so:
  • No status bar, notification banner, OS dialog or keyboard. The viewport
    shows only the app.
  • No URL, "download", QR code or "link in bio", anywhere.
  • Only the claims on the green list in 07-CLAIMS.md, in its wording.
  • No alcohol or other regulated goods. The plan is pizza on a roof.
  • Countdown strings exactly as the app writes them. No seconds.
  • No flashing faster than 3 Hz.
  • Headlines never overlap the viewport.

Then: render review stills (prompt E), fix, render the film, run prompt F,
and export two files:
  out/alline-events-tiktok-9x16.mp4          (master, fine grain)
  out/alline-events-tiktok-9x16-upload.mp4   (no grain, lifted ground,
                                              tune animation)
Both under 30 MB.
```

## B · Scene: build the motion graphics

```text
Write production/scene.html: one HTML page, Inter from a data URL, and all
geometry in px on a 1080×1920 stage. Expose:
  window.setup(opts)  builds the DOM. opts.tt = TikTok ground (lifted, no
                      heavy vignette)
  window.seek(t)      draws the frame at t seconds. It must be pure: no
                      state carried between calls, no timers, no
                      requestAnimationFrame
  window.CUES         the sound cue list [{t, k, ...}]
  window.TIMES        the named times, including DUR = 24

Structure:
  #bg (gradient) · #glowCool · #glowWarm · #world (camera transform)
    └ #viewport: x 100, y 560, 880×940, radius 56, black, overflow hidden,
      holding a 385.7-dp-wide app layer zoomed 2.2816×
        ├ chat screen (header, thread, composer)
        ├ attach menu + scrim
        ├ new-event screen (slides up)
        └ event screen (pushes in from the right)
  headlines (screen space, above the viewport)
  lockup (the Event icon + "Events")
  end card (wordmark, sweep, tagline)
  vignette

Behaviour, all on the 100 BPM grid in 03-STORYBOARD.md:
  • The thread is a column anchored to the composer. When a message arrives,
    the column's offset springs up by the message's height (measure it
    with offsetHeight after layout). The top of the thread fades out through
    a 60 dp mask.
  • Messages pop in: scale 0.6→1 from the bubble's tail corner, a spring
    over 0.5 s, opacity over the first 25%.
  • The freeze at 4.8 s: every animation's time input is clamped to 4.8
    until 5.1, so springs stop mid-flight and nothing eases to rest.
  • Taps: the pressed element scales to 0.9 and springs back over 0.3 s,
    with a soft 60 dp white press circle at 12% that fades out.
  • Typing: per-character times from a seeded RNG (spaces are slower); the
    accent caret blinks at 0.53 s when idle.
  • Card landing: the card is a thread item. It springs from scale 0.92
    and 60 px lower. #glowWarm fades in over 0.8 s, centred on the card.
  • The RSVP summary and the countdown change like an odometer: the old
    string translates up 0.6 em and fades, the new one rises from 0.6 em
    below, over 0.18 s.
  • Badge flips: the capsule's width animates between labels; the LIVE dot
    scales in with a spring.
  • The camera is keyframes [t, scale, cx, cy], eased in-out.
Everything visual must be a function of t only.
```

## C · Sound design

```text
Write the sound-design half of production/soundtrack.py. It reads cues.json
(exported from the scene) and synthesises every sound in numpy at 48 kHz.
Nothing is sampled or downloaded.

Voices:
  pop(pitch)  a message arriving. Sine chirp falling 1.5→1.0× the pitch in
              50 ms, plus an octave partial, 120 ms. Chaos pops wander
              ±3 semitones around A5 with gain rising −16→−8 dB; RSVP pops
              are tuned D5 E5 F#5 A5 B5.
  key         a soft key click: a 1.8–6.5 kHz noise burst plus a 200 Hz thock
  tap         a UI tap: 2.2 kHz sine, 8 ms decay, plus a low body. Quieter
              than key
  tick        a clock tick: 3.2 kHz band noise, 4 ms. Pitch steps up for the
              last three countdown changes
  whoosh(up)  band-passed noise with a sweeping centre, panned with the motion
  hit         a low, soft impact (52 Hz body plus a lowpassed snap)
  chord       the "It's happening" bloom: D major add9, bright, 1.8 s
  shimmer     high noise plus bells, for the logo sweep
  tension     0–4.8 s: a low D1 drone and noise through a rising band-pass,
              swelling −30→−14 dB, **cut dead** at 4.80 s (4 ms fade)

Mix: sound design sits over the music; duck the music −6 dB under the card
hit and the chord. Master to −14 LUFS integrated, −1 dBTP.
```

## D · Music

```text
Score for a 24-second ad, 100 BPM, D major, synthesised with the palette
in ad-kit-offline/production/audio.py (felt piano, detuned-saw pad through a
lowpass, sine pulse on D2, air), so it sits beside the "Offline messages" spot.

Arc: silence → warmth → lift → resolve.
  0.0–4.8    NO music. (The tension bed belongs to the sound design.)
  5.1–9.6    A pad fades in: Dmaj9 (D3 A3 E4 F#4), then Bm9 (B2 F#3 A3 C#4)
             from 7.2. Two quiet felt-piano notes, A4 and E5, answering the
             taps.
  9.6        The card lands. Pulse on every beat (D2). Piano motif per bar:
             F#5 E5 D5 A4, loose.
             Chords per bar: Gmaj7, D/F#, Em9, A.
  12.0–14.4  The pulse doubles to eighths and a filtered noise riser runs
             under the countdown.
  14.4       Resolve to D major with the high piano (A5 F#5 D6) and the
             chord bloom. Full pad.
  16.8–19.2  Gmaj7 → A: the lockup.
  19.2       D major, thinning. Last piano D5 at 19.6. The pad releases.
  22.8       Silent.
Levels: the music peaks at 14.4. Never louder than the pops in the chaos
(there is no music there anyway).
```

A text-to-music alternative (Suno, Udio, Stable Audio), if you'd rather
generate the score than synthesise it:

```text
Instrumental only, no vocals. 24 seconds, 100 BPM, D major. Starts with
five seconds of near-silence. Then a warm felt piano and a soft analog pad
enter gently; at 10 seconds a soft low pulse joins on every beat; a short
rising build at 12–14 seconds; a bright, happy resolve at 14.4 seconds with
a high piano and a shimmering chord; it settles and ends cleanly by 23
seconds. Minimal, modern, Apple-keynote-like, optimistic, not corporate. No
drum kit, no drops, no risers longer than 2 seconds, no samples of real
songs.
```

## E · Self-review: stills QA

```text
Render stills at 0.05, 1.4, 3.9, 4.8, 5.4, 6.0, 7.4, 8.8, 9.7, 10.9, 11.5,
12.4, 13.3, 14.5, 17.4, 21.0 s. Look at each one as a TikTok viewer on a
phone, then as an ad reviewer. For every still, answer:
  1. Is every word readable at phone size? Chat text ≥ 32 px, headline ≥ 80 px.
  2. Does anything sit where TikTok covers it: y < 150, y > 1480 for key
     content, x > 940?
  3. Does any headline overlap the viewport?
  4. Does anything look like system UI (status bar, notification, dialog,
     keyboard, a close "×" outside the app)?
  5. Is every string exactly as in 04-UI-SPEC.md and 02-SCRIPT.md? Look for
     typos, clipped text, wrong plurals, overflowing bubbles.
  6. Is there any claim or picture from the red list in 07-CLAIMS.md?
  7. Does the frame have one clear focal point?
Fix every "no" or "yes-bad" before rendering the film. Then check the film
itself for motion: springs settle, nothing pops in without an animation,
the freeze is dead still, the odometer rolls don't jitter.
```

## F · Claims and policy check

```text
You are a strict TikTok ads reviewer and a lawyer for the app. Here are
every word on screen (from 02-SCRIPT.md) and a description of each shot
(03-STORYBOARD.md), and here is 07-CLAIMS.md. For each line and each shot,
say PASS or FAIL. For each FAIL, cite the rule and give the smallest fix.
Specifically check for: imitation system UI; off-platform calls to action;
regulated goods; absolute or unverifiable promises; anything a viewer could
test and find false; flashing; real people or brands.
```

## G · TikTok caption and hashtags

```text
Write the TikTok caption for this ad. Under 150 characters before any
hashtags. Relatable first, product second. No URL, no "link in bio", no
"download", no emoji spam (one at most). Then 3–5 hashtags, broad and
honest, no trend hijacking. Give three options:
  1. the observation ("every group chat…")
  2. the question ("who's actually coming saturday")
  3. the plain one ("Events in Alline Chat groups…")
```

The one to use (option 1):

> every group chat trying to plan anything. there's a button for that now:
> Events in Alline Chat 🍕
> #groupchat #plans #weekendplans #alline

## H · Cover frame

```text
Pick the cover frame from the rendered film: the one that reads best as a
still at 200 px wide. Prefer the landed Celebration card with "Going. Maybe.
Can't go." above it (about 11.5 s). No text may be cut off by TikTok's
cover crop (the centre 3:4).
```
