/**
 * Alline Mini Apps — headless app runner.
 *
 * Boots a Mini App bundle against the real guest runtime and a stubbed host, then
 * reports what it did and everything that went wrong. Catches the class of bug a
 * build never sees: a bad constructor argument, an event that never fires, an API
 * called with the wrong shape, an unhandled rejection on a code path nobody clicked.
 *
 *   node build.js && npx esbuild tools/runapp.ts --bundle --platform=node \
 *     --outfile=dist/runapp.cjs && node dist/runapp.cjs dist/examples/calculator.js
 *
 * The stub answers every live API with a plausible value and rejects planned ones
 * exactly as MiniAppHost would, so a Mini App cannot tell it is not on a device.
 */

import { start } from '../sdk/src/guest';
import { APIS, findApi, allowedTags } from '../sdk/src/registry';
import type { GuestMessage, PatchOp } from '../sdk/src/protocol';
import { Renderer } from '../runtime/src/renderer';

declare const process: { argv: string[]; exit(code: number): never };
declare const require: (id: string) => unknown;

const problems: string[] = [];
const originalError = console.error;
console.error = (...args: unknown[]) => {
  problems.push(args.map((a) => (a instanceof Error ? `${a.message}` : String(a))).join(' '));
  originalError(...args);
};

const appPath = process.argv[2];
if (!appPath) {
  originalError('usage: node dist/runapp.cjs <path-to-bundle>');
  process.exit(1);
}

// Stub storage, so Storage.get returns what Storage.set wrote — a Mini App that
// round-trips its own state is exercising a real path, not a canned reply.
const storage = new Map<string, unknown>();

const calls: string[] = [];
const ops: PatchOp[] = [];
let ready = false;

/**
 * The REAL DOM renderer, driven through jsdom.
 *
 * Without this the harness only ever tested the guest half, which is how a batch of
 * patches that the renderer rejects outright ("insert of unknown node") could pass
 * every check and still fail on a device. Patches now go through the same code the
 * clients run, and a rejected batch fails the run.
 */
const { JSDOM } = eval('require')('jsdom') as typeof import('jsdom');
const dom = new JSDOM('<!doctype html><body><div id="stage"></div></body>');
(globalThis as Record<string, unknown>).document = dom.window.document;
(globalThis as Record<string, unknown>).location = dom.window.location;

const stage = dom.window.document.getElementById('stage') as unknown as HTMLElement;
const renderer = new Renderer(stage, {
  onEvent: () => {},
  onError: (err, where) => problems.push(`renderer ${where}: ${(err as Error).message}`),
});

/**
 * Replies are deferred by a microtask because `start()` emits `ready` synchronously,
 * before it has returned the handle used to talk back. A real host has the same
 * shape — the guest is always up before the host answers it.
 */
const send = (msg: unknown) => queueMicrotask(() => toGuest(msg));

const respond = (id: number, ok: boolean, value?: unknown, error?: { code: string; message: string }) =>
  send({ t: 'result', id, ok, value, error });

function stubValue(api: string, args: unknown[]): unknown {
  switch (api) {
    case 'User.getUserId': return 'a1b2c3d4e5f60718';
    case 'User.getUsername': return 'pavel';
    case 'User.getDisplayName': return 'Pavel';
    case 'User.getAvatar': return 'https://allinechat.com/avatars/pavel.jpg';
    case 'User.getLanguage': return 'en';
    case 'User.getTheme': return 'dark';
    case 'Storage.get': return storage.get(String(args[0]));
    case 'Storage.set': storage.set(String(args[0]), args[1]); return undefined;
    case 'Storage.remove': storage.delete(String(args[0])); return undefined;
    case 'Storage.keys': return [...storage.keys()];
    case 'Notifications.throw': return undefined;
    case 'Contacts.getList':
      return [{ id: 'c1', username: 'ada', displayName: 'Ada', avatar: null }];
    case 'UI.alert': return undefined;
    case 'UI.confirm': return true;
    case 'UI.setTitle': return undefined;
    case 'UI.close': return undefined;
    // Two items, one of them the viewer's, so a feed app renders cards (and its
    // owner-only actions) rather than only ever its empty state.
    case 'Shared.list':
      return [
        { id: 's1', value: { title: 'Sunset at the pier', url: 'https://example.com/a.mp4' }, mine: false, authorName: 'Mira', createdAt: Date.now() - 3600e3 },
        { id: 's2', value: { title: 'Desk setup timelapse', url: 'https://example.com/b.mp4' }, mine: true, authorName: 'Pavel', createdAt: Date.now() - 86400e3 },
      ];
    // Two real-shaped songs, one without a preview, so a music app renders its
    // lists and both states of its Play button.
    case 'Music.search':
    case 'Music.charts':
      return [STUB_SONG, { ...STUB_SONG, id: '2', title: 'No Preview Song', preview: null, explicit: true }];
    case 'Music.lookup': return STUB_SONG;
    case 'Music.play': return 'ended';
    case 'Music.stop': return false;
    case 'Music.open': return true;
    default: return undefined;
  }
}

const STUB_SONG = {
  id: '1', title: 'Blinding Lights', artist: 'The Weeknd', album: 'After Hours',
  artwork: 'https://is1-ssl.mzstatic.com/image/thumb/Music/x/600x600bb.jpg',
  preview: 'https://audio-ssl.itunes.apple.com/itunes-assets/preview.m4a',
  url: 'https://music.apple.com/us/album/after-hours/1?i=1', durationMs: 200040, year: '2020', explicit: false,
};

