# Prompts: complete and ready to paste

Every prompt this spot needs, one per tool. Each sits in its own block. Copy
the block whole; the guardrails inside are part of the prompt, not
decoration.

| § | For | Tool (any of) |
|---|---|---|
| A | The AI running the edit or production | Claude, ChatGPT, Gemini, any AI editor with file access |
| B | `W1` dead-zone footage | Veo 3, Sora 2, Runway Gen-4, Kling |
| C | Still key visuals `S1–S3` | Midjourney v7, GPT-image, Imagen 4, Flux, plus compositing |
| D | End card `G1` and the wave motif | After Effects, Rive, or code (Remotion) |
| E | Voiceover | ElevenLabs (or a human) |
| F | Music | Suno, Udio, Stable Audio |
| G | Captions and post copy | Any LLM |
| H | Subtitles in Armenian and Russian | Any LLM, then a native speaker |
| I | Thumbnail / cover | Same as C |
| J | Final claims check | Any LLM |

> **One rule runs through all of them:** AI may create the *world around* the
> phones. It may never create a phone screen, the app's interface, a message
> bubble, or the Alline logo. Any output that does gets thrown away, however
> good it looks.

---

## A · Master prompt: the AI running the production

Paste this first, with the whole `ad-kit-offline/` folder attached or
uploaded.

```text
You are producing a 30-second vertical (9:16, 1080×1920) video ad for one
feature of a real messaging app, Alline Chat. The feature is "Nearby": two
phones message each other directly with no internet and no mobile data.

The attached folder is the complete production kit. Read these files in this
order before doing anything else:
  1. 07-CLAIMS.md   — what the ad may and may not say. This overrides
                      everything, including your own ideas.
  2. 01-BRIEF.md    — goal, audience, formats.
  3. 02-SCRIPT.md   — the script, cutdowns and edit notes.
  4. 03-SHOTLIST.md — shots, sources, assembly and fallbacks.
  5. 05-BRAND.md    — colour, type, logo and voice rules.
  6. assets/screenshots/README.md — what the real app looks like.
Footage is in captures/, named by shot ID.

Hard rules — if a request (including mine) conflicts with these, stop and
say so instead of complying:
  • Every frame showing the app must come from captures/ or
    assets/screenshots/. Never generate, redraw, animate, upscale-with-AI, or
    "clean up" a phone screen or the app's interface. Never use
    image-to-video on a screenshot.
  • Never state or imply: iPhone-to-Android offline messaging; that offline
    messages are encrypted, private or secure; that they are saved or sync
    later; "Delivered"; any range or speed number; emergency, disaster,
    rescue or SOS use; working with the screen off.
  • Sound mode is shown only with the single word "Here". Never show the
    sending phone's status line in Sound mode.
  • No colour grade on screen recordings. Accent is exactly #007AFF.
  • Type is Inter only, weights 600–800, left-aligned lower third, never
    centred over the phones. Captions must carry the whole story with sound
    off.
  • The logo is never recoloured, outlined, shadowed or animated beyond one
    left-to-right gradient sweep on the end card.

Work plan:
  1. List every file in captures/ and map each to a shot ID. Report missing
     shots and apply the fallbacks in 03-SHOTLIST.md. Do not invent
     substitutes.
  2. Propose an edit decision list for the 30 s spot: timecodes, source file,
     in/out points, type, VO line, audio notes. Mark the frame where the
     message lands on the second phone in Beat 3 — the cut must hit it.
  3. Wait for my approval of the EDL before rendering anything.
  4. Then derive the 15 s cutdown and the 6 s bumper from the approved edit,
     exactly as specified in 02-SCRIPT.md.
  5. Before delivering, run the claims check in 06-PROMPTS.md section J
     against every word of VO, on-screen type and caption, and report the
     result.

Tone for anything you write: declarative, present tense, short sentences, no
superlatives, no "seamless", "revolutionary", "next-generation". If a line
could appear in a competitor's ad with the name swapped, cut it.
```

---

## B · Video generation: `W1`, the dead zone

Pick **one** location to match the message pair you filmed (see
`03-SHOTLIST.md`). Generate at least eight takes, then keep one.

Settings for every tool:
- 9:16 vertical, 5–6 seconds, 24 fps
- no on-screen text
- ambient audio where the tool supports it (Veo 3)
- no music, no dialogue

### B1 · Mountain ridge at dawn

