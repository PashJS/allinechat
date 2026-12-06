# Alline doodle chat wallpaper

A dense, detailed line-art pattern for the chat background, in the spirit of
Telegram's doodle wallpapers but drawn from scratch. There are 70 main
doodles, each with its own small details:

- a cat with stripes and whiskers
- a burger with sesame seeds, lettuce and dripping cheese
- a camera with lens rings and a textured grip
- a lighthouse with hatched bands and light beams
- a donut with icing and sprinkles

Between them sit 15 mid-size doodles (hearts, notes, paws, bolts, flowers)
and 8 tiny ones (dots, stars, plus signs, squiggles). `out/sheet.png` shows
them all with their names.

| File | What it is |
|---|---|
| `out/tile.png` | The tile, 1600×1600. White lines on transparent, so the app can tint it any colour |
| `out/tile-light.png` | The same tile in navy (`#33558A`) lines, for light pages |
| `out/tile.svg` | The same tile as a vector |
| `out/sheet.png` | Every doodle, labelled |
| `out/preview-gradient.png` | On a blue-to-violet gradient, navy lines at 20% |
| `out/preview-navy.png` | On a deep navy gradient, blue-grey lines at 17% |
| `out/preview-black.png` | On Alline's dark background (#000), white lines at 13% |
| `out/preview-light.png` | On light blue (#DCE8FB), navy lines at 17% |

The tile repeats with no seams:

- **Placement** is Poisson-disk sampling on a torus: big doodles first, then mid-size and tiny ones in the gaps.
- **Wobble:** the hand-drawn look comes from stitched noise, so it matches across the edges too.
- **Spacing:** the same doodle never appears twice within 560 px.

## Using it in the app

Repeat `tile.png` across the chat background at its full size (1600 px).
Tint it and keep it faint:

| Theme | Background | Line colour | Opacity |
|---|---|---|---|
| Gradient | `#B8E0FF` → `#8FB6FA` → `#A99BF5` | `#1D2F6E` | 0.20 |
| Navy | `#16202E` → `#0D131C` | `#A9BEDD` | 0.17 |
| Dark | `#000000` | `#FFFFFF` | 0.13 |
| Light | `#DCE8FB` | `#33558A` | 0.17 |

The Android app draws it as the default chat background (`ChatPattern.kt`,
the tile shipped as `res/drawable-nodpi/chat_pattern.png` and tinted, one tile
600 dp across): white lines at 0.13 on black in the dark theme, `#33558A` at
0.17 on white in the light one.

## Remaking it

```
python3 make_doodles.py [outdir]
```

This needs node with Playwright (Chromium) on `NODE_PATH`. The seed is fixed
(7), so the output is the same every time.

- **Doodles:** they live in `doodles.py`, each drawn as SVG in a 100×100 box. The helpers there draw the repeated detail: hatching clipped to a shape, rays, spirals, sprinkles and seeds.
- **Density:** `PASSES` in `make_doodles.py` sets the sizes and spacing.
- **Line weight:** set by `STROKE`.

These files were rendered in the Higgsfield sandbox and are in the
Higgsfield media library:

| File | Link |
|---|---|
| tile | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/6939762e-8e82-44a7-8a7a-7677775f3171.png |
| sheet | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/062cf6e1-e45e-4d40-a26b-2a2d46462a67.png |
| gradient preview | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/01f2c14d-8602-48b9-8894-7cfe2aac05f6.png |
| navy preview | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/0c787025-f81d-4fa9-bf8b-4ce0dc880a09.png |
| dark preview | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/5662943c-8507-43db-a490-598c894c81e7.png |
| light preview | https://d2ol7oe51mr4n9.cloudfront.net/user_3JeFDrexmENG0RyX42AxSv2Mdgl/77d2920b-7e0f-4f84-b036-b100cbc01101.png |
