/**
 * Alline localization — catalog → per-platform resources.
 *
 *   strings.<lang>.json ─┬─▶ app/src/main/res/values[-<lang>]/strings.xml   (Android)
 *                        ├─▶ server/public/web/i18n/<lang>.js               (Web)
 *                        └─▶ (iOS .xcstrings / Windows .rc to follow)
 *
 * One catalog, many outputs — the same reason miniapps/sdk/src/registry.ts generates
 * its per-platform tables. Four hand-maintained translation files disagree within a
 * month, and the one that disagrees is the one a user is reading.
 *
 *   node localization/build-strings.js          build
 *   node localization/build-strings.js --check  report gaps, write nothing (CI)
 */

const fs = require('fs');
const path = require('path');

const ROOT = __dirname;
const APP_RES = path.join(ROOT, '../app/src/main/res');
const WEB_I18N = path.join(ROOT, '../server/public/web/i18n');
const checkOnly = process.argv.includes('--check');

/** CLDR plural categories Android understands, in the order it expects them. */
const PLURAL_ORDER = ['zero', 'one', 'two', 'few', 'many', 'other'];

function load(lang) {
  const file = path.join(ROOT, `strings.${lang}.json`);
  return JSON.parse(fs.readFileSync(file, 'utf8'));
}

function languages() {
  return fs
    .readdirSync(ROOT)
    .filter((f) => /^strings\.[a-z-]+\.json$/.test(f))
    .map((f) => f.slice('strings.'.length, -'.json'.length));
}

const flat = (cat) => Object.fromEntries(
  Object.entries(cat).filter(([k]) => !k.startsWith('_'))
);

/**
 * Android string resources are XML *and* a printf-ish format at once, so a literal
 * apostrophe, quote, ampersand or lone % will either crash aapt or silently mangle
 * the string at runtime. Russian and French are full of apostrophes and guillemets.
 */
function androidEscape(s) {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/'/g, "\\'")
    .replace(/"/g, '\\"')
    .replace(/\n/g, '\\n')
    // A lone % that isn't a positional placeholder must be doubled.
    .replace(/%(?![\d]+\$[sd]|%)/g, '%%');
}

function keyToAndroid(key) {
  // "store.be_first_to_rate" → "store_be_first_to_rate"; XML names can't hold dots.
  return key.replace(/[.-]/g, '_');
}

/**
 * Settings labels are keyed by their ENGLISH TEXT, not by a minted key.
 *
 * Every settings row's title doubles as its identity: `when (title)` branches,
 * `SETTINGS_OPTIONS[title]`, and the SharedPreferences key a user's choice is
 * stored under all use it. Translating the declarations would silently reset
 * every saved setting the moment someone switched language. So the English
 * string stays as the key everywhere in Kotlin, and only the *display* goes
 * through a lookup — see SettingsLabels.kt, generated below.
 *
 * The resource name is derived from the English text so it is identical in
 * every language file, which is what lets Android resolve the translation.
 */
function settingsSlug(english, taken, prefix) {
  let base = prefix + english
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 44);
  if (base === prefix) base = prefix + 'x';
  // Two different English strings can slugify the same ("Off:" vs "Off"), and a
  // silent collision would show the wrong translation. Disambiguate instead.
  let name = base;
  let n = 2;
  while (taken.has(name)) name = `${base}_${n++}`;
  taken.add(name);
  return name;
}

/**
 * The English-keyed blocks and what each generates.
 *
 * Same trick, two reasons. Settings titles are identities (see above). Country
 * names are the keys of the dial-code table and of the saved region, so they
 * carry the same "never translate the declaration" constraint.
 */
const LABEL_BLOCKS = [
  { block: '_settings', object: 'SettingsLabels', prefix: 's_', what: 'a settings label' },
  { block: '_countries', object: 'CountryNames', prefix: 'c_', what: 'a country name' },
];

/** English text → resource name, in source order so every language agrees. */
function settingsSlugs(source) {
  const taken = new Set();
  const byBlock = new Map();
  for (const spec of LABEL_BLOCKS) {
    const map = new Map();
    for (const english of Object.keys(source[spec.block] || {})) {
      map.set(english, settingsSlug(english, taken, spec.prefix));
    }
    byBlock.set(spec.block, map);
  }
  return byBlock;
}

