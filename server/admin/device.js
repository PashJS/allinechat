"use strict";
// What was the site opened ON?
//
// Reads the one thing a page request carries about its client: the user agent.
// Same honesty as classify.js applies — a user agent is a string the client
// types about itself, so every answer here is what the client CLAIMS, not what
// it is. A phone can say it is a desktop and this file will believe it.
//
// Deliberately coarse. "Windows", not "Windows 11 build 26100": Windows has
// reported itself as "Windows NT 10.0" since 2015 and no longer distinguishes
// 10 from 11 in the agent string at all, so printing a version would be making
// one up. The same goes for macOS, which has frozen its reported version.

/** macOS release names, by the version Chromium's client hint reports. */
const MAC_NAMES = {
  26: "Tahoe", 15: "Sequoia", 14: "Sonoma", 13: "Ventura", 12: "Monterey", 11: "Big Sur",
  "10.15": "Catalina", "10.14": "Mojave", "10.13": "High Sierra", "10.12": "Sierra",
};

// iPhones by screen size in points @ pixel ratio, as Safari reports it. Apple
// reuses sizes, so most entries are a few models; `upTo` is the last iOS each
// model can run, which rules it out on a newer one. Display Zoom makes a
// phone report a smaller size, so a zoomed phone lands on a smaller model.
const IPHONE_SCREENS = {
  "320x568@2": [["iPhone SE (1st generation)", 15], ["iPhone 5s", 12]],
  "375x667@2": [["iPhone SE (2nd/3rd generation)"], ["iPhone 8", 16], ["iPhone 7", 15], ["iPhone 6s", 15]],
  "414x736@3": [["iPhone 8 Plus", 16], ["iPhone 7 Plus", 15], ["iPhone 6s Plus", 15]],
  "375x812@3": [["iPhone 13 mini"], ["iPhone 12 mini"], ["iPhone 11 Pro"], ["iPhone XS", 18], ["iPhone X", 16]],
  "414x896@2": [["iPhone 11"], ["iPhone XR", 18]],
  "414x896@3": [["iPhone 11 Pro Max"], ["iPhone XS Max", 18]],
  "390x844@3": [["iPhone 16e"], ["iPhone 14"], ["iPhone 13"], ["iPhone 13 Pro"], ["iPhone 12"], ["iPhone 12 Pro"]],
  "428x926@3": [["iPhone 14 Plus"], ["iPhone 13 Pro Max"], ["iPhone 12 Pro Max"]],
  "393x852@3": [["iPhone 16"], ["iPhone 15"], ["iPhone 15 Pro"], ["iPhone 14 Pro"]],
  "430x932@3": [["iPhone 16 Plus"], ["iPhone 15 Plus"], ["iPhone 15 Pro Max"], ["iPhone 14 Pro Max"]],
  "402x874@3": [["iPhone 17"], ["iPhone 17 Pro"], ["iPhone 16 Pro"]],
  "420x912@3": [["iPhone Air"]],
  "440x956@3": [["iPhone 17 Pro Max"], ["iPhone 16 Pro Max"]],
};

/** "iPhone 14 Plus, 13 Pro Max or 12 Pro Max", or "" for an unknown size. */
function iphoneFromScreen(scr, iosMajor) {
  const list = IPHONE_SCREENS[scr];
  if (!list) return "";
  const fits = list.filter(([, upTo]) => !upTo || !iosMajor || iosMajor <= upTo).map(([n]) => n);
  const names = fits.length ? fits : list.map(([n]) => n);
  if (names.length === 1) return names[0];
  const short = names.map((n, i) => (i ? n.replace(/^iPhone /, "") : n));
  return short.slice(0, -1).join(", ") + " or " + short[short.length - 1];
}

