# Liquid Glass engine (`:liquidglass`)

Our own iOS 26-style glass for Jetpack Compose, with no dependency on Kyant's `backdrop`.
It is tried out in **`liquid_preview.apk`** (`:liquidpreview`), next to the Kyant glass
`:app` ships today. `:app` does not use it yet.

## Build and install

```
./gradlew :liquidpreview:assembleRelease      # liquidpreview/build/outputs/apk/release/liquid_preview.apk
adb install -r liquidpreview/build/outputs/apk/release/liquid_preview.apk
./gradlew :liquidglass:testDebugUnitTest      # shape maths
python3 design/liquidglass/render.py          # renders the shader offline with Skia
python3 design/liquidglass/parity.py <dir>    # ours against Kyant's, from Paparazzi shots
```

The release APK is signed with the debug key so it sideloads without setup.

## What the preview app shows

| Screen | What to try |
|---|---|
| Gallery | Buttons, search field, a glass card with toggles and a slider, a toolbar. Press a button: it swells with a bounce and the whole of it lights up from inside, most round the finger; the light never leaves the glass, however far the finger goes. Drag it: it leans after the finger and stretches along the drag, harder and harder the further it goes, keeping its shape: round buttons turn oval; pills and bars (the search field, the toolbar) dragged down turn oval as a round button of their thickness, and dragged along hardly get any wider. Let go and it all snaps back like jelly. The switches and the slider are Kyant's, moving and looking as his: hold a knob and it grows into a clear drop of glass seeing the track through his lens; drag it and it squashes with its speed. Drag a switch's knob across the middle: it ticks (the switch is the only glass with haptics). |
| Merge | Drag the three shapes into each other: they melt together and pull apart. "Open sheet" shows the floating sheet. |
| `⋯` (Gallery and Merge, top right) | iOS 26's menu (below). |
| Light | Tilt the phone: highlights slide round the edges. Turn the sensor off to set the angle by hand. |
| Chat | Alline's chat screen: header pill, call buttons sharing one capsule, composer whose send button grows out of the field. The header and the composer's field are bars too: drag them. |

- **The `⋯` menu**, as iOS 26's (`UIMenu` from a bar button):
  - It opens the moment a finger lands on the button, moving as Apple's does, measured frame
    by frame from Apple's own footage (below). The button lights up white and its symbol is
    gone within a frame or two; its glass pops off as a white drop and flies to the menu's
    place (the menu covers the button: corner on corner, opening upwards near the bottom of
    the screen), inflating as it goes, round while small, its corners settling only as it
    fills out. It widens about 6 % past its width and back, grows in height without
    overshoot, and its place flies about a quarter past and bobs back before settling
    (about 0.9 s in all, most of it in the first 0.3 s). The white clears as it reaches its
    width; the rows show through it from three quarters of the way, magnified (1.3×) and
    blurred by the thick glass, and settle into focus, riding the glass's edge nearest the
    button. The glass thickens as it grows (deeper shadow, stronger lens, more frost).
  - Keep the finger down and slide: a highlight glides from row to row after it (about a
    tenth of a second, never past), with a light tick on each new row; let go on a row to
    pick it. Let go at once instead and the menu stays open to be tapped. Dragged past the
    menu's edge, the glass stretches after the finger like jelly (its near edge follows,
    its far edge a quarter as far, at most 28 dp), and springs back with one soft wobble.
  - Rows as Apple's: symbol leading, label, a subtitle line (the current sort), a chevron
    for a submenu, a red Delete; the quick actions side by side on top; thin lines between
    sections.
  - "Sort By" or "View Options" open a submenu: a card grows out of its row over the menu,
    which recedes and dims behind it (also by resting on the row for a moment while
    dragging, as iOS does). The row becomes the card's header in place (the same words,
    turning bold, its chevron turning down) while the rest of the card unrolls below it;
    tap the header, or the menu around the card, to go back: the card rolls back up into
    its row. Checkmarks show the current choice.
  - Picking a command closes the menu back into its button: the rows magnify, blur and go
    first; the glass shrinks back towards the button, whitening as it goes, and falls in
    as a white drop about 0.3 s later; the button takes the drop as it is (its size, place
    and light) and settles into itself with a little splash. So do a touch anywhere else
    and Back (Back closes a submenu first; closing from a submenu takes it along).
    What the command changed (a new sort, Pin turning to Unpin) shows once the menu has
    closed, not while it is shrinking.
