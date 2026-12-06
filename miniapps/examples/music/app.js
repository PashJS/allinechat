/**
 * Alline Music — find songs, play previews, send them to friends.
 *
 * Built on Alline.Music (the Apple Music catalogue, 30-second previews and
 * Alline's own mini player), Alline.Chat.share and a shared collection for the
 * feed. Plain JavaScript, no imports.
 *
 *   Top Songs  what's most played on Apple Music in your country
 *   Search     any song, artist or album
 *   Feed       songs people on Alline Music posted for everyone
 *
 * Tap a song for its page: a now-playing screen in the colours of its cover.
 * Tap the play icon to hear it — the list it's in becomes the queue, and
 * Alline's mini player takes over (previous / pause / next). Apple Music is
 * credited where its catalogue shows, and every song opens there in full.
 */

const FEED = 'songs';
const CREDIT = 'Previews from Apple Music';

// ─── helpers ────────────────────────────────────────────────────────────────

function ago(ms) {
  const s = Math.max(0, Math.floor((Date.now() - ms) / 1000));
  if (s < 60) return 'just now';
  const m = Math.floor(s / 60);
  if (m < 60) return `${m}m ago`;
  const h = Math.floor(m / 60);
  if (h < 24) return `${h}h ago`;
  return `${Math.floor(h / 24)}d ago`;
}

/** A small cover for list rows (Apple serves any size from the same URL). */
function thumb(song) {
  return String(song.artwork || '').replace(/\/\d+x\d+bb\./, '/160x160bb.');
}

/** What went wrong, in words a person can act on. */
function why(err, fallback) {
  const m = (err && err.message) || '';
  if (/no such app/i.test(m)) return 'The feed is still being set up. Try again later.';
  return m || fallback;
}

/** What goes into a chat: the song, and its Apple Music link (it previews there). */
function shareText(song) {
  return `${song.title} · ${song.artist}\n${song.url}`;
}

/** A Shared item's value back into a song, refusing anything that isn't one. */
function songFrom(value) {
  const v = value || {};
  if (typeof v.id !== 'string' || typeof v.title !== 'string') return null;
  return {
    id: v.id,
    title: String(v.title).slice(0, 200),
    artist: String(v.artist || '').slice(0, 200),
    album: String(v.album || '').slice(0, 200),
    artwork: String(v.artwork || ''),
    preview: typeof v.preview === 'string' ? v.preview : null,
    url: String(v.url || ''),
    durationMs: Number(v.durationMs) || 0,
    year: String(v.year || ''),
    explicit: v.explicit === true,
  };
}

// ─── the player ─────────────────────────────────────────────────────────────
//
// Alline plays the music and draws the mini player; this app only follows
// along (Alline.on('music')) so every play icon for the current song shows
// pause while it plays — and turns back when it stops or the next one starts.

let now = { song: null, playing: false };
const playIcons = new Set(); // { button, id }

function isPlaying(id) {
  return !!(now.playing && now.song && now.song.id === id);
}

function paintPlays() {
  for (const entry of [...playIcons]) {
    if (entry.button._destroyed) { playIcons.delete(entry); continue; } // its page has gone
    const on = isPlaying(entry.id);
    entry.button.icon = on ? 'pause' : 'play';
    entry.button.label = on ? 'Pause' : 'Play';
  }
}

/** A play icon for `song`, playing it within `queue` (the list it's in). */
function playIcon(song, queue, { size = 'regular', style = 'plain' } = {}) {
  const on = isPlaying(song.id);
  const button = new AllineButton({
    icon: on ? 'pause' : 'play',
    label: on ? 'Pause' : 'Play',
    style,
    size,
    disabled: !song.preview,
  });
  playIcons.add({ button, id: song.id });
  button.onClick(() => toggle(song, queue));
  return button;
}

function toggle(song, queue) {
  if (now.song && now.song.id === song.id) {
    (now.playing ? Alline.Music.pause() : Alline.Music.resume()).catch(() => {});
    return;
  }
  // Not awaited: play() resolves when the music stops, not when it starts.
  Alline.Music.play(song, { queue: queue || [song] }).catch((err) =>
    Alline.UI.alert(why(err, 'Please try again.'), { title: 'Couldn’t play this song' }),
  );
}