// Macs by their screen at macOS's default size ("looks like"), in points @2x.
// A changed display size, or a window on an external display, won't match.
const MAC_SCREENS = {
  "1440x900@2": "MacBook Air 13\" (M1 or Intel) or 13\" MacBook Pro",
  "1470x956@2": "MacBook Air 13\" (M2 or later)",
  "1512x982@2": "MacBook Pro 14\"",
  "1728x1117@2": "MacBook Pro 16\"",
  "1536x960@2": "MacBook Pro 16\" (Intel)",
  "2240x1260@2": "iMac 24\"",
  "2560x1440@2": "iMac 27\" or Studio Display (5K)",
  "3008x1692@2": "Pro Display XDR",
};
// Windows devices with a screen resolution of their own, in real pixels.
const PC_SCREENS = {
  "2880x1920": "Surface Pro 8 or later (13\")",
  "2736x1824": "Surface Pro 4 to 7",
  "2496x1664": "Surface Laptop 15\"",
  "2304x1536": "Surface Laptop 13.8\" (7th edition)",
  "2256x1504": "Surface Laptop 13.5\" or Framework Laptop 13",
  "2400x1600": "Surface Laptop Studio",
  "1536x1024": "Surface Laptop Go",
  "1920x1280": "Surface Go",
};
/** "2560x1600" in real pixels, from "1707x1067@1.5". */
function physical(scr) {
  const m = /^(\d+)x(\d+)@([\d.]+)$/.exec(scr || "");
  return m ? Math.round(m[1] * m[3]) + "x" + Math.round(m[2] * m[3]) : "";
}
/** "2560×1600 screen at 150% scaling" — the screen the window was on. */
function screenText(scr) {
  const m = /@([\d.]+)$/.exec(scr || "");
  const px = physical(scr);
  return px ? px.replace("x", "×") + " screen at " + Math.round(Number(m[1]) * 100) + "% scaling" : "";
}

