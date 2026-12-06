# Brief: "Not even we can read them"

## The subject

How Alline Chat's encryption actually works, explained in 43 seconds without
a voice. Not "we care about your privacy". The mechanism: keys made on your
device, a new key for every message, that key sealed for each of your
devices, a server that stores what it can't open, and a new device that can't
get in without your approval.

## The one thing the film must land

> We run the servers, and we still can't read your messages. Not because we
> promise not to. Because we don't have the keys.

## Audience

People who've heard "end-to-end encrypted" so often it means nothing: 18–40,
US and Europe, somewhat technical, sceptical of privacy marketing. They
respect a product that shows its working. The honest limits (metadata is
visible, and the database-leak picture shows it) *add* credibility with them.

## Where it runs

TikTok first (9:16, 1080×1920), then Reels and Shorts. It also works pinned
on a profile as "how it works".

## Tone: serious

This is the opposite of the Events spot. No warmth, no jokes, no bounce.

- **Dark**: near-black, a faint technical dot grid, thin white lines.
- **Precise**: monospace labels, real algorithm names, real envelope format.
- **Calm and confident**: nothing shouts. Short declarative lines.
- **Honest**: it shows what the server *can* see as well as what it can't.

## Different from the last two spots, on purpose

| | Offline messages / Events | **Security** |
|---|---|---|
| Layout | Centred Apple headlines over a device | **One continuous 3D camera move**, with left-aligned titles in the top third |
| Type | Inter only | Inter for statements, **JetBrains Mono** for data and labels |
| Picture | Rebuilt app screens, gradients, glows | **A dark 3D space**: wireframe phones, a server and a laptop, glowing keys and envelopes on light paths, drifting ciphertext |
| Text motion | Word-by-word blur reveals | **Decryption reveals**: characters scramble, then lock into place |
| Transitions | Springs, whooshes | **No cuts**: the camera whips from beat to beat with real motion blur |
| Music | Warm felt piano, pad, 84–100 BPM major | **Dark electronic, 90 BPM, D minor**: sub pulse, clock-tick hats, a cold FM bell motif, data-glitch bursts, and silence where it matters |

## Deliverables

| File | Spec |
|---|---|
| `production/out/alline-security-tiktok-9x16-upload.mp4` | The TikTok upload. 42.7 s, 1080×1920, 30 fps, no grain |
| `production/out/alline-security-tiktok-9x16.mp4` | Master with fine grain, for Reels and Shorts |
| `production/out/alline-security-youtube-16x9.mp4` | YouTube, 1920×1080: the same film reframed with titles in a left column, the action in the right two thirds, and the close shots pulled back |

Both H.264 High at up to 5 Mbps (line art on black needs little), AAC 48 kHz, −14 LUFS, under 30 MB.
