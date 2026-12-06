"""Build the motion-graphics spot (Apple-style, rebuilt UI, no voiceover).

    python3 mg/build.py                # TikTok 9:16 and YouTube 16:9
    python3 mg/build.py tiktok
    python3 mg/build.py --stills 2.9,5.9,14.3   # review frames only
    python3 mg/build.py --4k           # 2160x3840 / 3840x2160 at 22 Mbps (~85 MB,
                                       # under GitHub's 100 MB file limit)
    python3 mg/build.py tiktok --upload  # TikTok upload file: static dither, no
                                         # moving grain for TikTok to smear
    python3 mg/build.py tiktok --promote # upload file for TikTok Promote: also no
                                         # imitation status bar / close button, and
                                         # "ALLINE CHAT" over the title
    python3 mg/build.py tiktok --tiktok-best  # built for TikTok's compression: 1080x1920
                                              # 30 fps H.264, lifted ground, no grain
    python3 mg/build.py --hfr          # 2160p at 120 fps (HEVC 10-bit) plus 2160p60
                                       # (H.264) from the same frames, Promote-safe
                                       # scene, rendered by parallel workers

Needs node + playwright (Chromium), python3 with numpy/scipy/pyloudnorm, and
ffmpeg (or `pip install imageio-ffmpeg`). Nothing is downloaded.
"""

import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

import build as base   # noqa: E402  (ffmpeg_bin, node_env)
import mg_audio        # noqa: E402
import video           # noqa: E402

OUT = os.path.join(os.path.dirname(HERE), "out")
BUILD = os.path.join(os.path.dirname(HERE), "build", "mg")
NAMES = {"tiktok": "alline-offline-messages-tiktok-9x16.mp4",
         "youtube": "alline-offline-messages-youtube-16x9.mp4"}
KBPS_4K = 22000
HFR_FPS = 120
HFR_MAXRATE = "24M"     # caps each 30 s file near 92 MB, under GitHub's 100 MB limit


def node(*args):
    subprocess.run(["node", os.path.join(HERE, "render.js"), *args], check=True, env=base.node_env())


