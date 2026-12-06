# Alline stickers

The Alline owl: a pack of twelve animated stickers in **ACS**, Alline's own sticker format. They are hand-drawn, hand-animated vector graphics, not video, so they are tiny, razor sharp at any size and smooth at 60 fps. [FORMAT.md](FORMAT.md) specifies the format.

Each sticker plays its performance once, from the owl's neutral face into the emotion. Then it loops a short idle that keeps the emotion alive (tears keep falling, the heart keeps beating), so every sticker ends on its own expression.

| Sticker | Emoji | The performance, played once | Then, on loop |
|---|---|---|---|
| `hi` | 👋 | Crouches, whips a wing up with a "hoo!" | Waves with smiling eyes, the feathers flopping at the wrist |
| `love` | ❤️ | Hugs a heart, squeezes its eyes shut; they pop into hearts | Heart eyes, the heart beating, swaying, little hearts floating up |
| `lol` | 😂 | A snort, then bursts out laughing | Laughing with ^ ^ eyes, slapping its belly, tears of joy flying |
| `sad` | 😢 | Its face crumples, brows and tufts droop, the eyes well up | Crying: sobs, tears running down, a trembling beak |
| `angry` | 😡 | Brows slam down, it turns red, wings on hips | Shaking, stomping and shouting, steam puffing from its head |
| `shocked` | 😱 | Jumps out of its feathers: huge eyes, wings up, a gasp, "!!" | Trembling, a double blink, a cold sweat |
| `thinking` | 🤔 | A wing to its chin, one brow raised | Tapping, eyes wandering, question marks popping up |
| `sleepy` | 😴 | A huge yawn and stretch, then it nods off | Asleep: breathing, head nodding, Zzz floating up |
| `thanks` | 🙏 | Wings together, eyes closed, a deep bow, comes up beaming | Beaming, small grateful nods, sparkles |
| `party` | 🎉 | Crouches, jumps with both wings up into a pop of confetti | Dancing and hopping under showers of confetti |
| `cool` | 😎 | Sunglasses drop onto its face, a nod | Bobbing to the beat, a raised brow and wing, glints on the lenses |
| `facepalm` | 🤦 | Deadpan, then a wing slapped over its eyes | Slow head shakes into the wing, sighs |

## Animated emoji

Twelve of Apple's emoji as animated stickers, drawn as Apple draws them and moving as Telegram's animated emoji move.

**The drawings are Apple's.** Each emoji was traced from Apple's own image into bezier shapes, and every shape's colours were fitted to Apple's pixels (see [fit/](fit/README.md)):

- each feature's outline with its darker edge;
- the inset inside it, with its own gradient;
- the pale light Apple puts under each feature and the faint shade above it;
- highlights and soft shadows.

At rest, a drawing differs from Apple's image by about 2–4 out of 255 on average.

**The motion of ten of them is Telegram's,** frame for frame at 60 fps (😂 😭 😍 😡 😎 ❤️ 🔥 🎉 👋 👍). Telegram's animated emoji are rigs: layers parented to each other, each with keyed transforms, and shapes that change between keys. Each of these stickers keeps Telegram's rig as it is (every layer, parent, transform key and ease) and draws Apple's parts on it in place of Telegram's:

- a part Telegram only moves (a brow, a tear, a confetti square) is drawn in its Telegram layer's own space, so it moves exactly as Telegram's does;
- a part whose shape Telegram changes (a mouth opening into a wail, a stream swelling, a hand twisting, a heart turning in 3D) is warped the same way: a moving-least-squares map, linear in Telegram's own path points, carries every point of Apple's drawing from where Telegram's shape was at rest to where it is on each frame, and its gradients follow;
- colours change as Telegram's do (😡 flushes deep red and back);
- the details Telegram adds that Apple's still images don't have are redrawn on Apple's drawing, in Apple's colours: the water running down 😭's streams, 😡's steam, 😎's sparkle, 🎉's ribbons, 👋's motion lines, the edge of ❤️'s far lobe as it turns away, and 🔥's flames, which change shape too much to warp and are Telegram's shapes painted with Apple's gradients;
- where Telegram changes the expression, the new one is Apple's too: 😎 grins with Apple's 😁 mouth, and the eyes it shows over its glasses are Apple's 🙂 eyes.

😘 and 😮 keep their own scenes. 😘's lips relax into Apple's 🙂 smile and back, the wink opens and a heart floats off and pops back. 😮 blinks and turns as measured from Telegram's frames. Every emoji is drawn the size Telegram draws its faces.

