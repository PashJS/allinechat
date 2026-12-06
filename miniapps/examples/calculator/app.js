/**
 * Absurd Calculator — the Alline SDK torture test.
 *
 * It adds numbers. It also uses every one of the twelve components, calls all
 * sixteen live APIs, attempts all four planned ones to prove they fail cleanly,
 * and trips every guardrail on purpose. If this Mini App runs correctly, the
 * runtime works; if something is broken, the Diagnostics card says so out loud.
 *
 * Deliberately excessive. Do not copy this as a style guide — see `hello` for that.
 */

// ─── State ───────────────────────────────────────────────────────────────────

let current = '0';
let pending = null;      // { left: number, op: string }
let history = [];        // newest first
let absurdity = 1;       // every absurd feature multiplies this. Purely for show.

const OPS = ['+', '−', '×', '÷', 'mod', '^'];

function applyOp(left, op, right) {
  switch (op) {
    case '+': return left + right;
    case '−': return left - right;
    case '×': return left * right;
    case '÷': return right === 0 ? NaN : left / right;
    case 'mod': return right === 0 ? NaN : left % right;
    case '^': return Math.pow(left, right);
    default: return right;
  }
}

/** Numbers Alline can show without the display turning into a novel. */
function format(n) {
  if (!Number.isFinite(n)) return 'undefined';
  const rounded = Math.round(n * 1e10) / 1e10;
  return Math.abs(rounded) >= 1e12 ? rounded.toExponential(6) : String(rounded);
}

// ─── Build ───────────────────────────────────────────────────────────────────

