# Shot list

Every shot in the 75-second cut, the asset that fills it, and what the editor does
with it. IDs match the filenames in `captures/`.

`REQUIRED` shots carry the film. `OPTIONAL` ones are the first to go if footage is
missing or the cut runs long.

| ID | Beat | Asset | Source | Duration | Priority |
|---|---|---|---|---|---|
| `A1` | 1 | Message typed and sent | Android rec | 6.0s | **REQUIRED** |
| `A2` | 2 | Photo sent | Android rec | 2.0s | REQUIRED |
| `A3` | 2 | Voice note recorded | Android rec | 2.0s | OPTIONAL |
| `A4` | 2 | Voice transcript appears | Android rec | 4.0s | **REQUIRED** |
| `B1` | 3 | Incoming call, full-screen ringer | Android rec | 4.0s | **REQUIRED** |
| `B2` | 3 | Same call answered in browser | Web rec 1080p | 5.0s | **REQUIRED** |
| `B3` | 3 | Screen share starting | Web rec 1080p | 5.0s | OPTIONAL |
| `C1` | 4 | Group chat scrolling | Android rec | 3.0s | OPTIONAL |
| `C2` | 4 | Event card, countdown running | Android rec | 4.5s | OPTIONAL |
| `C3` | 4 | Channel opening | Android rec | 3.0s | OPTIONAL |
| `C4` | 4 | Mini app opening | Android rec | 3.5s | OPTIONAL |
| `D1` | 5 | **Accent colour changing app-wide** | Android rec ×4 takes | 11.0s | **REQUIRED** |
| `E1` | 6 | Security settings scrolling | Android rec | 5.0s | **REQUIRED** |
| `E2` | 6 | Safety-number screen | Android rec | 5.0s | OPTIONAL |
| `F1` | 7 | Four devices, same account | Camera or composite | 10.0s | **REQUIRED** |
| `G1` | 8 | Wordmark, gradient sweep | `assets/logo/` + motion | 6.0s | **REQUIRED** |

---

## Assembly notes

**`A1` opens cold.** No logo, no title card, no fade from black longer than 6
frames. The first thing anyone sees is the product working.

**`B1` → `B2` is a match cut.** Phone rings → hard cut on a ring → the laptop is
already ringing. Align the audio so the ringtone is continuous across the cut.
Done right, this single transition proves cross-platform without a word. Done
loosely, it's just two clips.

**`D1` gets eleven seconds and six words of VO.** Resist filling it. Pick the take
where the recolour is cleanest and let the whole UI change on camera. If two takes
are both good, use two colour changes back to back rather than cutting away.

**`F1` holds through the last line.** "Built by one person" lands over a static
frame with the music dropped out. Don't cut on it, don't push in.

**`G1`** — one gradient sweep through the wordmark, left to right, and stop.
`allinechat.com` fades up under it. Hold two seconds on the finished frame before
the cut to black, so the URL is readable on a phone.

---

## If a shot is missing

| Missing | Do this |
|---|---|
| `A4` transcript | Cut Beat 2's VO to *"A message. A photo. A voice note."* |
| `B2` browser call | Beat 3 becomes phone-only; change VO to *"Call them wherever they are."* and drop `ONE ACCOUNT · EVERY SCREEN` |
| `B3` screen share | Drop it. The beat works on `B1`+`B2` alone |
| Any of `C1`–`C4` | Drop the whole of Beat 4 and use the 60-second cutdown |
| `D1` accent change | **Stop and capture it.** There is no substitute — it's the most persuasive ten seconds available |
| `F1` four devices | Composite from stills. If iOS and Windows stills don't exist, show Android + web only and change the line to *"Two apps, a browser, one account. Built by one person."* Do not fake a screenshot |
