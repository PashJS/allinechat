# Alline Nearby: Ad Production Kit

A kit for producing a **30-second vertical spot** about one Alline Chat feature:
**Nearby**, which lets two phones message each other with no internet and no
mobile data.

This kit is the companion to `../ad-kit/`, the 75-second product film. Brand,
type and logo are the same. What's new here:

- **Full, paste-ready prompts** for every AI tool in the pipeline: editor,
  video generation, stills, voice, music, copy and subtitles.
- **Real screenshots** of the feature.
- **A claims sheet.** This feature has sharp limits, and the ad must stay
  inside them.

**Hand this whole folder to the AI or person doing the edit.** The footage is
the one thing it doesn't contain. `04-CAPTURE-CHECKLIST.md` covers it, and it
takes about an hour with two Android phones.

---

## Read in this order

| File | What it is | Who it's for |
|---|---|---|
| `07-CLAIMS.md` | **What the ad may and may not say. Read it first.** | Everyone |
| `01-BRIEF.md` | Goal, audience, formats, what winning looks like | The AI, first |
| `02-SCRIPT.md` | 30 s script, plus a 15 s cutdown and a 6 s bumper | The AI |
| `03-SHOTLIST.md` | Every shot and the asset that fills it | The AI + you |
| `04-CAPTURE-CHECKLIST.md` | **Your job.** Two phones, one hour | You |
| `05-BRAND.md` | Colour, type, logo and voice rules | The AI |
| `06-PROMPTS.md` | **Every prompt, complete and ready to paste** | Whoever runs the tools |

## What's in the box

```
assets/screenshots/            Real captures of Nearby from the Galaxy
  01-sound-listening.png        Sound route, listening
  02-sound-sending.png          "Here" going out by sound, wave active
  03-sound-sent.png             Same message, finished
  04-nearby-searching.png       Nearby route, looking for the other phone
  05-entry-point-header.png     Where it opens: the monitor icon on Chats
  app-reference/                Six app screenshots from the first kit
                                (fabricated demo content)
  README.md                     What each frame shows and how to use it
assets/logo/                   Wordmark (SVG) and app icon
assets/fonts/                  Inter, the app's typeface
assets/brand-tokens.json       Palette and type, machine-readable
captures/                      EMPTY: your footage goes here
```

## The rule that overrides everything

**Every frame of the app on screen must be real footage of the real app.**

- No AI-generated phone screens.
- No mocked-up bubbles.
- No image-to-video of a screenshot.

AI is allowed for the *world around* the phones: a mountain ridge, a metro
platform, a festival crowd. Never for the product. `06-PROMPTS.md` enforces
this in every prompt it gives you.

## Before you send this anywhere

`captures/` will contain screen recordings. **Stage them:**

- Demo messages only.
- Nothing from a real conversation.
- Grant every permission *before* you hit record. The app shows raw error text
  until you do.

Uploading footage to an AI service publishes it to that service.
