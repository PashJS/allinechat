# Claims: what this ad may say

**Read this before writing a single line of copy.**

Nearby works, and it's genuinely unusual for a messenger to have it. It also
has hard limits today. An ad that implies a missing capability gets caught
the first time a viewer tries it. For an app whose whole pitch is "this is
real", that costs more than any claim earns.

Every line below was checked against the code on 28 September 2026. The full
engineering write-up is in `docs/offline-messaging/ANALYSIS.md`, in the repo
this kit lives in. When the app changes, this sheet changes. Don't reuse it
blind.

---

## ✅ True today: say it freely

| Claim | Why it's true |
|---|---|
| "Message the phone next to you with no internet." | Nearby, Bluetooth, Wi-Fi Direct and Sound all run phone-to-phone, with no server and no data connection. |
| "No mobile data. No Wi-Fi network." | The phones talk over their own radios, or over sound. Airplane mode with Bluetooth and Wi-Fi switched back on is enough. |
| "Even by sound." | Sound mode really sends a message through the speaker and microphone, above most people's hearing. **Only a word or two;** see below. |
| "Built into Alline." | It's a screen in the app, one tap from Chats. |

## ⚠️ True only with care: say it exactly this way

| Claim | Rule |
|---|---|
| **Sound mode** | Show only **very short words**: "Hi", "Here", "Ok", "On it". **Nothing over 7 letters.** Longer messages don't arrive today. **Never** show or say "Delivered" for sound. The sender's phone reads "Sent", so frame the *receiving* phone instead. |
| **Range** | Say "nearby", "same room", "across the room". **No metres.** The in-app numbers (1–3 m, 30–100 m) are estimates nobody has measured. |
| **Android** | Everything filmed is Android ↔ Android. If the footage has two Android phones, you can say "phone to phone". |

## ❌ Not true today: never say, show or imply

| Don't | Why |
|---|---|
| "iPhone to Android" / "works across platforms" / an iPhone and an Android side by side exchanging messages offline | There is **no** offline route between iPhone and Android yet. The iPhone app even shows a "works with Android" label that's wrong. Don't let footage repeat it. |
| "Encrypted" / "private" / "secure" / a padlock, **about offline messages** | Online messages are end-to-end encrypted. Offline messages are **not**. The iPhone app says so in orange. The encryption line belongs to the online app only, and never in this spot. |
| "Delivered ✓✓" on screen | On Sound it never appears. On the other routes it currently means "left this phone", not "arrived". Don't feature the tick. |
| "Saved" / "syncs when you're back online" / the offline message later appearing in a normal chat | Offline messages live only on that screen and vanish when it closes. |
| "For emergencies" / disaster, rescue, search, SOS imagery | It isn't built or tested as a safety tool, and it only works when both phones have the screen open. An ad that suggests people can rely on it when it matters most is the one claim that could genuinely hurt someone. |
| "Works in your pocket" / "always on" / a phone receiving with its screen off | It only receives while the Nearby screen is open. |
| "Talk to anyone nearby" / strangers connecting | It connects to whoever else has the screen open. Presenting that as a feature invites the question "can strangers message me?", and today the answer is yes. |
| Any number: speed, range, number of phones | None of them are measured. |

---

## If the product changes

The engineering fix list (in the analysis file) would unlock stronger claims:
iPhone ↔ Android, encrypted offline messages, messages that stay in the chat,
long messages by sound. **None of them may be claimed until that version is
installed and filmed working.** If it happens before the edit, the script
has marked slots for them (`02-SCRIPT.md`, "Upgrade beats").