- **Ours / Kyant** (top right) swaps the whole screen to the Kyant components with `:app`'s values.
- **Settings** (sliders icon): background (including a photo from your gallery), tilt,
  frame-time meter, minimised tab bar, Reduce Transparency / Motion / Increase Contrast, the
  drawing path (Android 12 and 11- fallbacks on any phone), live sliders for every
  regular-glass value, and the tab bar's tint.
- **Frame meter** (top left): per-frame cost from FrameMetrics over the last 90 frames: the
  average and worst total, how many missed the display's budget, then where the time went
  (UI thread, sync, command issue, and GPU on Android 12+). A screenshot of it while
  flicking the tab bar's indicator is how lag gets measured.
- The tab bar is built as Kyant's `LiquidBottomTabs`, layer for layer: the bar (his lens and
  frost, under a fainter container colour than his 40 %: 16 %, adjustable), a hidden 56 dp
  copy with its own lens and accent icons, and the indicator looking through the page and
  that copy. Drag the indicator: it follows smoothly, the bar grows and leans, and the
  indicator becomes a clear lens, deeper than Kyant's (20 dp across a 12 dp rim) with more of
  his chromatic aberration at its ends; it squashes a little with its speed (never past
  1.6 tabs wide) and swings once when it stops. Tap a tab, or let go between two: it glides over (about 0.4 s) and
  settles with one small overshoot. The bar, switches and sliders don't stretch after the
  finger.

## How it works

- `Modifier.glassSource(backdrop)` records what glass can see into a `GraphicsLayer`.
- One piece of glass is drawn as Kyant's backdrop library draws it (what `:app` ships), so the
  two can be compared pixel by pixel, unscaled and then scaled about its middle as a whole
  (his `layerBlock`: presses, squash and stretch scale the rim and lens too):
  - **shadow**: the outline filled black, blurred (24 dp), moved down a sixth of that
    (4 dp) and cut out of the glass, as his.
  - **body** (`GlassShader.kt`): the part of the backdrop behind the glass, recorded with a
    margin through the inverse of the glass's scale (so it lines up again once scaled),
    blurred, then bent at the edge exactly as his lens: a quarter-circle profile pulling the
    background inwards, so the rim magnifies what's under it, with his chromatic aberration
    towards the corners, his vibrancy, the tint and his inner shadow. Recorded again only
    when the glass's shape, style, tint, scale or place changes; otherwise the GPU reuses
    its last result until the backdrop itself changes (a scroll). Skipped entirely when it
    would look exactly like the backdrop (a switch knob at rest).
  - **touch light**: his interactive highlight while a finger is on the glass, made to
    light all of it: 12 % white added all over (his is 8 %), 15 % more round the finger,
    reaching 1.5 times the glass's length (his reaches 1.5 times its thickness), so a long
    bar lights up nearly evenly to its far end. The light's centre is kept inside the glass's middle, so
    dragging a finger off a button never takes the light away.
    `GlassState.glowRadius` can set its reach instead, and `GlassState.whiten` lights glass
    white from within (its tint taken towards white), as Liquid Glass flares when it morphs.
  - **highlight**: Apple's specular rim, as his: a thin stroke round the outline (0.5 dp,
    blurred by half of it), white added at half strength, brightest where the edge faces the
    light, in two opposite lobes. The light's angle follows the device tilt (`TiltLight.kt`,
    published at most 15 times a second and only when it turns by more than a degree).
  - Boxes can also be resized with their corners kept round (a menu growing out of its
    button): `GlassState.resizeX/Y`, unlike the layer scale `scaleX/Y`.
