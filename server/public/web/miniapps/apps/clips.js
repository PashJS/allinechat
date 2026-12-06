"use strict";
(() => {
  // examples/clips/app.js
  var FEED = "clips";
  var MAX_TITLE = 80;
  var MAX_SECONDS = 180;
  var GENRES = ["Music", "Gaming", "Comedy", "Sports", "Education", "Travel", "Food", "Other"];
  function ago(ms) {
    const s = Math.max(0, Math.floor((Date.now() - ms) / 1e3));
    if (s < 60) return "just now";
    const m = Math.floor(s / 60);
    if (m < 60) return `${m}m ago`;
    const h = Math.floor(m / 60);
    if (h < 24) return `${h}h ago`;
    return `${Math.floor(h / 24)}d ago`;
  }
  function clock(sec) {
    const s = Math.max(0, Math.round(sec || 0));
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  }
  function checkUrl(raw) {
    const url = raw.trim();
    if (!url) return { ok: false, why: "" };
    let parsed;
    try {
      parsed = new URL(url);
    } catch {
      return { ok: false, why: "That isn\u2019t a link yet \u2014 it should start with https://" };
    }
    if (parsed.protocol !== "https:") {
      return { ok: false, why: "Only https:// links work, for everyone\u2019s safety." };
    }
    if (/(^|\.)(youtube\.com|youtu\.be|vimeo\.com|tiktok\.com|instagram\.com)$/i.test(parsed.hostname)) {
      return { ok: false, why: "That\u2019s a link to a video page. Clips needs the video file itself (.mp4, .webm or .mov)." };
    }
    if (!/\.(mp4|webm|mov|m4v)$/i.test(parsed.pathname)) {
      return { ok: false, why: "Use a direct link to a video file \u2014 one ending in .mp4, .webm or .mov." };
    }
    return { ok: true, url: parsed.href };
  }
  function buildHome(onPosted) {
    const page = new AllineColumn({ gap: 3, narrow: true });
    page.add(new AllineText({ text: "Share a clip", style: "title" }));
    page.add(
      new AllineText({
        text: "A short video, for everyone using Clips.",
        style: "caption",
        muted: true
      })
    );
    const videoCard = new AllineCard({ title: "Video" });
    let picked = null;
    const pick = new AllineButton({ text: "Choose a video", style: "secondary", icon: "film" });
    const link = new AllineField({ label: "Or paste a link", placeholder: "https://example.com/clip.mp4", type: "text" });
    const linkHint = new AllineText({ text: "", style: "caption", muted: true });
    const chooser = new AllineColumn({ gap: 2 });
    chooser.add(pick, link, linkHint);
    const preview = new AllineVideo({ src: "", title: "" });
    const previewNote = new AllineText({ text: "", style: "caption", muted: true });
    const change = new AllineButton({ text: "Use a different video", style: "secondary", icon: "refresh", size: "small" });
    const staged = new AllineColumn({ gap: 2 });
    staged.add(preview, previewNote, change);
    videoCard.add(chooser);
    page.add(videoCard);
    function stage(file, note) {
      picked = file;
      preview.src = file.url;
      previewNote.text = note;
      chooser.remove();
      videoCard.add(staged);
      update();
    }
    function unstage() {
      picked = null;
      preview.src = "";
      staged.remove();
      videoCard.add(chooser);
      update();
    }
    change.onClick(() => {
      link.value = "";
      linkHint.text = "";
      unstage();
    });
    pick.onClick(async () => {
      pick.loading = true;
      try {
        const files = await Alline.Media.pickVideo({ max: 1 });
        if (!files.length) return;
        const file = files[0];
        if (file.duration && file.duration > MAX_SECONDS) {
          await Alline.UI.alert(
            `That video is ${clock(file.duration)} long. Clips is for short videos \u2014 choose one under 3 minutes.`,
            { title: "Too long for Clips" }
          );
          return;
        }
        stage(file, file.duration ? `From your device \xB7 ${clock(file.duration)}` : "From your device");
      } catch (err) {
        await Alline.UI.alert(
          err && err.code === "permission_denied" ? "Clips can only see the video you choose, and needs your OK to do that. Try again and allow it." : err && err.message || "That video could not be read.",
          { title: "Couldn\u2019t use that video" }
        );
      } finally {
        pick.loading = false;
      }
    });
    link.onChange((e) => {
      const check = checkUrl(e.value || "");
      linkHint.text = check.why;
      if (check.ok) stage({ url: check.url, kind: "video", remote: true }, "From a link");
    });
    const title = new AllineField({
      label: "Title",
      placeholder: "What is it?",
      maxLength: MAX_TITLE
    });
    title.onChange(() => update());
    page.add(title);
    const genre = new AllineDropdown({ options: GENRES, placeholder: "Choose a genre" });
    genre.onSelect(() => update());
    page.add(new AllineText({ text: "Genre", style: "caption", muted: true }), genre);
    const ready = new AllineText({ text: "", style: "caption", muted: true });
    const post = new AllineButton({ text: "Post to Discover", icon: "send", disabled: true });
    page.add(ready, post);
    function update() {
      const named = !!(title.value || "").trim();
      const sorted = genre.selected >= 0 && genre.selected < GENRES.length;
      post.disabled = !(picked && named && sorted);
      const missing = [!picked && "a video", !named && "a title", !sorted && "a genre"].filter(Boolean);
      ready.text = missing.length ? `Add ${missing.length > 1 ? missing.slice(0, -1).join(", ") + " and " + missing[missing.length - 1] : missing[0]} to post.` : "Ready \u2014 this will be visible to everyone using Clips.";
    }
    update();
    post.onClick(async () => {
      const name = (title.value || "").trim();
      const chosen = GENRES[genre.selected];
      if (!picked || !name || !chosen) return update();
      post.loading = true;
      try {
        let url = picked.url;
        if (!picked.remote) {
          ready.text = "Uploading your video\u2026";
          const stored = await Alline.Media.upload(picked);
          url = stored.url;
        }
        ready.text = "Posting\u2026";
        await Alline.Shared.add(FEED, { title: name, url, kind: "video", genre: chosen });
        title.value = "";
        genre.selected = -1;
        link.value = "";
        linkHint.text = "";
        unstage();
        onPosted();
      } catch (err) {
        update();
        await Alline.UI.alert(err && err.message || "Something went wrong. Please try again.", {
          title: "Couldn\u2019t post your clip"
        });
      } finally {
        post.loading = false;
      }
    });
    return page;
  }
  function genreOf(value) {
    return GENRES.includes(value && value.genre) ? value.genre : "Other";
  }
  function buildFeed(opts) {
    const page = new AllineColumn({ gap: 3 });
    const header = new AllineRow({ justify: "between", align: "center" });
    const heading = new AllineText({ text: opts.heading, style: "title" });
    const reload = new AllineButton({ text: "Refresh", style: "secondary", icon: "refresh", size: "small" });
    header.add(heading, reload);
    const search = new AllineField({ placeholder: "Search clips", type: "text" });
    const chips = new AllineChips({ options: ["All", ...GENRES] });
    const status = new AllineEmptyState({ title: "Loading clips\u2026", loading: true });
    const compose = new AllineButton({ text: "Share a clip", icon: "add" });
    compose.onClick(() => opts.onCompose());
    const retry = new AllineButton({ text: "Try again", style: "secondary", icon: "refresh" });
    retry.onClick(() => refresh());
    const clear = new AllineButton({ text: "Clear filters", style: "secondary", icon: "close" });
    clear.onClick(() => {
      search.value = "";
      chips.selected = 0;
      render();
    });
    const grid = new AllineGrid({ columns: 3, gap: 4 });
    page.add(header, search, chips, status, grid);
    function showStatus(props, action) {
      status.title = props.title;
      status.message = props.message || "";
      status.icon = props.icon || "";
      status.loading = !!props.loading;
      compose.remove();
      retry.remove();
      clear.remove();
      if (action) status.add(action);
      page.insertBefore(status, grid);
    }
    let items = [];
    let loaded = false;
    let loading = false;
    function render() {
      grid.clear();
      if (!items.length) {
        showStatus({ title: opts.empty.title, message: opts.empty.message, icon: "film" }, compose);
        return;
      }
      const q = String(search.value || "").trim().toLowerCase();
      const genre = (chips.selected || 0) > 0 ? GENRES[chips.selected - 1] : null;
      const shown = items.filter((item) => {
        const v = item.value || {};
        if (genre && genreOf(v) !== genre) return false;
        if (!q) return true;
        return String(v.title || "").toLowerCase().includes(q) || String(item.authorName || "").toLowerCase().includes(q);
      });
      if (!shown.length) {
        showStatus({ title: "No matching clips", message: "Try another search or genre.", icon: "search" }, clear);
        return;
      }
      status.remove();
      for (const item of shown) grid.add(tile(item));
    }
    function tile(item) {
      const value = item.value || {};
      const name = String(value.title || "Untitled").slice(0, MAX_TITLE);
      const who = item.mine ? "You" : String(item.authorName || "Someone");
      const box = new AllineColumn({ gap: 2 });
      const thumb = new AllineVideo({ src: value.url, title: name, thumbnail: true });
      thumb.onClick(() => opts.onOpen(item));
      box.add(thumb);
      const meta = new AllineRow({ align: "start", gap: 3 });
      meta.add(new AllineAvatar({ src: item.authorAvatar || "", name: String(item.authorName || "") }));
      const words = new AllineColumn({ gap: 0 });
      words.add(
        new AllineText({ text: name }),
        new AllineText({ text: who, style: "caption", muted: true }),
        new AllineText({ text: `${genreOf(value)} \xB7 ${ago(item.createdAt)}`, style: "caption", muted: true })
      );
      meta.add(words);
      box.add(meta);
      return box;
    }
    async function refresh() {
      if (loading) return;
      loading = true;
      reload.loading = true;
      if (!loaded) showStatus({ title: "Loading clips\u2026", loading: true });
      let list;
      try {
        list = await Alline.Shared.list(FEED, { limit: 100 });
      } catch (err) {
        loading = false;
        reload.loading = false;
        if (!loaded) {
          grid.clear();
          showStatus(
            { title: "Couldn\u2019t load clips", message: err && err.message || "Check your connection and try again.", icon: "flag" },
            retry
          );
        } else {
          await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t refresh" });
        }
        return;
      }
      loading = false;
      reload.loading = false;
      loaded = true;
      if (!Array.isArray(list)) list = [];
      items = list.filter((i) => i && (!opts.mineOnly || i.mine) && i.value && typeof i.value.url === "string" && i.value.url);
      render();
    }
    search.onChange(() => render());
    chips.onChange(() => render());
    reload.onClick(() => refresh());
    return { page, refresh };
  }
  var LIKES = "likes";
  var COMMENTS = "comments";
  var COMMENT_LIKES = "comment-likes";
  var MAX_COMMENT = 500;
  async function listAll(collection, cap = 1e3) {
    const out = [];
    for (let offset = 0; offset < cap; offset += 100) {
      const page = await Alline.Shared.list(collection, { limit: 100, offset });
      if (!Array.isArray(page) || !page.length) break;
      out.push(...page.filter(Boolean));
      if (page.length < 100) break;
    }
    return out;
  }
  function likeToggle(collection, value, mineId, count, paint, saved) {
    let liked = !!mineId;
    let syncing = false;
    async function sync() {
      if (syncing) return;
      syncing = true;
      const before = mineId;
      while (liked !== !!mineId) {
        try {
          if (liked) {
            const added = await Alline.Shared.add(collection, value);
            mineId = added && added.id || null;
            if (!mineId) throw new Error("Please try again.");
          } else {
            await Alline.Shared.remove(collection, mineId);
            mineId = null;
          }
        } catch (err) {
          count += (mineId ? 1 : 0) - (liked ? 1 : 0);
          liked = !!mineId;
          paint(liked, count);
          syncing = false;
          await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t update your like" });
          return;
        }
      }
      syncing = false;
      if (saved && mineId !== before) saved(mineId);
    }
    return {
      tap() {
        liked = !liked;
        count = Math.max(0, count + (liked ? 1 : -1));
        paint(liked, count);
        sync();
      },
      /** Replace what we know (after the first load). */
      set(nextMineId, nextCount) {
        mineId = nextMineId;
        liked = !!nextMineId;
        count = nextCount;
        paint(liked, count);
      }
    };
  }
  function buildWatch(item, onBack) {
    const value = item.value || {};
    const name = String(value.title || "Untitled").slice(0, MAX_TITLE);
    const author = String(item.authorName || "Someone");
    const page = new AllineColumn({ gap: 4 });
    const back = new AllineBackButton({ placement: "inline", label: "Clips" });
    back.onClick(() => onBack(false));
    page.add(back);
    page.add(new AllineVideo({ src: value.url, title: name }));
    page.add(new AllineText({ text: name, style: "heading" }));
    const creator = new AllineRow({ align: "center", gap: 3 });
    creator.add(new AllineAvatar({ src: item.authorAvatar || "", name: author }));
    const who = new AllineColumn({ gap: 0 });
    who.add(
      new AllineText({ text: item.mine ? `${author} (you)` : author }),
      new AllineText({ text: `${genreOf(value)} \xB7 ${ago(item.createdAt)}`, style: "caption", muted: true })
    );
    creator.add(who);
    page.add(creator);
    const pills = new AllineRow({ gap: 2, wrap: true });
    const like = new AllineButton({ text: "Like", style: "secondary", icon: "heart", size: "small" });
    const share = new AllineButton({ text: "Share", style: "secondary", icon: "share", size: "small" });
    const watch = new AllineButton({ text: "Watch together", style: "secondary", icon: "people", size: "small" });
    pills.add(like, share, watch);
    if (item.mine) {
      const remove = new AllineButton({ text: "Delete", style: "secondary", icon: "trash", size: "small" });
      remove.onClick(async () => {
        const sure = await Alline.UI.confirm("It will disappear from Discover for everyone.", {
          title: `Delete \u201C${name}\u201D?`,
          confirm: "Delete"
        });
        if (!sure) return;
        remove.loading = true;
        try {
          await Alline.Shared.remove(FEED, item.id);
          onBack(true);
        } catch (err) {
          remove.loading = false;
          await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t delete that clip" });
        }
      });
      pills.add(remove);
    }
    page.add(pills);
    const clipLike = likeToggle(LIKES, { clip: item.id }, null, 0, (liked, count) => {
      like.text = count ? String(count) : "Like";
      like.icon = liked ? "heart-fill" : "heart";
    });
    like.onClick(() => clipLike.tap());
    listAll(LIKES).then((all) => {
      const likes2 = all.filter((l) => l.value && l.value.clip === item.id);
      const mine = likes2.find((l) => l.mine);
      clipLike.set(mine ? mine.id : null, likes2.length);
    }).catch(() => {
    });
    share.onClick(async () => {
      share.loading = true;
      try {
        await Alline.Chat.share({ text: `${name}
${value.url}` });
      } catch (err) {
        await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t share" });
      }
      share.loading = false;
    });
    watch.onClick(async () => {
      watch.loading = true;
      try {
        await Alline.Watch.start({ url: value.url, title: name });
      } catch (err) {
        await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t start WatchTogether" });
      }
      watch.loading = false;
    });
    const commentsTitle = new AllineText({ text: "Comments", style: "heading" });
    const box = new AllineRow({ gap: 2, align: "center" });
    const me = new AllineAvatar({ src: "", name: "", size: "medium" });
    const input = new AllineField({ placeholder: "Add a comment\u2026", maxLength: MAX_COMMENT, shape: "pill" });
    const send = new AllineButton({ text: "Post", icon: "send", size: "small", disabled: true });
    box.add(me, input, send);
    const list = new AllineColumn({ gap: 5 });
    const empty = new AllineEmptyState({ title: "Loading comments\u2026", loading: true });
    page.add(commentsTitle, box, empty, list);
    page.add(new AllineSpacer({ size: 24 }), new AllineSpacer({ size: 24 }), new AllineSpacer({ size: 24 }));
    input.onChange(() => {
      send.disabled = !String(input.value || "").trim();
    });
    const replyBox = new AllineColumn({ gap: 2 });
    const replyHead = new AllineRow({ justify: "between", align: "center" });
    const replyLabel = new AllineText({ text: "", style: "caption", muted: true });
    const replyCancel = new AllineButton({ text: "Cancel", style: "plain", size: "small" });
    replyHead.add(replyLabel, replyCancel);
    const replyRow = new AllineRow({ gap: 2, align: "center" });
    const replyMe = new AllineAvatar({ src: "", name: "", size: "small" });
    const replyInput = new AllineField({ placeholder: "Add a reply\u2026", maxLength: MAX_COMMENT, shape: "pill" });
    const replySend = new AllineButton({ text: "Reply", icon: "send", size: "small", disabled: true });
    replyRow.add(replyMe, replyInput, replySend);
    replyBox.add(replyHead, replyRow);
    replyInput.onChange(() => {
      replySend.disabled = !String(replyInput.value || "").trim();
    });
    let myName = "";
    Promise.all([Alline.User.getAvatar(), Alline.User.getDisplayName()]).then(([src, name2]) => {
      myName = name2 || "";
      me.src = src || "";
      me.name = myName;
      replyMe.src = src || "";
      replyMe.name = myName;
    }).catch(() => {
    });
    let comments = [];
    let likes = [];
    const open = /* @__PURE__ */ new Set();
    const views = /* @__PURE__ */ new Map();
    let tops = [];
    const nameOf = (c) => String(c.authorName || (c.mine ? myName : "") || "Someone");
    const repliesOf = (id) => comments.filter((r) => r.value.parent === id).sort((a, b) => a.createdAt - b.createdAt);
    let replyTo = null;
    function startReply(c, threadId, isReply) {
      if (!(replyTo && replyTo.at === c.id)) {
        replyInput.value = "";
        replySend.disabled = true;
      }
      replyTo = { at: c.id, thread: threadId, to: isReply ? nameOf(c) : "", re: isReply ? c.id : "" };
      replyLabel.text = `Replying to ${nameOf(c)}`;
      replyInput.placeholder = `Reply to ${nameOf(c)}\u2026`;
      const v = views.get(c.id);
      if (v) v.slot.add(replyBox);
      replyInput.focused = false;
      replyInput.focused = true;
    }
    function endReply() {
      replyTo = null;
      replyInput.value = "";
      replyInput.focused = false;
      replyBox.remove();
    }
    replyCancel.onClick(endReply);
    function commentView(c, threadId, depth) {
      const row = new AllineRow({ align: "start", gap: 3 });
      const left = new AllineColumn({ gap: 0, align: "center" });
      left.add(new AllineAvatar({ src: c.authorAvatar || "", name: nameOf(c), size: depth ? "small" : "medium" }));
      row.add(left);
      const words = new AllineColumn({ gap: 1 });
      const head = new AllineRow({ gap: 1, align: "center", wrap: true });
      head.add(new AllineText({ text: nameOf(c), style: "caption", muted: true }));
      if (depth && typeof c.value.to === "string" && c.value.to) {
        head.add(
          new AllineIcon({ name: "play", size: "small", muted: true }),
          new AllineText({ text: c.value.to.slice(0, 60), style: "caption", muted: true })
        );
      }
      head.add(new AllineText({ text: `\xB7 ${ago(c.createdAt)}`, style: "caption", muted: true }));
      words.add(head, new AllineText({ text: String(c.value.text).slice(0, MAX_COMMENT) }));
      const actions = new AllineRow({ gap: 1, align: "center" });
      const mine = likes.find((l) => l.value.comment === c.id && l.mine);
      const count = likes.filter((l) => l.value.comment === c.id).length;
      const like2 = new AllineButton({ text: "Like", style: "plain", icon: "heart" });
      const toggle = likeToggle(COMMENT_LIKES, { comment: c.id, clip: item.id }, mine ? mine.id : null, count, (liked, n) => {
        like2.text = n ? String(n) : "Like";
        like2.icon = liked ? "heart-fill" : "heart";
      }, (mineId) => {
        likes = likes.filter((l) => !(l.mine && l.value.comment === c.id));
        if (mineId) likes.push({ id: mineId, mine: true, value: { comment: c.id, clip: item.id } });
      });
      toggle.set(mine ? mine.id : null, count);
      like2.onClick(() => toggle.tap());
      const reply = new AllineButton({ text: "Reply", style: "plain", icon: "chat" });
      reply.onClick(() => startReply(c, threadId, depth > 0));
      actions.add(like2, reply);
      const slot = new AllineColumn({ gap: 0 });
      words.add(actions, slot);
      row.add(words);
      const block = new AllineColumn({ gap: 1 });
      block.add(row);
      const view = { block, row, left, words, slot, thread: null, more: null, answers: null };
      views.set(c.id, view);
      if (!depth) syncThread(c.id);
      return block;
    }
    const MAX_NEST = 3;
    const byId = (id) => comments.find((x) => x.id === id);
    function hangsUnder(r, threadId) {
      const target = r.value.re && byId(r.value.re);
      if (!target || target.value.parent !== threadId || target.id === r.id) return null;
      const depthOf = (x) => {
        let d = 1;
        for (let p = byId(x.value.re); p && p.value.parent === threadId && d < 20; p = byId(p.value.re)) d++;
        return d;
      };
      let under = target;
      while (under && depthOf(under) >= MAX_NEST) under = byId(under.value.re);
      return under ? under.id : null;
    }
    const answersTo = (id, threadId) => repliesOf(threadId).filter((r) => hangsUnder(r, threadId) === id);
    function addAnswer(parentId, a, threadId) {
      const pv = views.get(parentId);
      if (!pv) return;
      if (!pv.answers) {
        pv.left.rail = true;
        const under = new AllineRow({ gap: 3, align: "start" });
        pv.answers = new AllineColumn({ gap: 3, branch: true });
        under.add(new AllineSpacer({ size: 6 }), pv.answers);
        pv.block.add(under);
      }
      pv.answers.add(commentView(a, threadId, 1));
      for (const b of answersTo(a.id, threadId)) addAnswer(a.id, b, threadId);
    }
    function syncThread(id) {
      const v = views.get(id);
      if (!v) return;
      const replies = repliesOf(id);
      if (!replies.length) return;
      if (!v.more) {
        v.more = new AllineButton({ text: "", style: "plain", size: "small" });
        v.more.onClick(() => {
          if (open.has(id)) open.delete(id);
          else open.add(id);
          syncThread(id);
        });
        v.words.add(v.more);
      }
      const shown = open.has(id);
      v.more.text = shown ? "Hide replies" : `View ${replies.length} ${replies.length === 1 ? "reply" : "replies"}`;
      v.more.icon = shown ? "" : "chat";
      if (shown && !v.thread) {
        v.thread = new AllineColumn({ gap: 3 });
        for (const r of repliesOf(id).filter((x) => !hangsUnder(x, id))) {
          v.thread.add(commentView(r, id, 1));
          for (const a of answersTo(r.id, id)) addAnswer(r.id, a, id);
        }
        v.words.insertBefore(v.thread, v.more);
      } else if (!shown && v.thread) {
        if (replyTo && replyTo.thread === id && replyTo.at !== id) endReply();
        v.thread.destroy();
        v.thread = null;
      }
    }
    function showEmpty() {
      if (comments.length) {
        empty.remove();
        return;
      }
      empty.loading = false;
      empty.title = "No comments yet";
      empty.message = "Start the conversation.";
      empty.icon = "chat";
      page.insertBefore(empty, list);
    }
    function paintTitle() {
      commentsTitle.text = comments.length ? `Comments \xB7 ${comments.length}` : "Comments";
    }
    async function loadComments() {
      try {
        const [all, allLikes] = await Promise.all([listAll(COMMENTS), listAll(COMMENT_LIKES)]);
        comments = all.filter(
          (c) => c.value && c.value.clip === item.id && typeof c.value.text === "string" && c.value.text.trim()
        );
        const ids = new Set(comments.map((c) => c.id));
        likes = allLikes.filter((l) => l.value && ids.has(l.value.comment));
        const top = comments.filter((c) => !c.value.parent || !ids.has(c.value.parent));
        tops = top.map((c) => commentView(c, c.id, 0));
        list.add(...tops);
        paintTitle();
        showEmpty();
      } catch (err) {
        empty.loading = false;
        empty.title = "Couldn\u2019t load comments";
        empty.message = err && err.message || "Check your connection and try again.";
        empty.icon = "flag";
      }
    }
    async function post() {
      const text = String(input.value || "").trim().slice(0, MAX_COMMENT);
      if (!text) return;
      send.loading = true;
      try {
        const added = await Alline.Shared.add(COMMENTS, { clip: item.id, text });
        input.value = "";
        send.disabled = true;
        if (added) {
          comments.unshift(added);
          const row = commentView(added, added.id, 0);
          list.insertBefore(row, tops[0] || null);
          tops.unshift(row);
          paintTitle();
          showEmpty();
        }
      } catch (err) {
        await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t post your comment" });
      }
      send.loading = false;
    }
    send.onClick(post);
    input.onSubmit(post);
    async function postReply() {
      const text = String(replyInput.value || "").trim().slice(0, MAX_COMMENT);
      if (!text || !replyTo) return;
      const target = replyTo;
      replySend.loading = true;
      try {
        const value2 = { clip: item.id, text, parent: target.thread };
        if (target.to) value2.to = target.to.slice(0, 60);
        if (target.re) value2.re = target.re;
        const added = await Alline.Shared.add(COMMENTS, value2);
        endReply();
        if (added) {
          comments.push(added);
          const v = views.get(target.thread);
          if (v && v.thread) {
            const under = hangsUnder(added, target.thread);
            if (under) addAnswer(under, added, target.thread);
            else v.thread.add(commentView(added, target.thread, 1));
            syncThread(target.thread);
          } else {
            open.add(target.thread);
            syncThread(target.thread);
          }
          paintTitle();
        }
      } catch (err) {
        await Alline.UI.alert(err && err.message || "Please try again.", { title: "Couldn\u2019t post your reply" });
      }
      replySend.loading = false;
    }
    replySend.onClick(postReply);
    replyInput.onSubmit(postReply);
    loadComments();
    return page;
  }
  async function main() {
    await Alline.ready;
    Alline.UI.setTitle("Clips");
    const footer = new AllineFooter({
      options: ["Home", "Discover", "You"],
      icons: ["home", "discover", "person"]
    });
    const toHome = () => {
      footer.selected = 0;
    };
    let watching = null;
    function openWatch(item) {
      if (watching) watching.destroy();
      footer.remove();
      watching = buildWatch(item, (deleted) => {
        watching.destroy();
        watching = null;
        Alline.root.add(footer);
        if (deleted) {
          discover.refresh();
          mine.refresh();
        }
      });
      Alline.root.add(watching);
    }
    const discover = buildFeed({
      heading: "Discover",
      empty: { title: "No clips yet", message: "Be the first to share one with everyone using Clips." },
      mineOnly: false,
      onCompose: toHome,
      onOpen: (item) => openWatch(item)
    });
    const mine = buildFeed({
      heading: "Your clips",
      empty: { title: "You haven\u2019t posted yet", message: "Clips you share show up here, and you can delete them any time." },
      mineOnly: true,
      onCompose: toHome,
      onOpen: (item) => openWatch(item)
    });
    footer.add(
      buildHome(() => {
        footer.selected = 1;
        discover.refresh();
      }),
      discover.page,
      mine.page
    );
    footer.onChange((e) => {
      if (e.selected === 1) discover.refresh();
      if (e.selected === 2) mine.refresh();
    });
    Alline.root.add(footer);
    discover.refresh();
  }
  main();
})();