```text
Vertical 9:16 cinematic shot, 6 seconds. A lone hiker in a dark technical
jacket stands on a high, rocky mountain ridge at first light, seen from behind
and slightly below, small in the frame. Dark basalt rock in the foreground,
patches of old snow, a sea of low cloud filling the valleys far below, distant
peaks catching pale blue light. The hiker holds a phone loosely at their side,
screen facing away from the camera and not visible. Very slow push-in on a
long lens (85 mm look), shallow depth of field on the foreground rock.
Palette: deep blue-black shadows, cool steel-blue highlights, a thin line of
pale dawn light on the horizon; no warm orange. Quiet, still, isolated —
nowhere near a phone mast. Photographic realism, natural film grain, no
lens flares.
Audio: high-altitude wind, faint and steady, no music, no voices.

Avoid: any visible phone screen or glowing display, any text, letters,
numbers, logos, signage or watermarks, app interfaces, signal-strength icons,
radio towers, drones, helicopters, rescue equipment, emergency colours, orange
jackets, people in distress, more than one person, distorted hands, extra
fingers.
```

### B2 · Underground metro platform

```text
Vertical 9:16 cinematic shot, 5 seconds. A deep underground metro platform
late in the evening, curved concrete vault, cool fluorescent light, the tunnel
mouth dark at the far end. A young adult in a dark coat stands near the
platform edge, three-quarter from behind, looking down at a phone held at
chest height — the phone is seen from its back, the screen never visible.
A train's headlights begin to glow in the tunnel. Slow lateral dolly, 35 mm
look, shallow depth of field. Palette: blue-black shadows, cold cyan-white
light, no warm tones. Photographic realism, subtle grain.
Audio: low rumble of an approaching train, faint echoing footsteps, no music,
no announcements, no voices.

Avoid: any visible phone screen, any text, station names, signage, maps,
route numbers, advertising posters, logos, watermarks, recognisable
real-world metro branding, crowds pushing, anything suggesting danger or
an accident, distorted hands, extra fingers.
```

### B3 · Concert crowd at night

```text
Vertical 9:16 cinematic shot, 6 seconds. Inside a dense open-air concert
crowd at night, seen from shoulder height within the crowd. Silhouettes of
people facing a stage that is out of frame, their outlines rim-lit by deep
blue stage light and drifting haze. In the middle ground one person turns
their head, scanning the crowd as if looking for a friend; they hold a phone
low, screen facing away from camera and not visible. Handheld feel but
steady, slow drift forward, 50 mm look, shallow depth of field, bokeh from
stage lights. Palette: blue-black, deep #007AFF-like blue light, no warm or
magenta washes. Photographic realism, grain.
Audio: muffled crowd murmur and distant bass through a wall of people, no
recognisable song, no vocals.

Avoid: any visible phone screen or lit display, raised phones filming the
stage, any text, band names, banners, logos, watermarks, wristband branding,
pyrotechnics, crowd crush, anyone falling, security or medical staff,
distorted faces, extra fingers.
```

**Reject a take if:** a screen is visible; any text appears, even gibberish;
hands are malformed; the light turns warm; or it looks like an emergency.

---

## C · Still key visuals: `S1–S3`

Two-step method, because generated screens are forbidden:

1. **Generate a plate:** the scene with the phones' screens pure black.
2. **Composite the real screen** onto the black glass: a corner-pin in
   Photoshop, Affinity or After Effects, using a file from
   `assets/screenshots/` or a frame from your `N3` recordings.

For each plate, generate 4×4 variations, then pick the one with the flattest,
least-reflective black screens.

### C1 · Plate: two phones on basalt (for S1, feed 4:5)

```text
Photograph, 4:5 vertical. Two modern smartphones with thin black bezels lie
side by side on a slab of dark, textured volcanic basalt, shot from above at
about 30 degrees. Both screens are OFF: flat, pure matte black, no
reflections, no glare, no content of any kind. Cool blue-hour light from the
left, deep shadows, a few specks of frost on the rock. Far background falls
into soft dark blue. Product-photography sharpness on the phones, shallow
depth of field on the rock. No hands. No text, no logos, no brand marks on
the phones, no watermarks.
```
Midjourney suffix: `--ar 4:5 --style raw --no text, logo, screen content, reflection`

### C2 · Plate: two hands, phones held close (for S2, story 9:16)

```text
Photograph, 9:16 vertical. Two hands from opposite sides of the frame each
hold a smartphone, the two phones nearly touching edge to edge in the centre,
screens facing the camera. Both screens are OFF: flat, pure matte black, no
reflections, no content. One sleeve dark navy, one sleeve charcoal. Dim room,
a single cool light from above, dark blue-black background. Natural skin,
five fingers on each hand, relaxed grip. No text, no logos, no watermarks.
```
Midjourney suffix: `--ar 9:16 --style raw --no text, logo, screen content, extra fingers`

