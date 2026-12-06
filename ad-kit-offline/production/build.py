"""Build both spots.

    python3 build.py                 # TikTok 9:16 and YouTube 16:9
    python3 build.py tiktok          # one format
    python3 build.py --stills        # also write contact sheets of key frames

Needs: python3 with numpy, scipy, pillow, pyloudnorm; node with playwright
(Chromium) for type; ffmpeg (or `pip install imageio-ffmpeg`).
Inputs: inputs/plates/*.png and inputs/vo/*.wav (fetch_inputs.py).
Outputs: out/alline-nearby-tiktok-9x16.mp4, out/alline-nearby-youtube-16x9.mp4
"""

import json
import os
import shutil
import subprocess
import sys

import numpy as np
from PIL import Image

import audio
import video

HERE = os.path.dirname(os.path.abspath(__file__))


def ffmpeg_bin():
    exe = shutil.which("ffmpeg")
    if exe:
        return exe
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


def node_env():
    env = dict(os.environ)
    npm = shutil.which("npm")                  # npm.cmd on Windows
    root = subprocess.run([npm, "root", "-g"], capture_output=True, text=True).stdout.strip() if npm else ""
    local = os.path.join(HERE, "node_modules")  # `npm install playwright` in this folder also works
    env["NODE_PATH"] = os.pathsep.join(p for p in (env.get("NODE_PATH"), local, root) if p)
    chromium = "/opt/pw-browsers/chromium-1194/chrome-linux/chrome"
    if os.path.exists(chromium):
        env.setdefault("CHROMIUM", chromium)
    return env


def contact_sheet(frames, path, cols):
    keys = sorted(frames)
    ims = [Image.fromarray(frames[k]) for k in keys]
    w, h = ims[0].size
    s = 360 / max(w, h)
    tw, th = int(w * s), int(h * s)
    rows = (len(ims) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * tw, rows * th), (30, 30, 30))
    for i, im in enumerate(ims):
        sheet.paste(im.resize((tw, th), Image.LANCZOS), ((i % cols) * tw, (i // cols) * th))
    sheet.save(path)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    stills = "--stills" in sys.argv
    preview = "--preview" in sys.argv      # labelled render while inputs are missing
    formats = args or ["tiktok", "youtube"]
    os.makedirs(os.path.join(HERE, "out"), exist_ok=True)

    mix = os.path.join(HERE, "build", "mix.wav")
    report = audio.build(mix, os.path.join(HERE, "inputs", "vo"))
    print("[audio]", report)

    names = {"tiktok": "alline-nearby-tiktok-9x16.mp4", "youtube": "alline-nearby-youtube-16x9.mp4"}
    for f in formats:
        fmt = video.FORMATS[f]
        adir = os.path.join(HERE, "build", f)
        os.makedirs(adir, exist_ok=True)
        spec = os.path.join(adir, "assets.json")
        with open(spec, "w") as fh:
            json.dump(video.asset_spec(fmt, preview), fh, indent=1)
        subprocess.run(["node", os.path.join(HERE, "render_assets.js"), spec], check=True, env=node_env())
        out = os.path.join(HERE, "out", names[f])
        if preview:
            out = out.replace(".mp4", "-PREVIEW.mp4")
        frames = video.render(f, mix, out, ffmpeg=ffmpeg_bin(), preview_every=30 if stills else None)
        if stills:
            contact_sheet(frames, os.path.join(HERE, "build", f"{f}-sheet.png"), 6 if f == "tiktok" else 5)
        print("[out]", out)


if __name__ == "__main__":
    main()
