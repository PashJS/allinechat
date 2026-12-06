"use strict";
// Is this "browser" being driven by a program?
//
// A bot that runs a real browser engine executes the page's JavaScript and
// loads its files, so "it loaded the page" proves nothing on its own. What
// gives it away is inconsistency: the agent string is one line of text any
// script can rewrite, but a Chromium browser also describes itself in its own
// client hints (Sec-CH-UA, -Platform, -Mobile) on every request, and real
// browsers keep themselves up to date. These checks compare the two.
//
// Everything here reads headers the visit row already holds (see "Site
// visits" in src/index.ts). Nothing runs in the visitor's browser.
//
// strong: on its own, enough to call the visit automated.
// weak:   worth showing, never a verdict alone.

const DAY = 24 * 60 * 60 * 1000;

// Expected current major, from a known release and the real average cadence.
// Chrome ships every four weeks with longer holiday gaps (120 to 143 took two
// years, ~31.5 days each); Firefox keeps close to four weeks. Rounded down, so
// a person on today's release can never look out of date.
const CHROME = { major: 143, date: "2025-12-02", days: 31.5 };
const FIREFOX = { major: 146, date: "2025-12-09", days: 28.5 };
function expectedMajor(r, now) {
  return r.major + Math.floor((now - Date.parse(r.date)) / (r.days * DAY));
}
// About a year behind: no auto-updating browser gets there by itself.
const ANCIENT = 13;
// A few months behind: possible on a computer that's rarely restarted.
const STALE = 5;

// Firefox's long-term releases, used by companies and by Tor Browser.
const FIREFOX_ESR = new Set([115, 128, 140, 153]);

/** The OS the agent string claims, in Sec-CH-UA-Platform's words. */
function claimedPlatform(ua) {
  if (/Windows NT/.test(ua)) return "Windows";
  if (/\bCrOS\b/.test(ua)) return "Chrome OS";
  if (/Android/.test(ua)) return "Android";
  if (/iPhone|iPad/.test(ua)) return "iOS";
  if (/Macintosh|Mac OS X/.test(ua)) return "macOS";
  if (/\bX11\b|\bLinux\b/.test(ua)) return "Linux";
  return "";
}

/**
 * The newest Chrome this OS can still run, when the visitor's OS is old enough
 * to be stuck on an old Chrome for real (Chrome dropped it).
 */
function stuckChromeMax(ua, osv) {
  if (/Windows NT 6\.[0-3]/.test(ua)) return { max: 109, why: "Windows 7 and 8 can't run Chrome after 109" };
  const a = /Android (\d+)/.exec(ua);
  if (a && Number(a[1]) <= 6) return { max: 103, why: "Android 6 can't run Chrome after 103" };
  if (a && Number(a[1]) === 7) return { max: 119, why: "Android 7 can't run Chrome after 119" };
  if (a && (a[1] === "8" || a[1] === "9")) return { max: 138, why: "Android 8 and 9 can't run Chrome after 138" };
  if (/Macintosh|Mac OS X/.test(ua)) {
    const v = osv ? osv.split(".").map(Number) : null;
    if (v && v[0] === 10 && v[1] <= 14) return { max: 116, why: "macOS 10.14 and older can't run Chrome after 116" };
    if (v && v[0] === 10) return { max: 128, why: "macOS 10.15 can't run Chrome after 128" };
    if (v && v[0] === 11) return { max: 138, why: "macOS 11 can't run Chrome after 138" };
  }
  return null;
}

/**
 * @param g a grouped visit: ua, br, chv, chp, chm, hl, osv, files, api, app, at, last, pages
 * @returns {{strong: string[], weak: string[]}}
 */
function automationSigns(g, now = Date.now()) {
  const strong = [], weak = [];
  const ua = String(g.ua || "");
  const hints = (g.br & 4) !== 0;

  // ── Says so itself ──
  if (g.hl || /HeadlessChrome/.test(ua)) strong.push("runs headless Chrome, a browser with no screen that programs drive");
  if (/PhantomJS|SlimerJS|Puppeteer|Playwright|Selenium|webdriver/i.test(ua)) strong.push("its agent string names a browser-automation tool");
  if (/\bElectron\/\d/.test(ua)) weak.push("an Electron app, not a regular browser");

  // ── The agent string against the browser's own client hints ──
  const ch = /\b(?:Headless)?Chrome\/(\d+)/.exec(ua);
  const uaChrome = ch && !/\bCriOS\//.test(ua) ? Number(ch[1]) : 0;
  const webview = /; wv\)/.test(ua);

  if (uaChrome && hints && g.chv && g.chv !== uaChrome) {
    strong.push("its agent string says Chrome " + uaChrome + ", but the browser itself says " + g.chv);
  }
  if (uaChrome >= 90 && g.br != null && !hints) {
    if (webview) weak.push("an in-app browser that left out Chrome's client hints");
    else strong.push("claims to be Chrome " + uaChrome + " but sends none of the headers Chrome always sends");
  }
  if (!uaChrome && hints && /Firefox\/|Safari\//.test(ua)) {
    strong.push("claims to be " + (/Firefox\//.test(ua) ? "Firefox" : "Safari") + " but sends headers only Chrome-based browsers send");
  }
  const claimed = claimedPlatform(ua);
  if (g.chp && claimed && g.chp !== claimed) {
    // Android Chrome's "Desktop site" switch makes the agent say Linux.
    if (claimed === "Linux" && g.chp === "Android") weak.push("an Android phone asking for the desktop site");
    else strong.push("its agent string says " + claimed + ", but the browser runs on " + g.chp);
  }
  if (hints && g.chp && claimed === "Android" && /\bMobile\b/.test(ua) && g.chm === false) {
    weak.push("says it's a phone, but the browser says it isn't on a mobile screen");
  }

  // ── Out-of-date browsers ──
  if (uaChrome && !/\bEdg|OPR\/|YaBrowser|SamsungBrowser/.test(ua)) {
    const behind = expectedMajor(CHROME, now) - uaChrome;
    const stuck = stuckChromeMax(ua, g.osv);
    if (behind >= STALE && stuck && uaChrome <= stuck.max) {
      weak.push("Chrome " + uaChrome + " is old, but " + stuck.why);
    } else if (behind >= ANCIENT) {
      strong.push("Chrome " + uaChrome + " is about " + Math.round(behind * 28 / 30) + " months out of date; Chrome updates itself, so this is almost always a bot with a copied agent string");
    } else if (behind >= STALE) {
      weak.push("Chrome " + uaChrome + " is " + behind + " versions out of date");
    }
  }
  const ff = /\bFirefox\/(\d+)/.exec(ua);
  if (ff && !/FxiOS/.test(ua)) {
    const v = Number(ff[1]);
    const behind = expectedMajor(FIREFOX, now) - v;
    if (FIREFOX_ESR.has(v)) { if (behind >= STALE) weak.push("Firefox " + v + " ESR, a long-term release (also used by Tor Browser)"); }
    else if (behind >= ANCIENT) strong.push("Firefox " + v + " is about " + Math.round(behind * 28 / 30) + " months out of date; Firefox updates itself");
    else if (behind >= STALE) weak.push("Firefox " + v + " is " + behind + " versions out of date");
  }

  // ── Behaviour ──
  const stayed = (g.last || g.at) - g.at;
  if (g.files > 0 && !g.app && !g.api && g.pages.length <= 1 && stayed < 1500) {
    weak.push("loaded the page and was gone within " + (stayed < 1000 ? "a second" : "two seconds"));
  }

  return { strong, weak };
}

module.exports = { automationSigns };
