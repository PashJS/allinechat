/* Alline — service worker.
 *
 * Exists for exactly one reason: Web Push. A browser only runs page code while
 * a tab is open, so an event reminder that arrives while Alline is closed has
 * to be shown by something that outlives the page. That is this file.
 *
 * Deliberately NOT here: a fetch handler. No offline cache, no request
 * interception — a service worker that sits between the page and the network
 * can serve a stale or wrong app, and nothing Alline does needs one.
 *
 * Payloads arrive already decrypted (RFC 8291, done by the browser) and look
 * like { type: "event", title, body, chatId, eventId, kind, offset }.
 */

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));

function openUrl(d) {
  if (!d || !d.chatId) return "/";
  let q = "?openChat=" + encodeURIComponent(d.chatId);
  if (d.eventId) q += "&event=" + encodeURIComponent(d.eventId);
  return "/" + q;
}

self.addEventListener("push", (event) => {
  let d = {};
  try { d = event.data ? event.data.json() : {}; } catch (_) { d = {}; }

  event.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    // Someone is looking at Alline right now: the page shows its own, richer
    // in-app alert (with sound and the live countdown), so a second OS banner
    // would only duplicate it. Focused, not merely visible — a visible but
    // unfocused window is a person working in something else.
    if (d.type !== "test" && wins.some((c) => c.focused)) {
      wins.forEach((c) => c.postMessage({ type: "alline-push", data: d }));
      return;
    }

    if (d.type === "alarm") {
      // A personal alarm while Alline is closed: the loudest thing a web page
      // can do — it stays until dismissed, and vibrates where supported.
      await self.registration.showNotification(d.title || "Alarm", {
        body: d.body || "",
        icon: "/favicon.png",
        badge: "/favicon.png",
        data: d,
        tag: "alarm-" + (d.eventId || ""),
        renotify: true,
        requireInteraction: true,
        vibrate: [300, 120, 300, 120, 600],
        timestamp: Date.now(),
        actions: d.chatId && d.eventId ? [{ action: "open", title: "Open event" }] : [],
      });
      return;
    }
    const isStart = d.kind === "reminder" && String(d.offset) === "0";
    const opts = {
      body: d.body || "",
      icon: "/favicon.png",
      badge: "/favicon.png",
      data: d,
      timestamp: Date.now(),
      // One notification per event: a later reminder replaces the earlier one
      // instead of stacking "in 1 day", "in 1 hour", "in 15 minutes".
      tag: d.eventId ? "ev-" + d.eventId : "alline",
      renotify: true,
      // "It's starting" is the one worth keeping on screen until seen.
      requireInteraction: isStart,
    };
    if (d.chatId && d.eventId) opts.actions = [{ action: "open", title: "Open event" }];
    await self.registration.showNotification(d.title || "Alline", opts);
  })());
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const d = event.notification.data || {};
  event.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    // Prefer an Alline tab that is already open: focus it and let the page
    // navigate itself, which keeps its socket, keys and state.
    for (const c of wins) {
      if (new URL(c.url).origin !== self.location.origin) continue;
      try {
        await c.focus();
        c.postMessage({ type: "alline-open-event", chatId: d.chatId || "", eventId: d.eventId || "" });
        return;
      } catch (_) { /* fall through to a new window */ }
    }
    await self.clients.openWindow(openUrl(d));
  })());
});
