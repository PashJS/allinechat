/* Location and contact sharing for the web client.
 *
 * Deliberately the SAME tagged-text contract the Android app already uses
 * (ShareAttachments.kt), so a share sent from either client renders on the
 * other with no server change and no new message type:
 *
 *   [LOCATION]<lat>|<lon>|<label>
 *   [CONTACT]<name>|<phone>|<username>
 *   [LIVELOC]<sessionId>|<endsAt>|<label>     (rendered here, not sent)
 *
 * Fields are pipe-separated, and pipes are stripped from free text on the way
 * in — a label containing one would shift every field after it.
 */
(function () {
  "use strict";

  // ── Parsing / encoding ──────────────────────────────────────────────────
  // Mirrors LocationShare.parse / ContactShare.parse exactly, including the
  // bounds check: a malformed pin must fail to parse rather than render a card
  // pointing at nowhere.

  const clean = (s) => String(s == null ? "" : s).replace(/\|/g, " ").trim();

  function parseLocation(text) {
    if (!text || !text.startsWith("[LOCATION]")) return null;
    const parts = text.slice("[LOCATION]".length).split("|");
    const lat = parseFloat(parts[0]);
    const lon = parseFloat(parts[1]);
    if (!isFinite(lat) || !isFinite(lon)) return null;
    if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return null;
    return { lat: lat, lon: lon, label: (parts.slice(2).join("|") || "").trim() };
  }

  function encodeLocation(lat, lon, label) {
    // Six decimals is ~10cm — more precision than a shared pin ever needs, and
    // it matches the Android encoder so the two produce identical payloads.
    return "[LOCATION]" + lat.toFixed(6) + "|" + lon.toFixed(6) + "|" + clean(label);
  }

  function parseContact(text) {
    if (!text || !text.startsWith("[CONTACT]")) return null;
    const parts = text.slice("[CONTACT]".length).split("|");
    const name = (parts[0] || "").trim();
    const phone = (parts[1] || "").trim();
    const username = (parts[2] || "").trim();
    // A card with neither a name nor a number is not a contact.
    if (!name && !phone) return null;
    return { name: name, phone: phone, username: username };
  }

  function encodeContact(name, phone, username) {
    return "[CONTACT]" + clean(name) + "|" + clean(phone) + "|" + clean(username);
  }

  function parseLiveLocation(text) {
    if (!text || !text.startsWith("[LIVELOC]")) return null;
    const parts = text.slice("[LIVELOC]".length).split("|");
    const id = (parts[0] || "").trim();
    const endsAt = parseInt(parts[1], 10);
    if (!id || !isFinite(endsAt)) return null;
    return { sessionId: id, endsAt: endsAt, label: (parts[2] || "").trim() };
  }

  // ── Capturing a position ────────────────────────────────────────────────

  /**
   * One fix, best effort.
   *
   * `enableHighAccuracy` is off deliberately: this is a "where am I roughly"
   * pin, and turning GPS on costs seconds and battery to move a map marker by
   * a few metres. A cached fix up to two minutes old is accepted for the same
   * reason — matching the Android maxAgeMs.
   */
  function currentPosition() {
    return new Promise((resolve, reject) => {
      if (!navigator.geolocation) {
        reject(new Error("This browser can't share location."));
        return;
      }
      navigator.geolocation.getCurrentPosition(
        (pos) => resolve({ lat: pos.coords.latitude, lon: pos.coords.longitude }),
        (err) => {
          // The three cases are genuinely different and the fix differs too,
          // so they must not collapse into one "couldn't get location".
          if (err.code === err.PERMISSION_DENIED) {
            reject(new Error("Location permission was denied. Allow it in your browser's site settings."));
          } else if (err.code === err.POSITION_UNAVAILABLE) {
            reject(new Error("Your location isn't available right now."));
          } else {
            reject(new Error("Timed out getting your location."));
          }
        },
        { enableHighAccuracy: false, timeout: 15000, maximumAge: 120000 }
      );
    });
  }

  /**
   * Name the place, so the card says "Erebuni Mall" and not two decimals.
   *
   * OSM's reverse geocoder, matching the tile source the map preview uses.
   * Entirely optional: a failure here yields an unlabelled pin, which is still
   * a perfectly good shared location, so it never blocks the send.
   */
  async function describe(lat, lon) {
    try {
      const r = await fetch(
        "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&lat=" +
          encodeURIComponent(lat) + "&lon=" + encodeURIComponent(lon),
        { headers: { Accept: "application/json" } }
      );
      if (!r.ok) return "";
      const j = await r.json();
      const a = j.address || {};
      // Prefer the name of a place over its postal address: "Yerevan Opera
      // House" is what someone means by where they are.
      const place = a.amenity || a.building || a.shop || a.leisure || a.tourism || "";
      const street = [a.road, a.house_number].filter(Boolean).join(" ");
      return (place || street || a.suburb || a.city || a.town || a.village || "").trim();
    } catch (_) {
      return "";
    }
  }

  // ── Map preview ─────────────────────────────────────────────────────────
  // Same OSM tile server the Android MapPreview uses, addressed the same way:
  // by tile index, so the request says "give me this square of the world" and
  // never "here is where this person is".

  const TILE = 256;

  function tileXY(lat, lon, z) {
    const n = Math.pow(2, z);
    const latRad = (lat * Math.PI) / 180;
    return {
      x: ((lon + 180) / 360) * n,
      y: ((1 - Math.log(Math.tan(latRad) + 1 / Math.cos(latRad)) / Math.PI) / 2) * n,
    };
  }

  /**
   * A static 2x2 tile mosaic centred on the pin.
   *
   * Four tiles rather than one because a single tile puts the pin at an
   * arbitrary point inside it — often against an edge, which looks like a bug.
   * Positioning the mosaic by the fractional part of the tile coordinate puts
   * the pin dead centre wherever it falls.
   */
  function mapPreview(lat, lon, zoom) {
    const z = zoom || 16;
    const t = tileXY(lat, lon, z);
    const wrap = document.createElement("div");
    wrap.className = "loc-map";
    const inner = document.createElement("div");
    inner.className = "loc-map-tiles";

    const fx = t.x - Math.floor(t.x);
    const fy = t.y - Math.floor(t.y);
    // Shift so the pin's exact position lands in the middle of the box.
    inner.style.transform =
      "translate(" + (-fx * TILE - TILE / 2) + "px," + (-fy * TILE - TILE / 2) + "px)";

    for (let dy = 0; dy <= 1; dy++) {
      for (let dx = 0; dx <= 1; dx++) {
        const img = document.createElement("img");
        img.className = "loc-tile";
        img.loading = "lazy";
        img.decoding = "async";
        img.alt = "";
        img.src =
          "https://tile.openstreetmap.org/" + z + "/" +
          (Math.floor(t.x) + dx) + "/" + (Math.floor(t.y) + dy) + ".png";
        img.style.left = dx * TILE + "px";
        img.style.top = dy * TILE + "px";
        // A dead tile leaves the card grey rather than showing a broken image.
        img.addEventListener("error", () => { img.style.visibility = "hidden"; });
        inner.appendChild(img);
      }
    }
    wrap.appendChild(inner);
    return wrap;
  }

  /** Where tapping a shared pin goes. Universal, opens on every platform. */
  function mapsUrl(info) {
    return "https://www.google.com/maps/search/?api=1&query=" + info.lat + "," + info.lon;
  }

  // ── Songs ([SONG]<base64 json>, SongShare.kt) ───────────────────────────
  // Sent by someone else, so nothing is trusted: every link must be Apple's.

  const httpsHost = (url, ok) => {
    try {
      const u = new URL(String(url || ""));
      return u.protocol === "https:" && ok(u.hostname);
    } catch (_) { return false; }
  };
  const isArt = (url) => httpsHost(url, (h) => h.endsWith(".mzstatic.com"));
  const isPreview = (url) => httpsHost(url, (h) => h.endsWith(".itunes.apple.com") || h.endsWith(".mzstatic.com"));
  const isPage = (url) => httpsHost(url, (h) =>
    h === "music.apple.com" || h.endsWith(".music.apple.com") || h === "itunes.apple.com" || h.endsWith(".itunes.apple.com"));

  /** A song object (a Mini App's Chat.share, or the wire), checked; null if it isn't one. */
  function songFrom(o) {
    if (!o || typeof o !== "object") return null;
    const id = String(o.id || "").trim().slice(0, 64);
    const title = String(o.title || "").trim().slice(0, 200);
    if (!id || !title) return null;
    return {
      id: id,
      title: title,
      artist: String(o.artist || "").trim().slice(0, 200),
      album: String(o.album || "").trim().slice(0, 200),
      artwork: isArt(o.artwork) ? String(o.artwork) : "",
      preview: isPreview(o.preview) ? String(o.preview) : null,
      url: isPage(o.url) ? String(o.url) : "",
      durationMs: Math.max(0, Math.min(86400000, Number(o.durationMs) || 0)),
      explicit: o.explicit === true,
    };
  }

  function encodeSong(song) {
    const bytes = new TextEncoder().encode(JSON.stringify(song));
    let bin = "";
    bytes.forEach((b) => { bin += String.fromCharCode(b); });
    return "[SONG]" + btoa(bin);
  }

  function parseSong(text) {
    if (!text || !text.startsWith("[SONG]")) return null;
    try {
      const bin = atob(text.slice("[SONG]".length).trim());
      const bytes = Uint8Array.from(bin, (ch) => ch.charCodeAt(0));
      return songFrom(JSON.parse(new TextDecoder().decode(bytes)));
    } catch (_) { return null; }
  }

  window.Shares = {
    songFrom: songFrom,
    encodeSong: encodeSong,
    parseSong: parseSong,
    parseLocation: parseLocation,
    encodeLocation: encodeLocation,
    parseContact: parseContact,
    encodeContact: encodeContact,
    parseLiveLocation: parseLiveLocation,
    currentPosition: currentPosition,
    describe: describe,
    mapPreview: mapPreview,
    mapsUrl: mapsUrl,
  };
})();
