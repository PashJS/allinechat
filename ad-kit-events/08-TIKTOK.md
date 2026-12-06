# TikTok: specs, safe zones, posting

## File

| | |
|---|---|
| Upload file | `production/out/alline-events-tiktok-9x16-upload.mp4` |
| Size | 1080×1920, 30 fps, 24 s, H.264 High, AAC 48 kHz, −14 LUFS |
| Why this one | No film grain (TikTok's re-encode turns grain into blotches) and a slightly lifted dark ground (near-black gradients band after compression) |

## Safe zones used

- Top 150 px: TikTok's top bar. Only the background is here.
- Right 140 px from y 900: the like, comment and share rail. Only
  right-aligned *outgoing* bubbles come near it, and they stop at x 951.
- Bottom 440 px: the caption and, in ads, the CTA. The viewport ends at y 1500.
- The cover crop is the centre 3:4 (y 240–1680). The cover frame is chosen to
  sit inside it.

## Posting (organic)

1. Upload from the phone's gallery. **Save** the file to Photos or Gallery
   first; don't send it through a messenger, which recompresses it.
2. Turn **Upload HD** on (Settings → Data saver off).
3. Caption: from `06-PROMPTS.md` §G. **No link.**
4. **More options → Content disclosure → Your brand**: on.
5. Post once. **Don't delete and re-upload** the same video; duplicates look
   like spam to the review.
6. Wait about 24 hours. In Analytics, check that views come from *For You*.
   If the post shows *"Not eligible for For You feed"*, open it and tap
   **Request review** before trying Promote.

## Promote

- Goal: **More video views** or **More followers**. Not *Website visits*:
  that sends the reviewer to the website and its APK download.
- Audience: automatic, or custom by age and interests. Promote's location
  targeting is limited. For **US and EU country targeting**, use Ads Manager.

## Ads Manager (for US and Europe)

- Campaign objective: **Reach** or **Video views**, with **Spark Ads** using
  the organic post, so likes and comments stay on the post.
- Targeting: pick the countries (US, UK, DE, FR, NL, the Nordics), 18+.
- If an ad is rejected, Ads Manager names the policy. Send the exact text so
  it can be fixed.
- App-install objectives need a Google Play or App Store listing. Alline is
  currently an APK from its website, so **don't** run app-install campaigns.

## Why this spot should clear review

| Risk seen before | Here |
|---|---|
| Imitation system UI (status bar, × button) | None. The viewport shows only the app |
| Off-platform push (URL on the end card) | None. The wordmark and one line |
| Hard technical claims ("no internet") | Only what the UI demonstrates: an event, answers, a countdown |
| Regulated goods | Pizza. No drinks |
| Duplicate uploads | New video, new audio |
