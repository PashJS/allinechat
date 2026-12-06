"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.OFFICIAL_BOT = void 0;
/**
 * @alline_bot — Alline's official bot, and the showcase for what bots can do.
 *
 * It runs on the same JavaScript runtime every developer gets (bots.ts), with
 * the highest plan's limits. bots.ts applies this definition once per
 * `version`: bump it to ship a change; edits made in Alline Developer in
 * between are left alone.
 *
 * Every API it calls is free, keyless and public:
 *   open-meteo.com (weather), opentdb.com (quiz), official-joke-api (jokes),
 *   thecatapi.com (cats), uselessfacts.jsph.pl (facts), coingecko.com (prices).
 *
 * The code is a plain string run inside QuickJS — no backticks or ${} in it,
 * so it can live in String.raw here.
 */
exports.OFFICIAL_BOT = {
    version: 1,
    username: 'alline_bot',
    name: 'Alline Bot',
    about: 'The official Alline bot. Weather, quizzes, cats and more.',
    description: "Hi! I'm Alline's own bot, and a little tour of what bots can do.\n\n" +
        '☀️ Weather for any city\n🧠 A trivia quiz that keeps score\n😺 Cat pictures\n😂 Jokes and facts\n🎲 Dice, coins and rock-paper-scissors\n\n' +
        'Tap Start, or open the menu at the bottom-left to see everything.',
    commands: [
        { command: 'weather', description: 'Weather for a city' },
        { command: 'quiz', description: 'A trivia question' },
        { command: 'cat', description: 'A random cat picture' },
        { command: 'joke', description: 'Tell me a joke' },
        { command: 'fact', description: 'A random fact' },
        { command: 'crypto', description: 'Bitcoin, Ether and Solana prices' },
        { command: 'rps', description: 'Rock, paper, scissors' },
        { command: 'dice', description: 'Roll a die' },
        { command: 'coin', description: 'Flip a coin' },
        { command: 'ask', description: 'Ask the magic 8-ball a question' },
        { command: 'stats', description: 'Your score and stats' },
        { command: 'about', description: 'About Alline bots' },
    ],
    code: String.raw `// @alline_bot — Alline's official bot. Runs on Alline's bot runtime.

var MENU = [
  { label: "☀️ Weather", command: "/weather" },
  { label: "🧠 Quiz", command: "/quiz" },
  { label: "😺 Cat", command: "/cat" },
  { label: "😂 Joke", command: "/joke" },
  { label: "🎲 Games", command: "/games" },
  { label: "💡 Fact", command: "/fact" },
];

function bump(ctx, key) {
  var s = ctx.memory.stats || (ctx.memory.stats = {});
  s[key] = (s[key] || 0) + 1;
}
async function getJson(url) {
  var r = await fetch(url);
  if (!r.ok) throw new Error("HTTP " + r.status);
  return r.json();
}
function pick(list) { return list[Math.floor(Math.random() * list.length)]; }
// Every command that calls an API goes through this: if the service is down,
// say so plainly (and offer to try again) instead of failing.
function api(name, fn) {
  return async function (ctx) {
    try { await fn(ctx); }
    catch (e) {
      console.log(name + " failed: " + e.message);
      ctx.reply("😕 The " + name + " service isn't answering right now. Try again in a minute?", {
        buttons: [{ label: "🔄 Try again", command: "/" + name + (ctx.args ? " " + ctx.args : "") }],
      });
    }
  };
}
// $58,469.12 — QuickJS has no Intl, so no toLocaleString grouping.
function money(n) {
  var fixed = n >= 100 ? Math.round(n).toString() : n.toFixed(2);
  var parts = fixed.split(".");
  parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return "$" + parts.join(".");
}
function shuffle(list) {
  for (var i = list.length - 1; i > 0; i--) {
    var j = Math.floor(Math.random() * (i + 1));
    var t = list[i]; list[i] = list[j]; list[j] = t;
  }
  return list;
}

bot.start(function (ctx) {
  bump(ctx, "starts");
  var again = ctx.memory.stats && ctx.memory.stats.starts > 1;
  ctx.reply(
    (again ? "Welcome back, " : "Hi ") + ctx.user.name + "! 👋\n\n" +
    "I'm Alline Bot. I can check the weather, quiz you, find a cat, tell a joke and more. Pick something:",
    { buttons: MENU }
  );
});

// ── Weather (open-meteo.com) ──
var WX = {
  0: ["☀️", "Clear"], 1: ["🌤️", "Mostly clear"], 2: ["⛅", "Partly cloudy"], 3: ["☁️", "Cloudy"],
  45: ["🌫️", "Fog"], 48: ["🌫️", "Freezing fog"],
  51: ["🌦️", "Light drizzle"], 53: ["🌦️", "Drizzle"], 55: ["🌧️", "Heavy drizzle"],
  61: ["🌦️", "Light rain"], 63: ["🌧️", "Rain"], 65: ["🌧️", "Heavy rain"],
  66: ["🌧️", "Freezing rain"], 67: ["🌧️", "Freezing rain"],
  71: ["🌨️", "Light snow"], 73: ["🌨️", "Snow"], 75: ["❄️", "Heavy snow"], 77: ["🌨️", "Snow grains"],
  80: ["🌦️", "Showers"], 81: ["🌧️", "Showers"], 82: ["⛈️", "Violent showers"],
  85: ["🌨️", "Snow showers"], 86: ["🌨️", "Snow showers"],
  95: ["⛈️", "Thunderstorm"], 96: ["⛈️", "Thunderstorm, hail"], 99: ["⛈️", "Thunderstorm, hail"],
};
function wx(code) { return WX[code] || ["🌡️", "—"]; }

bot.command("weather", api("weather", async function (ctx) {
  var city = ctx.args || ctx.memory.city;
  if (!city) {
    ctx.reply("Which city? Send /weather and its name, like /weather Paris. Or pick one:", {
      buttons: [
        { label: "Yerevan", command: "/weather Yerevan" },
        { label: "London", command: "/weather London" },
        { label: "New York", command: "/weather New York" },
        { label: "Tokyo", command: "/weather Tokyo" },
      ],
    });
    return;
  }
  var geo = await getJson("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&name=" + encodeURIComponent(city));
  var place = geo.results && geo.results[0];
  if (!place) { ctx.reply("I couldn't find \"" + city + "\". Check the spelling and try again?"); return; }
  ctx.memory.city = place.name;
  bump(ctx, "weather");
  var f = await getJson(
    "https://api.open-meteo.com/v1/forecast?latitude=" + place.latitude + "&longitude=" + place.longitude +
    "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m" +
    "&daily=weather_code,temperature_2m_max,temperature_2m_min&forecast_days=3&timezone=auto"
  );
  var c = f.current, d = f.daily, now = wx(c.weather_code);
  var lines = [
    now[0] + " " + place.name + (place.country ? ", " + place.country : ""),
    Math.round(c.temperature_2m) + "°C, " + now[1].toLowerCase() + " (feels like " + Math.round(c.apparent_temperature) + "°)",
    "💨 " + Math.round(c.wind_speed_10m) + " km/h · 💧 " + c.relative_humidity_2m + "%",
    "",
  ];
  var names = ["Today", "Tomorrow", "After that"];
  for (var i = 0; i < d.time.length && i < 3; i++) {
    lines.push(wx(d.weather_code[i])[0] + " " + names[i] + ": " + Math.round(d.temperature_2m_min[i]) + "° to " + Math.round(d.temperature_2m_max[i]) + "°");
  }
  ctx.reply(lines.join("\n"), { buttons: [{ label: "🔄 Refresh", command: "/weather " + place.name }, { label: "Menu", command: "/start" }] });
}));

// ── Quiz (opentdb.com) ──
bot.command("quiz", api("quiz", async function (ctx) {
  var j = await getJson("https://opentdb.com/api.php?amount=1&type=multiple&encode=url3986");
  var q = j.results && j.results[0];
  if (!q) { ctx.reply("The quiz machine is taking a nap. Try again in a moment!"); return; }
  var dec = function (s) { return decodeURIComponent(s); };
  var answers = shuffle([dec(q.correct_answer)].concat(q.incorrect_answers.map(dec)));
  var right = answers.indexOf(dec(q.correct_answer));
  ctx.memory.quiz = { right: right, answer: answers[right] };
  var letters = ["A", "B", "C", "D"];
  ctx.reply(
    "🧠 " + dec(q.category) + " · " + dec(q.difficulty) + "\n\n" + dec(q.question) + "\n\n" +
    answers.map(function (a, i) { return letters[i] + ") " + a; }).join("\n"),
    { buttons: answers.map(function (a, i) { return { label: letters[i] + ") " + (a.length > 30 ? a.slice(0, 29) + "…" : a), command: "/answer " + i }; }) }
  );
}));

bot.command("answer", function (ctx) {
  var quiz = ctx.memory.quiz;
  if (!quiz) { ctx.reply("No question is open. Want one?", { buttons: [{ label: "🧠 New question", command: "/quiz" }] }); return; }
  ctx.memory.quiz = null;
  var s = ctx.memory.stats || (ctx.memory.stats = {});
  s.quizPlayed = (s.quizPlayed || 0) + 1;
  var next = { buttons: [{ label: "🧠 Next question", command: "/quiz" }, { label: "📊 My score", command: "/stats" }] };
  if (Number(ctx.args) === quiz.right) {
    s.quizRight = (s.quizRight || 0) + 1;
    s.streak = (s.streak || 0) + 1;
    ctx.reply(pick(["✅ Correct!", "✅ Nailed it!", "✅ Yes!"]) + (s.streak > 1 ? " 🔥 " + s.streak + " in a row." : ""), next);
  } else {
    s.streak = 0;
    ctx.reply("❌ Not quite. It was: " + quiz.answer, next);
  }
});

// ── Fun ──
bot.command("cat", api("cat", async function (ctx) {
  var j = await getJson("https://api.thecatapi.com/v1/images/search");
  var c = j[0];
  bump(ctx, "cats");
  ctx.reply(pick(["Here's a cat 😺", "Cat delivered 🐈", "One cat, as requested 😸"]), {
    image: { url: c.url, dim: c.width && c.height ? c.width + "x" + c.height : "" },
    buttons: [{ label: "😺 Another one", command: "/cat" }],
  });
}));

var OUR_JOKES = [
  ["Why do programmers prefer dark mode?", "Because light attracts bugs."],
  ["Why did the bot cross the road?", "It was programmed to by a chicken."],
  ["How many developers does it take to change a light bulb?", "None. That's a hardware problem."],
  ["Why was the JavaScript developer sad?", "They didn't know how to null their feelings."],
  ["What's a bot's favourite snack?", "Microchips."],
];
bot.command("joke", async function (ctx) {
  var setup, punch;
  try {
    var j = await getJson("https://official-joke-api.appspot.com/random_joke");
    setup = j.setup; punch = j.punchline;
  } catch (e) {
    var k = pick(OUR_JOKES); setup = k[0]; punch = k[1];
  }
  bump(ctx, "jokes");
  ctx.reply(setup + "\n\n" + punch + " 😄", { buttons: [{ label: "😂 Another", command: "/joke" }] });
});

bot.command("fact", api("fact", async function (ctx) {
  var j = await getJson("https://uselessfacts.jsph.pl/api/v2/facts/random?language=en");
  ctx.reply("💡 " + j.text, { buttons: [{ label: "💡 Another fact", command: "/fact" }] });
}));

bot.command("crypto", api("crypto", async function (ctx) {
  var j = await getJson("https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum,solana&vs_currencies=usd&include_24hr_change=true");
  var row = function (name, k) {
    var p = j[k];
    if (!p) return name + ": —";
    var ch = p.usd_24h_change || 0;
    return name + ": " + money(p.usd) + "  " + (ch >= 0 ? "▲ " : "▼ ") + Math.abs(ch).toFixed(1) + "%";
  };
  ctx.reply("📈 Prices (24 h)\n\n" + [row("Bitcoin", "bitcoin"), row("Ether", "ethereum"), row("Solana", "solana")].join("\n") +
    "\n\nNot financial advice. Data: CoinGecko.", { buttons: [{ label: "🔄 Refresh", command: "/crypto" }] });
}));

bot.command("games", function (ctx) {
  ctx.reply("Pick a game 🎮", {
    buttons: [
      { label: "✊ Rock, paper, scissors", command: "/rps" },
      { label: "🎲 Roll a die", command: "/dice" },
      { label: "🪙 Flip a coin", command: "/coin" },
      { label: "🎱 Magic 8-ball", command: "/ask" },
    ],
  });
});

var RPS = { rock: "✊", paper: "✋", scissors: "✌️" };
bot.command("rps", function (ctx) {
  var me = String(ctx.args || "").toLowerCase();
  if (!RPS[me]) {
    ctx.reply("Rock, paper or scissors?", {
      buttons: [{ label: "✊ Rock", command: "/rps rock" }, { label: "✋ Paper", command: "/rps paper" }, { label: "✌️ Scissors", command: "/rps scissors" }],
    });
    return;
  }
  var them = pick(["rock", "paper", "scissors"]);
  var beats = { rock: "scissors", paper: "rock", scissors: "paper" };
  var s = ctx.memory.stats || (ctx.memory.stats = {});
  var result = me === them ? "🤝 A tie!" : beats[me] === them ? (s.rpsWins = (s.rpsWins || 0) + 1, "🎉 You win!") : "😈 I win!";
  ctx.reply(RPS[me] + " vs " + RPS[them] + "\n" + result, { buttons: [{ label: "Again", command: "/rps" }] });
});

bot.command("dice", function (ctx) {
  var faces = ["⚀", "⚁", "⚂", "⚃", "⚄", "⚅"];
  var n = Math.floor(Math.random() * 6);
  ctx.reply("🎲 " + faces[n] + "  You rolled a " + (n + 1) + "!", { buttons: [{ label: "🎲 Roll again", command: "/dice" }] });
});

bot.command("coin", function (ctx) {
  ctx.reply("🪙 " + pick(["Heads!", "Tails!"]), { buttons: [{ label: "🪙 Flip again", command: "/coin" }] });
});

bot.command("ask", function (ctx) {
  if (!ctx.args) { ctx.reply("Ask me a yes-or-no question, like:\n/ask Will it be a good day?"); return; }
  ctx.reply("🎱 " + pick([
    "It is certain.", "Without a doubt.", "You may rely on it.", "Most likely.", "Outlook good.", "Yes!",
    "Ask again later.", "Better not tell you now.", "Cannot predict now.",
    "Don't count on it.", "My sources say no.", "Very doubtful.",
  ]));
});

bot.command("stats", function (ctx) {
  var s = ctx.memory.stats || {};
  var played = s.quizPlayed || 0, right = s.quizRight || 0;
  ctx.reply(
    "📊 Your stats, " + ctx.user.name + "\n\n" +
    "🧠 Quiz: " + right + "/" + played + (played ? " (" + Math.round(right * 100 / played) + "%)" : "") + "\n" +
    "✊ Rock-paper-scissors wins: " + (s.rpsWins || 0) + "\n" +
    "😺 Cats seen: " + (s.cats || 0) + "\n" +
    "☀️ Weather checks: " + (s.weather || 0) + (ctx.memory.city ? " (last: " + ctx.memory.city + ")" : "") + "\n" +
    "💬 Messages: " + (s.messages || 0)
  );
});

bot.command("about", function (ctx) {
  ctx.reply(
    "🤖 About Alline bots\n\n" +
    "Bots are accounts that run on code: a visual flow, JavaScript on Alline, or the developer's own server. " +
    "I'm written in JavaScript and run on Alline.\n\n" +
    "Make your own at developer.allinechat.com → New project → Bot. Every bot is reviewed by Alline before people can use it.\n\n" +
    "Chats with bots aren't end-to-end encrypted: a bot has to read what you send it."
  );
});

bot.on("message", function (ctx) {
  bump(ctx, "messages");
  var t = String(ctx.text || "").toLowerCase();
  if (/^\//.test(t)) { ctx.reply("I don't know that command. Here's what I can do:", { buttons: MENU }); return; }
  if (/\b(hi|hey|hello|yo|hola|privet|barev)\b/.test(t)) { ctx.reply("Hey " + ctx.user.name + "! 👋 What shall we do?", { buttons: MENU }); return; }
  if (/\b(thanks|thank you|thx)\b/.test(t)) { ctx.reply("Anytime! 😊"); return; }
  if (/weather|rain|sunny|forecast/.test(t)) { ctx.reply("Want the forecast? Tell me the city:", { buttons: [{ label: "☀️ Weather", command: "/weather" }] }); return; }
  ctx.reply("I'm a bot, so I only understand commands 🙂 Here's what I can do:", { buttons: MENU });
});
`,
};
