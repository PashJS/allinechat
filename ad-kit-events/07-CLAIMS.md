# Claims: what this ad may say

**Read this first.** Every line was checked against the code on 29 September
2026: `app/src/main/java/com/alline/chat/Events.kt`, `EventScreens.kt`,
`FileAttach.kt`, `NetworkModule.kt` (`EventReminders`) and the reminder sweep
in `server/dist/index.js`. When the feature changes, re-check this sheet.

---

## ✅ True today: say it freely

| Claim | Why it's true |
|---|---|
| "Make it an event." / "Turn the plan into an event." | Any group's attach menu has **Event** as its first row (`FileAttach.kt`, `onEvent`). |
| "Going. Maybe. Can't go." | The three RSVP answers, word for word (`rsvpLabel`). |
| "Everyone sees who's coming." | The card and the event screen show the same live summary, e.g. *5 going · 1 maybe*, updated over the socket. |
| "It counts down." | The card and the event screen count down on every member's phone (`countdownText`, `rememberEventClock`). |
| "It's happening." / *HAPPENING NOW* | The card flips to the green-dot *HAPPENING NOW* badge at the start time. |
| "Reminds the group before it starts." | The server pushes reminders at the offsets the creator ticks (1 week to 5 minutes before), plus an "is starting now" notice. |
| "In your group chats." | Events live inside groups. |

## ⚠️ True only with care: say it exactly this way

| Claim | Rule |
|---|---|
| **Reminders** | Say "reminds the group". **Not "everyone"**: people who muted the group or answered *Can't go* are skipped on purpose. **Never show a push notification banner.** It is imitation system UI, which TikTok's review rejects. Show the in-app *REMIND MEMBERS* checkboxes instead. |
| **Countdown text** | Use only the app's real formats: `4 days · 4 hours`, `Tomorrow · 5 hours`, `7 hours · 12 min`, `Starts in 45 minutes`, `Happening now`. **No ticking seconds.** The app never shows seconds. |
| **Badges** | Use only `UPCOMING`, `STARTING SOON` (inside the last hour), `HAPPENING NOW`. |
| **Appearances** | Only the four real ones: Night sky, Celebration, Minimal, Gradient, with their real colours (`EventAppearances`). |
| **Platforms** | Show Android only. Don't say or show that Events work on iPhone, Windows or the web. |

## ❌ Not true today: never say, show or imply

| Don't | Why |
|---|---|
| Calendar sync, "adds to your calendar" | There is none. The alarm option opens the phone's own clock app, and only the creator sets it. |
| A map tile or map preview on the card | The card shows a pin icon and a place name, never a map. |
| Tickets, payments, splitting a bill, polls in a group | None exist for events. Polls are channel-owner only. |
| Events in one-to-one chats | Groups only. |
| Numbers: users, groups, events created, "never miss a plan again" | Nothing is measured. No absolute promises. |
| Encryption, privacy or security claims | Not this spot's subject. Keep it single-minded. |

---

## Platform rules that shape the copy (TikTok Promote and Ads)

These are here because the last Alline spot was rejected by TikTok Promote.
They are guardrails, not guesses at the reason.

| Rule | What it means for this spot |
|---|---|
| **No imitation system UI** | No phone status bar (clock, signal, battery), no notification banners, no OS dialogs, no "×" or fake buttons outside the app's own UI. The phone shows **only** the app. |
| **No off-platform push** | No URL, no "download", no "link in bio", no QR code, in picture or sound. The end card is the wordmark and a line of copy. |
| **Regulated goods** | Nothing about alcohol, vapes, gambling or medicine. The plan is **pizza on a roof**. No drinks emoji, no bottles, no "bar". |
| **Photosensitivity** | Nothing flashes more than three times a second. The chat "chaos" scrolls. It never strobes. |
| **Real people and brands** | Invented first names only (Mia, Leo, Sam, Noor, Ava). No brand names, no real addresses. |
| **Original audio** | All music and sound effects are synthesised for this spot. No licensed or trending tracks. |
| **Disclosure** | When posting: **Content disclosure → Your brand** on. |
