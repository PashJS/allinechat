# Alline — Ad Production Kit

Everything needed to produce a finished 75-second product film for Alline Chat.

**Hand this whole folder to the AI doing the edit.** It contains the script, the
shot list, the brand rules, and the logo/font files. The only thing missing is
footage — see `04-ASSETS-NEEDED.md`, which is your job and takes about 90 minutes.

---

## Read in this order

| File | What it is | Who it's for |
|---|---|---|
| `01-BRIEF.md` | Audience, goal, deadline, what winning looks like | The AI, first |
| `02-SCRIPT.md` | The script — voiceover, on-screen text, timing | The AI |
| `03-SHOTLIST.md` | Every shot, and which asset fills it | The AI + you |
| `04-ASSETS-NEEDED.md` | **Your capture checklist.** Start here | You |
| `05-BRAND.md` | Colours, type, logo rules, tone | The AI |

## What's already in the box

```
assets/logo/alline-wordmark.svg    The real logo, vector, gradient intact
assets/logo/alline-app-icon.png    App icon, 512px
assets/fonts/inter-latin.woff2     Inter — the app's actual typeface
assets/fonts/inter.css             @font-face declarations
assets/brand-tokens.json           Palette + type scale, machine-readable
assets/screenshots/                Six real captures from the shipping build,
                                   light and dark — READ ITS README FIRST, it
                                   describes the theme you're matching
captures/                          EMPTY — your footage goes here
```

**Start with `assets/screenshots/README.md`.** It's the fastest way to understand
what the product looks like, and it settles the light-vs-dark question.

## Before you send this anywhere

`captures/` will contain recordings of a real messenger. **Stage the content
first** — demo accounts, invented names, nothing from a real conversation.
Uploading footage to an external service publishes it, and a blurred name in a
32×32 avatar is still a real person's face. `04-ASSETS-NEEDED.md` lists the
demo cast to set up.

## Deadline

Submission: **30 September 2026.** Work backwards:

- **By 24 Sep** — all footage captured and in `captures/`
- **By 27 Sep** — first cut
- **By 29 Sep** — final export, with one day of slack

If time runs short, cut scope from the *middle* of the script, never the open or
the close. `02-SCRIPT.md` marks which beats are droppable and includes a 60-second
cutdown that's already been trimmed for you.
