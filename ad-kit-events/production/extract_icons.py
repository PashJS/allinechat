"""Lift SF glyphs out of the app's SFIcons.kt (Compose ImageVector builders)
into icons.json as SVG paths, so the film draws the app's own icons.

    python3 extract_icons.py
"""

import json
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "..", "..", "app", "src", "main", "java", "com", "alline", "chat", "SFIcons.kt")
WANT = ["Clock", "Location", "PersonFill", "Xmark", "ChevronLeft", "ChevronRight", "Plus", "Mic", "PhoneFill",
        "VideoFill", "Camera", "Doc", "SpeakerWave", "Flag", "Checkmark", "Person2Fill", "Bell"]


def parse(src):
    out = {}
    for m in re.finditer(r"val (\w+): ImageVector by lazy \{(.*?)\n    \}", src, re.S):
        name, body = m.group(1), m.group(2)
        vw = float(re.search(r"viewportWidth = ([\d.]+)f", body).group(1))
        vh = float(re.search(r"viewportHeight = ([\d.]+)f", body).group(1))
        paths = []
        for pm in re.finditer(r"path\((.*?)\) \{(.*?)\n            \}", body, re.S):
            rule = "evenodd" if "EvenOdd" in pm.group(1) else "nonzero"
            d = []
            for c in re.finditer(r"(moveTo|lineTo|quadTo|close)\(([^)]*)\)", pm.group(2)):
                nums = [n.rstrip("f") for n in re.findall(r"-?[\d.]+f", c.group(2))]
                d.append({"moveTo": "M", "lineTo": "L", "quadTo": "Q", "close": "Z"}[c.group(1)] + " ".join(nums))
            paths.append({"d": "".join(d), "rule": rule})
        out[name] = {"viewBox": f"0 0 {vw:g} {vh:g}", "paths": paths}
    return out


if __name__ == "__main__":
    allicons = parse(open(SRC).read())
    icons = {k: allicons[k] for k in WANT if k in allicons}
    icons["_source"] = "app/src/main/java/com/alline/chat/SFIcons.kt"
    json.dump(icons, open(os.path.join(HERE, "icons.json"), "w"), separators=(",", ":"))
    print(len(icons) - 1, "icons;", "missing:", [k for k in WANT if k not in allicons])