function buildSettingsLabels(spec, slugs) {
  const lines = [
    '// GENERATED FILE — DO NOT EDIT.',
    `// From the "${spec.block}" block of localization/strings.en.json via`,
    '// localization/build-strings.js. Run the generator after changing it.',
    'package com.alline.chat',
    '',
    'import android.content.Context',
    'import androidx.compose.runtime.Composable',
    'import androidx.compose.ui.res.stringResource',
    '',
    '/**',
    ` * Display text for ${spec.what}.`,
    ' *',
    ' * The English string is the identity used throughout the app — it keys',
    ' * `when` branches, lookup tables and anything stored on disk. This',
    ' * translates at the last possible moment, so none of that identity',
    ' * changes when the user picks another language.',
    ' *',
    ' * An unknown key returns itself, so an entry added without a catalog',
    ' * line shows English rather than crashing or rendering blank.',
    ' */',
    `object ${spec.object} {`,
    '    private val IDS: Map<String, Int> = mapOf(',
  ];
  const entries = [...slugs.entries()];
  entries.forEach(([english, name], i) => {
    const lit = JSON.stringify(english);
    lines.push(`        ${lit} to R.string.${name}${i === entries.length - 1 ? '' : ','}`);
  });
  lines.push(
    '    )',
    '',
    '    @Composable',
    '    fun tr(key: String): String = IDS[key]?.let { stringResource(it) } ?: key',
    '',
    // No `tr(String?)` overload: after erasure it has the same JVM signature as
    // tr(String) and the compiler rejects the pair. Call sites unwrap first.
    '    fun tr(context: Context, key: String): String =',
    '        IDS[key]?.let { context.getString(it) } ?: key',
    '}',
    ''
  );
  return {
    dir: path.join(ROOT, '../app/src/main/java/com/alline/chat'),
    file: path.join(ROOT, `../app/src/main/java/com/alline/chat/${spec.object}.kt`),
    content: lines.join('\n'),
  };
}

function buildAndroid(lang, cat, isSource, slugs) {
  const strings = flat(cat);
  const plurals = cat._plurals ? flat(cat._plurals) : {};

  const lines = [
    '<?xml version="1.0" encoding="utf-8"?>',
    '<!--',
    '  GENERATED FILE — DO NOT EDIT.',
    `  From localization/strings.${lang}.json via localization/build-strings.js.`,
    '  Run `node localization/build-strings.js` after changing the catalog.',
    '-->',
    '<resources>',
  ];

  for (const [key, value] of Object.entries(strings)) {
    lines.push(`    <string name="${keyToAndroid(key)}">${androidEscape(value)}</string>`);
  }

  for (const spec of LABEL_BLOCKS) {
    const values = cat[spec.block] || {};
    for (const [english, name] of slugs.get(spec.block)) {
      const value = values[english];
      // Untranslated labels are simply omitted, so Android falls back to values/
      // (English) for that one entry instead of rendering an empty string.
      if (value == null) continue;
      lines.push(`    <string name="${name}">${androidEscape(value)}</string>`);
    }
  }

  for (const [key, forms] of Object.entries(plurals)) {
    if (typeof forms !== 'object') continue;
    lines.push(`    <plurals name="${keyToAndroid(key)}">`);
    for (const cat2 of PLURAL_ORDER) {
      if (forms[cat2] == null) continue;
      lines.push(`        <item quantity="${cat2}">${androidEscape(forms[cat2])}</item>`);
    }
    lines.push('    </plurals>');
  }

  lines.push('</resources>', '');

  // Source language goes in values/, everything else in values-<lang>/ so Android
  // falls back to the source when a translation is missing rather than crashing.
  const dir = path.join(APP_RES, isSource ? 'values' : `values-${lang}`);
  return { dir, file: path.join(dir, 'strings.xml'), content: lines.join('\n') };
}

