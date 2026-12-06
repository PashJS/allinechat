# Brand

Machine-readable version: `assets/brand-tokens.json`.

## Logo

`assets/logo/alline-wordmark.svg` — a script wordmark, stroked with the brand
gradient. Vector, so it scales to any size.

**Rules**

- Never recolour it. The gradient is the identity.
- Never place it on a mid-tone background — it needs near-black or near-white.
- Clear space on all sides = the cap height of the `A`.
- Minimum height on screen: 24px. Below that the script strokes break up.
- Don't add a drop shadow, glow, bevel or outline.

The only permitted animation is a single gradient sweep through the letterforms,
left to right, once, on the closing card. Nothing else.

## Colour

### Accent — the product's own

| Token | Hex | Use |
|---|---|---|
| Accent | `#007AFF` | Outgoing bubbles, buttons, active states. **Never grade this off-value.** |
| Accent lift | `#3A97FF` | Accent on dark grounds where `#007AFF` sits too heavy |
| Green | `#23C965` | Answer / online / success. Semantic only — never decorative |
| Red | `#E5484D` | Hang up / destructive. Semantic only |

### Brand gradient — from the logo

```
#0062FF → #4A37FF (32%) → #8E2BEA (62%) → #E536CF (85%) → #FF49C0 (100%)
```

Lifted verbatim from `alline-wordmark.svg`. Use it for the logo, for atmospheric
glows behind a dark scene, and for the closing card. **Never** for UI chrome,
never behind body text, never as a bubble fill — inside the product the accent is
flat `#007AFF`, and a gradient bubble would misrepresent the app.

### Grounds

| Token | Dark | Light |
|---|---|---|
| Background | `#07080B` | `#FFFFFF` |
| Surface | `#101319` | `#FFFFFF` |
| Elevated | `#161A21` | `#F4F6FA` |
| Hairline | `#212630` | `#E3E8EF` |
| Text | `#F0F2F6` | `#080C12` |
| Text, secondary | `#9AA3B2` | `#576274` |
| Incoming bubble | `#1B212B` | `#EDF0F5` |

The neutrals are blue-biased, not pure grey — they sit under a blue accent, and a
neutral grey next to `#007AFF` reads as dirty.

**Shoot and grade dark.** The app is used in dark mode and the footage looks
better; the light theme exists and is worth one shot, no more.

## Type

**Inter.** Nothing else — it's the app's actual typeface, supplied in
`assets/fonts/`.

| Role | Weight | Tracking | Notes |
|---|---|---|---|
| On-screen statements | 800 | `-0.035em` | Beat 7's `ANDROID · iOS · WINDOWS · WEB` |
| Lower thirds | 600 | `-0.02em` | |
| Eyebrow / label | 600 | `+0.08em`, uppercase | Small only — 12–14px equivalent |
| Anything else | — | — | There is nothing else. Don't introduce a second face. |

Type is **left-aligned, lower third**. Never centred over the UI, never on a
coloured card, never with a stroke or shadow. If it isn't legible, darken the
plate behind it — don't outline the letters.

## Voice

Declarative. Present tense. Short.

**Do**
- "Call them wherever they are."
- "Encrypted end to end, by default."
- "Built by one person."

**Don't**
- "Seamlessly connect with the people who matter most"
- "Revolutionary", "next-generation", "reimagined"
- "Experience the future of…"
- Any sentence that would survive being said about a different app

Rule of thumb: if the line could appear in a competitor's ad with the name
swapped, cut it.

## Naming

**Alline Chat** on first mention; **Alline** after that. Never "AllineChat",
never "alline". The product is the app; the service is the same thing — don't
introduce a distinction the film doesn't need.
