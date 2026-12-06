"use strict";
// What kind of thing was that?
//
// Splits 100 points across three readings — visitor, bot, malicious — from the
// one signal a page request actually carries: the user agent, plus whether the
// caller was signed in.
//
// ── An honest word about what this can and cannot know ────────────────────
//
// A user agent is a string the client types about itself. It can say anything.
// A scanner that sends a current Chrome string is indistinguishable here from
// Chrome, and will score as a visitor. So these are ESTIMATES, and the ceiling
// on "visitor" is deliberately capped below certainty for exactly that reason —
// the only reading this file is ever sure about is a signed-in account.
//
// What it catches reliably is the large, lazy majority: crawlers that name
// themselves honestly, tools that don't pretend at all (curl, python, Go), and
// forgeries clumsy enough to be self-evident — a Windows version that has never
// existed, or a string that begins with the name of its own header.

/** Self-identifying crawlers. Honest about being bots. */
const NAMED_BOTS = [
  /googlebot/i, /bingbot/i, /yandex(bot)?/i, /duckduckbot/i, /applebot/i,
  /baiduspider/i, /slurp/i, /petalbot/i,
  /ahrefsbot/i, /semrushbot/i, /mj12bot/i, /dotbot/i, /dataforseo/i, /blexbot/i,
  /gptbot/i, /claudebot/i, /anthropic/i, /ccbot/i, /perplexity/i, /youbot/i,
  /qwenbot/i, /bytespider/i, /amazonbot/i, /genomecrawler/i, /diffbot/i,
  /facebookexternalhit/i, /twitterbot/i, /slackbot/i, /discordbot/i,
  /telegrambot/i, /whatsapp/i, /linkedinbot/i, /embedly/i, /pinterest/i,
  /uptimerobot/i, /pingdom/i, /statuscake/i, /betteruptime/i,
];

/** Scanners and recon services. Being found by these is never benign. */
const SCANNERS = [
  /zgrab/i, /censys/i, /masscan/i, /nmap/i, /nuclei/i, /sqlmap/i, /nikto/i,
  /internet-census/i, /bufferover/i, /internetmeasurement/i, /expanse/i,
  /paloaltonetworks/i, /shodan/i, /binaryedge/i, /leakix/i, /odin/i,
  /\bscan\b/i, /\bscanner\b/i, /researchscan/i,
];

/** Programmatic clients that aren't pretending to be browsers. */
const TOOLS = [
  /^curl\//i, /\bwget\b/i, /python-requests/i, /\bpython\//i, /go-http-client/i,
  /\bjava\//i, /okhttp/i, /libwww/i, /httpclient/i, /axios/i, /node-fetch/i,
  /guzzle/i, /postman/i, /insomnia/i, /\bhttpie\b/i,
];

/** Our own Android client — a person, just not in a browser. */
const OWN_APP = [/ktor-client/i, /alline/i];

/** Headless automation. Sometimes a developer, usually not a customer. */
const HEADLESS = [/headlesschrome/i, /phantomjs/i, /puppeteer/i, /playwright/i, /selenium/i];

function any(list, s) { return list.some((re) => re.test(s)); }

/**
 * @param {{user: string|null, ua: string}} row
 * @returns {{visitor:number, bot:number, malicious:number, top:{kind:string,pct:number}, why:string}}
 */
function classify(row) {
  const ua = String((row && row.ua) || "").trim();
  const signedIn = !!(row && row.user);

  let visitor, bot, malicious, why;

  if (signedIn) {
    // The only near-certainty available: they hold a valid session cookie for an
    // account on this server. A crawler does not.
    visitor = 97; bot = 2; malicious = 1;
    why = "signed in to a real account";
  } else if (!ua) {
    // Every browser sends one. Nothing legitimate omits it.
    visitor = 3; bot = 82; malicious = 15;
    why = "no user agent at all";
  } else if (any(SCANNERS, ua)) {
    visitor = 1; bot = 14; malicious = 85;
    why = "names a known scanning service";
  } else if (/^user-agent:/i.test(ua)) {
    // A script that pasted the header name into the value.
    visitor = 1; bot = 74; malicious = 25;
    why = "malformed — string starts with its own header name";
  } else if (/windows nt (?:[7-9]|1[1-9])[._]/i.test(ua) || /windows nt \d+_\d+_\d+/i.test(ua)) {
    // Windows NT went 6.1, 6.2, 6.3, 10.0. Never 9, never underscore-separated.
    visitor = 2; bot = 33; malicious = 65;
    why = "claims a Windows version that has never existed";
  } else if (any(OWN_APP, ua)) {
    visitor = 94; bot = 5; malicious = 1;
    why = "the Alline app itself";
  } else if (any(NAMED_BOTS, ua)) {
    // Honest crawlers: search, AI, link previews, uptime checks.
    visitor = 2; bot = 96; malicious = 2;
    why = "self-identified crawler";
  } else if (any(TOOLS, ua)) {
    visitor = 4; bot = 88; malicious = 8;
    why = "command-line or library client, not a browser";
  } else if (any(HEADLESS, ua)) {
    visitor = 12; bot = 80; malicious = 8;
    why = "headless browser automation";
  } else if (/\bbot\b|crawler|crawl|spider/i.test(ua)) {
    visitor = 3; bot = 92; malicious = 5;
    why = "says 'bot' in its name";
  } else if (/^mozilla\/5\.0/i.test(ua) && /(chrome|safari|firefox|edg)\//i.test(ua)) {
    // Looks like a browser. Capped at 78 — a forged string lands here too, and
    // this file has no way to tell the difference.
    visitor = 78; bot = 18; malicious = 4;
    why = "browser-shaped user agent (forgeable)";
  } else if (/^mozilla/i.test(ua)) {
    // Mozilla prefix but missing the engine tokens a real browser carries.
    visitor = 34; bot = 56; malicious = 10;
    why = "claims Mozilla but lacks a browser engine";
  } else {
    visitor = 22; bot = 63; malicious = 15;
    why = "unrecognised client";
  }

  const parts = [
    { kind: "Visitor", pct: visitor },
    { kind: "Bot", pct: bot },
    { kind: "Malicious", pct: malicious },
  ];
  const top = parts.reduce((a, b) => (b.pct > a.pct ? b : a));
  return { visitor, bot, malicious, top, why };
}

module.exports = { classify };