// ─── a song, as a row ───────────────────────────────────────────────────────

/** Cover, title over artist, a play icon — tap the row for the song's page. */
function songRow(song, queue, subtitle, extra) {
  const row = new AllineRow({ align: 'center', gap: 3 });
  row.add(new AllineImage({ src: thumb(song), alt: song.title, size: 'small', shape: 'rounded' }));
  // A column in a row takes the spare width, so the words wrap at the row's edge.
  const words = new AllineColumn({ gap: 0 });
  words.add(
    new AllineText({ text: song.title }),
    new AllineText({ text: subtitle || song.artist, style: 'caption', weight: 'regular', muted: true }),
  );
  row.add(words);
  if (extra) row.add(extra);
  row.add(playIcon(song, queue));
  row.onClick(() => openSong(song, queue));
  return row;
}

function songList(songs, subtitleOf) {
  const list = new AllineList();
  songs.forEach((s) => list.add(songRow(s, songs, subtitleOf ? subtitleOf(s) : undefined)));
  return list;
}

// ─── the song page ──────────────────────────────────────────────────────────
//
// A now-playing screen: the whole screen, in the colours of the cover. One
// screen, reused. While it shows the song that's playing it follows the player,
// so Next turns the page to the next song, as Apple Music's player does.

let sheet = null;
let sheetOpen = false;
let page = { song: null, queue: null }; // what the screen shows, and the list it came from
let onPosted = () => {};

/** Previous / next from the screen: the player's, or — for a song not playing — its neighbour in the list. */
function skip(dir) {
  const song = page.song;
  if (!song) return;
  if (now.song && now.song.id === song.id) {
    (dir > 0 ? Alline.Music.next() : Alline.Music.previous()).catch(() => {});
    return;
  }
  const queue = page.queue || [song];
  const target = queue[queue.findIndex((s) => s.id === song.id) + dir];
  if (!target) return;
  openSong(target, queue);
  toggle(target, queue);
}

function openSong(song, queue) {
  if (!sheet) return;
  page = { song, queue: queue || page.queue };
  sheet.clear();
  sheet.ambient = song.artwork;

  const screen = new AllineColumn({ gap: 5, narrow: true });
  screen.add(new AllineImage({ src: song.artwork, alt: song.title, size: 'large', shape: 'rounded' }));

  const words = new AllineColumn({ gap: 0 });
  words.add(new AllineText({ text: song.title, style: 'heading' }));
  words.add(new AllineText({ text: song.artist, weight: 'regular', muted: true }));
  screen.add(words);

  // The preview's progress — Alline's own player keeps it moving.
  screen.add(new AllineMusicProgress({ song: song.id, durationMs: 30_000 }));

  // Previous · Play · Next, the way a player sits.
  const controls = new AllineRow({ align: 'center', justify: 'center', gap: 8 });
  const back = new AllineButton({ icon: 'backward', label: 'Previous', style: 'plain', size: 'large' });
  const fwd = new AllineButton({ icon: 'forward', label: 'Next', style: 'plain', size: 'large' });
  controls.add(back, playIcon(song, page.queue, { size: 'large', style: 'plain' }), fwd);
  screen.add(controls);
  back.onClick(() => skip(-1));
  fwd.onClick(() => skip(1));

  // Below: send it, open it in Apple Music, add it to the feed.
  const more = new AllineRow({ align: 'center', justify: 'between' });
  const send = new AllineButton({ icon: 'send', label: 'Send to a chat', style: 'plain' });
  const open = new AllineButton({ icon: 'link', label: 'Open in Apple Music', style: 'plain' });
  const add = new AllineButton({ icon: 'add', label: 'Add to the feed', style: 'plain' });
  more.add(send, open, add);
  screen.add(more);

  const meta = [song.album, song.year, song.explicit ? 'Explicit' : ''].filter(Boolean).join(' · ');
  if (meta) screen.add(new AllineText({ text: meta, style: 'caption', weight: 'regular', align: 'center', muted: true }));
  screen.add(new AllineText({ text: `${CREDIT}. The full song plays in Apple Music.`, style: 'caption', weight: 'regular', align: 'center', muted: true }));

  send.onClick(async () => {
    try {
      // A song card in the chat (cover, play button, Open in Alline Music);
      // the text is what an older Alline sends instead.
      await Alline.Chat.share({ song, text: shareText(song) });
    } catch (err) {
      await Alline.UI.alert(why(err, 'Please try again.'), { title: 'Couldn’t send the song' });
    }
  });
  add.onClick(async () => {
    add.loading = true;
    try {
      await Alline.Shared.add(FEED, song);
      add.icon = 'check';
      add.label = 'Added to the feed';
      add.disabled = true;
      onPosted();
    } catch (err) {
      await Alline.UI.alert(why(err, 'Please try again.'), { title: 'Couldn’t add the song' });
    }
    add.loading = false;
  });
  open.onClick(() => Alline.Music.open(song).catch(() => {}));

  sheet.add(screen);
  sheet.open = true;
  sheetOpen = true;
}