def render_hfr(f, mix, ff, workers=3):
    """2160p at 120 fps: split the 3600 frames across workers, join the segments
    without re-encoding, then make the 120 fps and 60 fps deliverables."""
    env = dict(base.node_env(), MG_SCALE="2", MG_FPS=str(HFR_FPS), MG_GRAIN="static", MG_SAFE="1")
    n = int(round(30.0 * HFR_FPS))
    cuts = [round(n * k / workers) for k in range(workers + 1)]
    segs, procs = [], []
    for k in range(workers):
        seg = os.path.join(BUILD, f"{f}-hfr-seg{k}.mkv")
        segs.append(seg)
        procs.append(subprocess.Popen(["node", os.path.join(HERE, "render.js"), f, "video", seg, ff],
                                      env=dict(env, MG_RANGE=f"{cuts[k]}:{cuts[k + 1]}")))
    if any(p.wait() for p in procs):
        raise SystemExit("a render worker failed")
    lst = os.path.join(BUILD, f"{f}-hfr-segs.txt")
    with open(lst, "w") as fh:
        fh.writelines(f"file '{s}'\n" for s in segs)
    master = os.path.join(BUILD, f"{f}-hfr-master.mkv")
    subprocess.run([ff, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", lst, "-c", "copy", master], check=True)
    for s in segs + [lst]:
        os.remove(s)

    tags = ["-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709"]

    def mux(video_only, out):
        # Audio goes on afterwards by stream copy: encoding 4K120 video with the
        # audio and -shortest in one ffmpeg 7 run buffered without bound (11 GB, killed).
        subprocess.run([ff, "-y", "-loglevel", "error", "-i", video_only, "-i", mix, "-map", "0:v", "-map", "1:a",
                        "-c:v", "copy", "-c:a", "aac", "-b:a", "320k", "-ar", "48000", "-shortest",
                        "-movflags", "+faststart", out], check=True)
        os.remove(video_only)
        print("[out]", out)

    tmp120 = os.path.join(BUILD, f"{f}-2160p{HFR_FPS}-video.mp4")
    # 120 fps: HEVC Main 10 (4K120 needs H.264 level 6, which few decoders take;
    # HEVC 5.2 plays on current phones, GPUs and VLC). 10-bit also kills banding.
    subprocess.run([ff, "-y", "-loglevel", "error", "-i", master, "-map", "0:v", "-c:v", "libx265", "-preset", "faster",
                    "-crf", "16", "-pix_fmt", "yuv420p10le", "-tag:v", "hvc1",
                    "-x265-params", f"vbv-maxrate={int(HFR_MAXRATE[:-1]) * 1000}:vbv-bufsize={int(HFR_MAXRATE[:-1]) * 2000}:aq-mode=3"
                    ":frame-threads=2:pools=4:rc-lookahead=15:lookahead-slices=4:log-level=error"] + tags + [tmp120], check=True)
    mux(tmp120, os.path.join(OUT, NAMES[f].replace(".mp4", f"-2160p{HFR_FPS}.mp4")))
    tmp60 = os.path.join(BUILD, f"{f}-2160p60-video.mp4")
    # 60 fps (YouTube's maximum): every other frame of the same render, H.264 for
    # universal playback
    subprocess.run([ff, "-y", "-loglevel", "error", "-i", master, "-map", "0:v", "-vf", "fps=60", "-c:v", "libx264",
                    "-preset", "medium", "-crf", "15", "-maxrate", HFR_MAXRATE, "-bufsize", "48M",
                    "-pix_fmt", "yuv420p", "-profile:v", "high", "-level:v", "5.2"] + tags + [tmp60], check=True)
    mux(tmp60, os.path.join(OUT, NAMES[f].replace(".mp4", "-2160p60.mp4")))
    os.remove(master)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    uhd = "--4k" in sys.argv
    best = "--tiktok-best" in sys.argv
    if best:
        os.environ.update(MG_SAFE="1", MG_TT="1", MG_GRAIN="none")
    promote = "--promote" in sys.argv
    upload = "--upload" in sys.argv or promote
    if uhd:
        os.environ["MG_SCALE"] = "2"
    if upload:
        os.environ["MG_GRAIN"] = "static"
    if promote:
        os.environ["MG_SAFE"] = "1"
    os.makedirs(BUILD, exist_ok=True)
    os.makedirs(OUT, exist_ok=True)
    if "--stills" in sys.argv:
        times = args[-1]
        for f in args[:-1] or ["tiktok", "youtube"]:
            node(f, "stills", os.path.join(BUILD, "stills"), times)
        return
    formats = args or ["tiktok", "youtube"]
    cues = os.path.join(BUILD, "cues.json")
    node(formats[0], "cues", cues)                     # the scene is the source of truth for timing
    mix = os.path.join(BUILD, "mix.wav")
    print("[audio]", mg_audio.build(mix, cues))
    ff = base.ffmpeg_bin()
    if "--hfr" in sys.argv:
        for f in formats:
            render_hfr(f, mix, ff)
        return
    for f in formats:
        master = os.path.join(BUILD, f"{f}{'-4k' if uhd else ''}{'-best' if best else '-promote' if promote else '-upload' if upload else ''}-master.mkv")
        node(f, "video", master, ff)
        if uhd:
            out4k = os.path.join(OUT, NAMES[f].replace(".mp4", "-4k.mp4"))
            video.encode_final(master, mix, out4k, ff, remove_master=False, kbps=KBPS_4K)
            print("[out]", out4k)
            # the 1080p cut comes from the same 4K master, downscaled
            hd = "1080x1920" if f == "tiktok" else "1920x1080"
            out = os.path.join(OUT, NAMES[f])
            video.encode_final(master, mix, out, ff, kbps=video.VIDEO_KBPS, size=hd)
        else:
            tag = "-tiktok-best" if best else "-promote" if promote else "-upload" if upload else ""
            out = os.path.join(OUT, NAMES[f].replace(".mp4", tag + ".mp4"))
            video.encode_final(master, mix, out, ff, tune="animation" if best else None)
        print("[out]", out)


if __name__ == "__main__":
    main()