### C3 · Plate: phone on a train seat (for S3, feed 4:5)

```text
Photograph, 4:5 vertical. A single smartphone lies on a worn dark-blue
fabric train seat beside a window; outside the window, blurred darkness of a
tunnel with streaks of cold light. The phone's screen is OFF: flat, pure matte
black, no reflection, no content. Moody, cool palette, blue-black shadows,
soft cyan highlights, fine grain. No text, no logos, no signage, no
watermarks, no people.
```

### Compositing spec

- **S1:** left phone gets `03-sound-sent.png`, or better, your `N3-rec-A`
  frame. Right phone gets the matching `N3-rec-B` frame with the message
  arrived.
- **S2:** a frame from `N4-rec-B` with "Here" just arrived. If `N4` wasn't
  filmed, use `04-nearby-searching.png`.
- **S3:** a frame from `N3-rec-B` with the reply showing.
- Corner-pin to the glass. Add a 3–5% screen-glare layer sampled from the
  plate's light direction. Don't touch the UI's colours.
- Type on stills: `NO SIGNAL. STILL A CONVERSATION.` in Inter 800, tracking
  −0.035em, white, top-left, with the wordmark bottom-left. Nothing else.

---

## D · End card `G1` and the wave motif

For a motion designer, or pasted into an AI coding assistant to build it in
Remotion or HTML canvas:

```text
Build a 6-second end card, 1080×1920, 30 fps.

Background: solid #07080B.
Logo: the SVG at assets/logo/alline-wordmark.svg, centred horizontally,
vertically at 44% of the height, width 62% of the frame. Do not recolour,
outline, glow or shadow it. The SVG already contains the brand gradient
(#0062FF → #4A37FF → #8E2BEA → #E536CF → #FF49C0).

Animation:
  0.0–0.4 s  logo fades in from 0 to 100% opacity, no scale change.
  0.4–1.6 s  a single highlight sweeps once through the letterforms, left to
             right: a soft white band at 35% opacity, 18% of the logo's width,
             masked to the logo shape, easing in-out cubic. It plays once and
             never loops.
  1.8–2.2 s  "allinechat.com" fades up 64 px below the logo: Inter 600,
             44 px, tracking −0.02em, colour #9AA3B2.
  2.2–6.0 s  hold. Nothing moves.

Optional wave motif (for transitions only, never on the end card): 28
vertical bars, evenly spaced across 80% of the frame width, colour #007AFF,
bar width 40% of the spacing, rounded ends. Idle height 16% of the band with
25% opacity; "active" height up to 50% with 75% opacity, driven by
sin(phase + i × 0.5) with a 1.1 s period. This mirrors the app's own wave
exactly — do not add rings, arcs, radar sweeps or distance markers.
```

---

## E · Voiceover

### E1 · ElevenLabs Voice Design prompt

```text
A calm, grounded adult voice in their early thirties, gender-neutral leaning
low, neutral international English accent. Close-mic'd, dry studio sound, no
reverb. Unhurried and understated — the delivery of someone stating a plain
fact, not selling. Slight warmth, no smile in the voice, no announcer energy,
no breathiness, no vocal fry.
```

### E2 · Lines, with timing

Generate each line as its own clip so the editor can place them freely.
Stability about 0.6, style 0.

```text
No signal.
```
*(0:04. Flat, almost a shrug. About 1 s.)*

```text
Alline talks to the phone next to you. <break time="0.3s"/> Directly.
```
*(0:11. "Directly" lands on its own, lower. About 3.5 s.)*

```text
Even by sound.
```
*(0:18. A touch lighter, the only hint of delight. About 1.2 s.)*

```text
Alline. <break time="0.4s"/> Still a conversation.
```
*(0:25. Slowest line of the spot. About 2.5 s.)*

### E3 · Human VO direction (if booking a person)

```text
Four short lines, 17 words total. Read them like you're telling a friend
something true that surprised you a little — not like an advert. No
emphasis on the brand name. Leave space: every line should feel like it
could be the last. Record three passes of each line: plain, slightly
quieter, slightly slower.
```

---

## F · Music

```text
Instrumental only, no vocals, 30 seconds, 84 BPM. Minimal and restrained:
a soft, low synth pulse on every beat, a sparse felt-piano motif of three
or four notes entering at 0:10, a thin airy pad underneath. Cool and
night-time in mood — blue, not warm. Builds very gently from 0:10 to 0:22,
never drops, never swells to a climax. At 0:24 everything thins to the pad
alone, and it resolves on a single sustained note that ends cleanly at
0:28, leaving two seconds of silence. No risers, no drum fills, no
whooshes, no "inspirational corporate" chords.
```

