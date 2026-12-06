# Fitting the emoji art to Apple's images, and moving it as Telegram does

These tools drew `../emoji-art/`: each emoji traced from Apple's 160 px image into bezier shapes, with every shape's colours fitted to Apple's pixels. They also made `../emoji-anim/`: ten of those drawings moving exactly as Telegram's animated emoji move. They are kept so the art can be refitted, an emoji added or its motion remade.

Neither Apple's images nor Telegram's animations are in the repository:

- put Apple's images in `apple/` (or point `APPLE_EMOJI` at them), named as Emojipedia names them, e.g. `face-with-tears-of-joy_1f602.png`;
- put Telegram's animated emoji in `telegram/` (or point `TELEGRAM_TGS` at them) as Lottie JSON (a `.tgs` file is gzipped Lottie), named `sob.json`, `thumbs.json`, `cool.json`, `joy.json`, `angry.json`, `fire.json`, `party.json`, `wave.json`, `heart.json` and `love.json`.

Results go to `work/` (or `FIT_WORK`).

Needs Python 3 with numpy, scipy, matplotlib, contourpy, Pillow and skia-python.

## How a drawing is fitted

- **Segment.** Each feature is found by its colour (brown features, white teeth, blue tears, red hearts, black glasses, skin, gold, purple...). Hands are split at their creases, or into palm and fingers by an opening too wide for a finger.
- **Trace.** Each region's outline becomes a closed bezier path with a fixed number of anchors, sharp only at real corners (a tear's tip, a mouth's corners, a flame's tips).
- **Paint.** A part is drawn as Apple draws it (`parts.py`):
  - its outline filled with its edge colour;
  - an inset of the outline, deeper on one side like an inner shadow, filled with its own gradient that meets the edge colour without a seam;
  - the pale light below a feature and the faint shade above it (the outline moved down and up, under it);
  - soft highlights inside it.
- **Solve.** For any placement of those layers, every colour is solved exactly by bounded linear least squares, since the image is linear in the colours. Placement is searched on top of that: inset depths, gradient angles and centres, offsets and the outline's own anchors.
- **Hearts.** Every heart is one model fitted on ❤️ (`hearts.py`, `heart-model.json`), moved, turned and scaled onto 😍's eyes and 😘's kiss.
- **Parts that move apart are fitted apart.** Where Apple joins two features that Telegram moves separately, they are split before fitting: 😡's brows from its eyes, and the thin dark line down each of 😭's streams from its eye (the line becomes part of the stream).

## How a drawing moves as Telegram's

Telegram's animated emoji are rigs: layers parented to each other, each with keyed transforms, and shapes whose paths change between keys. `tgeval.py` evaluates such a file on any frame: every shape's outline in canvas space, its paint and its opacity, with precomps expanded into plain layers (it draws Telegram's emoji within 1 out of 255 of lottie-web). `tgrig.py` builds a sticker on Telegram's rig, keeping every layer, parent, transform key and ease as they are, and drawing Apple's parts on it:

- **Place.** The whole drawing is put where Telegram's is (a face's disc on Telegram's disc), then each part is fitted onto the Telegram feature it stands for, at a frame where they look alike: moved and sized onto its box, or set upright in the layer's own space (each of 🎉's confetti on its cube).
- **Move.** A part is drawn in its Telegram layer's own space, inside the same groups, so every transform Telegram keys moves it too.
- **Warp.** Where Telegram's shapes change, a moving-least-squares map (affine, Schaefer et al. 2006) built on points along Telegram's paths carries every anchor and handle of Apple's part from where Telegram's shape was at rest to where it is on each frame. The map is linear in Telegram's path points, so where Telegram keys all of a feature's paths together, Apple's part is keyed at the same frames with the same eases and moves exactly as Telegram's does between them; elsewhere it is keyed where a frame-by-frame track needs it, each stretch between keys following the ease that fits it best. Each layer's gradients follow the affine map that best fits its own warp, and each gradient is first flattened beyond the range its shape shows at rest, so a shape warped past its old outline shows its edge colour.
- **Recolour.** Where Telegram's colours change (😡 flushing), Apple's stops follow the change Telegram's colours make.
- **Redraw.** Details Telegram adds are copied with all their keys and drawn in Apple's colours on Apple's parts: 😭's water and the light running down its streams, 😡's steam, 😎's sparkle, 🎉's ribbons, 👋's motion lines, the edge of ❤️'s far lobe. 🔥's flames change shape too much to warp, so its flames are Telegram's shapes painted with Apple's gradients, and every tongue that breaks off is Apple's tongue.

`tgrigs.py` holds one recipe per emoji and writes `../emoji-anim/<name>.json.gz`.

## Steps

```
python3 fit_disc.py work/disc-yellow.png work/face-layers.pkl 0.6,0.25,0 neutral-face slightly-smiling-face face-with-open-mouth expressionless-face
python3 fit_disc.py work/disc-red.png work/disc-red.pkl 0.5,0,0 pouting-face
python3 fitface.py face-with-tears-of-joy           # and each face: work/art/<name>.pkl, work/fit-<name>-big.png
python3 fit_hearteyes.py smiling-face-with-heart-eyes    # Apple's heart onto the heart eyes (and face-blowing-a-kiss)
python3 fithand.py waving-hand                      # also thumbs-up, fire, party-popper
python3 export_art.py face-with-tears-of-joy joy    # -> ../emoji-art/joy.json; red-heart exports the heart model
python3 fitface.py beaming-face-with-smiling-eyes   # 😁's grin, for 😎
python3 export_art.py beaming-face-with-smiling-eyes beaming
python3 tgrigs.py                                   # -> ../emoji-anim/<name>.json.gz from Telegram's animations
```

`fit-<name>-big.png` shows Apple's image beside the fit.
