# Server-side patch — fix Bug 5 (mp4 bytes stored under `.jpg`)

The Android client currently uploads videos via the only route the server accepts:
`POST /upload/image` with `Content-Type: image/jpeg`. That works because Express's
body parser is image-only, but it has two ugly side-effects:

1. Mp4 files end up stored as `.jpg` (e.g. `/images/06557128ebbc1d4397d019c2.jpg`).
2. Any code that ever interprets the URL by extension breaks on those entries.

## What needs to change on the server

Add a real video upload route to your Express app. The client already prefers it
(see `NetworkModule.uploadVideo` — `/upload/video` is the second attempt; once
this route returns 2xx, the client will use it from then on without any further
release).

```js
// Wherever your other upload routes live (likely the same file as /upload/image).
const express   = require('express');
const fs        = require('fs');
const path      = require('path');
const crypto    = require('crypto');
const router    = express.Router();

// Accept video/* request bodies up to 100 MB (matches the client's
// MAX_UPLOAD_BYTES cap). bodyParser.raw avoids multer's multipart overhead —
// the client always posts raw bytes.
const videoBody = express.raw({
  type:  ['video/*', 'application/octet-stream'],
  limit: '100mb'
});

router.post('/upload/video', videoBody, (req, res) => {
  if (!req.body || req.body.length === 0) {
    return res.status(400).json({ error: 'Empty body' });
  }

  // Pick the extension from the request's declared content type. We sniff for
  // common containers but default to .mp4 since that's what the recorder ships.
  const ct  = (req.headers['content-type'] || 'video/mp4').toLowerCase();
  const ext = ct.includes('webm')   ? 'webm'
            : ct.includes('quicktime') ? 'mov'
            : ct.includes('3gp')    ? '3gp'
            : 'mp4';

  const id   = crypto.randomBytes(12).toString('hex');
  const file = `${id}.${ext}`;
  const dest = path.join(__dirname, '..', 'videos', file); // adjust to your tree

  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFile(dest, req.body, err => {
    if (err) return res.status(500).json({ error: 'write failed' });
    res.json({ url: `/videos/${file}` });
  });
});

module.exports = router;
```

Plus the corresponding static-serve so the URL actually resolves:

```js
// app.js / index.js
app.use('/videos', express.static(path.join(__dirname, 'videos'), {
  // Required so the Android MediaPlayer can stream chunks instead of pulling
  // the whole file before starting playback.
  acceptRanges: true,
  // mp4/webm/mov detection happens automatically when the file extension is
  // correct (which it now is).
}));
```

## After deploy

- New uploads should land as `/videos/<hash>.mp4` (or `.webm`/`.mov`).
- The client's existing waterfall already tries `/upload/video` ahead of the
  `image/jpeg` workaround, so no client release is needed — first send after the
  server rolls out will use the new route.
- Old `/images/*.jpg` entries that are actually mp4 bytes keep working because
  Android's `MediaPlayer` sniffs content rather than relying on the extension.
  No migration required; the historical mess just stops growing.

## Optional: kill the workaround on the client

Once you've confirmed the new route works, the `RAW POST /upload/image` +
`image/jpeg` fallback in `NetworkModule.uploadVideo` can be removed. Leave it
in place for one or two release cycles as a safety net, then drop it.