| Sticker | Emoji | What it does |
|---|---|---|
| `kiss` | 😘 | The heart floats away; the lips relax into Apple's 🙂 smile and the winking eye opens; a blink. Then a slow wink, the smile purses back into the kiss, and a new heart pops out of the lips |
| `wow` | 😮 | Blinks, slow turns to each side, the mouth growing and shrinking, measured from Telegram's frames |
| `joy` | 😂 | Telegram's: the tears drop away, the laugh throws the head back and opens wide, shaking; it calms to a grin and the tears well up again |
| `sob` | 😭 | Telegram's: the face stretches as the mouth opens into a wail, the streams swell and flow, and it shrinks to a whimper |
| `love` | 😍 | Telegram's: the head bobs and tilts dreamily, the smile changing, the hearts beating |
| `angry` | 😡 | Telegram's: it seethes and flushes deep red with steam puffing off its head, stretches tall and shouts, then settles back to the scowl |
| `cool` | 😎 | Telegram's: the glasses lift, the head tips into a big grin with the eyes peeking over the glasses and a sparkle running across them; the glasses lift again and the smirk comes back |
| `heart` | ❤️ | Telegram's: it beats, then turns all the way round in 3D |
| `fire` | 🔥 | Telegram's: the flames change shape and lick upwards, tongues breaking off |
| `party` | 🎉 | Telegram's: the popper turns its opening away and back, squashes and fires; the confetti and ribbons burst out and fall |
| `wave` | 👋 | Telegram's: the hand swings from the wrist, the index finger flicking and the motion lines flickering |
| `thumbs` | 👍 | Telegram's: the hand winds back, flips over and comes up again, the thumb bending and the fingers curling |

Apple licenses its emoji art for use on its own devices only, and the motion and redrawn details of ten of these stickers come from Telegram's animated emoji. Neither Apple's images nor Telegram's files are in this repository. Check both sets of terms before the app ships this pack.

## ACS on a computer

**ACS Studio** is one HTML file, [`studio/acs-studio.html`](studio/acs-studio.html), that works offline in any current browser. Save it anywhere and double-click it.

- **Open:** drop `.acs` stickers, `.acsl` pack libraries or `.zip` packs onto it. The animated emoji and the owl pack are built in.
- **Play:** a sticker plays as a chat shows it, the intro once and then the loop. The timeline marks both, and you can scrub it.
- **Make stickers:** drop Telegram `.tgs` or Lottie `.json` files and they are converted to ACS. The Studio shows how much smaller each one gets. Drag the loop marker to choose which part repeats.
- **Save:**
  - a sticker as a standalone `.acs`
  - a group as a pack: one `pack.acsl` plus each `.acs`, in a `.zip`
  - a group's stickers each on its own, in a `.zip`
  - a frame as PNG, or a play-through as WebM video
- **Read the file:** it shows the file's own header bytes, its sizes and what it contains.

When a file uses something ACS cannot draw, such as masks or expressions, the Studio says what. Then it offers to convert the file anyway without those parts.

The same tools work from the command line, with Node 18 or later:

```
node acs-cli.js convert sticker.tgs                  # sticker.acs
node acs-cli.js pack out/my-pack *.tgs               # out/my-pack/pack.acsl + each .acs
node acs-cli.js unpack out/pack out/owl-solo         # every sticker of a pack as a standalone .acs
node acs-cli.js info out/pack/love.acs out/pack/pack.acsl
```

### What converts

All 121 `.tgs` animations in Telegram Desktop's resources were converted and compared with lottie-web frame by frame:

