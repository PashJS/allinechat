# ACS: the Alline Chat Sticker format, version 1

ACS stores animated vector stickers. It is the Alline counterpart of Telegram's TGS, which is gzipped Lottie JSON. ACS keeps the same drawing model (bezier shapes, solid and gradient paint, nested transforms, trim paths, eased keyframes) but writes it as compact binary.

| | TGS (gzipped Lottie JSON) | ACS |
|---|---|---|
| **Numbers** | Decimal text | Fixed point in varints, usually 1–2 bytes each |
| **Easing** | A JSON object of bezier handles on every key | One byte naming a preset, or 6 bytes for a custom curve |
| **Shapes that change** | The whole path again at every key | Two shapes and one blend weight per key |
| **Repeated shapes and tracks** | Written out every time | Stored once and referenced |
| **A pack** | Every sticker repeats the character's drawing | The drawing ships once in a pack library |
| **Ending** | Loops from frame 0, so stickers drift back to their first pose | An intro that plays once, then a loop that holds the sticker's expression |
| **Parsing** | A JSON parser and a large object tree | One pass over a byte array |

Sizes:

- **The Alline owl pack** (12 stickers at 512×512, 60 fps, 3 s): 20 KB as ACS, library included, against 65 KB for the same animations as gzipped Lottie (3.2× smaller). Per sticker: 1.1–3.2 KB inside the pack, or 2.1–4.2 KB fully standalone, against 4.3–8.9 KB as gzipped Lottie.
- **Telegram's own animations**: of the 121 `.tgs` files in Telegram Desktop's resources, 106 convert exactly. Those are 2.4× smaller as ACS than as `.tgs` (1.24 MB → 0.51 MB), and the median file is 2.6× smaller. The other 15 use masks, track mattes, merge modes other than plain merge, expressions or time remapping (see [Not in version 1](#not-in-version-1)).

## Files

| File | What it holds |
|---|---|
| `name.acs` | One sticker. It either stands alone or refers to a pack library. |
| `pack.acsl` | A pack library: the shapes and paints that the pack's stickers share. |

## Primitive encodings

| Name | Encoding |
|---|---|
| `u8`, `u16`, `u32` | Unsigned integers; `u16` and `u32` are little-endian |
| `uv` | Unsigned LEB128 varint: 7 bits per byte, low bits first, high bit set on every byte except the last |
| `sv` | Signed varint: zigzag-mapped (`0, -1, 1, -2, 2…` → `0, 1, 2, 3, 4…`), then `uv` |

**Fixed point.** A value is stored as `round(value × scale)`. The scale depends on what the value is:

| Quantity | Scale | Resolution |
|---|---|---|
| Coordinates (positions, anchors, path points, gradient points, ellipses, stroke widths, dash lengths, clip rectangles) | 16 | 1/16 px |
| Scale | 10 | 0.1 % |
| Rotation, trim offset | 10 | 0.1° |
| Opacity, trim start and end | 10 | 0.1 % |
| Blend weight | 1000 | 0.001 |
| Miter limit | 10 | 0.1 |
| Gradient stop position and alpha | 255 | stored as `u8` |

## Sticker (`.acs`)

```
header  'A' 'C' 'S'          magic
        u8   version          1
        u8   flags            bit 0: the body is raw-deflate compressed
                              bit 1: the sticker uses a pack library
        u8   fps
        u16  frames           total frame count
        u16  loop             first frame of the loop (equal to frames: no loop, hold the last frame)
        u16  width, u16 height
        u32  library id       only when flags bit 1 is set
body    (deflated when flags bit 0 is set)
        paint table, path table      local entries
        uv   track count, tracks
        node                         the root node
```

**Index spaces with a library.** When a sticker uses a library, the library's paints come first in the paint index space and the sticker's local paints follow. Paths work the same way. So a sticker leaves its pack by putting the library's tables in front of its own and clearing flags bit 1; tools that do this also drop the entries it never uses.

**Library id.** The id is the FNV-1a 32-bit hash of the library's uncompressed body. A player must refuse to draw a sticker whose library id does not match the library it was given.

**The loop lives in the header.** Changing where a sticker's loop starts means rewriting bytes 8 and 9 and nothing else.

## Pack library (`.acsl`)

```
'A' 'C' 'L', u8 version (1), u8 flags (bit 0: deflated)
body: paint table, path table
```

## Paints

```
paint table: uv count, then each paint
paint: u8 type
  0 solid:      u8 r, u8 g, u8 b
  1 linear,
  2 radial:     sv x0, sv y0, sv x1, sv y1          start and end; radial: centre and a point on the edge
                stops
stops:          u8 n, then n × (u8 position, u8 r, u8 g, u8 b)     colour stops
                u8 m, then m × (u8 position, u8 alpha)             opacity stops (none means opaque)
```

Colour stops and opacity stops are interpolated separately and combined.

## Paths

```
path table: uv count, then each path
path: u8 closed, uv n
      n points: the first as (sv x, sv y), the rest as (sv dx, sv dy) from the previous point
      n × (sv in-x, sv in-y, sv out-x, sv out-y)    tangents, relative to their point
```

Segment *k* runs from point *k* to point *k+1* as a cubic bezier with these control points:

- **First control point:** point *k* plus its out tangent.
- **Second control point:** point *k+1* plus its in tangent.

A closed path adds the segment from the last point back to the first.

Paths are stored relative to an origin, and a geometry places them with an offset. Shapes that are identical apart from their position are therefore stored once.

## Tracks

A track is a keyframed value.

```
track: u8 kind, [u8 values per key: kind 9 only], uv n
       key 0:      uv frame, values
       key 1..n-1: ease, uv frame delta, values as deltas from the previous key
                   kind 10 only: then sv out-x, sv out-y, sv in-x, sv in-y   the handles of the stretch ending at this key
```

| kind | values | scale | used for |
|---|---|---|---|
| 1 | 2 | 16 | position, anchor, gradient points |
| 2 | 2 | 10 | scale (%) |
| 3 | 1 | 10 | rotation and trim offset (degrees, clockwise) |
| 4 | 1 | 10 | opacity, trim start and end (%) |
| 5 | 1 | 1000 | blend weight |
| 6 | 1 | – | path index (each value is a `uv`, not a delta) |
| 7 | 3 | 1 | colour: r, g, b from 0 to 255 |
| 8 | 1 | 16 | stroke width |
| 9 | as stated | 255 | gradient stops: n × (position, r, g, b), then m × (position, alpha), all 0–1 |
| 10 | 2 | 16 | position that moves along curves |

Each `ease` byte shapes the segment from the previous key to this one. In this section, `(x1, y1, x2, y2)` are the inner control points of a cubic bezier from (0, 0) to (1, 1). The x axis is time through the segment and the y axis is progress.

| id | ease |
|---|---|
| 0 | linear |
| 1 | hold (the value jumps at the next key) |
| 2 | (0.42, 0, 0.58, 1) |
| 3 | (0.18, 0.7, 0.35, 1) |
| 4 | (0.65, 0, 0.85, 0.5) |
| 5 | (0.3, 0.3, 0.25, 1) |
| 6 | (0.2, 0.6, 0.4, 1) |
| 7 | (0.6, 0, 0.8, 0.4) |
| 8 | (0.37, 0, 0.63, 1) |
| 255 | custom: `u8 x1×255, sv y1×200, u8 x2×255, sv y2×200` |

**Evaluating a track.**

- Before its first key, a track holds that key's value; from its last key on, it holds the last key's value.
- At a key's own frame the track has that key's value, also after a hold.
- Between keys *a* and *b*:
  1. Take `u = (f − t_a) / (t_b − t_a)`.
  2. Solve the ease curve for `x(s) = u`, and set `p = y(s)`.
  3. The value is `v_a + (v_b − v_a) · p`.
- A kind-6 track blends the two key paths point by point with `p`. When the two paths have different point counts, it shows the first.
- A kind-10 stretch whose four handle values are not all zero moves along the cubic bezier from `v_a` through `v_a + out` and `v_b + in` to `v_b`. The point is a fraction `p` of the curve's **length** along it, clamped to the curve, as After Effects moves layers along motion paths. A stretch with zero handles is a straight move, as in kind 1.

## Nodes

```
node: u8 tag
  1 group: u8 present, u8 animated, transform parts, uv child count, children
  2 shape: uv geometry count, geometries, uv paint count, paint uses
```

### Group transform

The parts appear in this order, each only when its bit is set in `present`:

| bit | part | rest value |
|---|---|---|
| 1 | anchor | (0, 0) |
| 2 | position | (0, 0) |
| 4 | scale | (100, 100) |
| 8 | rotation | 0 |
| 16 | opacity | 100 |
| 32 | clip: `sv x, sv y, sv width, sv height`, never animated | none |

A part whose bit is also set in `animated` is stored as `uv track index`. Otherwise it is stored as its static values (`sv`, in its fixed-point scale).

The group's matrix is `parent × T(position) × R(rotation) × S(scale / 100) × T(−anchor)`. Rotation is clockwise on screen, where y points down. The group's opacity multiplies into everything below it. A clip rectangle is in the group's own coordinates, after its matrix: nothing the group's children draw shows outside it. A precomposition in Lottie becomes a clipped group.

### Geometries

All the geometries of a shape add up to one path in the group's coordinates.

```
0 path:         uv path index, sv dx, sv dy                     the stored path, offset
1 ellipse:      sv cx, sv cy, sv width, sv height
2 blend:        uv path a, uv path b, sv dx, sv dy, uv track    a + w·(b − a), point by point; w from a kind-5 track
3 keyed:        uv track, sv dx, sv dy                          a kind-6 track of paths
4 transformed:  u8 present, u8 animated, parts, uv count, geometries
5 trimmed:      u8 mode, u8 present, u8 animated, parts, uv count, geometries
```

**Ellipse.** An ellipse is four cubic arcs, clockwise from its top point, with handles 0.5519 of the radius long, as Lottie draws it. Trims start from that top point.

**Transformed.** The inner geometries are moved by their own matrix, made from the parts of a group transform (bits 1–8, no opacity or clip). This is how one fill or stroke paints shapes that sit in differently moving subgroups.

**Trimmed.** The inner geometries are cut to a part of their length, like After Effects' Trim Paths. Its parts:

| bit | part | kind | rest value |
|---|---|---|---|
| 1 | start (%) | 4 | 0 |
| 2 | end (%) | 4 | 100 |
| 4 | offset (degrees) | 3 | 0 |

The cut, as lottie-web makes it:

1. `o = (offset mod 360) / 360`, made positive. `s = clamp(start / 100, 0, 1) + o` and `e = clamp(end / 100, 0, 1) + o`; swap them if `s > e`. Round both to 4 decimals.
2. If `s = e`, nothing remains. If `s = 0` and `e = 1`, everything does.
3. Mode 1 trims each inner geometry on its own; mode 2 trims all of them as one run, end to end. Within a run, the contours are measured by length and kept from `s` to `e` of the total.
4. When `e > 1` the kept part wraps past the end and continues from the start. If the run's last contour is closed, the two pieces join into one stroke.
5. A closed contour that is kept whole stays closed; every cut piece is open.

### Paint uses

Paint uses are drawn in order, so the first one ends up at the bottom.

```
u8 flags    bit 0: stroke (else fill)
            bit 1: opacity is a track
            bit 2: even-odd fill (else non-zero)
            bit 3: the paint is an animated colour
            bit 4: the stroke width is a track
            bit 5: the paint is an animated gradient
            bit 6: the stroke is dashed
paint       bit 3: uv track index (kind 7)
            bit 5: gradient (below)
            else:  uv paint index
opacity     uv track index, or uv opacity × 10
stroke:     uv track index (kind 8) when bit 4, else uv width × 16
            u8 cap | join << 4      cap: 0 butt, 1 round, 2 square; join: 0 miter, 1 round, 2 bevel
            uv miter limit × 10     only when join is miter
            bit 6: uv count, count × uv length × 16, sv offset × 16        dash and gap lengths, in turn
gradient:   u8 type (1 linear, 2 radial), u8 animated (bit 1 start, bit 2 end, bit 4 stops)
            start, end: uv track index (kind 1), or sv x, sv y
            stops: u8 n, uv track index (kind 9 with 4n + 2m values), or stops as in the paint table
```

A gradient's coordinates are in the same space as the shape it paints. The alpha of a paint use is the product of:

- the group opacities above it,
- the paint use's own opacity,
- the gradient's opacity stops, where it has them.

## Drawing and playback

- **Order:** children draw in order, first child at the bottom. The root node draws with the identity matrix, scaled from `width × height` to the target size.
- **Showing a sticker:** play from frame 0 at `fps`, and play every frame once. After the last frame, keep playing from `loop` to `frames` over and over. A still sticker (a preview, or one that is not playing) shows its last frame. So a sticker always rests on its expression, never on its first pose.
- **Fractional frames are valid.** A 120 Hz screen can draw between keys.
- **Rendering intent:** the format is lossless with respect to its own fixed point. Two players draw the same frame up to anti-aliasing.

## Converting Lottie and TGS

`acs-encoder.js` converts Lottie JSON and Telegram `.tgs` files (`acs-cli.js` and ACS Studio run it):

- **Layers:** shape, null, solid and precomp layers; parenting (a parent moves its children but does not fade them); in and out points; start times of precomps.
- **Shapes:** groups, paths, ellipses, rectangles, stars and polygons; solid and gradient fills and strokes, with animated colours, widths and gradients; dashes; trim paths; merge paths in plain "merge" mode, which lottie-web also draws as a plain merge.
- **Keyframes:** eased, held and curved; keys between frames, and per-axis eases, are cut into exact keys on whole frames.
- **Old files:** bodymovin files older than 4.4.18 are brought up to date the way lottie-web does when it loads them.

It was checked against lottie-web on the 106 Telegram files above. Averaged over its pixels, every converted frame is within 1.7 out of 255 of lottie-web's own rendering (anti-aliasing); the median file differs by 0.12.

## Not in version 1

The following are not supported:

- images and text
- masks and track mattes
- expressions
- time remapping and time stretching
- repeaters, round corners, pucker and bloat, zig zag, offset paths and twist
- merge paths in add, subtract, intersect or exclude modes
- animated dashes, skew, auto-orient and 3D
- layer effects and blend modes (lottie-web ignores most of these too)

An encoder must reject input that uses any of them instead of dropping it silently. `acs-encoder.js` refuses such a file and names what it uses; with `lenient` it converts the rest and lists what it left out.

## Implementations

| | |
|---|---|
| `acs-encoder.js` | **Encoder for any Lottie or TGS**, pack builder, and a decoder back to its own structure, for re-saving a sticker on its own or into a new pack. Browsers and Node. |
| `acs-cli.js` | **Command line:** `convert`, `pack`, `unpack`, `info`. |
| `studio/acs-studio.html` | **ACS Studio:** the same in one offline HTML file. |
| `acs.py` | **The owl's encoder** (the Lottie subset `owl.py` writes; byte for byte what `acs-encoder.js` writes on it) and a decoder that reads every ACS file. |
| `acs.js` | **Web player:** Canvas 2D, no dependencies. |
| `app/src/main/java/com/alline/chat/sticker/` | **Android player:** the decoder and renderer in plain Kotlin (`Acs.kt`), drawn with `android.graphics` and shown with the `AcsStickerImage` composable (`AcsAndroid.kt`). |