const toGuest = start((msg: GuestMessage) => {
  switch (msg.t) {
    case 'ready':
      ready = true;
      send({
        t: 'init',
        granted: ['storage', 'notifications', 'contacts'],
        context: { theme: 'dark', language: 'en', platform: 'preview', insets: { top: 24, bottom: 12, left: 0, right: 0 } },
      });
      break;
    case 'patch':
      ops.push(...msg.ops);
      // A throw here is what MiniAppHost turns into fault() → stop(), i.e. the
      // Mini App closing itself on a real device. Record it, don't swallow it.
      try {
        renderer.apply(msg.ops);
      } catch (err) {
        problems.push(`renderer REJECTED a patch batch: ${(err as Error).message}`);
      }
      break;
    case 'call': {
      calls.push(msg.api);
      const def = findApi(msg.api);
      if (!def) {
        respond(msg.id, false, undefined, { code: 'unknown_api', message: `${msg.api} does not exist.` });
      } else if (def.planned) {
        respond(msg.id, false, undefined, { code: 'unknown_api', message: `${msg.api} is not available yet.` });
      } else {
        respond(msg.id, true, stubValue(msg.api, msg.args));
      }
      break;
    }
  }
});

/** Drain pending microtasks/timers so the app's async work completes. */
const settle = async (turns = 50) => {
  for (let i = 0; i < turns; i++) await new Promise((r) => setTimeout(r, 0));
};

async function run(): Promise<void> {
  // Loaded through eval so esbuild leaves it alone — the bundle under test is chosen
  // at runtime, not baked into this harness.
  const load = eval('require') as (id: string) => unknown;
  const path = eval('require')('path') as { resolve(...p: string[]): string };
  load(path.resolve(appPath));

  // Let the app's promise chains settle: it awaits Alline.ready, then storage, then
  // whatever it does with the answer.
  await settle();
  // RUNAPP_SNAPSHOT=file.html writes the booted DOM, for a visual check with the
  // runtime stylesheet (the jsdom run has no layout of its own).
  const snapshotTo = (eval('process') as { env: Record<string, string | undefined> }).env.RUNAPP_SNAPSHOT;
  if (snapshotTo) (eval('require')('fs') as { writeFileSync(p: string, d: string): void }).writeFileSync(snapshotTo, stage.innerHTML);

  // Then drive it. Every handler the Mini App registered gets fired, because the
  // interesting failures live inside click handlers that a boot-only run never
  // reaches — and those are exactly the paths that call the APIs.
  const subscriptions = ops
    .filter((o): o is Extract<PatchOp, { op: 'listen' }> => o.op === 'listen' && o.on)
    .map((o) => ({ node: o.id, event: o.event }));

  for (const { node, event } of subscriptions) {
    const payload =
      event === 'change' || event === 'submit' ? { value: '42' }
        : event === 'select' ? { selected: 1 }
          : {};
    send({ t: 'event', node, event, payload });
    await settle(12);
  }

  // Diagnostics is the slowest handler — it awaits every API in sequence.
  await settle(200);

  const created = ops.filter((o) => o.op === 'create');
  const tags = [...new Set(created.map((o) => (o as { tag: string }).tag))].sort();
  const listens = [...new Set(ops.filter((o) => o.op === 'listen').map((o) => (o as { event: string }).event))].sort();
  const uniqueCalls = [...new Set(calls)].sort();

  console.log(`handshake        : ${ready ? 'ok' : 'NEVER READY'}`);
  console.log(`nodes created    : ${created.length}`);
  console.log(`patch ops        : ${ops.length}`);
  console.log(`components used  : ${tags.length}/${allowedTags().length} → ${tags.join(', ')}`);
  console.log(`events subscribed: ${listens.join(', ') || '(none)'}`);
  console.log(`APIs called      : ${uniqueCalls.length} → ${uniqueCalls.join(', ')}`);
  console.log(`DOM rendered     : ${stage.querySelectorAll('*').length} elements, ${stage.textContent?.trim().length ?? 0} chars of text`);

  const liveNames = APIS.filter((a) => !a.planned).map((a) => a.name);
  const missed = liveNames.filter((n) => !uniqueCalls.includes(n));
  if (missed.length) console.log(`live APIs unused : ${missed.join(', ')}`);

  // Surface any self-check output the Mini App rendered. A bundle that reports its
  // own failures into the UI would otherwise look like a clean run from out here.
  const reported = ops
    .filter((o): o is Extract<PatchOp, { op: 'prop' }> => o.op === 'prop' && o.name === 'text')
    .map((o) => String(o.value))
    .filter((t) => /^[✅❌]/.test(t) || /\d+ passed, \d+ failed/.test(t));
  if (reported.length) {
    console.log('\nself-check output:');
    for (const line of reported) console.log(`  ${line}`);
    if (reported.some((t) => t.startsWith('❌'))) problems.push('the Mini App reported failing self-checks');
  }

  if (problems.length) {
    console.log(`\n${problems.length} problem(s):`);
    for (const p of problems) console.log(`  · ${p}`);
    process.exit(1);
  }
  console.log('\nno errors');
  process.exit(0);
}

run().catch((err) => {
  originalError(err);
  process.exit(1);
});
