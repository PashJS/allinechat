# Brief: "Plans that actually happen"

## The feature

**Events** in Alline Chat groups. Tap **+** in any group, choose **Event**,
give it a name, a time and a place. A full-width card lands in the chat. It
says *UPCOMING*, counts down (*4 days · 4 hours*), and shows who's coming
(*5 going · 1 maybe*). Everyone answers **Going**, **Maybe** or **Can't go**.
When the time comes, the card turns into **HAPPENING NOW**.

It's the fix for the most familiar thing in any group chat: forty messages
about a plan and still no plan.

## The one thing the spot must land

> The group chat can't make a plan. One event card can.

Everything serves that turn: **chaos → one tap → calm → it happens.**

## Where it runs

- **TikTok**: organic post first, then Promote or Spark Ads. This is the
  priority format.
- Reels and Shorts: the same file.
- 9:16 only. No 16:9 cut for this spot.

## Who's watching

People aged 18–34 in the US and Europe, scrolling fast with the sound often
on. They've all been in *that* group chat. They don't know Alline and don't
care yet. The first second has to be recognisable to them, not branded.

## What winning looks like

- The first frame is **already mid-chaos**: messages flying, no logo, no
  title card.
- Someone watching with the sound off still gets the joke and the fix from the
  headlines alone.
- The UI reads as a **real app**, not a concept, because it is rebuilt from
  the app's Compose code, measurement for measurement (`04-UI-SPEC.md`).
- It passes TikTok's ad review. `07-CLAIMS.md` and `08-TIKTOK.md` are written
  for that.

## Style

The same film language as the "Offline messages" spot, which worked:

- Apple-style motion graphics on a deep blue-black gradient.
- One rebuilt phone. Bold, **centred** Inter headlines above it that snap to
  the beat and to what the UI is doing.
- No voiceover. The sound is music plus sound design, with every UI event
  given a sound.
- New for this spot: **warm colour**. The Celebration event gradient (pink,
  orange, yellow) takes over the frame when the card lands. It's the only
  warm thing in the film, so it reads as relief.

## Deliverables

| File | Spec |
|---|---|
| Master | 24 s, 1080×1920, 30 fps, H.264 High, ~7 Mbps, AAC 48 kHz, −14 LUFS |
| TikTok upload cut | The same scene without grain and on a slightly lifted background, since TikTok's re-encode smears grain |
| 15 s cutdown | Scripted in `02-SCRIPT.md`, optional |

## Out of scope

- Voiceover, faces, people, stock footage.
- AI-generated images of the app. Every UI element is rebuilt in code.
- Any claim not on the green list in `07-CLAIMS.md`.