- Shapes melting together (`GlassContainer`, up to 8) are distance fields (rounded
  rectangles with Apple's continuous corners, capsules), drawn with the same shadow, body,
  rim light and touch light worked out from the field. The shaders are compiled once and
  shared by all glass.
- Adaptive tint: what's on screen over the backdrop is copied at 1/16 scale about 4 times a
  second with PixelCopy, off the main thread (Android 8+); each piece eases its tint and flips
  its symbol colour with hysteresis when its own patch changes (`GlassState.tone`,
  `darkContent`). A window copy is a GPU read-back, so it waits until nothing on screen has
  moved for 0.4 s: not while a list scrolls, a sheet slides or any glass is redrawn.
- Animated controls (switch and slider knobs, the tab bar's lens, menus, sheets) move their
  glass from animation callbacks and the draw phase; nothing recomposes while they move.
- Older phones: Android 12 gets blur + vibrancy clipped to the shape with a drawn rim and
  shadow; Android 11 and older a frosted fill. If a phone's AGSL compiler rejected the shaders,
  glass falls back to the Android 12 path and logs `LiquidGlass`.
- Motion: everything that follows a finger is stepped once per display frame from the frame
  clock (`GlassPhysics.kt`): one loop per moving piece of glass, springs integrated by hand,
  so the motion is as smooth at 120 Hz as at 60 and nothing recomposes. A loop's first step
  takes the display's own frame time, so starting never jumps.
  - `GlassPress` (buttons, toolbar, fields, chat header; the tab bar's grow and lean):
    Kyant's bouncy press. Dragged, glass leans a twentieth of the drag at first, easing off
    (tanh), and stretches along the drag as a layer scale, each side gaining 4 dp for a drag
    of its own length, then ever less for each length more (logarithmically): it never
    stops, but resists more and more, and it keeps its shape as a round button does. A
    circle turns oval exactly as Kyant's; a pill or bar dragged across turns oval as a
    circle of its thickness, and dragged along its length gains only those few dp on its
    whole length (`GlassMath.dragPose`). Its symbols grow with the press and lean along,
    but never stretch (`GlassState.contentScale`, `contentOffset`).
  - `GlassWobble` (the tab bar's pill, switch and slider knobs), Kyant's damped drag, with
    two feels (`GlassJelly`). The switch and slider move exactly as his
    (`GlassJelly.Kyant`): the value on spring(1, 1000), following the finger or sent; its
    speed, only while following, on spring(0.5, 300); size on spring(0.6 / 0.7, 250); his
    squash, which follows the way it moves (wider going on, narrower going back). The tab
    bar's pill is smoother (`GlassJelly.Smooth`): it follows on stiffness 700, glides by
    itself on a soft spring (230, damping 0.72), and its squash (a little gentler than
    Kyant's, capped at 0.12) swings past once after a flick or a stop.
  - The switch and slider knobs see the page and their track shrunk round themselves, as
    Kyant's: `glassSource(transform = )` records content moved for glass while the screen
    shows it as it is.
  - Brightness sampling holds off while anything moves. Only the switch has haptics, and
    the menu's light tick as a finger slides onto a new row.
- Keeping 60 Hz (and 120) while scrolling and with sheets full of glass:
  - Each piece of glass is its own layer, and what's on it another: glass redraws only when
    it moves over its backdrop or changes. A list scrolling or a sheet moving past glass that
    hasn't changed just moves the layer, and glass seeing something new doesn't draw its
    content again. Glass scrolled out of view (inside a scrolling list or sheet) isn't drawn,
    and is drawn again as it comes back.
  - A backdrop that moves on the screen tells the glass over it, and each piece checks
    whether it moved over it: controls on a sheet, or a switch's knob over its own track,
    move along with what they see and don't redraw.
  - A sheet moves as one piece (placed lower, without recomposing), so while it slides in or
    is dragged only the sheet's own glass is worked out again each frame (it was the sheet
    and every control on it). Scrolling inside it works out again only the controls in view.
  - Glass that only moved over its backdrop (a list or sheet scrolling, a sheet sliding in or
    dragged) isn't drawn again at all: it records again just what it sees, from where the
    move is noticed, and keeps its lens, shadow, rim and light as drawn
    (`GlassRenderer.follow`). The switch and slider knobs' own backdrops do the same. A sheet
    scrolled live matches one drawn fresh at that place pixel for pixel.
  - Glass on well blurred glass (a control on a sheet) sees nothing sharp, so its lens is
    worked out at half resolution with no blur of its own: side by side the difference is
    0.17/255 on average.
  - Big, well blurred glass (a sheet, a menu: over 400 000 px, blurred 8 dp or more) works
    its lens out at half resolution, a quarter of the GPU work, drawn back at full size
    under its full-resolution rim; side by side with full resolution the difference is
    under 1/255 on average. Regular glass (a card) keeps full resolution.
  - A sheet's dimming fades as it is drawn (no full-screen layer each frame); its drag
    follows the finger without starting a coroutine per touch event.
  - A scratch Paparazzi harness counts the work per frame (`GlassStats`) while a sheet with
    20 glass controls slides in and scrolls: once on screen, sliding draws no glass again (was
    5 bodies and 22 draws a frame), and scrolling draws only glass coming into view, the rest
    following.
- Menus (`GlassMenu.kt`): `GlassMenuState` steps the morph, the submenu, both highlights,
  the stretch and the touch light on one frame loop.
  - The open and close are Apple's, measured: there is no published timing for the iOS 26
    menu, so `design/liquidglass/menu_reference.py` reads it from Apple's own footage (WWDC25
    "Meet Liquid Glass", the toolbar demo at 5:10, both cycles, 29.97 fps; the video stays
    out of the repo). It finds the glass in every frame by what moved, and the rows by their
    lines of text. Springs fitted to the edges it found (response, damping):

    | | width | height | place |
    |---|---|---|---|
    | opening | 0.515 s, 0.66 | 0.445 s, 1.06 | 0.437 s, 0.40 |
    | closing | 0.77 s, 0.75 | 0.635 s, 0.75 | 0.635 s, 0.75 |

    The rows: shown from 65 % of the width, magnified 1.32× and blurred 6 dp, settling on a
    0.42 s critically damped spring; closing, gone on a 0.2 s one. The white: lit at once
    opening, brightest while a small drop, clear by the full width; closing, white all over
    by the time it is a drop. The button takes it back within 10 % of closed on each axis.
    Ours, rendered by Paparazzi at Apple's frame times and measured the same way, follows
    Apple's normalised edges within 2.9 % (RMS) opening and 3.4 % closing (the gap is in
    the last frames before the button takes the drop back; Apple's source there is a wide
    pill the drop merges into, ours a round button). The menu is one piece of glass laid
  out at its full size and resized (`resizeX/Y`, corners kept round) from the button's
  circle to its rounded rectangle, starting in the button's style and morphing to
  `GlassStyles.Menu`; its rows are clipped to the glass as it grows (an outline clip, done
  by the GPU). A submenu card is glass refracting the menu below it (`export`). Sizes
  follow Apple's (250 dp wide, 30 dp corners, 44 dp rows, 58 with a subtitle, 64 dp
  quick-action cells).
  - The whole menu and every submenu card are composed and laid out, hidden, as soon as
    the button is placed: opening a menu or a submenu only draws, never composes, measures
    text or loads symbols on its first frame. Opening and closing recompose nothing but
    the host (the preview keeps its screenshot hooks in their own scope for that).
  - The button passes what the menu holds after every composition, not only when it moves,
    so a changed sort or label is never stale.
- Shadows are cast from the outline with plain circular corners, even under continuous
  ones: under a 24 dp or larger blur nobody can tell, and Skia blurs a rounded rectangle
  on the GPU in one cheap step, where any other path is drawn into a mask and blurred again
  each time it changes (every frame of a menu or sheet moving). Capsules are unchanged.

## Using it (API)

```kotlin
val backdrop = rememberGlassBackdrop()
CompositionLocalProvider(LocalGlassLight provides rememberTiltLight()) {
    Box {
        Content(Modifier.glassSource(backdrop))          // what the glass refracts
        GlassButton(onClick = {}, backdrop = backdrop) { GlassLabel("Edit") }
        GlassTabBar(tabs, selected, onSelect, backdrop)
    }
}
```

A menu: its state, a button where it lives, and a host above the whole screen.

```kotlin
val menu = rememberGlassMenuState()
val sections = listOf(
    GlassMenuSection(listOf(GlassMenuItem("Copy", copyIcon) { copy() }), compact = true),
    GlassMenuSection(listOf(GlassMenuItem("Sort By", sortIcon, subtitle = "Name", submenu = sortSections))),
    GlassMenuSection(listOf(GlassMenuItem("Delete", trashIcon, destructive = true) { delete() })),
)
Box {
    Screen { GlassMenuButton(menu, sections, backdrop) }   // anywhere, e.g. a top bar
    GlassMenuHost(menu, backdrop)                          // last: above everything
}
```

Glass must sit outside the content it refracts. Controls on a glass card or sheet pass the
card's `export` backdrop (`GlassSurface(export = card)`, `GlassSheet { sheet -> }`).

| `:app` today (Kyant) | Here |
|---|---|
| `rememberLayerBackdrop()` / `Modifier.layerBackdrop()` | `rememberGlassBackdrop()` / `Modifier.glassSource()` |
| `Modifier.drawBackdrop(...)` with `blur`, `lens`, `vibrancy`, `Highlight`, `Shadow` | `Modifier.glass(backdrop, state, shape, style)` / `GlassSurface` |
| `LiquidButton`, `LiquidCircleIconButton` | `GlassButton`, `GlassIconButton`, `GlassBackButton` |
| `LiquidBottomTabs` | `GlassTabBar` |
| `LiquidToggle`, `LiquidSlider` | `GlassToggle`, `GlassSlider` |
| `LiquidGlassSearchBar`, `MiniLiquidTextField` | `GlassSearchField`, `GlassComposer` |
| `AppDropdown` morph | `GlassMenuButton` + `GlassMenuHost` (`rememberGlassMenuState()`) |
| — | `GlassSheet`, `GlassToolbar`, `GlassContainer` (merging) |

Styles live in `GlassTokens.kt`: `GlassStyles.Regular`, `Clear`, `Thick`, `Lens`, `tinted(color)`.

## Checked so far, and not

- Unit tests: distance field, continuous corners, outline, merging, hidden-shape check,
  rubber band, springs, luminance, squash and stretch, the switch's mid-way tick, the drag
  response (resists, never stops, keeps its shape; pills dragged across stretch exactly as a
  round button of their thickness; pills and bars dragged along hardly widen; round buttons
  unchanged; dragged down a bar turns oval and moves), the switch and slider's springs and
  squash being Kyant's, the indicator never growing past 1.6 tabs, the touch light (never leaves the glass, scaled
  or not), and the frame-stepped springs: the follow spring never overshoots, the glide
  overshoots once by 2-6 % and settles within 0.9 s, the wobble swings past zero once or
  twice and settles within 1.5 s, and they move the same at 60 and 120 Hz.