// ─── Top Songs ──────────────────────────────────────────────────────────────

function buildTop() {
  const page = new AllineColumn({ gap: 3 });
  page.add(new AllineText({ text: 'Top Songs', style: 'title' }));
  const body = new AllineColumn({ gap: 2 });
  page.add(body);

  let loaded = false;
  async function refresh() {
    body.clear();
    body.add(new AllineEmptyState({ title: 'Loading', loading: true }));
    try {
      const songs = await Alline.Music.charts({ limit: 25 });
      body.clear();
      if (!songs.length) {
        body.add(new AllineEmptyState({ title: 'No chart right now', message: 'Try Search instead.', icon: 'music' }));
        return;
      }
      body.add(songList(songs));
      body.add(new AllineText({ text: CREDIT, style: 'caption', weight: 'regular', align: 'center', muted: true }));
      loaded = true;
    } catch (err) {
      body.clear();
      body.add(new AllineEmptyState({ title: 'Couldn’t load the charts', message: why(err, 'Check your connection.'), icon: 'refresh' }));
      const retry = new AllineButton({ text: 'Try again', icon: 'refresh', style: 'secondary', size: 'small' });
      retry.onClick(refresh);
      body.add(retry);
    }
  }
  return { page, refresh, get loaded() { return loaded; } };
}

// ─── Search ─────────────────────────────────────────────────────────────────

function buildSearch() {
  const page = new AllineColumn({ gap: 3 });
  page.add(new AllineText({ text: 'Search', style: 'title' }));
  const field = new AllineField({ placeholder: 'Songs, artists, albums', shape: 'pill', maxLength: 100 });
  page.add(field);
  const body = new AllineColumn({ gap: 2 });
  page.add(body);
  const idle = () => new AllineEmptyState({ title: 'Find any song', message: 'Search Apple Music and play a preview.', icon: 'search' });
  body.add(idle());

  let timer = null;
  let asked = 0;
  let shown = null;          // the term on screen
  const cache = new Map();   // term → songs: going back over a search is instant
  async function run(q) {
    const term = (q || '').trim();
    const key = term.toLowerCase();
    if (key && key === shown) return;
    const mine = ++asked;
    body.clear();
    if (term.length < 2) {
      shown = null;
      body.add(term ? new AllineEmptyState({ title: 'Keep typing', icon: 'search' }) : idle());
      return;
    }
    let songs = cache.get(key);
    if (!songs) body.add(new AllineEmptyState({ title: 'Searching', loading: true }));
    try {
      if (!songs) {
        songs = await Alline.Music.search(term, { limit: 25 });
        cache.set(key, songs);
        if (cache.size > 30) cache.delete(cache.keys().next().value);
      }
      if (mine !== asked) return; // a newer search took over
      shown = key;
      body.clear();
      if (!songs.length) {
        body.add(new AllineEmptyState({ title: 'Nothing found', message: `No songs match “${term}”.`, icon: 'music' }));
        return;
      }
      body.add(songList(songs, (s) => (s.album && s.album !== s.title ? `${s.artist} · ${s.album}` : s.artist)));
      body.add(new AllineText({ text: CREDIT, style: 'caption', weight: 'regular', align: 'center', muted: true }));
    } catch (err) {
      if (mine !== asked) return;
      shown = null;
      body.clear();
      body.add(new AllineEmptyState({ title: 'Search didn’t work', message: why(err, 'Check your connection.'), icon: 'refresh' }));
    }
  }
  // Once typing pauses — a request per keystroke is how a search gets throttled.
  field.onChange((e) => {
    clearTimeout(timer);
    timer = setTimeout(() => run(e.value), 650);
  });
  field.onSubmit(() => {
    clearTimeout(timer);
    run(field.value);
  });
  return { page };
}

