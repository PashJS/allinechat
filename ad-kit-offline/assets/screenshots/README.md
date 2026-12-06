# Screenshots: what Nearby actually looks like

Real captures from the Galaxy S24 (1080×2340), taken 28 September 2026 on the
current debug build. **They're reference and compositing material, not final
ad frames.** Your own recordings, with two phones and the message crossing
between them, will always beat them.

No personal content is visible in any of them. The only message shown is the
demo word "Here".

| File | Screen | Use |
|---|---|---|
| `01-sound-listening.png` | Nearby, **Sound** route, idle: "Listening…", empty state *"Send messages with no internet. Hold two phones close together."* | Reference for the empty state; still composites |
| `02-sound-sending.png` | "Here" leaving by sound: header **"Sending 1/4"**, wave swollen, bubble "Sending…" | **The best single frame of the feature.** The wave shows something is physically happening |
| `03-sound-sent.png` | Same message, finished: bubble reads **"Sent"** | Reference only. Don't feature the status line (see `07-CLAIMS.md`) |
| `04-nearby-searching.png` | **Nearby** route: "Searching for nearby devices…", *"Open this on both phones — they'll find each other."* | Stills; the state just before two phones connect |
| `05-entry-point-header.png` | The top of Chats. Nearby opens from the **monitor icon**, the left of the three round buttons | Only if the edit needs to show where the feature lives |
| `app-reference/` | Six screenshots of the wider app from the first ad kit, light and dark, with a fabricated demo conversation | Context for the end card or the landscape version. Not for this spot's main beats |

## What to notice

- **Nearby is always dark,** a blue-black gradient, whatever the phone's theme.
  The spot's colour grade follows it.
- **The wave** under the route chips is the one moving element. It's low and
  dim while idle, and swells while a message is in the air (compare `01` and
  `02`).
- **The route chips** (Sound · Bluetooth · Wi-Fi Direct · Nearby) are the
  feature's whole control surface. In the ad, only **Nearby** and **Sound**
  appear.
- **The status bar is missing in these captures** because the overlay draws
  over it. In your recordings the airplane-mode icon **must** be visible: pull
  the shade down briefly at the start of each take, or film `N1` separately.
- **The monitor icon (`05`) doesn't say "offline".** If the edit shows the
  entry point, a caption must do the explaining.

## Not usable

Frames showing error text ("Couldn't open the microphone", "8029:
MISSING_PERMISSION…"), or the Bluetooth route stuck on "Connecting…", were
captured for the engineering analysis and deliberately left out of this
folder. Grant every permission before recording, and they never appear.