async function main() {
  await Alline.ready;
  Alline.UI.setTitle('Absurd Calculator');

  // Alline draws the header (back control + this title), so a Mini App never builds
  // its own nav bar and never has to make one follow the scroll.
  const hostLine = new AllineText({
    text: `${Alline.platform} · ${Alline.theme} · ${Alline.language} · SDK ${Alline.version}`,
    style: 'caption',
    align: 'center',
  });
  const insetLine = new AllineText({
    text: `insets ${Alline.insets.top}/${Alline.insets.bottom} · granted: ${Alline.permissions.join(', ') || 'none'}`,
    style: 'caption',
    align: 'center',
    muted: true,
  });

  // ── Display ──
  const display = new AllineText({ text: '0', style: 'title', align: 'end' });
  const displayHint = new AllineText({ text: 'Ready.', style: 'caption', align: 'end', muted: true });
  const displayCard = new AllineCard().add(display, displayHint);

  // ── Operand entry + operator dropdown ──
  const operand = new AllineField({
    label: 'Operand',
    placeholder: 'Type a number',
    type: 'number',
    maxLength: 18,
  });
  // Variadic shorthand: `new AllineDropdown('+', '−', …)`.
  const opPicker = new AllineDropdown(...OPS);
  opPicker.selected = 0;

  const pushOperand = new AllineButton('Push');
  pushOperand.disabled = true;

  operand.onChange(({ value }) => {
    pushOperand.disabled = value.trim() === '' || Number.isNaN(Number(value));
  });
  operand.onSubmit(() => {
    if (!pushOperand.disabled) doPush();
  });
  opPicker.onSelect(({ selected }) => {
    displayHint.text = `Operator set to "${OPS[selected]}".`;
  });
  pushOperand.onClick(doPush);

  function doPush() {
    const value = Number(operand.value);
    if (Number.isNaN(value)) return;
    pending = { left: pending ? applyOp(pending.left, pending.op, value) : value, op: OPS[opPicker.selected ?? 0] };
    current = format(pending.left);
    display.text = current;
    displayHint.text = `${current} ${pending.op} …`;
    operand.value = '';
    pushOperand.disabled = true;
  }

  // ── Keypad ──
  //
  // Rows of AllineButtons built in a loop — the point is that a Mini App composes
  // Alline's controls rather than styling its own.
  const keypad = new AllineColumn({ gap: 2 });
  const KEYS = [
    ['7', '8', '9'],
    ['4', '5', '6'],
    ['1', '2', '3'],
    ['0', '.', '⌫'],
  ];
  for (const rowKeys of KEYS) {
    const row = new AllineRow({ gap: 2, justify: 'between' });
    for (const key of rowKeys) {
      const b = new AllineButton({ text: key, style: 'secondary' });
      b.onClick(() => press(key));
      row.add(b);
    }
    keypad.add(row);
  }

  function press(key) {
    if (key === '⌫') current = current.length > 1 ? current.slice(0, -1) : '0';
    else if (key === '.') current = current.includes('.') ? current : current + '.';
    else current = current === '0' ? key : current + key;
    display.text = current;
    operand.value = current;
    pushOperand.disabled = Number.isNaN(Number(current));
  }

  const equals = new AllineButton('=');
  const clear = new AllineButton({ text: 'Clear', style: 'destructive' });

  equals.onClick(async () => {
    equals.loading = true;
    try {
      const right = Number(operand.value || current);
      const result = pending ? applyOp(pending.left, pending.op, right) : right;
      const line = pending ? `${format(pending.left)} ${pending.op} ${format(right)} = ${format(result)}` : format(right);

      current = format(result);
      display.text = current;
      record(result);   // the chart is just this assignment
      displayHint.text = pending ? line : 'Nothing to do.';
      pending = null;

      await remember(line);

      // Permissioned — Alline asks the user the first time, and the call is
      // rejected here (not silently ignored) if they decline.
      try {
        await Alline.Notifications.throw(line, { title: 'Absurd Calculator', tag: 'result' });
      } catch (err) {
        displayHint.text = `${line} (no notification: ${err.code})`;
      }
    } finally {
      equals.loading = false;
    }
  });

  clear.onClick(async () => {
    const sure = await Alline.UI.confirm('Clear the display and forget the pending operation?', {
      title: 'Clear?',
      confirm: 'Clear',
      cancel: 'Keep it',
    });
    if (!sure) return;
    current = '0';
    pending = null;
    operand.value = '';
    display.text = '0';
    displayHint.text = 'Cleared.';
  });

  // ── History (AllineList + Storage) ──
  const historyList = new AllineList();
  const historyCard = new AllineCard({ title: 'History' }).add(historyList);

  async function remember(line) {
    history = [line, ...history].slice(0, 12);
    renderHistory();
    try {
      await Alline.Storage.set('history', history);
    } catch (err) {
      displayHint.text = `Could not save history: ${err.code}`;
    }
  }

  function renderHistory() {
    historyList.clear();
    if (!history.length) {
      historyList.add(new AllineText({ text: 'Nothing yet.', style: 'caption', muted: true }));
      return;
    }
    for (const line of history) historyList.add(new AllineText({ text: line, style: 'body' }));
  }

  const forget = new AllineButton({ text: 'Forget history', style: 'secondary' });
  forget.onClick(async () => {
    await Alline.Storage.remove('history');
    history = [];
    renderHistory();
    const keys = await Alline.Storage.keys();
    displayHint.text = `History forgotten. Keys left: ${keys.length}`;
  });

  // ── The absurd part ──
  //
  // Each of these exists to exercise an API against real user data.
  const absurdOut = new AllineText({ text: 'Absurdity level: 1', style: 'caption', muted: true });

  const byName = new AllineButton({ text: 'Divide by my name', style: 'secondary' });
  byName.onClick(async () => {
    const [username, display_, id] = await Promise.all([
      Alline.User.getUsername(),
      Alline.User.getDisplayName(),
      Alline.User.getUserId(),
    ]);
    const n = Number(current) / Math.max(1, username.length);
    current = format(n);
    display.text = current;
    absurdity *= 2;
    absurdOut.text = `${display_} (@${username}, scoped id ${id.slice(0, 8)}…) divided by ${username.length}. Absurdity ${absurdity}.`;
  });

  const byContacts = new AllineButton({ text: 'Consult my contacts', style: 'secondary' });
  byContacts.onClick(async () => {
    try {
      const contacts = await Alline.Contacts.getList();
      const n = Number(current) * Math.max(1, contacts.length);
      current = format(n);
      display.text = current;
      absurdity *= 3;
      absurdOut.text = contacts.length
        ? `Multiplied by your ${contacts.length} contacts. First: ${contacts[0].displayName}. Absurdity ${absurdity}.`
        : `You have no contacts, so nothing happened. Absurdity ${absurdity}.`;
    } catch (err) {
      absurdOut.text = `Contacts refused (${err.code}): ${err.message}`;
    }
  });

  const theme = new AllineButton({ text: "What's the theme?", style: 'secondary' });
  theme.onClick(async () => {
    const [t, lang] = await Promise.all([Alline.User.getTheme(), Alline.User.getLanguage()]);
    await Alline.UI.alert(`Alline is in ${t} mode, speaking ${lang}.`, { title: 'Ambience', button: 'Fascinating' });
  });

  // ── Avatar (AllineImage) ──
  //
  // Uses the signed-in user's own photo, which is an Alline URL — the only source
  // the renderer accepts. Packaged assets have no pipeline yet, so this is
  // currently the ONLY way an image can appear in a Mini App.
  const avatar = new AllineImage({ src: '', alt: 'Your profile photo', shape: 'circle', fit: 'cover' });
  const avatarNote = new AllineText({ text: 'no photo', style: 'caption', muted: true });
  Alline.User.getAvatar().then((url) => {
    if (url) {
      avatar.src = url;
      avatarNote.text = 'AllineImage, circle, from your Alline profile';
    } else {
      avatarNote.text = 'You have no profile photo, so AllineImage has nothing to show.';
    }
  });

  // ── Modal ──
  const modalBody = new AllineColumn({ gap: 3 });
  const modal = new AllineModal({ title: 'Advanced Absurdity' });
  const precision = new AllineDropdown({ options: ['Rounded', 'Exact', 'Vibes'], selected: 0 });
  const note = new AllineField({ label: 'Leave a note', placeholder: 'Why are you like this?', type: 'multiline' });
  const closeModal = new AllineButton('Done');
  const modalOut = new AllineText({ text: '', style: 'caption', muted: true });

  precision.onSelect(({ selected }) => {
    modalOut.text = `Precision: ${['Rounded', 'Exact', 'Vibes'][selected]}`;
  });
  note.onChange(({ value }) => {
    modalOut.text = `${value.length} characters of regret`;
  });
  closeModal.onClick(() => { modal.open = false; });
  modal.onClose(() => { displayHint.text = 'Sheet dismissed.'; });

  // A sheet with its own back control — the legitimate use for AllineBackButton now
  // that Alline draws the Mini App's header itself.
  const modalBack = new AllineBackButton();
  modalBack.onClick(() => { modal.open = false; });

  modalBody.add(modalBack, precision, note, modalOut, closeModal);
  modal.add(modalBody);

  const openModal = new AllineButton({ text: 'Advanced…', style: 'secondary' });
  openModal.onClick(() => { modal.open = true; });

  // ── A live chart ──
  //
  // The whole interface for "real time" is reassigning `values`. Alline animates
  // to the new shape; the Mini App never touches a pixel.
  const chartHistory = [];
  const chart = new AllineChart({
    title: 'Absurdity over time',
    type: 'area',
    color: 'violet',
    caption: 'Every result you produce, in order.',
  });
  const chartColor = new AllineDropdown({
    options: ['violet', 'blue', 'orange', 'aqua', 'magenta'],
    selected: 0,
  });
  chartColor.onSelect(({ selected }) => {
    chart.color = ['violet', 'blue', 'orange', 'aqua', 'magenta'][selected];
  });
  const chartShape = new AllineDropdown({ options: ['area', 'line', 'bar'], selected: 0 });
  chartShape.onSelect(({ selected }) => {
    chart.type = ['area', 'line', 'bar'][selected];
  });

  /** Push a result onto the chart, keeping the window short enough to read. */
  function record(value) {
    chartHistory.push(Number(value) || 0);
    if (chartHistory.length > 12) chartHistory.shift();
    chart.values = chartHistory;
    chart.labels = chartHistory.map((_, i) => String(i + 1));
  }

  const chartCard = new AllineCard({ title: 'Chart' });
  chartCard.add(chart, new AllineRow({ gap: 2 }).add(chartColor, chartShape));

  // ── Diagnostics ──
  //
  // The real reason this Mini App exists: run every API and report what happened,
  // on the actual device, in the actual runtime.
  const diagList = new AllineList();
  const runDiag = new AllineButton('Run diagnostics');

  runDiag.onClick(async () => {
    runDiag.loading = true;
    diagList.clear();
    let pass = 0;
    let fail = 0;

    const row = (label, ok, detail) => {
      diagList.add(new AllineText({ text: `${ok ? '✅' : '❌'} ${label} — ${detail}`, style: 'body' }));
      if (ok) pass++; else fail++;
    };

    // Every live API, called for real.
    const live = [
      ['User.getUserId', () => Alline.User.getUserId()],
      ['User.getUsername', () => Alline.User.getUsername()],
      ['User.getDisplayName', () => Alline.User.getDisplayName()],
      ['User.getAvatar', () => Alline.User.getAvatar()],
      ['User.getLanguage', () => Alline.User.getLanguage()],
      ['User.getTheme', () => Alline.User.getTheme()],
      ['Storage.set', () => Alline.Storage.set('__diag', { at: Date.now() })],
      ['Storage.get', () => Alline.Storage.get('__diag')],
      ['Storage.keys', () => Alline.Storage.keys()],
      ['Storage.remove', () => Alline.Storage.remove('__diag')],
      ['Notifications.throw', () => Alline.Notifications.throw('Diagnostics ran.', { tag: 'diag' })],
      ['Contacts.getList', () => Alline.Contacts.getList()],
      ['UI.setTitle', () => Alline.UI.setTitle('Absurd Calculator')],
    ];
    for (const [name, call] of live) {
      try {
        const value = await call();
        row(name, true, value === undefined ? 'ok' : JSON.stringify(value).slice(0, 48));
      } catch (err) {
        row(name, false, `${err.code}: ${err.message}`);
      }
    }

    // Planned APIs must reject with `unknown_api` — never succeed, never hang.
    const planned = [
      ['Chat.share', () => Alline.Chat.share({ text: current })],
      // Media.pickImage USED to live here. It is real as of SDK 0.2.0, so it
      // now rejects with permission_denied (this app does not declare "media")
      // rather than unknown_api — see the undeclared check below.
      ['Payments.subscribe', () => Alline.Payments.subscribe('pro')],
      ['Payments.owns', () => Alline.Payments.owns('pro')],
    ];
    for (const [name, call] of planned) {
      try {
        await call();
        row(name, false, 'resolved, but it should have been rejected as planned');
      } catch (err) {
        row(name, err.code === 'unknown_api', `rejected: ${err.code}`);
      }
    }

    // A real API this app never declared must be refused for the RIGHT reason.
    // "unknown_api" would mean the SDK forgot it exists; "permission_denied"
    // means the permission system is doing its job.
    try {
      await Alline.Media.pickImage({ max: 1 });
      row('Media.pickImage (undeclared)', false, 'resolved without the "media" permission');
    } catch (err) {
      row(
        'Media.pickImage (undeclared)',
        err.code === 'permission_not_declared' || err.code === 'permission_denied',
        `rejected: ${err.code}`,
      );
    }

    // Guardrails: each of these MUST throw. A pass here means the SDK caught it.
    const guards = [
      ['unknown prop', () => new AllineButton({ nope: 1 })],
      ['children on a leaf', () => new AllineText('x').add(new AllineText('y'))],
      ['non-function handler', () => new AllineButton('x').onClick('nope')],
      ['non-JSON prop', () => { new AllineText('x').text = () => {}; }],
      ['self-containment', () => { const c = new AllineColumn(); c.add(c); }],
    ];
    for (const [name, fn] of guards) {
      try {
        fn();
        row(`guard: ${name}`, false, 'did NOT throw');
      } catch (err) {
        row(`guard: ${name}`, true, 'threw as expected');
      }
    }

    diagList.add(new AllineText({ text: `${pass} passed, ${fail} failed`, style: 'heading' }));
    runDiag.loading = false;

    if (fail) await Alline.UI.alert(`${fail} check(s) failed. See the list.`, { title: 'Diagnostics' });
  });

  // ── Lifecycle ──
  Alline.on('pause', () => { Alline.Storage.set('lastSeen', Date.now()).catch(() => {}); });
  Alline.on('resume', () => { displayHint.text = 'Welcome back.'; });
  Alline.on('stop', () => { /* nothing to clean up — the host tears the sandbox down */ });

  // ── Restore ──
  try {
    const saved = await Alline.Storage.get('history');
    if (Array.isArray(saved)) history = saved.filter((x) => typeof x === 'string');
  } catch {
    // storage denied — the calculator still works, it just forgets
  }
  renderHistory();

  // ── Compose the page ──
  //
  // Every container type appears here: Column, Row, Card, List, Modal, Spacer.
  Alline.root.add(
    new AllineColumn({ gap: 4 }).add(
      hostLine,
      insetLine,

      displayCard,

      // `following: true` pins a header to the top of the screen while its section
      // is in view, then lets the next one push it off. Alline implements it with
      // whatever that platform's sticky behaviour is.
      chartCard,

      new AllineText({ text: 'Keypad', style: 'heading', following: true }),
      new AllineRow({ gap: 2, align: 'end' }).add(operand, opPicker, pushOperand),
      keypad,
      new AllineRow({ gap: 2, justify: 'between' }).add(clear, new AllineSpacer(), equals),

      new AllineCard({ title: 'Absurdity' }).add(
        new AllineRow({ gap: 3, align: 'center' }).add(
          avatar,
          new AllineColumn({ gap: 1 }).add(avatarNote, absurdOut),
        ),
        new AllineRow({ gap: 2, wrap: true }).add(byName, byContacts, theme, openModal),
      ),

      new AllineText({ text: 'History', style: 'heading', following: true }),
      historyCard,
      forget,

      new AllineText({ text: 'Diagnostics', style: 'heading', following: true }),
      new AllineCard({ title: 'Diagnostics' }).add(
        new AllineText({
          text: 'Runs every API, every planned API and every guardrail against this device.',
          style: 'caption',
          muted: true,
        }),
        runDiag,
        diagList,
      ),

      new AllineSpacer({ size: 6 }),
      modal,
    ),
  );
}

main().catch((err) => {
  console.error('[Absurd Calculator] failed to start:', err);
});
