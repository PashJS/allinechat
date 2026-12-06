# Production: the Events spot

The film is built in code from the kit. There's no footage and no generative
video. Every screen is rebuilt from the app's Compose source (`../04-UI-SPEC.md`).

| File | What it does |
|---|---|
| `scene.html` | The whole film as a pure function of time, `seek(t)`, on a 1080×1920 stage. It also exports the sound cue list |
| `icons.json` | The app's own SF glyphs, lifted from `SFIcons.kt` by `extract_icons.py` |
| `render.js` | Headless Chromium: cues, review stills, or every frame piped to ffmpeg |
| `soundtrack.py` | Music and sound design, synthesised from the cue list (the palette is shared with `../../ad-kit-offline/production/audio.py`) |
| `build.py` | Cues → soundtrack → frames (3 workers) → two-pass H.264 at 7 Mbps |

```bash
python3 build.py                        # out/alline-events-tiktok-9x16.mp4
python3 build.py --upload               # out/alline-events-tiktok-9x16-upload.mp4
python3 build.py --stills 0.05,9.7,14.5 # review frames in build/stills
```

| Output | What it's for |
|---|---|
| `out/alline-events-tiktok-9x16.mp4` | Master: fine film grain. Reels, Shorts, sharing |
| `out/alline-events-tiktok-9x16-upload.mp4` | **The TikTok upload**: no grain, lifted ground, `-tune animation`, so TikTok's re-encode stays clean |

Both: 24 s, 1080×1920, 30 fps, H.264 High at about 7 Mbps (about 21 MB),
AAC 48 kHz, −14 LUFS integrated, −1 dBTP.