// ─── Feed ───────────────────────────────────────────────────────────────────

function buildFeed() {
  const page = new AllineColumn({ gap: 3 });
  page.add(new AllineText({ text: 'Feed', style: 'title' }));
  const body = new AllineColumn({ gap: 2 });
  page.add(body);

  let loadedAt = 0;
  async function refresh() {
    loadedAt = Date.now();
    body.clear();
    body.add(new AllineEmptyState({ title: 'Loading', loading: true }));
    try {
      const items = await Alline.Shared.list(FEED, { limit: 50 });
      const posts = items.map((it) => ({ it, song: songFrom(it.value) })).filter((p) => p.song);
      body.clear();
      if (!posts.length) {
        body.add(new AllineEmptyState({ title: 'Nothing here yet', message: 'Open a song and add it to the feed.', icon: 'music' }));
        return;
      }
      const queue = posts.map((p) => p.song);
      const list = new AllineList();
      for (const { it, song } of posts) {
        let remove = null;
        if (it.mine) {
          remove = new AllineButton({ icon: 'trash', label: 'Remove from the feed', style: 'plain', size: 'small' });
          remove.onClick(async () => {
            if (!(await Alline.UI.confirm('Remove this song from the feed?', { confirm: 'Remove' }))) return;
            try {
              await Alline.Shared.remove(FEED, it.id);
              refresh();
            } catch (err) {
              await Alline.UI.alert(why(err, 'Please try again.'), { title: 'Couldn’t remove it' });
            }
          });
        }
        const who = it.mine ? 'You' : it.authorName || 'Someone';
        list.add(songRow(song, queue, `${song.artist} · ${who}, ${ago(it.createdAt)}`, remove));
      }
      body.add(list);
    } catch (err) {
      loadedAt = 0; // try again next time the tab opens
      body.clear();
      body.add(new AllineEmptyState({ title: 'Couldn’t load the feed', message: why(err, 'Check your connection.'), icon: 'refresh' }));
      const retry = new AllineButton({ text: 'Try again', icon: 'refresh', style: 'secondary', size: 'small' });
      retry.onClick(refresh);
      body.add(retry);
    }
  }
  // Opening the tab reloads only if what's there is over a minute old.
  const refreshIfStale = () => { if (Date.now() - loadedAt > 60_000) refresh(); };
  return { page, refresh, refreshIfStale };
}

// ─── main ───────────────────────────────────────────────────────────────────

async function main() {
  await Alline.ready;
  Alline.UI.setTitle('Alline Music');

  const footer = new AllineFooter({
    options: ['Top Songs', 'Search', 'Feed'],
    icons: ['music', 'search', 'people'],
  });
  const top = buildTop();
  const search = buildSearch();
  const feed = buildFeed();
  footer.add(top.page, search.page, feed.page);
  footer.onChange((e) => {
    if (e.selected === 0 && !top.loaded) top.refresh();
    if (e.selected === 2) feed.refreshIfStale();
  });

  sheet = new AllineModal({ size: 'full', open: false });
  sheet.onClose(() => { sheet.open = false; sheetOpen = false; });
  onPosted = () => feed.refresh();

  Alline.root.add(footer, sheet);

  // Follow the player: repaint play icons, and open the song when the mini
  // player is tapped.
  Alline.on('music', (state) => {
    // Opened from a song card in a chat: show that song; nothing plays yet.
    if (state && state.action === 'open' && state.index < 0) {
      if (state.song) openSong(state.song, null);
      return;
    }
    const was = now.song && now.song.id;
    now = state || { song: null, playing: false };
    paintPlays();
    const song = now.song;
    if (state && state.action === 'open' && song) { openSong(song, null); return; }
    // The screen was showing the song that just gave way to the next: follow it.
    if (sheetOpen && song && page.song && page.song.id === was && song.id !== was) openSong(song, page.queue);
  });

  top.refresh();
}

main();
