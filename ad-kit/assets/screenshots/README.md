# Reference screenshots — what the product actually looks like

Six real captures from the shipping Android build (v3.1), on a Galaxy at
1080×2340. **These are visual reference, not final ad frames** — use them to
match the theme, the spacing and the colour, then shoot the real footage per
`../../04-ASSETS-NEEDED.md`.

The conversation in them is fabricated for demo purposes. Nothing here is a real
exchange.

| File | Screen | Theme |
|---|---|---|
| `01-chats-light.png` | Chat list, stories row, tab bar | Light |
| `02-conversation-light.png` | The demo thread — **the key frame** | Light |
| `03-personalization-light.png` | Personalization settings | Light |
| `04-accent-picker-light.png` | Accent colour picker, all 10 presets | Light |
| `05-chats-dark.png` | Chat list | Dark |
| `06-conversation-dark.png` | The demo thread | Dark |

---

## What the theme actually is

**iOS-adjacent, but not an iOS clone.** Very large rounded display headings
("Chats", "Settings"), grouped inset cards with generous radii, and a floating
glass tab bar that sits above the content rather than sealing the bottom edge.

**Liquid glass.** Circular controls and the tab bar are translucent with a real
backdrop blur — you can see content moving underneath them. It's a named setting
in the app (Personalization → Components → Liquid Glass), and it's the single
most distinctive thing about the interface. Any mockup or motion graphic that
frames the UI should preserve that translucency rather than flattening it to a
solid fill.

**Bubbles.** Outgoing `#007AFF`, white text, ~22px radius, with a drawn tail.
Incoming light-grey / `#1B212B` dark, with the sender's name above a run and a
32px circular avatar beside the last bubble in it. Runs are grouped: consecutive
messages from one person sit tight together, with a larger gap between speakers.

**Dark is true black** (`#000000`), not charcoal — see `05` and `06`. On an OLED
phone that means the UI appears to float. Blue at full saturation against it is
the whole look.

**Light is warm-neutral** (`#F0F0F2`-ish), with white cards lifted off it. Not
pure white.

**Type** is the system face at a heavy weight for headings, regular for body.
Tight tracking on the large headings.

---

## Which theme should the ad use?

**Dark leads.** `06-conversation-dark.png` is the strongest frame here — true
black, saturated blue, and the glass reads best against it.

Use light for exactly one moment: the theme-switch or accent-change shot (Beat
5). Going light → dark on camera is the most satisfying transition available, and
it also proves the app has a real, considered light theme rather than an
inverted one.

---

## Two flaws to avoid reproducing

1. **The status-bar strip** in `02` and `06` catches a notification peeking in.
   Turn on Do Not Disturb before recording, or frame it out.
2. `03-personalization-light.png` has a rendering artifact at the bottom — the
   search field is drawing over a partially-composited row. Don't feature that
   screen full-frame; the accent picker (`04`) shows the same idea cleanly.