- Parity with Kyant: a scratch Paparazzi project renders each scene with Kyant's library and
  with ours on the same backdrop with Android 14's own Skia, and `parity.py` measures the
  colour difference (CIE ΔE76) inside and round the rim. Buttons and the tab bar match
  inside (mean ΔE under 1 on a photo, a light page and a dark page); the held indicator and
  switch knob come within a few ΔE inside, with differences left along the rim. The
  indicator's deeper lens is a deliberate change from his. The switches (off and on) and
  the slider are also compared at rest with his `LiquidToggle` and `LiquidSlider`.
- Menus: unit tests lay out rows, cells, titles and lines (Apple's heights, no gaps), hit
  only what can be picked, place the menu over its button (both corners, upwards near the
  bottom with its items reversed, never off screen) and lead a submenu with its header.
  Its behaviour too, stepped at 60 Hz: opening, its width, height and place stay within
  0.05, 0.03 and 0.08 of Apple's measured frames, the rows show from 0.12-0.2 s and it has
  all settled within a second; closing, it falls straight in and the button takes it back
  0.25-0.36 s in (Apple's 0.27-0.33 s), lit and a little bigger, settling to exactly
  itself; press-drag-release picks the row let go on, with a tick per
  row slid onto; a tap on the button leaves it open; a touch outside picks nothing; what a
  pick changes waits until it has closed; submenus open and close, and go along when the
  menu closes; past its edge it stretches short of its limit and springs back.
  Paparazzi films the real renderer with the menu's own springs at Apple's frame times,
  next to Apple's frames, and on its own: opening, closing, a
  finger sliding from the button down the rows and past the bottom and letting go, a
  submenu opening and closing, and closing from a submenu.
- Paparazzi also shows the touch light staying inside a button whose finger went 200 dp
  below it, and glass posed by the real drag maths: a pill and a bar dragged down (oval,
  moved down) and right (leaning, hardly wider, lit end to end).
- `python3 design/liquidglass/render.py luminance` checks the glass keeps the backdrop's
  brightness. It compares L* inside a card with the same backdrop only blurred, over a photo,
  a light page, a dark page and stripes. The worst mean difference is 1.3 L*.
- `render.py` draws the same pipeline offline with desktop Skia: `controls` shows held
  switches, a held slider and the tab bar held (its three layers) on a tab and between two;
  `stretch` a round button at rest, touched and dragged, and a pill dragged down; `bar` a
  tool bar dragged right and down.
- The shaders compile on Android 14's Skia inside layoutlib (Paparazzi).
- `:liquidpreview:assembleRelease` (with R8) and `:app:assembleDebug` build.
- **Not yet run on a phone.** Use the frame meter (top left) or
  `adb shell dumpsys gfxinfo com.alline.liquidpreview` to measure. Tilt feel, haptics,
  Android 13's AGSL compiler and the Android 12 / 11 paths still need devices.

## In Alline Chat

`:app` uses this library's components and nothing else for glass, with the library's own
styles, so its glass is the preview app's: `GlassButton` (accent buttons are
`GlassStyles.tinted`), `GlassIconButton`, `GlassBackButton`, `GlassTextField`,
`GlassSearchField`, `GlassToggle`, `GlassSlider`, `GlassTabBar` (with the app's own tabs),
`GlassMenuButton`, and `GlassSurface` / `Modifier.glass` for bars, pills and sheets
(`GlassStyles.Thick` for sheets). The app sets no blur, refraction, tint or outline of its
own. `LocalGlassDark` gives the glass the app's light or dark setting.

Over a plain page, with nothing behind to bend, Regular and Thick glass take the page's own
material ([`GlassStyle.fill`]): white in light, graphite in dark, as iOS 26's controls do.
Over pictures and coloured content it stays clear.
