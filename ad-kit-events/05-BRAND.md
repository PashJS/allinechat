# Brand and motion rules

Machine-readable tokens: `assets/brand-tokens.json`. Logo and fonts:
`assets/`.

## Colour

| Role | Value | Where |
|---|---|---|
| Ground | `linear-gradient(180deg, #0B1022 0%, #070910 60%, #05060B 100%)` | Behind everything. On the TikTok upload cut it's lifted to `#131B34 → #0C1122 → #090C17` |
| Cool glow | `#007AFF` at 30% → 0, radial | Chaos and create beats |
| **Warm glow** | Celebration `#FF2D55 → #FF9F0A → #FFD60A` at 28% → 0, radial | Only from the card landing (0:09.6) to the lockup |
| App accent | `#007AFF` | Composer caret, Create, the Going chip |
| Event orange | `#FF9F0A` | The Event row tile and the lockup icon |
| Live green | `#30D158` | The HAPPENING NOW dot only |
| Headline text | `#F0F2F6`; secondary lines `rgba(240,242,246,.62)` | |

The warm colour is the story. Nothing warm appears before the card lands.

## Type

- **Inter** only. Headlines 700, −0.04 em tracking, 84 px, centred. Secondary
  lines 600, −0.02 em, 44 px.
- Headlines reveal **word by word**: 60 ms stagger, rising 0.32 em, blurring
  from 16 px to sharp, over 0.62 s with a quintic ease-out. They leave as a
  unit: a 0.38 s blur and fade.
- **Never over the UI.** Headlines live in the band above the viewport.

## Logo

`assets/logo/alline-wordmark.svg`. Never recoloured, never glowing, never with
a shadow. The only animation allowed is one 35% white highlight sweeping left
to right, once, on the end card.

## Motion

- **Springs for UI, eases for camera.** A UI element that appears springs
  (damped cosine, about 0.55 s). The camera and the viewport move on cubic
  ease-in-out.
- **Every UI event has a sound.** Every sound has a UI event.
- **The grid is sacred.** Changes land on beats, half-beats or quarter-beats
  of 100 BPM.
- **One freeze.** The film stops dead only once, at 0:04.8. Don't dilute it.
- **No flashing** faster than three times a second, and no full-frame white
  flashes at all.

## Voice

Plain, short and a little dry, the way people actually talk. The headlines
are observations, not sales copy. No "revolutionary", no "seamless", no
exclamation marks.
