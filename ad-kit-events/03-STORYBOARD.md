# Storyboard and cue sheet

The film is one timeline at **100 BPM**: a beat is 0.6 s and a bar is 2.4 s.
Every headline, UI event and sound lands on this grid (a beat, a half-beat or
a quarter-beat). `production/scene.html` implements this sheet, and
`production/soundtrack.py` reads its cue list.

## Frame layout (1080×1920)

```
 y    0 ┌──────────────────────────────┐
        │ TikTok top bar (keep clear)   │
   150 ├──────────────────────────────┤
        │  HEADLINE line 1   (y 330)    │   Inter 700, 84 px, centred
        │  HEADLINE line 2   (y 438)    │   max width 880 px
   520 ├──────────────────────────────┤
        │ ┌──────────────────────────┐ │   APP VIEWPORT
        │ │ header pill               │ │   x 100–980 (880 px = 385.7 dp,
        │ │                           │ │   so 2.28 px per dp)
        │ │ thread                    │ │   y 560–1500, radius 56 px
        │ │                           │ │   true black, hairline, shadow
        │ │ composer                  │ │
  1500 │ └──────────────────────────┘ │
        │ caption / CTA zone (clear)    │
  1920 └──────────────────────────────┘
          x 60 ········· 940 | right rail
```

- **The viewport is the phone's screen at 2.28×, with no bezel and no status
  bar.** At phone size, chat text would be 18 px on a 1080-wide frame and
  unreadable on a phone. At 2.28×, a 16 dp bubble is 36 px. The joke lives in
  the messages, so they have to be readable.
- Incoming bubbles sit on the left, clear of TikTok's right-hand button rail.
- Nothing that matters goes below y 1480 (caption and CTA) or above y 150.

## Cue sheet

`t` is in seconds. **Bold** = the moment the beat is built around.

### 1 · Chaos (0.00–4.80)

| t | Picture | Sound |
|---|---|---|
| 0.00 | Viewport already on screen, drifting up 20 px. Header: *Weekend 🍕 · 7 members*. Three messages visible, the fourth mid-pop | tension bed starts (low drone + filtered noise) |
| 0.15 | **"Every group chat"** (line 1, word stagger) | — |
| 0.00–4.50 | 13 messages pop in. Gaps shrink from 0.42 s to 0.16 s. The thread scrolls with a spring; old messages fade under a top mask | one pop per message, pitch wandering, gain rising |
| 1.35 | **"trying to make a plan."** (line 2) | — |
| 4.20 | Both headline lines blur out | riser peaks |
| **4.80** | **FREEZE.** All motion stops dead on the downbeat | **hard cut to silence** |

### 2 · The tap (4.80–7.20)

| t | Picture | Sound |
|---|---|---|
| 4.80–5.40 | Camera eases 6% in, toward the composer | — |
| **5.10** | **+** pressed (scale 0.9, back with spring) | tap |
| 5.15–5.55 | Attach menu blooms up from **+**, rows staggered 40 ms: **Event** (orange), Gallery, Files, Music, Location, Contacts. Thread dims 40% | soft whoosh up; pad enters |
| 5.40 | **"Make it an event."** | — |
| **6.00** | **Event** row pressed: highlight, scale 0.97 | tap |
| 6.25–6.85 | *New event* screen slides up over the chat | whoosh |

### 3 · Create (7.20–9.60)

| t | Picture | Sound |
|---|---|---|
| 6.75–7.80 | Event name types "Pizza on the roof" (caret in accent) | key clicks |
| 7.80 | WHEN row fills: *Saturday, October 3* / *19:00*; Ends *22:00* | tick |
| 8.10–8.55 | Place name types "Mia's rooftop" | key clicks |
| **8.70** | APPEARANCE: selection hops from *Gradient* to **Celebration** | tick |
| **9.15** | **Create** pressed | tap |
| 9.20–9.55 | Screen slides down | whoosh down |

### 4 · The card lands (9.60–12.00)

| t | Picture | Sound |
|---|---|---|
| **9.60** | **Event card lands** in the thread (spring from 0.92, rises 60 px). Background glow turns warm (Celebration colours) | **hit**; music starts (pulse, felt piano, pad) |
| 9.60 | Summary: *No responses yet* | — |
| **10.20** | *1 going*. **"Going."** | pop (D5) |
| 10.50 | *2 going* | pop (E5) |
| **10.80** | *3 going · 1 maybe*. **"Maybe."** | pop (F#5) |
| 11.10 | *4 going · 1 maybe* | pop (A5) |
| **11.40** | *4 going · 1 maybe · 1 can't go*. **"Can't go."** | pop (B5) |

### 5 · Countdown (12.00–14.40)

| t | Picture | Sound |
|---|---|---|
| 11.85 | *Open* on the card pressed | tap |
| 12.00–12.45 | Event screen pushes in from the right: Celebration header, *UPCOMING*, **Pizza on the roof**, *4 days · 4 hours*; rows below. The viewport grows 50 px taller so *WHO'S COMING* fits | whoosh |
| **12.30** | **Going** chip pressed, fills accent. Summary: *5 going · 1 maybe · 1 can't go*. **"Counts down for everyone."** | tap |
| 12.60 | *3 days · 2 hours* | tick |
| 12.90 | *2 days · 6 hours* | tick |
| 13.20 | *Tomorrow · 5 hours* | tick |
| 13.50 | *7 hours · 12 min* | tick |
| 13.80 | Badge **STARTING SOON**; *Starts in 45 minutes* | tick (higher) |
| 14.10 | *Starts in 5 minutes* | tick (higher) |
| | Each change rolls up like an odometer (old line up and out, new one up and in, 0.18 s) | riser under all of it |

### 6 · It's happening (14.40–16.80)

| t | Picture | Sound |
|---|---|---|
| **14.40** | Badge flips to **HAPPENING NOW** with the green dot; *Happening now*. Warm bloom across the frame. **"It's happening."** | bright chord, shimmer; music opens up |
| 14.40–16.40 | Camera drifts back 4% | — |
| 16.30–16.80 | Viewport sinks and blurs out | whoosh down |

### 7 · Lockup (16.80–19.20)

| t | Picture | Sound |
|---|---|---|
| 16.80 | The Event icon (orange rounded square, white clock) springs in, centred | tick |
| **17.10** | Icon slides left; **Events** wipes out of it | whoosh + hit |
| 17.70 | *In your Alline group chats.* | — |
| 18.90 | Lockup blurs out | — |

### 8 · End card (19.20–24.00)

| t | Picture | Sound |
|---|---|---|
| 19.20 | Wordmark fades up | — |
| 19.60–20.80 | One gradient sweep through the letters, left to right, once | shimmer |
| 20.40 | *Plans that actually happen.* | — |
| 22.80 | Music has resolved. Silence to the end | — |
