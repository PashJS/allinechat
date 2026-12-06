"""Build the Security spot.

    python3 build.py                  # master: fine grain, 1080x1920, 30 fps, 42.7 s
    python3 build.py --upload         # TikTok upload cut: no grain, black lifted a hair
    python3 build.py --youtube        # 16:9 1920x1080 for YouTube
    python3 build.py --stills 0.05,9.7,14.5   # review frames only (build/stills)

Needs node + playwright (Chromium), python3 with numpy/scipy/pyloudnorm, and
ffmpeg. Reuses the helpers of ../../ad-kit-offline/production (ffmpeg lookup,
node environment, two-pass encode, the synth palette). Nothing is downloaded.
"""

import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SHARED = os.path.join(HERE, "..", "..", "ad-kit-offline", "production")
sys.path.insert(0, SHARED)

import build as base   # noqa: E402  (ffmpeg_bin, node_env)
import video           # noqa: E402  (encode_final: two-pass H.264)

sys.path.insert(0, HERE)
import soundtrack      # noqa: E402  (this spot's music and sound design)

BUILD = os.path.join(HERE, "build")
OUT = os.path.join(HERE, "out")
NAME = "alline-security-tiktok-9x16"
FPS = 30
KBPS = 5000
DUR = 16 * 8 / 3          # 16 bars at 90 BPM = 42.67 s


def node(*args, env=None):
    subprocess.run(["node", os.path.join(HERE, "render.js"), *args], check=True, env=env or base.node_env())


def render_master(master, ff, env, workers=3):
    """Split the frames across Chromium workers, then join without re-encoding."""
    n = int(round(DUR * FPS))
    cuts = [round(n * k / workers) for k in range(workers + 1)]
    segs, procs = [], []
    for k in range(workers):
        seg = master.replace(".mkv", f"-seg{k}.mkv")
        segs.append(seg)
        procs.append(subprocess.Popen(["node", os.path.join(HERE, "render.js"), "video", seg, ff],
                                      env=dict(env, MG_RANGE=f"{cuts[k]}:{cuts[k + 1]}")))
    if any(p.wait() for p in procs):
        raise SystemExit("a render worker failed")
    lst = master.replace(".mkv", "-segs.txt")
    with open(lst, "w") as fh:
        fh.writelines(f"file '{s}'\n" for s in segs)
    subprocess.run([ff, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", lst, "-c", "copy", master], check=True)
    for s in segs + [lst]:
        os.remove(s)


def main():
    os.makedirs(BUILD, exist_ok=True)
    os.makedirs(OUT, exist_ok=True)
    upload = "--upload" in sys.argv
    youtube = "--youtube" in sys.argv
    env = base.node_env()
    if youtube:
        env["MG_FMT"] = "youtube"
    if upload:
        env.update(MG_TT="1", MG_GRAIN="none")
    if "--stills" in sys.argv:
        node("stills", os.path.join(BUILD, "stills"), sys.argv[-1], env=env)
        return
    cues = os.path.join(BUILD, "cues.json")
    node("cues", cues, env=env)                       # the scene is the source of truth for timing
    mix = os.path.join(BUILD, "mix.wav")
    print("[audio]", soundtrack.build(mix, cues))
    ff = base.ffmpeg_bin()
    master = os.path.join(BUILD, f"master{'-upload' if upload else ''}{'-youtube' if youtube else ''}.mkv")
    render_master(master, ff, env)
    name = "alline-security-youtube-16x9" if youtube else NAME
    out = os.path.join(OUT, name + ("-upload" if upload else "") + ".mp4")
    # 5 Mbps: plenty for flat line art, and keeps 42.7 s under 30 MB
    video.encode_final(master, mix, out, ff, kbps=KBPS, tune="animation" if upload else None)
    print("[out]", out)


if __name__ == "__main__":
    main()