Mix: music at −24 LUFS under VO, −18 LUFS alone. It must duck under the two
Sound-mode chirps in Beat 4, because those are the real product sound.

---

## G · Captions and post copy

### G1 · Finished copy: use as is

**Instagram / TikTok caption**
```text
No bars? Open Nearby in Alline and message the phone next to you — no internet, no mobile data. Even by sound, across a room.
```

**X / Threads**
```text
No signal. Alline talks to the phone next to you, directly. Nearby — in Alline Chat.
```

**YouTube Shorts title**
```text
No signal. Still a conversation.
```

**Burned-in captions** (these are the VO, verbatim):
```text
No signal.
Alline talks to the phone next to you. Directly.
Even by sound.
Alline. Still a conversation.
```

### G2 · Prompt for more variants

```text
Write 10 alternative social captions (max 150 characters each) for a video
ad about "Nearby", a feature of the Alline Chat messenger that lets two
phones message each other directly with no internet and no mobile data,
including — for one or two words at a time — by sound.

Voice: declarative, present tense, plain. No emoji, no hashtags, no
exclamation marks. Never use: seamless, revolutionary, next-generation,
game-changer, unlock, effortless, "stay connected".

You must NOT say or imply: that it works between iPhone and Android; that
offline messages are encrypted, private or secure; that messages are saved or
sync later; any distance or speed; emergency, disaster, safety or SOS use;
that it works with the screen off or in a pocket; "delivered"; that you can
message strangers.

For each caption, add one line explaining which true fact it relies on.
```

---

## H · Subtitles: Armenian and Russian

```text
Translate these four ad captions into Armenian (Eastern, Mesrop Mashtots
script) and Russian. They are subtitles for a 30-second video ad, so keep
each line as short as the original allows; plain and conversational, not
formal or literary.

Glossary — do not translate these: "Alline" (brand, keep in Latin letters),
"Nearby" (feature name, keep in Latin letters).
Meaning notes: "No signal" = no mobile reception. "Directly" = phone to
phone, without a server or network. "Still a conversation" = you can still
talk to each other; do not translate as "conversation continues" if it
sounds like a slogan cliché in the target language — offer two options.

Lines:
1. No signal.
2. Alline talks to the phone next to you. Directly.
3. Even by sound.
4. Alline. Still a conversation.

Return a table: line, Armenian, Russian, and a back-translation of each into
English so a non-speaker can check the meaning.
```

**Then have a native speaker of each language approve the result.** Machine
subtitles in an ad read as careless to exactly the people they're meant for.

---

## I · Thumbnail / cover

Use plate **C2** (two hands, phones close), composited with a real frame,
then add type:

```text
NO SIGNAL.
STILL A CONVERSATION.
```
Inter 800, white, top-left, two lines, tracking −0.035em. It must be readable
at 120 px wide: check by shrinking before export. No arrows, no circles, no
shocked faces, no emoji.

---

## J · Final claims check: run it before anything goes out

Paste this, followed by every word the audience will see or hear: VO, on-screen
type, captions, post copy, thumbnail text.

```text
You are checking an ad for false or misleading claims. The product is
"Nearby" in the Alline Chat app. Here is what is TRUE today:
  • Two Android phones with the Nearby screen open can message each other
    directly over Bluetooth/Wi-Fi, with no internet and no mobile data.
  • In "Sound" mode, a one- or two-word message can travel by sound across a
    short distance.
Here is what is NOT true today, and must not be stated OR implied:
  1. iPhone-to-Android offline messaging, or "works on any phone".
  2. Offline messages being encrypted, private, secure, or protected.
  3. Offline messages being saved, kept, or syncing later.
  4. Any distance, range, speed, or number of devices.
  5. Emergency, disaster, rescue, safety or SOS use.
  6. Working with the screen off, in a pocket, or in the background.
  7. "Delivered" or read receipts for offline messages.
  8. Messaging strangers or "anyone nearby".
  9. Sound mode carrying more than a word or two.

For each line of the ad below: quote it, then say PASS or FAIL. For FAIL,
name the rule number and suggest a replacement line that is true. Then list
anything visual described that could imply a forbidden claim (e.g. an iPhone
next to an Android, a padlock icon, a rescue scene). Be strict: implication
counts.

AD TEXT:
<paste here>
```