- **106 convert exactly**, at 2.4× smaller than their `.tgs` in total and 2.6× for the median file. Every frame matches lottie-web within 1.7 out of 255 (anti-aliasing); the median file differs by 0.12.
- **The other 15** use masks, track mattes, expressions, time remapping or merge modes other than plain merge, which ACS does not have. With `--lenient` (or the Studio's button) they convert without those parts.

Most of these 121 are app animations rather than stickers, but they come from the same tools as Telegram stickers. They use the same features: parented layers, precomps, trim paths, gradients and curved motion.

## Files

| | |
|---|---|
| `out/pack/<name>.acs` | Each sticker |
| `out/pack/pack.acsl` | The pack library: the owl's shapes and paints, shared by all twelve (1.1 KB) |
| `studio/acs-studio.html` | ACS Studio, built by `studio/build.js` from `studio/studio.html`, `acs.js`, `acs-encoder.js` and both packs |
| `out/pack-preview.mp4` | All twelve playing as an ACS player plays them, 6 s at 60 fps |
| `out/pack-sheet.jpg` | The expression each sticker ends on |
| `out/emoji/<name>.acs`, `out/emoji/pack.acsl` | The animated emoji, and their pack library |
| `out/emoji-preview.mp4` | All twelve emoji looping, 6 s at 60 fps |
| `out/emoji-sheet.jpg` | The pose each emoji rests on |

| Sticker | ACS in the pack | ACS on its own | Same animation as gzipped Lottie (TGS) |
|---|---|---|---|
| `hi` | 1.1 KB | 2.1 KB | 4.4 KB |
| `love` | 2.1 KB | 3.1 KB | 6.1 KB |
| `lol` | 1.7 KB | 2.7 KB | 6.0 KB |
| `sad` | 1.5 KB | 2.5 KB | 5.2 KB |
| `angry` | 1.4 KB | 2.4 KB | 5.3 KB |
| `shocked` | 1.3 KB | 2.3 KB | 5.2 KB |
| `thinking` | 1.2 KB | 2.2 KB | 4.5 KB |
| `sleepy` | 1.3 KB | 2.3 KB | 4.5 KB |
| `thanks` | 1.2 KB | 2.2 KB | 4.6 KB |
| `party` | 3.2 KB | 4.2 KB | 8.9 KB |
| `cool` | 1.3 KB | 2.3 KB | 4.6 KB |
| `facepalm` | 1.2 KB | 2.2 KB | 4.3 KB |
| **Whole pack** | **20 KB** (library included) | 31 KB | 65 KB |

| Emoji | ACS in the pack | ACS on its own | Same animation as gzipped Lottie (TGS) |
|---|---|---|---|
| `wave` | 19.2 KB | 19.2 KB | 49.8 KB |
| `thumbs` | 91.3 KB | 91.3 KB | 181.8 KB |
| `joy` | 19.8 KB | 19.9 KB | 40.6 KB |
| `love` | 4.9 KB | 5.0 KB | 10.0 KB |
| `heart` | 17.7 KB | 17.7 KB | 35.4 KB |
| `sob` | 60.6 KB | 60.7 KB | 127.1 KB |
| `angry` | 10.7 KB | 10.8 KB | 22.4 KB |
| `wow` | 10.1 KB | 10.4 KB | 26.6 KB |
| `kiss` | 5.6 KB | 5.8 KB | 32.5 KB |
| `cool` | 11.0 KB | 11.1 KB | 23.0 KB |
| `fire` | 13.4 KB | 13.4 KB | 34.0 KB |
| `party` | 6.5 KB | 6.5 KB | 14.8 KB |
| **Whole pack** | **271 KB** (library included) | 272 KB | 598 KB |

👍 and 😭 are the largest: Telegram twists the hand fast and changes the streams on every other frame, and Apple's drawing has more layers to key than Telegram's.

## How it is made

No AI.

- **`owl.py` is the character.**
  - **Drawing:** every part is a bezier contour. That covers the silhouette, ear tufts and heart-shaped facial disc with its ruff, and the eyes with upper and lower lids. It also covers the hooked beak that opens, the brows and blush, the chevron chest, the wings (coverts layered over three separate primaries) and the three-toed feet.
  - **Rig:** the drawing is rigged so a sticker poses it through keyframe tracks:
    - body lean, squash and jump
    - face offset and tilt
    - each eyelid, gaze, pupils, tear pools and heart eyes
    - brows, beak, blush and an angry flush
    - tufts
    - both wings, at the shoulder and the wrist
  - **Timing helpers:** `split()` cuts an eased curve at any frame without changing it. That is how every loop meets its own start with no jump.
- **`pack.py`** holds the twelve performances, each an intro and a loop.
- **`acs.py`** turns them into ACS. It also builds the shared library and decodes ACS for inspection.
- **`acs-encoder.js`** converts any Lottie or `.tgs` to ACS. On the owl's Lottie it writes the same bytes as `acs.py`. It also reads ACS back, so a sticker can leave its pack or join another one.
- **`lottiekit.py`** holds what the owl and the emoji share: eased keyframe tracks, SVG paths, paints and groups.
- **`emoji-art/` holds the emoji drawings,** fitted to Apple's images by the tools in [`fit/`](fit/README.md). Each drawing is a list of layers in Apple's 512 px space. A layer is a bezier outline painted with linear or radial gradients that have colour and opacity stops. Each layer belongs to a part (a brow, an eye, a tear, a finger, a flame) and has a role in it: the outline with its edge colour, its inset fill, the light below it, the shade above it, a highlight.
- **`emojiart.py`** reads the drawings and writes them as Lottie:
  - **Parts:** it moves a part as one group.
  - **Point maps:** it sends a part through any point map, frame by frame, gradients included. That is how heads turn in 3D, with the features riding on a ball so they slide across the face and narrow at its edge, and how flames flicker and fingers trail.
  - **Ellipses:** Lottie's radial gradients are round, so an elliptic one is drawn inside a scaled and turned group.
- **`emoji-anim/` holds ten of the emoji animations** as gzipped Lottie, made by [`fit/tgrigs.py`](fit/README.md) from Telegram's animated emoji and the drawings in `emoji-art/`:
  - `fit/tgeval.py` reads a Lottie or `.tgs` file and gives every shape's exact outline, paint and opacity on any frame (it matches lottie-web within 1 out of 255);
  - `fit/tgrig.py` draws Apple's parts on Telegram's rig: it binds a part to a Telegram layer, fits it onto Telegram's feature at rest, warps it as Telegram's shapes change (keyed at Telegram's own keyframes and eases where Telegram's shapes change together, and frame by frame otherwise), follows Telegram's colour changes and redraws Telegram's details on it;
  - `fit/tgrigs.py` holds the recipe for each emoji.
- **`emoji.py`** packs the twelve with `acs-cli.js`: the ten from `emoji-anim/`, and the scenes of 😘 and 😮, written there. 😘's lips morph into another of Apple's drawings and back: `emojiart.conform` redraws the other drawing on the feature's own anchors, every point and gradient colour moves across, and the exact drawing takes over once they meet.

```
python3 pack.py                         # out/pack/<name>.acs and pack.acsl
python3 pack.py love sad                # just some of them
python3 pack.py --lottie /tmp/lottie    # also plain Lottie JSON, to compare with lottie-web
python3 acs.py info out/pack/love.acs out/pack/pack.acsl
```

```
python3 emoji.py                        # out/emoji/<name>.acs and pack.acsl
python3 emoji.py --lottie /tmp/emoji    # also the Lottie JSON
cd fit && TELEGRAM_TGS=~/telegram python3 tgrigs.py   # remake emoji-anim/ from Telegram's files
```

### Checks

- **Matches the reference renderer:** `acs.js` drew every frame of every sticker in Chromium. Against lottie-web drawing the same animation from Lottie JSON, the mean difference is 0.01–0.06 out of 255, and the worst frame is 0.22 (anti-aliasing).
- **Seamless loops:** for every sticker, the jump from the last frame back to the loop start is no bigger than an ordinary frame-to-frame step.
- **Stays in frame:** every sticker stays inside the 512 px frame, apart from props that enter or leave it (the falling sunglasses, the confetti).
- **Fast:** each sticker decodes in about 3 ms.

The emoji were checked the same way:

- **Matches the reference renderer:** against lottie-web, the mean difference is 0.11–0.49 out of 255 and the worst frame 0.6.
- **Seamless loops:** the step from each emoji's last frame back to its first is smaller than an ordinary frame step.
- **Stays in frame:** nothing touches the frame's edge except where Telegram's own animation goes there: 😡's steam rising off the top, 🎉's ribbons bursting out, one frame of a 🔥 tongue.
- **Android too:** `Acs.kt` on the JVM draws every emoji within 0.7 out of 255 of `acs.js`.

The Android player was also checked here:

- **It compiles in the app:** `./gradlew :app:compileDebugKotlin`.
- **Its decoder and renderer match too:** `Acs.kt`, run on the JVM and drawing through Java2D, draws every owl sticker within 0.3 out of 255 of `acs.js` (median 0.22). It decodes a sticker in about 2 ms.
- **On the Telegram files too:** `Acs.kt` draws all of them within 1.2 out of 255 of `acs.js` (median 0.25).

## Players

- **Web:** `acs.js`, with no dependencies.

  ```js
  const lib = await AcsLibrary.load(await (await fetch('pack.acsl')).arrayBuffer());
  const sticker = await AcsSticker.load(await (await fetch('love.acs')).arrayBuffer(), lib);
  new AcsPlayer(canvas, sticker).play();
  ```

- **Android:** `app/src/main/java/com/alline/chat/sticker/`.
  - **`Acs.kt`:** the decoder and renderer, in plain Kotlin.
  - **`AcsAndroid.kt`:** draws with `android.graphics`.
  - **Composable:** `AcsStickerImage(sticker, modifier, playing)`. A sticker that is not playing shows its expression.

  ```kotlin
  val lib = AcsLibrary.decode(context.assets.open("stickers/owl/pack.acsl").readBytes())
  val sticker = AcsSticker.decode(context.assets.open("stickers/owl/love.acs").readBytes(), lib)
  AcsStickerImage(sticker, Modifier.size(160.dp))
  ```

Alline has no sticker picker or sticker message type yet. Those would be needed to send stickers in chats, and the app would ship or download a pack's `.acsl` once.
