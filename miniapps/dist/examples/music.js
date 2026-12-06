"use strict";
(() => {
  // examples/music/app.js
  var FEED = "songs";
  var CREDIT = "Previews from Apple Music";
  function ago(ms) {
    const s = Math.max(0, Math.floor((Date.now() - ms) / 1e3));
    if (s < 60) return "just now";
    const m = Math.floor(s / 60);
    if (m < 60) return `${m}m ago`;
    const h = Math.floor(m / 60);
    if (h < 24) return `${h}h ago`;
    return `${Math.floor(h / 24)}d ago`;
  }
  function thumb(song) {
    return String(song.artwork || "").replace(/\/\d+x\d+bb\./, "/160x160bb.");
  }
  function why(err, fallback) {
    const m = err && err.message || "";
    if (/no such app/i.test(m)) return "The feed is still being set up. Try again later.";
    return m || fallback;
  }
  function shareText(song) {
    return `${song.title} \xB7 ${song.artist}
${song.url}`;
  }
  function songFrom(value) {
    const v = value || {};
    if (typeof v.id !== "string" || typeof v.title !== "string") return null;
    return {
      id: v.id,
      title: String(v.title).slice(0, 200),
      artist: String(v.artist || "").slice(0, 200),
      album: String(v.album || "").slice(0, 200),
      artwork: String(v.artwork || ""),
      preview: typeof v.preview === "string" ? v.preview : null,
      url: String(v.url || ""),
      durationMs: Number(v.durationMs) || 0,
      year: String(v.year || ""),
      explicit: v.explicit === true
    };
  }
  var now = { song: null, playing: false };
  var playIcons = /* @__PURE__ */ new Set();
  function isPlaying(id) {
    return !!(now.playing && now.song && now.song.id === id);
  }
  function paintPlays() {
    for (const entry of [...playIcons]) {
      if (entry.button._destroyed) {
        playIcons.delete(entry);
        continue;
      }
      const on = isPlaying(entry.id);
      entry.button.icon = on ? "pause" : "play";
      entry.button.label = on ? "Pause" : "Play";
    }
  }
  function playIcon(song, queue, { size = "regular", style = "plain" } = {}) {
    const on = isPlaying(song.id);
    const button = new AllineButton({
      icon: on ? "pause" : "play",
      label: on ? "Pause" : "Play",
      style,
      size,
      disabled: !song.preview
    });
    playIcons.add({ button, id: song.id });
    button.onClick(() => toggle(song, queue));
    return button;
  }
  function toggle(song, queue) {
    if (now.song && now.song.id === song.id) {
      (now.playing ? Alline.Music.pause() : Alline.Music.resume()).catch(() => {
      });
      return;
    }
    Alline.Music.play(song, { queue: queue || [song] }).catch(
      (err) => Alline.UI.alert(why(err, "Please try again."), { title: "Couldn\u2019t play this song" })
    );
  }
  function songRow(song, queue, subtitle, extra) {
    const row = new AllineRow({ align: "center", gap: 3 });
    row.add(new AllineImage({ src: thumb(song), alt: song.title, size: "small", shape: "rounded" }));
    const words = new AllineColumn({ gap: 0 });
    words.add(
      new AllineText({ text: song.title }),
      new AllineText({ text: subtitle || song.artist, style: "caption", weight: "regular", muted: true })
    );
    row.add(words);
    if (extra) row.add(extra);
    row.add(playIcon(song, queue));
    row.onClick(() => openSong(song, queue));
    return row;
  }
  function songList(songs, subtitleOf) {
    const list = new AllineList();
    songs.forEach((s) => list.add(songRow(s, songs, subtitleOf ? subtitleOf(s) : void 0)));
    return list;
  }
  var sheet = null;
  var sheetOpen = false;
  var page = { song: null, queue: null };
  var onPosted = () => {
  };
  function skip(dir) {
    const song = page.song;
    if (!song) return;
    if (now.song && now.song.id === song.id) {
      (dir > 0 ? Alline.Music.next() : Alline.Music.previous()).catch(() => {
      });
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
    screen.add(new AllineImage({ src: song.artwork, alt: song.title, size: "large", shape: "rounded" }));
    const words = new AllineColumn({ gap: 0 });
    words.add(new AllineText({ text: song.title, style: "heading" }));
    words.add(new AllineText({ text: song.artist, weight: "regular", muted: true }));
    screen.add(words);
    screen.add(new AllineMusicProgress({ song: song.id, durationMs: 3e4 }));
    const controls = new AllineRow({ align: "center", justify: "center", gap: 8 });
    const back = new AllineButton({ icon: "backward", label: "Previous", style: "plain", size: "large" });
    const fwd = new AllineButton({ icon: "forward", label: "Next", style: "plain", size: "large" });
    controls.add(back, playIcon(song, page.queue, { size: "large", style: "plain" }), fwd);
    screen.add(controls);
    back.onClick(() => skip(-1));
    fwd.onClick(() => skip(1));
    const more = new AllineRow({ align: "center", justify: "between" });
    const send = new AllineButton({ icon: "send", label: "Send to a chat", style: "plain" });
    const open = new AllineButton({ icon: "link", label: "Open in Apple Music", style: "plain" });
    const add = new AllineButton({ icon: "add", label: "Add to the feed", style: "plain" });
    more.add(send, open, add);
    screen.add(more);
    const meta = [song.album, song.year, song.explicit ? "Explicit" : ""].filter(Boolean).join(" \xB7 ");
    if (meta) screen.add(new AllineText({ text: meta, style: "caption", weight: "regular", align: "center", muted: true }));
    screen.add(new AllineText({ text: `${CREDIT}. The full song plays in Apple Music.`, style: "caption", weight: "regular", align: "center", muted: true }));
    send.onClick(async () => {
      try {
        await Alline.Chat.share({ song, text: shareText(song) });
      } catch (err) {
        await Alline.UI.alert(why(err, "Please try again."), { title: "Couldn\u2019t send the song" });
      }
    });
    add.onClick(async () => {
      add.loading = true;
      try {
        await Alline.Shared.add(FEED, song);
        add.icon = "check";
        add.label = "Added to the feed";
        add.disabled = true;
        onPosted();
      } catch (err) {
        await Alline.UI.alert(why(err, "Please try again."), { title: "Couldn\u2019t add the song" });
      }
      add.loading = false;
    });
    open.onClick(() => Alline.Music.open(song).catch(() => {
    }));
    sheet.add(screen);
    sheet.open = true;
    sheetOpen = true;
  }
  function buildTop() {
    const page2 = new AllineColumn({ gap: 3 });
    page2.add(new AllineText({ text: "Top Songs", style: "title" }));
    const body = new AllineColumn({ gap: 2 });
    page2.add(body);
    let loaded = false;
    async function refresh() {
      body.clear();
      body.add(new AllineEmptyState({ title: "Loading", loading: true }));
      try {
        const songs = await Alline.Music.charts({ limit: 25 });
        body.clear();
        if (!songs.length) {
          body.add(new AllineEmptyState({ title: "No chart right now", message: "Try Search instead.", icon: "music" }));
          return;
        }
        body.add(songList(songs));
        body.add(new AllineText({ text: CREDIT, style: "caption", weight: "regular", align: "center", muted: true }));
        loaded = true;
      } catch (err) {
        body.clear();
        body.add(new AllineEmptyState({ title: "Couldn\u2019t load the charts", message: why(err, "Check your connection."), icon: "refresh" }));
        const retry = new AllineButton({ text: "Try again", icon: "refresh", style: "secondary", size: "small" });
        retry.onClick(refresh);
        body.add(retry);
      }
    }
    return { page: page2, refresh, get loaded() {
      return loaded;
    } };
  }
  function buildSearch() {
    const page2 = new AllineColumn({ gap: 3 });
    page2.add(new AllineText({ text: "Search", style: "title" }));
    const field = new AllineField({ placeholder: "Songs, artists, albums", shape: "pill", maxLength: 100 });
    page2.add(field);
    const body = new AllineColumn({ gap: 2 });
    page2.add(body);
    const idle = () => new AllineEmptyState({ title: "Find any song", message: "Search Apple Music and play a preview.", icon: "search" });
    body.add(idle());
    let timer = null;
    let asked = 0;
    let shown = null;
    const cache = /* @__PURE__ */ new Map();
    async function run(q) {
      const term = (q || "").trim();
      const key = term.toLowerCase();
      if (key && key === shown) return;
      const mine = ++asked;
      body.clear();
      if (term.length < 2) {
        shown = null;
        body.add(term ? new AllineEmptyState({ title: "Keep typing", icon: "search" }) : idle());
        return;
      }
      let songs = cache.get(key);
      if (!songs) body.add(new AllineEmptyState({ title: "Searching", loading: true }));
      try {
        if (!songs) {
          songs = await Alline.Music.search(term, { limit: 25 });
          cache.set(key, songs);
          if (cache.size > 30) cache.delete(cache.keys().next().value);
        }
        if (mine !== asked) return;
        shown = key;
        body.clear();
        if (!songs.length) {
          body.add(new AllineEmptyState({ title: "Nothing found", message: `No songs match \u201C${term}\u201D.`, icon: "music" }));
          return;
        }
        body.add(songList(songs, (s) => s.album && s.album !== s.title ? `${s.artist} \xB7 ${s.album}` : s.artist));
        body.add(new AllineText({ text: CREDIT, style: "caption", weight: "regular", align: "center", muted: true }));
      } catch (err) {
        if (mine !== asked) return;
        shown = null;
        body.clear();
        body.add(new AllineEmptyState({ title: "Search didn\u2019t work", message: why(err, "Check your connection."), icon: "refresh" }));
      }
    }
    field.onChange((e) => {
      clearTimeout(timer);
      timer = setTimeout(() => run(e.value), 650);
    });
    field.onSubmit(() => {
      clearTimeout(timer);
      run(field.value);
    });
    return { page: page2 };
  }
  function buildFeed() {
    const page2 = new AllineColumn({ gap: 3 });
    page2.add(new AllineText({ text: "Feed", style: "title" }));
    const body = new AllineColumn({ gap: 2 });
    page2.add(body);
    let loadedAt = 0;
    async function refresh() {
      loadedAt = Date.now();
      body.clear();
      body.add(new AllineEmptyState({ title: "Loading", loading: true }));
      try {
        const items = await Alline.Shared.list(FEED, { limit: 50 });
        const posts = items.map((it) => ({ it, song: songFrom(it.value) })).filter((p) => p.song);
        body.clear();
        if (!posts.length) {
          body.add(new AllineEmptyState({ title: "Nothing here yet", message: "Open a song and add it to the feed.", icon: "music" }));
          return;
        }
        const queue = posts.map((p) => p.song);
        const list = new AllineList();
        for (const { it, song } of posts) {
          let remove = null;
          if (it.mine) {
            remove = new AllineButton({ icon: "trash", label: "Remove from the feed", style: "plain", size: "small" });
            remove.onClick(async () => {
              if (!await Alline.UI.confirm("Remove this song from the feed?", { confirm: "Remove" })) return;
              try {
                await Alline.Shared.remove(FEED, it.id);
                refresh();
              } catch (err) {
                await Alline.UI.alert(why(err, "Please try again."), { title: "Couldn\u2019t remove it" });
              }
            });
          }
          const who = it.mine ? "You" : it.authorName || "Someone";
          list.add(songRow(song, queue, `${song.artist} \xB7 ${who}, ${ago(it.createdAt)}`, remove));
        }
        body.add(list);
      } catch (err) {
        loadedAt = 0;
        body.clear();
        body.add(new AllineEmptyState({ title: "Couldn\u2019t load the feed", message: why(err, "Check your connection."), icon: "refresh" }));
        const retry = new AllineButton({ text: "Try again", icon: "refresh", style: "secondary", size: "small" });
        retry.onClick(refresh);
        body.add(retry);
      }
    }
    const refreshIfStale = () => {
      if (Date.now() - loadedAt > 6e4) refresh();
    };
    return { page: page2, refresh, refreshIfStale };
  }
  async function main() {
    await Alline.ready;
    Alline.UI.setTitle("Alline Music");
    const footer = new AllineFooter({
      options: ["Top Songs", "Search", "Feed"],
      icons: ["music", "search", "people"]
    });
    const top = buildTop();
    const search = buildSearch();
    const feed = buildFeed();
    footer.add(top.page, search.page, feed.page);
    footer.onChange((e) => {
      if (e.selected === 0 && !top.loaded) top.refresh();
      if (e.selected === 2) feed.refreshIfStale();
    });
    sheet = new AllineModal({ size: "full", open: false });
    sheet.onClose(() => {
      sheet.open = false;
      sheetOpen = false;
    });
    onPosted = () => feed.refresh();
    Alline.root.add(footer, sheet);
    Alline.on("music", (state) => {
      if (state && state.action === "open" && state.index < 0) {
        if (state.song) openSong(state.song, null);
        return;
      }
      const was = now.song && now.song.id;
      now = state || { song: null, playing: false };
      paintPlays();
      const song = now.song;
      if (state && state.action === "open" && song) {
        openSong(song, null);
        return;
      }
      if (sheetOpen && song && page.song && page.song.id === was && song.id !== was) openSong(song, page.queue);
    });
    top.refresh();
  }
  main();
})();