/** Non-browsers, in the order they must be tested. */
const NOT_A_BROWSER = [
  [/googlebot/i, "Googlebot"], [/bingbot/i, "Bingbot"], [/yandex(bot)?/i, "YandexBot"],
  [/duckduckbot/i, "DuckDuckBot"], [/applebot/i, "Applebot"], [/baiduspider/i, "Baidu"],
  [/petalbot/i, "PetalBot"], [/ahrefsbot/i, "AhrefsBot"], [/semrushbot/i, "SemrushBot"],
  [/mj12bot/i, "MJ12bot"], [/dotbot/i, "DotBot"], [/blexbot/i, "BLEXBot"],
  [/gptbot/i, "GPTBot"], [/claudebot/i, "ClaudeBot"], [/ccbot/i, "CCBot"],
  [/perplexity/i, "PerplexityBot"], [/bytespider/i, "Bytespider"],
  [/amazonbot/i, "Amazonbot"], [/facebookexternalhit/i, "Facebook"],
  [/twitterbot/i, "Twitterbot"], [/slackbot/i, "Slackbot"],
  [/discordbot/i, "Discordbot"], [/telegrambot/i, "Telegram"],
  [/linkedinbot/i, "LinkedInBot"], [/uptimerobot/i, "UptimeRobot"],
  [/pingdom/i, "Pingdom"], [/\d+spider/i, "Spider"], [/\bspider\b/i, "Spider"],
  [/\bcrawler\b/i, "Crawler"], [/\bbot\b/i, "Bot"],
  [/zgrab/i, "zgrab"], [/censys/i, "Censys"], [/masscan/i, "masscan"],
  [/nmap/i, "nmap"], [/nuclei/i, "nuclei"], [/sqlmap/i, "sqlmap"],
  [/nikto/i, "nikto"], [/shodan/i, "Shodan"], [/binaryedge/i, "BinaryEdge"],
  [/leakix/i, "LeakIX"], [/\bscanner?\b/i, "Scanner"],
  [/^curl\//i, "curl"], [/\bwget\b/i, "wget"], [/python-requests/i, "Python"],
  [/\bpython\//i, "Python"], [/go-http-client/i, "Go"], [/\bjava\//i, "Java"],
  [/okhttp/i, "OkHttp"], [/axios/i, "axios"], [/node-fetch/i, "Node"],
  [/guzzle/i, "Guzzle"], [/postman/i, "Postman"], [/insomnia/i, "Insomnia"],
  [/\bhttpie\b/i, "HTTPie"], [/libwww/i, "libwww"], [/httpclient/i, "HttpClient"],
];

/** Browsers, most specific first — every one of them also says "Safari". */
const BROWSERS = [
  [/\bEdg(?:e|A|iOS)?\/(\d+)/, "Edge"],
  [/\bOPR\/(\d+)/, "Opera"], [/\bOpera\/(\d+)/, "Opera"],
  [/\bYaBrowser\/(\d+)/, "Yandex Browser"],
  [/\bSamsungBrowser\/(\d+)/, "Samsung Internet"],
  [/\bVivaldi\/(\d+)/, "Vivaldi"], [/\bBrave\/(\d+)/, "Brave"],
  [/\bAvast\/(\d+)/, "Avast Browser"], [/\bCCleaner\/(\d+)/, "CCleaner Browser"],
  [/\bFxiOS\/(\d+)/, "Firefox"], [/\bFirefox\/(\d+)/, "Firefox"],
  [/\bCriOS\/(\d+)/, "Chrome"], [/\bChrome\/(\d+)/, "Chrome"],
  [/\bVersion\/(\d+)[\d.]* Mobile\/\S+ Safari/, "Safari"],
  [/\bVersion\/(\d+)[\d.]* Safari/, "Safari"],
  [/\bSafari\/(\d+)/, "Safari"],
];

/**
 * The name a non-browser gives for itself, or "" if it gives none.
 *
 * Two forms count: the `(compatible; name/1.0)` convention, and a leading
 * `name/version` token. "Mozilla" is excluded from the second — every browser
 * agent on earth starts with it, so it identifies nothing.
 */
function selfName(ua) {
  let m = /\(compatible;\s*([A-Za-z0-9][A-Za-z0-9._-]{1,23})/.exec(ua);
  if (m) return m[1];
  m = /^([A-Za-z0-9][A-Za-z0-9._-]{1,23})\//.exec(ua);
  if (m && !/^mozilla$/i.test(m[1])) return m[1];
  return "";
}


// ── Exact models ──────────────────────────────────────────────────────────────
// Agent strings stopped naming phones years ago. Chromium browsers still tell
// a site the model if it asks (the Sec-CH-UA-Model client hint, which the chat
// server requests); Safari never does — Apple keeps the iPhone model from every
// website, so "iPhone" is as exact as it can honestly get.

/** Samsung model codes (the SM-X### part; region letters after it vary). */
const SAMSUNG = {
  // Galaxy S
  G991: "Galaxy S21", G996: "Galaxy S21+", G998: "Galaxy S21 Ultra", G990: "Galaxy S21 FE",
  S901: "Galaxy S22", S906: "Galaxy S22+", S908: "Galaxy S22 Ultra",
  S911: "Galaxy S23", S916: "Galaxy S23+", S918: "Galaxy S23 Ultra", S711: "Galaxy S23 FE",
  S921: "Galaxy S24", S926: "Galaxy S24+", S928: "Galaxy S24 Ultra", S721: "Galaxy S24 FE",
  S931: "Galaxy S25", S936: "Galaxy S25+", S938: "Galaxy S25 Ultra", S937: "Galaxy S25 Edge", S731: "Galaxy S25 FE",
  // Galaxy Z
  F721: "Galaxy Z Flip4", F936: "Galaxy Z Fold4", F731: "Galaxy Z Flip5", F946: "Galaxy Z Fold5",
  F741: "Galaxy Z Flip6", F956: "Galaxy Z Fold6", F766: "Galaxy Z Flip7", F966: "Galaxy Z Fold7",
  // Galaxy A
  A145: "Galaxy A14", A146: "Galaxy A14 5G", A155: "Galaxy A15", A156: "Galaxy A15 5G",
  A165: "Galaxy A16", A166: "Galaxy A16 5G", A245: "Galaxy A24", A256: "Galaxy A25",
  A266: "Galaxy A26", A336: "Galaxy A33", A346: "Galaxy A34", A356: "Galaxy A35",
  A366: "Galaxy A36", A536: "Galaxy A53", A546: "Galaxy A54", A556: "Galaxy A55",
  A566: "Galaxy A56", A736: "Galaxy A73",
};

/** A model hint as people say it: "SM-S721B" -> "Samsung Galaxy S24 FE". */
function modelName(model) {
  const m = String(model || "").trim();
  if (!m) return "";
  let x;
  if ((x = /^SM-([A-Z]\d{3})/i.exec(m))) {
    const name = SAMSUNG[x[1].toUpperCase()];
    return name ? "Samsung " + name : "Samsung " + m;
  }
  if (/^Pixel\b/i.test(m)) return "Google " + m;
  if (/^moto\b/i.test(m)) return "Motorola " + m.replace(/^moto\s*/i, "moto ");
  if (/^(Galaxy|Redmi|POCO|Xiaomi|OnePlus|Nothing|Nokia|Sony|Huawei|HONOR|vivo|OPPO|realme|ASUS)\b/i.test(m)) return m;
  return "Android phone (" + m + ")";
}

/**
 * Describe the client behind one user agent.
 *
 * @param {string} raw the agent string, exactly as sent
 * @returns {{kind: string, os: string, browser: string, label: string}}
 *   `kind` is one of Phone, Tablet, Desktop, TV, Not a browser, Unknown.
 *   `label` is the one-line form for the table; the other fields are there so
 *   a caller can group by them without re-parsing.
 */
function describeDevice(raw, hints) {
  const ua = String(raw || "").trim();
  const model = hints && hints.model ? String(hints.model) : "";
  const osv = hints && hints.osv ? String(hints.osv) : "";
  const arch = hints && hints.arch ? String(hints.arch) : "";
  const bits = hints && hints.bits ? Number(hints.bits) : 0;
  const scr = hints && hints.scr ? String(hints.scr) : "";
  if (!ua) {
    // A real browser always sends one. Something that sends none is either a
    // script or a request that never reached a browser at all.
    return { kind: "Unknown", os: "", browser: "", label: "No user agent" };
  }

  // Our own Android client, before the bot sweep: ktor-client is a library
  // name, and OkHttp below would otherwise claim it.
  if (/alline/i.test(ua) || /ktor-client/i.test(ua)) {
    return { kind: "Phone", os: "Android", browser: "Alline app", label: "Android · Alline app" };
  }

  for (const [re, name] of NOT_A_BROWSER) {
    if (re.test(ua)) return { kind: "Not a browser", os: "", browser: name, label: name };
  }

  // ── Operating system and form factor ──
  let os = "", kind = "Desktop";
  let m;
  if ((m = /iPhone; CPU iPhone OS (\d+)[_.](\d+)/.exec(ua))) {
    os = "iOS " + m[1] + "." + m[2]; kind = "Phone";
  } else if (/iPhone/.test(ua)) {
    os = "iOS"; kind = "Phone";
  } else if (/iPad/.test(ua)) {
    os = "iPadOS"; kind = "Tablet";
    if ((m = /CPU OS (\d+)[_.](\d+)/.exec(ua))) os = "iPadOS " + m[1] + "." + m[2];
  } else if (/Android 10; K[;)]/.test(ua)) {
    // Chrome's user-agent reduction, from Chrome 110 on, reports EVERY Android
    // device as "Android 10; K" whatever it really is — a Galaxy on Android 16
    // included. Printing "Android 10" here would be inventing a version, the
    // same mistake as printing a Windows version. The real one is unknowable.
    os = "Android";
    kind = /\bMobile\b/.test(ua) ? "Phone" : "Tablet";
  } else if ((m = /Android (\d+)/.exec(ua))) {
    os = "Android " + m[1];
    // Android tablets drop the "Mobile" token; phones keep it.
    kind = /\bMobile\b/.test(ua) ? "Phone" : "Tablet";
  } else if (/Android/.test(ua)) {
    os = "Android"; kind = /\bMobile\b/.test(ua) ? "Phone" : "Tablet";
  } else if (/\bCrOS\b/.test(ua)) {
    os = "ChromeOS";
  } else if (/Windows Phone/.test(ua)) {
    os = "Windows Phone"; kind = "Phone";
  } else if (/Windows NT/.test(ua)) {
    // Windows has reported "NT 10.0" for both 10 and 11 since 2015.
    os = "Windows";
  } else if (/Macintosh|Mac OS X/.test(ua)) {
    os = "macOS";
  } else if (/\bX11\b|\bLinux\b|Ubuntu/.test(ua)) {
    os = "Linux";
  } else if (/SMART-TV|SmartTV|AppleTV|GoogleTV|Roku|Tizen|Web0S|WebOS/i.test(ua)) {
    os = "TV"; kind = "TV";
  }

  // ── Browser ──
  let browser = "";
  for (const [re, name] of BROWSERS) {
    const b = re.exec(ua);
    if (b) {
      let ver = b[1] || "";
      // Safari's version is the useful detail on Apple devices: keep the point release.
      if (name === "Safari" && ver) { const sv = /\bVersion\/(\d+(?:\.\d+)?)/.exec(ua); if (sv) ver = sv[1]; }
      // The exact build, when Chromium sent it and it agrees with the agent string.
      const fv = hints && hints.fv ? String(hints.fv) : "";
      if (fv && ver && fv.split(".")[0] === ver) ver = fv;
      browser = ver ? name + " " + ver : name;
      break;
    }
  }

  // Neither an operating system nor a browser token. A real browser declares
  // both, so this is something else: a script, a scanner, or a forgery too
  // minimal to be one. Name it ONLY where it names itself unambiguously —
  // never guess, because the caller shows the full agent in the tooltip and a
  // wrong label is worse than no label.
  if (!os && !browser) {
    const self = selfName(ua);
    return { kind: "Not a browser", os: "", browser: self, label: self || "Not a browser" };
  }

  // From iOS 26 on, Safari's agent string is frozen at "iPhone OS 18_6"
  // whatever the real version; its Safari version now matches iOS instead.
  if (/^(iOS|iPadOS)/.test(os) && /^Safari /.test(browser)) {
    const sv = /\bVersion\/(\d+)(?:\.(\d+))?/.exec(ua);
    if (sv && Number(sv[1]) >= 26) os = os.split(" ")[0] + " " + sv[1] + (sv[2] && sv[2] !== "0" ? "." + sv[2] : "");
  }

  // What the client hints add: the real OS version and the exact model.
  const major = parseInt(osv, 10);
  if (osv && os === "Android" && major > 0) os = "Android " + major;
  if (osv && os === "Windows" && major >= 0) os = major >= 13 ? "Windows 11" : "Windows 10";
  let macNote = "";
  if (os === "macOS") {
    // The agent string is frozen at 10_15_7; only Chromium's client hint has
    // the real version (Safari and Firefox never send it).
    const v = osv.split(".").map(Number);
    if (osv && v[0] >= 11) os = "macOS " + v[0] + (MAC_NAMES[v[0]] ? " " + MAC_NAMES[v[0]] : "");
    else if (osv && v[0] === 10 && v[1] > 0) os = "macOS 10." + v[1] + (MAC_NAMES["10." + v[1]] ? " " + MAC_NAMES["10." + v[1]] : "");
    else macNote = /^(Chrome|Edge|Opera|Brave|Vivaldi|Yandex)/.test(browser)
      ? "this visit didn't send the macOS version"
      : "Safari and Firefox don't tell websites the macOS version";
  }

  let name = "", note = "";
  if (model) name = modelName(model);
  else if (kind === "Phone" && /^iOS/.test(os)) {
    const guess = hints && hints.scr ? iphoneFromScreen(String(hints.scr), parseInt(os.split(" ")[1], 10) || 0) : "";
    if (guess) { name = "Apple " + guess; note = / or /.test(guess) ? "told apart by screen size; Apple keeps the exact model from websites" : "told apart by screen size"; }
    else { name = "Apple iPhone"; note = hints && hints.scr ? "unknown screen size " + hints.scr : "Apple keeps the exact iPhone model from websites"; }
  }
  else if (/^iPadOS/.test(os)) { name = "Apple iPad"; note = "Apple keeps the exact iPad model from websites"; }
  else if (/^macOS/.test(os)) {
    const mac = scr ? MAC_SCREENS[scr] : "";
    name = mac ? mac + (arch === "x86" ? " (Intel)" : "")
      : arch === "arm" ? "Mac with Apple silicon" : arch === "x86" ? "Intel Mac" : "Mac";
    // macOS renders a scaled image, so "real pixels" would be wrong here.
    const looks = /^(\d+)x(\d+)@([\d.]+)$/.exec(scr);
    const sizeText = looks ? "screen set to look like " + looks[1] + "×" + looks[2] + (Number(looks[3]) >= 2 ? " (Retina)" : "") : "";
    note = [mac ? "told apart by its screen at the default size" : "", sizeText, macNote].filter(Boolean).join("; ");
  }
  else if (/^Windows/.test(os)) {
    const pc = scr ? PC_SCREENS[physical(scr)] : "";
    name = pc || (arch === "arm" ? "Windows PC (ARM)" : bits === 32 ? "Windows PC (32-bit)" : "Windows PC");
    note = [pc ? "told apart by its screen" : "", screenText(scr)].filter(Boolean).join("; ");
  }
  else if (os === "Linux" && arch) name = arch === "arm" ? "Linux PC (ARM)" : "Linux PC";
  else if (/^Android/.test(os)) { name = kind === "Tablet" ? "Android tablet" : "Android phone"; note = "this browser didn't share its model"; }

  const label = [name, os, browser].filter(Boolean).join(" · ");
  return { kind, os, browser, name, note, label };
}

module.exports = { describeDevice };
