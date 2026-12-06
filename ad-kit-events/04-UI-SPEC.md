# UI spec: the screens, rebuilt

Every screen in the film is **rebuilt in code** from the app's Compose source,
in dp, and drawn at 2.28 px per dp. Nothing is a screenshot and nothing is
generated. Where the source gives a number it's used as is. Where it doesn't
(marked *measured*), the value comes from the dark conversation and chat-list
screenshots in `../ad-kit/assets/screenshots/` (05, 06), at 1080 px / 385.7 dp.

**Theme:** dark. The screen is **true black `#000000`**. Primary text is
white, secondary is white at 55%. The app accent is **`#007AFF`**.

**Type:** the app uses the system face (SF on the design, Roboto on the
device). The film uses **Inter**, the brand face, at the same sizes and
weights.

---

## 1 · Group conversation (`ChatScreen.kt`)

| Part | Spec |
|---|---|
| Back button | 42 dp glass circle, top-left at (12, 12). Chevron-left 18 dp. *measured* |
| Name pill | Glass capsule x 62–276 dp, 42 dp high. Group avatar 34 dp (the 🍕 on an orange→pink gradient), then **Weekend 🍕** 17 sp bold, **7 members** 13 sp at 55%. *measured* |
| Call pill | Glass capsule x 285–373 dp: phone.fill and video.fill, split by a hairline. *measured* |
| Glass | Fill `rgba(255,255,255,0.08)`, 1 dp hairline `rgba(255,255,255,0.14)`, inner top highlight. It stands in for Liquid Glass, which can't refract a flat backdrop anyway |
| Incoming bubble | `#26262B`, radius 20 dp, padding 9.5 × 15 dp, 16.5 sp, line 21 sp. A tail on the last bubble of a run. *measured* |
| Sender | First bubble of a run: name 12.5 sp semibold, in that person's avatar colour, 4 dp above |
| Avatar | 30 dp circle beside the last bubble of a run: initial in white on the avatar colour (`avatarColorFor`, `Components.kt`, Java `hashCode` of the handle) |
| Outgoing bubble | `#007AFF`, white text, the same shape mirrored |
| Composer | `+` glass circle 42 dp, *Message* field (glass capsule, placeholder at 35%), mic glass circle 42 dp. *measured* |
| Spacing | 3 dp inside a run, 12 dp between speakers |

**Cast** (handles are lowercase): mia, leo, sam, noor, ava, kai. *You* are
the seventh member.

## 2 · Attach menu (`FileAttach.kt` → `AttachmentMenu`)

- 232 dp wide, radius 30 dp, vertical padding 8 dp. Frosted glass.
- Rows: padding 16 × 10 dp. A 34 dp rounded (10 dp) colour tile with a 19 dp
  white glyph, 14 dp gap, label 16 sp semibold at 85%.
- In a group, the order is: **Event** `#FF9F0A` (clock), Gallery `#34C759`
  (camera), Files `#007AFF` (doc), Music `#FF2D55` (speaker.wave), Location
  `#30B0C7` (flag), Contacts `#FF9500` (person.fill).
- It sits above the `+` button, left-aligned to it.

## 3 · New event (`EventScreens.kt` → create/edit)

- Title bar: close on the left, **New event** centred 17 sp bold, **Create**
  on the right (accent, 16 sp semibold).
- Fields: rounded 14 dp cards (`#1C1C1E`), 16 sp, placeholder at 35%.
  *Event name* → "Pizza on the roof".
- Section labels: 12 sp bold, 0.6 sp tracking, at 45%: **WHEN**, **WHERE**,
  **APPEARANCE**.
- WHEN: a row reading *Saturday, October 3* on the left and *19:00* on the
  right; an *Ends* row reading *22:00*.
- WHERE: *Place name* → "Mia's rooftop".
- APPEARANCE: four 64 dp rounded tiles with each gradient and its label
  underneath (11 sp). The selected tile gets a 2.5 dp white ring.

## 4 · Event card (`Events.kt` → `EventCard`), exact

| Part | Spec |
|---|---|
| Container | Full width, 8 × 4 dp outer padding, radius **22 dp**, background = the appearance's linear gradient |
| Padding | 18 dp |
| Badge | Capsule, ink at 16%, padding 9 × 4 dp. Text 10 sp bold, 0.7 sp tracking. `UPCOMING` / `STARTING SOON` / `HAPPENING NOW`. LIVE gets a 6 dp dot in `#30D158` |
| Title | 12 dp below. 24 sp bold, line 28 sp, ink |
| Date line | 6 dp below. `Saturday, October 3 · 19:00 – 22:00`, 13.5 sp medium, ink-soft |
| Location | 4 dp below. Location glyph 13 dp + `Mia's rooftop`, 13 sp, ink-soft |
| Countdown | 16 dp below. **30 sp bold**, ink, one line |
| Footer | 16 dp below. RSVP summary 12.5 sp medium ink-soft, and on the right an **Open** capsule (ink at 18%, 14 × 7 dp, 12.5 sp semibold) |
| Mine | 8 dp below, once answered: `You: Going`, 12 sp medium ink-soft |

**Celebration:** `#FF2D55 → #FF9F0A → #FFD60A`, ink white, ink-soft white at
86%. **Gradient** (the default): `#5E5CE6 → #BF5AF2 → #FF6482`. **Night
sky:** `#0B1026 → #1B2A5B → #2E1F4F`. **Minimal:** `#F2F2F7 → #E5E5EA`, ink
`#1C1C1E`.

## 5 · Event screen (`EventScreens.kt` → view)

- Full-bleed header in the appearance gradient. Padding 20 dp at the sides,
  12 dp on top, 26 dp at the bottom. Close circle 34 dp (ink at 16%). The
  badge sits 20 dp below it, the title 14 dp below that (**32 sp bold**, line
  37), and the countdown 18 dp below the title (**38 sp bold**).
- Body padding 18 dp. Info rows: a glyph, a primary line (15 sp) and a
  secondary line (13 sp at 55%). Rows: `Saturday, October 3` /
  `19:00 – 22:00` and `Mia's rooftop` / `Tap to open in Maps`.
- **ARE YOU GOING?** label, then three equal chips 8 dp apart: radius 14 dp,
  13 dp vertical padding, 14 sp. Unselected chips are the card colour
  `#1C1C1E` with white text. The selected chip is the accent with white text.
- **WHO'S COMING**, then the summary at 14.5 sp medium with a chevron.

## Countdown strings (`countdownText`), exact

`4 days · 4 hours` · `3 days · 2 hours` · `2 days · 6 hours` ·
`Tomorrow · 5 hours` · `7 hours · 12 min` · `Starts in 45 minutes` ·
`Starts in 5 minutes` · `Happening now`
