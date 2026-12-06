/**
 * Alline Dev — Simulator.
 *
 * Pick your Mini App's folder; it runs here, in a resizable window, through the
 * SAME runtime, SDK and sandbox a phone uses. That is the whole point: a
 * simulator that approximates the runtime will tell you your app works when it
 * does not. The only thing that differs from a device is what sits behind
 * `invoke` — the host adapter below is browser-backed.
 *
 * Nothing is uploaded. The folder is read with the File API and stays in the
 * tab; closing it takes the app with it.
 */
window.DevSimulator = (function () {
  "use strict";

  var RUNTIME_JS = "/dev-assets/alline-runtime.js";
  var RUNTIME_CSS = "/dev-assets/alline-runtime.css";
  var SDK_JS = "/dev-assets/alline-sdk.js";

  var host = null;          // the running MiniAppHost, if any
  var theme = "light";
  var sdkText = null;       // fetched once, reused across relaunches

  function esc(t) {
    return String(t == null ? "" : t).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function $(id) { return document.getElementById(id); }

  function log(msg, cls) {
    var el = $("sim-log");
    if (!el) return;
    var line = document.createElement("div");
    if (cls) line.className = cls;
    line.textContent = msg;
    el.append(line);
    el.scrollTop = el.scrollHeight;
  }

  // ── one-time asset loading ───────────────────────────────────────────────
  function loadOnce() {
    if (!document.querySelector('link[data-alline-runtime]')) {
      var l = document.createElement("link");
      l.rel = "stylesheet"; l.href = RUNTIME_CSS;
      l.setAttribute("data-alline-runtime", "1");
      document.head.append(l);
    }
    if (window.AllineRuntime) return Promise.resolve();
    return new Promise(function (res, rej) {
      var s = document.createElement("script");
      s.src = RUNTIME_JS;
      s.onload = res;
      s.onerror = function () { rej(new Error("Could not load the Mini App runtime.")); };
      document.head.append(s);
    });
  }

  // ── reading the folder ───────────────────────────────────────────────────
  function readAsText(file) {
    return new Promise(function (res, rej) {
      var r = new FileReader();
      r.onload = function () { res(String(r.result)); };
      r.onerror = function () { rej(new Error("Could not read " + file.name)); };
      r.readAsText(file);
    });
  }

  /**
   * Turn a picked folder into { manifest, bundle }.
   *
   * "Compiling" a Mini App is deliberately almost nothing: the format is plain
   * JavaScript with no imports and no build config, so the entry file IS the
   * bundle. If a project does use imports we say so rather than concatenating
   * files into something that half-runs — a simulator that lies about what
   * built is worse than one that refuses.
   */
  async function compile(fileList) {
    var files = Array.prototype.slice.call(fileList);
    if (!files.length) throw new Error("That folder was empty.");

    // webkitRelativePath is "<folder>/…"; strip the top level so a project
    // nested one deep behaves the same as one picked directly.
    var byPath = {};
    files.forEach(function (f) {
      var rel = (f.webkitRelativePath || f.name).split("/").slice(1).join("/");
      byPath[rel || f.name] = f;
    });

    var manifestFile = byPath["alline.json"];
    if (!manifestFile) {
      throw new Error("No alline.json in that folder — a Mini App needs its manifest at the top level.");
    }

    var manifest;
    try {
      manifest = JSON.parse(await readAsText(manifestFile));
    } catch (e) {
      throw new Error("alline.json is not valid JSON: " + e.message);
    }

    var entryName = manifest.entry || "app.js";
    var entryFile = byPath[entryName];
    if (!entryFile) {
      throw new Error('The manifest points at "' + entryName + '", which is not in the folder.');
    }

    var bundle = await readAsText(entryFile);
    if (/^\s*import\s|^\s*export\s|require\s*\(/m.test(bundle)) {
      throw new Error(
        "That entry file uses imports. Mini Apps are a single plain-JavaScript file — " +
        "the Simulator runs the entry as-is and will not bundle a module graph."
      );
    }

    return { manifest: manifest, bundle: bundle, fileCount: files.length };
  }

  // ── the host adapter ─────────────────────────────────────────────────────
  // Same HostAdapter contract the Android and iOS clients implement. Standing
  // in for a device, and honest about it: `platform` reads "simulator", so an
  // app that branches on platform branches here too.
  function makeAdapter(store) {
    var USER = {
      id: "sim-user", username: "you", displayName: "You", avatar: null, language: "en"
    };
    return {
      platform: "simulator",
      get theme() { return theme; },
      language: USER.language,
      insets: { top: 0, bottom: 0, left: 0, right: 0 },

      // The simulator grants whatever the manifest declared. A device asks the
      // person — which is exactly the difference worth remembering when an app
      // works here and stalls on a phone.
      isGranted: function () { return true; },
      requestPermission: async function () { return true; },

      onError: function (err, where) { log(where + ": " + ((err && err.message) || err), "err"); },
      onClose: function () { log("Mini App closed"); },

      async invoke(api, args) {
        log("→ " + api + "(" + args.map(function (a) { return JSON.stringify(a); }).join(", ") + ")", "call");
        switch (api) {
          case "User.getUserId": return USER.id;
          case "User.getUsername": return USER.username;
          case "User.getDisplayName": return USER.displayName;
          case "User.getAvatar": return USER.avatar;
          case "User.getLanguage": return USER.language;
          case "User.getTheme": return theme;

          case "Storage.get": return store.get(String(args[0]));
          case "Storage.set": store.set(String(args[0]), args[1]); return undefined;
          case "Storage.remove": store.delete(String(args[0])); return undefined;
          case "Storage.keys": return Array.from(store.keys());

          case "Notifications.throw": log("notification → " + args[0]); return undefined;
          case "Contacts.getList": return [];

          case "UI.setTitle": {
            var t = $("sim-title"); if (t) t.textContent = String(args[0]); return undefined;
          }
          case "UI.alert": window.alert(String(args[0])); return undefined;
          case "UI.confirm": return window.confirm(String(args[0]));
          case "UI.close": if (host) host.stop(); return undefined;

          default: {
            // Unreachable in practice — the host rejects unknown APIs first —
            // but an adapter must never silently resolve what it cannot do.
            var err = new Error(api + " is not implemented in the Simulator.");
            err.code = "failed";
            throw err;
          }
        }
      }
    };
  }

  // ── running ──────────────────────────────────────────────────────────────
  var current = null;     // { manifest, bundle } of whatever is loaded

  async function run() {
    if (!current) return;
    await loadOnce();
    if (!sdkText) sdkText = await fetch(SDK_JS).then(function (r) { return r.text(); });

    if (host) { try { host.stop(); } catch (e) { void e; } host = null; }
    var stage = $("sim-stage");
    stage.replaceChildren();

    var m = current.manifest;
    host = window.AllineRuntime.launchMiniApp({
      manifest: {
        id: m.id, name: m.name, version: m.version, sdk: m.sdk,
        permissions: m.permissions || [],
        // A device verifies this against the hash review approved. Nothing has
        // reviewed what you just picked off your disk, and pretending
        // otherwise is the one thing a simulator must not do.
        bundleHash: "simulator"
      },
      bundle: current.bundle,
      sdkBundle: sdkText,
      adapter: makeAdapter(current.store),
      container: stage
    });
    var t = $("sim-title");
    if (t) t.textContent = m.name || "Mini App";
    log("launched " + (m.name || m.id) + " v" + (m.version || "?") +
        " — permissions: " + ((m.permissions || []).join(", ") || "none"));
  }

  async function onPick(input) {
    try {
      var built = await compile(input.files);
      // Storage survives a relaunch but not a reload: an app under test should
      // be able to prove it remembers, without leaving anything behind.
      built.store = (current && current.store) || new Map();
      current = built;
      $("sim-empty").hidden = true;
      $("sim-frame").hidden = false;
      $("sim-meta").innerHTML =
        "<strong>" + esc(built.manifest.name || built.manifest.id) + "</strong> " +
        esc(built.manifest.version || "") + " · " + built.fileCount + " file" +
        (built.fileCount === 1 ? "" : "s") + " read";
      await run();
    } catch (e) {
      $("sim-frame").hidden = true;
      $("sim-empty").hidden = false;
      $("sim-error").innerHTML = '<div class="sim-err">' + esc(e.message || e) + "</div>";
    } finally {
      // Let the same folder be picked twice in a row after an edit.
      input.value = "";
    }
  }

  function view(hostEl, head) {
    hostEl.innerHTML =
      head("Simulator", "Run your Mini App here, through the same runtime a phone uses. Nothing is uploaded.") +
      '<div class="panel sim-pick">' +
        '<label class="btn" for="sim-input">Choose app folder</label>' +
        // webkitdirectory is how a browser offers a folder. Non-standard, but
        // it is what every engine that supports folder picking implements.
        '<input id="sim-input" type="file" webkitdirectory directory multiple hidden>' +
        '<span id="sim-meta" class="sim-meta">Pick the folder containing <code>alline.json</code>.</span>' +
        '<button class="btn ghost" id="sim-reload" hidden>Reload</button>' +
        '<button class="btn ghost" id="sim-theme" hidden>Theme</button>' +
      "</div>" +
      '<div id="sim-empty">' +
        '<div id="sim-error"></div>' +
        '<div class="soon">' + DevConsole.tile("simulator", null, "lg") + "<h3>No app loaded</h3>" +
        "<p>Choose a folder with an <code>alline.json</code> manifest and its entry file. " +
        "The window is resizable — drag its bottom-right corner to check how your " +
        "layout behaves at another size.</p></div>" +
      "</div>" +
      '<div id="sim-frame" hidden><div class="sim-phone">' +
        '<div class="sim-bar"><span id="sim-title">Mini App</span></div>' +
        '<div id="sim-stage"></div>' +
      "</div>" +
      '<div class="sim-side"><h4>Bridge log</h4><div class="log" id="sim-log"></div></div>' +
      "</div>";

    $("sim-input").addEventListener("change", function () { onPick(this); });
    $("sim-reload").addEventListener("click", function () { $("sim-log").replaceChildren(); run(); });
    $("sim-theme").addEventListener("click", function () {
      theme = theme === "light" ? "dark" : "light";
      $("sim-frame").setAttribute("data-sim-theme", theme);
      run();
    });
    // Only meaningful once something is loaded.
    new MutationObserver(function () {
      var loaded = !$("sim-frame").hidden;
      $("sim-reload").hidden = !loaded;
      $("sim-theme").hidden = !loaded;
    }).observe($("sim-frame"), { attributes: true, attributeFilter: ["hidden"] });
  }

  return { view: view };
})();
