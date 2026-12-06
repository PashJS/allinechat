/**
 * Generate ALLINE_SKILL.md — the file the VS Code extension drops into a
 * workspace so an AI coding agent knows the Alline Mini App API.
 *
 * Generated from the registry for the same reason every other table is: a
 * hand-written reference is wrong within a release, and a reference that lies
 * about the API is worse than none — an agent will follow it confidently.
 *
 *   npm run skill
 */
import { COMPONENTS, APIS, PERMISSIONS, SDK_VERSION } from '../sdk/src/registry';
import * as fs from 'fs';
import * as path from 'path';

const OUT = path.join(__dirname, '../../vscode-extension/media/ALLINE_SKILL.md');

const lines: string[] = [];
const w = (s = '') => lines.push(s);

w('# Alline Mini Apps');
w();
w(`> Generated from the Alline SDK registry (v${SDK_VERSION}). Do not edit by hand.`);
w();
w('## What a Mini App is');
w();
w('A Mini App is plain JavaScript. It has no HTML and no CSS, and it never');
w('touches the DOM. You build the interface by creating Alline components and');
w('adding them to `Alline.root`; Alline draws them with the native controls of');
w('whatever it is running on — Compose on Android, SwiftUI on iOS, DOM on web.');
w();
w('This is the trade: you control the logic, Alline controls the presentation.');
w('There is no way to inject styling, and that is deliberate — it is what makes');
w('every Mini App look like part of Alline and survive an Alline redesign.');
w();
w('```js');
w("const name = new AllineField({ label: 'Your name' });");
w("const save = new AllineButton('Save');");
w("save.onClick(async () => {");
w("  await Alline.Storage.set('name', name.value);");
w("  await Alline.UI.alert('Saved');");
w('});');
w('Alline.root.add(name, save);');
w('```');
w();
w('## Files');
w();
w('| File | Purpose |');
w('| --- | --- |');
w('| `alline.json` | Manifest: `id`, `name`, `version`, `entry`, `permissions` |');
w('| `app.js` | Your code. No imports, no build step. |');
w();
w('Setting `"publish": true` in the manifest is what makes a build eligible for');
w('the store. Every Mini App is reviewed by Alline Advice before anyone can');
w('install it — there is no self-publish path.');
w();

w('## Components');
w();
w('Every component is constructed with `new`. A single string argument is');
w('shorthand for the component\'s main prop. Props are set by assignment and take');
w('effect immediately — that is how live UI works.');
w();
for (const c of COMPONENTS) {
  if ((c as { planned?: boolean }).planned) continue;
  w(`### ${c.name}`);
  w();
  w(c.summary);
  w();
  if (c.props.length) {
    w('| Prop | Type | |');
    w('| --- | --- | --- |');
    for (const p of c.props) {
      w(`| \`${p.name}\` | \`${p.type}\` | ${p.optional ? '' : '**required** '}${p.doc} |`);
    }
    w();
  }
  if (c.events && c.events.length) {
    for (const e of c.events) {
      const on = 'on' + e.name.charAt(0).toUpperCase() + e.name.slice(1);
      w(`- \`${on}(handler)\` — ${e.doc}`);
    }
    w();
  }
}

w('## APIs');
w();
w('Every call returns a Promise. A call whose permission the user denies rejects');
w('— it does not resolve with a default, so you can tell the difference.');
w();
w('| Call | Permission | |');
w('| --- | --- | --- |');
for (const a of APIS) {
  const planned = (a as { planned?: boolean }).planned;
  const params = a.params ? a.params.map((p) => p.name).join(', ') : '';
  w(
    `| \`Alline.${a.name}(${params})\` | ${a.permission ? '`' + a.permission + '`' : '—'} | ` +
      `${planned ? '**not implemented yet** — ' : ''}${a.summary} |`
  );
}
w();

w('## Permissions');
w();
w('Declare in `alline.json`. Alline asks the user the first time you call, and');
w('asks again if they revoke it. You cannot prompt, phrase, or pre-empt it.');
w();
w('| Permission | What the user is told |');
w('| --- | --- |');
// PERMISSIONS is keyed by id, not a list — the id is the key.
for (const [id, p] of Object.entries(PERMISSIONS)) {
  w(`| \`${id}\` | ${p.detail} |`);
}
w();

w('## Rules that will bite you');
w();
w('- **No network.** The sandbox has `default-src \'none\'`. `fetch`, `XMLHttpRequest`');
w('  and WebSocket do not work. Everything goes through `Alline.*`.');
w('- **No DOM.** There is no `document`. Build UI with components.');
w('- **Props must be JSON.** Functions, class instances and DOM objects are rejected.');
w('- **Arrays are compared by value.** Reassigning an array with new contents');
w('  updates the UI, so `chart.values = data` works after `data.push(...)`.');
w('- **A leaf takes no children.** Only containers accept `.add()`.');
w('- **Unknown props throw.** A typo is an error, not a silent no-op.');

fs.mkdirSync(path.dirname(OUT), { recursive: true });
fs.writeFileSync(OUT, lines.join('\n') + '\n');
console.log(`wrote ${path.relative(path.join(__dirname, '../..'), OUT)} (${lines.length} lines)`);
