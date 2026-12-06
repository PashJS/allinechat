# Visual system: one continuous camera

The first cut of this film was built as sections: numbered titles over a
diagram, then a hard cut to the next one. It read as a slide deck. This
version is **one unbroken shot through a 3D space**. Nothing cuts. The camera
flies from one moment of the story to the next, and the things the film
talks about (keys, envelopes, devices, the server) physically move between
places.

## The world

A dark void (`#050507`) with a faint perspective floor grid and about 500
drifting ciphertext glyphs at different depths, fogged with distance. They
give parallax, so even a slow drift feels like movement.

| Object | Where it lives | How it's drawn |
|---|---|---|
| **Your phone** | The origin, turning slightly | Wireframe with depth (front and back faces, edges), with its screen rebuilt: the chat with *casey*, the bubbles, then the approval dialog from `DeviceScreens.kt` |
| **Alline server** | Far up and to the right, deep in the space | A wireframe rack with slot lines and blinking accent LEDs; brighter when something arrives |
| **Her phone, her laptop** | Far left | Wireframes, which appear when the key is sealed for them |
| **New device** | Right of your phone | A browser window showing *Approve this device · 418 209* |
| **Keys** | Wherever the story needs them | Glowing key glyphs that spin in 3D; accent blue = private or message key, white = public key |
| **Envelopes** | On the phone, then in flight | Cards showing the real `[E2E2]` envelope text |
| **Seals** | Around each delivered key | Accent wireframe cubes that draw themselves edge by edge |
| **Light paths** | Between everything | Bézier curves with a travelling head and a fading tail |

## The camera

A Catmull-Rom path through 21 keyframes (`scene.html` → `CK`), with a slow
handheld drift on top, so no frame is ever still.

- **Holds** push in or orbit slowly.
- **Whips**, at every story beat, are fast eased moves, 0.8–1.0 s, landing on
  the downbeat.
- **Motion blur**: a 180° shutter, sub-sampled 5–16 times per frame when the
  camera moves fast, so whips smear instead of stepping.
- **Bloom**: glowing strokes are drawn a second time into a quarter-size
  layer, blurred and added back.

## Type

- **Titles**: Inter 700, 80 px, left at x 72 in the top third. Letters
  decrypt in, the line rises 34 px out of a 12 px blur while its tracking
  tightens, and it leaves with a blur as the camera whips away.
- **Tags**: small labels attached to 3D objects (JetBrains Mono 25–27 px), with
  a dot on the object and a leader line. They move with the object and decrypt
  in: `RSA-2048`, `AES-256-GCM`, `dev-a1f39c · her phone`,
  `keys held: 0`, and so on.

## Colour

Black, white lines, and one accent, `#3A97FF`, for anything that is a key or
sealed. Red (`#FF453A`) appears only on the *IF OUR DATABASE LEAKED* sheet.

## Safe area

Titles sit at y 300–470. The action is framed between y 520 and y 1480, and
tags keep inside x 60–1010. Nothing important sits under TikTok's caption.
