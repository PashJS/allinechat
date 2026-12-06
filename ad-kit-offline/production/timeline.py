"""The edit, in seconds. Picture (video.py) and sound (audio.py) both read it.

Beats follow 02-SCRIPT.md. Where the kit calls for footage that doesn't exist
yet (N1, N3-rec, N4-rec), the shot uses the real screenshots in
assets/screenshots/ instead, composited onto generated plates whose screens
are black (06-PROMPTS.md, section C). Nothing on a phone screen is generated.
"""

FPS = 30
DURATION = 30.0

# ---- Picture -------------------------------------------------------------
# Each shot: (id, start, end). Transitions are handled in video.py.
SHOTS = [
    ("ridge",       0.0,  8.2),   # W1  dead zone (generated plate, no screens)
    ("basalt",      8.2,  11.8),  # N3-cam stand-in: two phones, Nearby route
    ("insert_near", 11.8, 16.6),  # N3-rec stand-in: the Nearby screen itself
    ("hands",       16.6, 23.4),  # N4-cam stand-in: Sound route, "Here" leaves
    ("endcard",     23.4, 30.0),  # G1  wordmark, one sweep
]

# The equaliser wave from the Nearby screen, used only as a transition
# (05-BRAND.md: "for transitions only, never on the end card").
WAVE_TRANSITIONS = [(7.25, 8.55), (22.75, 23.55)]

# Left phone in the hands shot switches from "Listening..." to "Here" going out.
SOUND_SEND_AT = 18.2

# ---- Words ---------------------------------------------------------------
# Voiceover lines (06-PROMPTS.md E2), cut from Higgsfield takes per
# inputs/manifest.json -> voiceover.edits. Times are where each line starts.
VO = [
    ("no_signal", 1.0,  "No signal."),
    ("talks",     9.0,  "Alline talks to the phone next to you."),
    ("directly",  12.7, "Directly."),
    ("even",      19.0, "Even by sound."),
    ("alline",    24.2, "Alline."),
    ("still",     25.45, "Still a conversation."),  # 0.4 s after "Alline." (E2)
]

# Burned-in captions carry the VO verbatim (06-PROMPTS.md G1), so the spot
# works muted. (start, end, text)
CAPTIONS = [
    (1.0,  7.2,  "No signal."),
    (9.0,  16.4, "Alline talks to the phone next to you. Directly."),
    (19.0, 22.8, "Even by sound."),
    (24.2, 30.0, "Alline. Still a conversation."),
]

# On-screen statements (02-SCRIPT.md, Beats 3 and 4).
STATEMENTS = [
    (12.0, 16.4, "NO INTERNET ·\nNO MOBILE DATA"),
    (18.6, 22.8, "SAME ROOM ·\nBY SOUND"),
]

# ---- Sound ---------------------------------------------------------------
MUSIC_START = 10.0     # "Music enters very low at 0:10"
MUSIC_END = 28.0       # "resolves and stops at 0:28", then two seconds of silence
BPM = 84