function buildWeb(lang, cat) {
  const payload = { ...flat(cat), _plurals: cat._plurals ? flat(cat._plurals) : {} };
  const content =
    `// GENERATED FILE — DO NOT EDIT. From localization/strings.${lang}.json.\n` +
    `window.AllineStrings = window.AllineStrings || {};\n` +
    `window.AllineStrings[${JSON.stringify(lang)}] = ${JSON.stringify(payload, null, 2)};\n`;
  return { dir: WEB_I18N, file: path.join(WEB_I18N, `${lang}.js`), content };
}

// ─── Completeness ────────────────────────────────────────────────────────────

function report(source, langs) {
  const sourceKeys = Object.keys(flat(source));
  const sourcePlurals = source._plurals ? Object.keys(flat(source._plurals)) : [];
  let problems = 0;

  for (const lang of langs) {
    const cat = load(lang);
    if (cat._meta?.source) continue;
    const keys = new Set(Object.keys(flat(cat)));
    const missing = sourceKeys.filter((k) => !keys.has(k));
    const extra = [...keys].filter((k) => !sourceKeys.includes(k));

    // A placeholder dropped in translation is a crash, not a typo: Android throws
    // when format() finds fewer arguments than the string demands.
    const badArgs = sourceKeys
      .filter((k) => keys.has(k))
      .filter((k) => {
        const want = (source[k].match(/%\d+\$[sd]/g) || []).sort().join(',');
        const got = (cat[k].match(/%\d+\$[sd]/g) || []).sort().join(',');
        return want !== got;
      });

    const missingPlurals = sourcePlurals.filter((k) => !cat._plurals?.[k]);

    // Settings labels are keyed by English text, so a missing one is invisible
    // at runtime — Android just falls back to English for that single row.
    // Count them here or they quietly accumulate.
    const sourceSettings = [];
    const missingSettings = [];
    const staleSettings = [];
    for (const spec of LABEL_BLOCKS) {
      const src = source[spec.block] || {};
      const got = cat[spec.block] || {};
      sourceSettings.push(...Object.keys(src));
      missingSettings.push(...Object.keys(src).filter((k) => got[k] == null));
      staleSettings.push(...Object.keys(got).filter((k) => !(k in src)));
    }

    if (missing.length || extra.length || badArgs.length || missingPlurals.length ||
      missingSettings.length || staleSettings.length) problems++;
    console.log(
      `${lang}: ${keys.size}/${sourceKeys.length} strings, ` +
      `${sourceSettings.length - missingSettings.length}/${sourceSettings.length} keyed labels`
    );
    if (missingSettings.length) console.log(`  untranslated labels: ${missingSettings.length}`);
    if (staleSettings.length) console.log(`  labels not in source: ${staleSettings.join(' | ')}`);
    if (missing.length) console.log(`  missing:      ${missing.join(', ')}`);
    if (extra.length) console.log(`  not in source:${extra.join(', ')}`);
    if (badArgs.length) console.log(`  PLACEHOLDER MISMATCH: ${badArgs.join(', ')}`);
    if (missingPlurals.length) console.log(`  missing plurals: ${missingPlurals.join(', ')}`);
  }
  return problems;
}

// ─── Main ────────────────────────────────────────────────────────────────────

const langs = languages();
const sourceLang = langs.find((l) => load(l)._meta?.source) || 'en';
const source = load(sourceLang);

const problems = report(source, langs);

if (checkOnly) {
  process.exit(problems ? 1 : 0);
}

const slugs = settingsSlugs(source);

for (const spec of LABEL_BLOCKS) {
  const out = buildSettingsLabels(spec, slugs.get(spec.block));
  fs.mkdirSync(out.dir, { recursive: true });
  fs.writeFileSync(out.file, out.content, 'utf8');
  console.log(
    `wrote ${path.relative(path.join(ROOT, '..'), out.file)} ` +
    `(${slugs.get(spec.block).size} labels)`
  );
}

for (const lang of langs) {
  const cat = load(lang);
  const isSource = lang === sourceLang;
  for (const out of [buildAndroid(lang, cat, isSource, slugs), buildWeb(lang, cat)]) {
    fs.mkdirSync(out.dir, { recursive: true });
    fs.writeFileSync(out.file, out.content, 'utf8');
    console.log(`wrote ${path.relative(path.join(ROOT, '..'), out.file)}`);
  }
}
