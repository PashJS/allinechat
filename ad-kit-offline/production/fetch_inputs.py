"""Download the Higgsfield plates and voiceover takes listed in inputs/manifest.json.

    python3 fetch_inputs.py

Needs outbound HTTPS to the manifest's base_url host.
"""

import json
import os
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def get(url, dst):
    if os.path.exists(dst) and os.path.getsize(dst) > 0:
        print("  have", os.path.relpath(dst, HERE))
        return
    with urllib.request.urlopen(url, timeout=60) as r, open(dst + ".part", "wb") as f:
        f.write(r.read())
    os.replace(dst + ".part", dst)
    print("  got ", os.path.relpath(dst, HERE))


def main():
    m = json.load(open(os.path.join(HERE, "inputs", "manifest.json")))
    base = m["base_url"]
    os.makedirs(os.path.join(HERE, "inputs", "plates"), exist_ok=True)
    os.makedirs(os.path.join(HERE, "inputs", "vo"), exist_ok=True)
    for name, p in m["plates"].items():
        get(base + p["file"], os.path.join(HERE, "inputs", "plates", name + ".png"))
    for name, v in m["voiceover"]["sources"].items():
        get(base + v["file"], os.path.join(HERE, "inputs", "vo", name + ".wav"))


if __name__ == "__main__":
    main()
