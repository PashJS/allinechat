# Production: the Security spot

Built in code from the kit. There's no footage and no generative video. The
schematics, the app's approval dialog and every string come from
`../02-SCRIPT.md`; every claim is checked in `../06-CLAIMS.md`.

| File | What it does |
|---|---|
| `scene.html` | The film as a pure function of time, `seek(t)`: a small 3D engine on a canvas (camera path, wireframe models, light paths, glyph particles, bloom, motion blur), kinetic titles and the end card. It also exports the sound cue list |
| `render.js` | Headless Chromium: cues, review stills, or every frame piped to ffmpeg |
| `soundtrack.py` | The score (drone, sub heartbeat, clock ticks, bass, FM pluck) and the sound design (camera whips, data blips, glitches, impacts, bells, confirm), synthesised from the cue list |
| `build.py` | Cues → soundtrack → frames (3 workers) → two-pass H.264 at 5 Mbps |

```bash
python3 build.py                       # out/alline-security-tiktok-9x16.mp4
python3 build.py --upload              # out/alline-security-tiktok-9x16-upload.mp4
python3 build.py --youtube             # out/alline-security-youtube-16x9.mp4 (1920x1080)
node thumbnail.js 4.2                  # build/thumb-1920.png -> out/alline-security-youtube-thumbnail.png (1280x720)
python3 build.py --stills 7,23,31.5    # review frames in build/stills
```

| Output | What it's for |
|---|---|
| `out/alline-security-tiktok-9x16-upload.mp4` | **The TikTok upload**: no grain, black lifted a hair, `-tune animation` |
| `out/alline-security-tiktok-9x16.mp4` | Master with fine grain, for Reels and Shorts |
| `out/alline-security-youtube-thumbnail.png` / `.jpg` | YouTube thumbnail, 1280×720: a frame of the film at 4.2 s with "We can't read this." |
| `out/alline-security-youtube-16x9.mp4` | **YouTube**, 1920×1080: a wider lens, the action shifted right, titles in a left column |

Both: 42.7 s, 1080×1920, 30 fps, AAC 48 kHz, −14 LUFS integrated, −1 dBTP.
