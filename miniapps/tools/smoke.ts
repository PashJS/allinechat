/**
 * Alline Mini App SDK — guest smoke test.
 *
 * Drives the real guest runtime through the real protocol with a stub transport, so
 * registry → components → tree → patches is exercised without a browser. Catches the
 * failures that matter most in a generated API surface: a component whose props do
 * not reach the wire, an event that never subscribes, a permission gate that lets a
 * call through.
 *
 *   node build.js && npx esbuild tools/smoke.ts --bundle --platform=node | node
 */

import { start } from '../sdk/src/guest';
import type { GuestMessage, PatchOp } from '../sdk/src/protocol';

// Declared locally rather than pulling @types/node into the project's tsconfig —
// everything else here targets the browser, and this is the only Node touchpoint.
declare const process: { exit(code: number): never };

let failures = 0;
function check(label: string, cond: boolean): void {
  if (cond) {
    console.log(`  ok   ${label}`);
  } else {
    failures++;
    console.log(`  FAIL ${label}`);
  }
}

const sent: GuestMessage[] = [];
const toHost = start((msg) => sent.push(msg));

const patches = (): PatchOp[] => sent.filter((m): m is Extract<GuestMessage, { t: 'patch' }> => m.t === 'patch').flatMap((m) => m.ops);
const calls = () => sent.filter((m): m is Extract<GuestMessage, { t: 'call' }> => m.t === 'call');
const flush = () => new Promise((r) => setTimeout(r, 0));

async function run(): Promise<void> {
  const A = (globalThis as any).Alline;

  console.log('handshake');
  check('sends ready with an SDK version', sent[0]?.t === 'ready' && typeof (sent[0] as any).sdk === 'string');
  toHost({ t: 'init', granted: ['storage'], context: { theme: 'dark', language: 'tr', platform: 'android', insets: { top: 24, bottom: 12, left: 0, right: 0 } } });
  await A.ready;
  check('exposes context after init', A.platform === 'android' && A.theme === 'dark' && A.language === 'tr');
  check('exposes granted permissions', JSON.stringify(A.permissions) === '["storage"]');

  console.log('components');
  const g = globalThis as any;
  const title = new g.AllineText('Hello');
  const button = new g.AllineButton({ text: 'Save', style: 'secondary' });
  const column = new g.AllineColumn({ gap: 3 });
  column.add(title, button);
  A.root.add(column);
  await flush();

  const ops = patches();
  check('creates a node per component', ops.filter((o) => o.op === 'create').length === 3);
  check('shorthand constructor sets its prop', ops.some((o) => o.op === 'prop' && o.name === 'text' && o.value === 'Hello'));
  check('object constructor sets every prop', ops.some((o) => o.op === 'prop' && o.name === 'style' && o.value === 'secondary'));
  check('inserts children under their parent', ops.some((o) => o.op === 'insert' && o.parent === column._id && o.id === title._id));
  check('inserts the container under the root', ops.some((o) => o.op === 'insert' && o.id === column._id && o.parent === 0));

  console.log('props and events');
  sent.length = 0;
  button.text = 'Saving…';
  button.loading = true;
  await flush();
  check('property writes patch across', patches().some((o) => o.op === 'prop' && o.name === 'text' && o.value === 'Saving…'));
  check('batches a burst into one message', sent.filter((m) => m.t === 'patch').length === 1);

  let clicked = 0;
  button.onClick(() => clicked++);
  await flush();
  // Live data: push onto an array and reassign it. Same reference, new contents.
  // An identity check would silently skip every update after the first, which is
  // exactly how a live chart ends up frozen on its first value.
  {
    const chart = new g.AllineChart({ values: [1] });
    const live: number[] = [1];
    await flush();
    const before = patches().length;
    live.push(2);
    chart.values = live;          // same array object, mutated
    await flush();
    const emitted = patches().slice(before).filter((o) => o.op === 'prop' && o.name === 'values');
    check('a mutated-and-reassigned array still patches across', emitted.length === 1);
    check(
      'the patch carries the new contents',
      JSON.stringify((emitted[0] as { value: unknown }).value) === '[1,2]',
    );
    const mid = patches().length;
    chart.values = [1, 2];        // equal by value → nothing to say
    await flush();
    check(
      'an equal array does not patch again',
      patches().slice(mid).filter((o) => o.op === 'prop' && o.name === 'values').length === 0,
    );
  }

  check('subscribing sends a listen op', patches().some((o) => o.op === 'listen' && o.id === button._id && o.event === 'click' && o.on));
  toHost({ t: 'event', node: button._id, event: 'click' });
  check('routes an event to its handler', clicked === 1);

  const field = new g.AllineField({ label: 'Name' });
  let typed = '';
  field.onChange(({ value }: { value: string }) => (typed = value));
  toHost({ t: 'event', node: field._id, event: 'change', payload: { value: 'Pavel' } });
  check('delivers the event payload', typed === 'Pavel');
  check('reflects the new value onto the node', field.value === 'Pavel');

  console.log('guardrails');
  let threw = '';
  try {
    new g.AllineButton({ txt: 'typo' });
  } catch (e) {
    threw = (e as Error).message;
  }
  check('rejects an unknown prop by name', threw.includes('txt') && threw.includes('Available'));

  threw = '';
  try {
    title.add(button);
  } catch (e) {
    threw = (e as Error).message;
  }
  check('rejects children on a leaf component', threw.includes('cannot contain'));

  threw = '';
  try {
    button.onClick('not a function' as never);
  } catch (e) {
    threw = (e as Error).message;
  }
  check('rejects a non-function handler', threw.includes('must be a function'));

  const bad = new g.AllineText('x');
  threw = '';
  try {
    bad.text = { toString() { return 'x'; } } as never;
  } catch (e) {
    threw = (e as Error).message;
  }
  check('rejects a non-JSON prop value', threw.includes('plain JSON'));

  console.log('api calls');
  sent.length = 0;
  const p = A.Storage.set('k', 'v');
  await flush();
  const call = calls()[0];
  check('sends a granted call to the host', call?.api === 'Storage.set' && JSON.stringify(call?.args) === '["k","v"]');
  toHost({ t: 'result', id: call!.id, ok: true, value: undefined });
  await p;
  check('resolves on the host result', true);

  const denied = await A.Contacts.getList().then(() => null, (e: any) => e);
  check('blocks an ungranted API before the wire', denied?.code === 'permission_denied');
  check('names the manifest fix in the error', String(denied?.message).includes('alline.json'));

  const planned = await A.Payments.owns('pro').then(() => null, (e: any) => e);
  check('rejects a planned API', planned?.code === 'unknown_api');

  sent.length = 0;
  const failing = A.Storage.get('k').then(() => null, (e: any) => e);
  await flush();
  toHost({ t: 'result', id: calls()[0]!.id, ok: false, error: { code: 'failed', message: 'disk full' } });
  const err = await failing;
  check('surfaces a host error with its code', err?.code === 'failed' && err.message === 'disk full');

  console.log('lifecycle');
  let paused = 0;
  A.on('pause', () => paused++);
  toHost({ t: 'lifecycle', phase: 'pause' });
  check('runs lifecycle handlers', paused === 1);

  sent.length = 0;
  const orphan = A.Storage.get('k').then(() => null, (e: any) => e);
  await flush();
  toHost({ t: 'lifecycle', phase: 'stop' });
  const stopped = await orphan;
  check('rejects pending calls on stop', stopped?.code === 'closed');

  console.log(failures ? `\n${failures} check(s) failed` : '\nall checks passed');
  process.exit(failures ? 1 : 0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
