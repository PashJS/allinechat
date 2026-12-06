"use strict";
// Heuristic abuse detector — LOGIN SIGNALS ONLY.
//
// This used to profile message behaviour per user: max messages in any sliding
// 60-second window, messages in the last hour, in ten minutes, in a day, and it
// returned all of those numbers to the panel. That is a detailed record of when
// a person was awake and how much they talked, attached to their name, and it
// is exactly the kind of visibility the panel is no longer allowed to have.
// store.readMessages() is no longer exported, so it cannot be rebuilt by
// accident either.
//
// What remains is the login-rate half. An account being signed into unusually
// often is the signal that survives without describing anyone's conversations,
// and login activity is the one category the panel may see.
//
// COST, stated plainly: burst-posting and flooding are no longer detected here.
// If that matters more than the privacy property, the message half has to come
// back — and it should come back as a flag computed inside store.js that
// returns a boolean, never as per-user counts handed to a route.

const store = require("./store");

const T = {
  logins24h: 6,    // logins (tokens issued) in the last 24h
  loginsTotal: 12, // total active login tokens
};

function analyze() {
  // Counts are computed and consumed here; only a label leaves this function.
  const rates = store.loginRates();
  const flagged = [];

  for (const [username, r] of Object.entries(rates)) {
    const reasons = [];
    let score = 0;
    if (r.recent >= T.logins24h) {
      reasons.push("Unusual number of sign-ins in the last 24 hours");
      score += r.recent * 3;
    } else if (r.total >= T.loginsTotal) {
      reasons.push("Unusually many active sessions");
      score += r.total;
    }
    // No `metrics` block. A count is a measurement of behaviour; the panel gets
    // "this looks automated" and can act on it, without a timeline.
    if (reasons.length) flagged.push({ username, score: Math.round(score), reasons });
  }

  flagged.sort((a, b) => b.score - a.score);
  return { flagged, thresholds: T, note: "Login signals only — message-rate analysis was removed." };
}

module.exports = { analyze };
