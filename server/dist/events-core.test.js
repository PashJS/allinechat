"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
/**
 * Event questions + personal alarms: validation, answers, pruning, storage.
 *   npx tsc && node dist/events-core.test.js
 */
const fs_1 = __importDefault(require("fs"));
const os_1 = __importDefault(require("os"));
const path_1 = __importDefault(require("path"));
const events_core_1 = require("./events-core");
let passed = 0, failed = 0;
function check(name, ok, detail) {
    if (ok) {
        passed++;
        console.log('  PASS  ' + name);
    }
    else {
        failed++;
        console.log('  FAIL  ' + name + (detail !== undefined ? '  — ' + JSON.stringify(detail) : ''));
    }
}
let n = 0;
const seq = () => 'id' + (++n).toString().padStart(3, '0');
console.log('Event questions + alarms\n');
// ── sanitize ──
const qs = (0, events_core_1.sanitizeQuestions)([
    { text: '  What are you   bringing? ', options: ['Drinks', { label: 'Snacks' }, 'drinks', '', { label: 'Dessert' }] },
    { text: 'Need a ride?', options: ['Yes'] }, // too few options → dropped
    { text: '', options: ['a', 'b'] }, // no text → dropped
    { id: 'keepme', text: 'Which day?', multi: true, options: [{ id: 'sat01', label: 'Sat' }, { id: 'sun01', label: 'Sun' }] },
    'nonsense',
], seq);
check('keeps only usable questions', qs.length === 2, qs.map((q) => q.text));
check('trims and collapses whitespace', qs[0].text === 'What are you bringing?');
check('drops empty and duplicate (case-insensitive) options', qs[0].options.map((o) => o.label).join(',') === 'Drinks,Snacks,Dessert');
check('keeps valid client ids so answers survive edits', qs[1].id === 'keepme' && qs[1].options[0].id === 'sat01');
check('multi flag carried, default single', qs[1].multi === true && qs[0].multi === false);
check('generates ids when missing', /^id\d+$/.test(qs[0].id) && qs[0].options.every((o) => /^id\d+$/.test(o.id)));
const many = (0, events_core_1.sanitizeQuestions)(Array.from({ length: 9 }, (_, i) => ({ text: 'Q' + i, options: Array.from({ length: 10 }, (_, j) => 'o' + j) })), seq);
check('caps questions and options', many.length === events_core_1.MAX_QUESTIONS && many.every((q) => q.options.length === events_core_1.MAX_OPTIONS));
const long = (0, events_core_1.sanitizeQuestions)([{ text: 'x'.repeat(500), options: ['y'.repeat(200), 'z'] }], seq);
check('caps text lengths', long[0].text.length === 140 && long[0].options[0].label.length === 40);
const dupIds = (0, events_core_1.sanitizeQuestions)([
    { id: 'same1', text: 'A', options: [{ id: 'op1', label: 'x' }, { id: 'op1', label: 'y' }] },
    { id: 'same1', text: 'B', options: ['p', 'q'] },
], seq);
check('duplicate ids are replaced, not shared', dupIds[0].id !== dupIds[1].id && dupIds[0].options[0].id !== dupIds[0].options[1].id);
check('non-array input → no questions', (0, events_core_1.sanitizeQuestions)({ text: 'x' }).length === 0);
const ctl = (0, events_core_1.sanitizeQuestions)([{ text: 'a\u0000b\nc', options: ['x\ty', 'z'] }], seq);
check('control characters removed', ctl[0].text === 'a b c' && ctl[0].options[0].label === 'x y');
// ── answers ──
const q1 = qs[0], q2 = qs[1];
let r = (0, events_core_1.applyAnswer)({}, qs, 'ani', q1.id, [q1.options[0].id]);
check('single-choice answer stored', r.ok && r.answers.ani[q1.id][0] === q1.options[0].id);
r = (0, events_core_1.applyAnswer)(r.ok ? r.answers : {}, qs, 'ani', q1.id, [q1.options[0].id, q1.options[1].id]);
check('single-choice refuses two picks', !r.ok);
let a2 = (0, events_core_1.applyAnswer)({}, qs, 'ani', q2.id, ['sat01', 'sun01']);
check('multi-choice accepts several', a2.ok && a2.answers.ani[q2.id].length === 2);
a2 = (0, events_core_1.applyAnswer)(a2.ok ? a2.answers : {}, qs, 'ani', q2.id, ['sat01', 'sat01']);
check('duplicate picks collapse', a2.ok && a2.answers.ani[q2.id].length === 1);
check('unknown option refused', !(0, events_core_1.applyAnswer)({}, qs, 'ani', q1.id, ['nope']).ok);
check('unknown question refused', !(0, events_core_1.applyAnswer)({}, qs, 'ani', 'ghost', [q1.options[0].id]).ok);
check('non-string pick refused', !(0, events_core_1.applyAnswer)({}, qs, 'ani', q1.id, [5]).ok);
const cleared = (0, events_core_1.applyAnswer)({ ani: { [q1.id]: [q1.options[0].id] } }, qs, 'ani', q1.id, []);
check('empty pick clears the answer (and the user when nothing is left)', cleared.ok && !cleared.answers.ani);
const others = (0, events_core_1.applyAnswer)({ bob: { [q1.id]: [q1.options[2].id] } }, qs, 'ani', q1.id, [q1.options[0].id]);
check("answering never touches someone else's answer", others.ok && others.answers.bob[q1.id][0] === q1.options[2].id);
// ── pruning after an edit ──
const before = { ani: { [q1.id]: [q1.options[1].id], [q2.id]: ['sat01', 'sun01'] }, bob: { gone: ['x'] } };
const edited = [
    { id: q1.id, text: q1.text, multi: false, options: [q1.options[0], q1.options[2]] }, // "Snacks" removed
    { id: q2.id, text: q2.text, multi: false, options: q2.options }, // now single choice
];
const pruned = (0, events_core_1.pruneAnswers)(before, edited);
check('answers to a removed option are dropped', !pruned.ani[q1.id]);
check('multi → single keeps the first pick only', pruned.ani[q2.id].length === 1 && pruned.ani[q2.id][0] === 'sat01');
check('answers to removed questions are dropped', !pruned.bob);
check('garbage answers object → empty', Object.keys((0, events_core_1.pruneAnswers)('x', edited)).length === 0);
// ── button meanings ──
const rq = (0, events_core_1.sanitizeQuestions)([{
        id: 'rsvpq', text: 'Coming?', options: [
            { id: 'yes01', label: "I'm in", status: 'going' },
            { id: 'may01', label: 'Maybe', status: 'maybe' },
            { id: 'no001', label: "Can't", status: 'cant' },
            { id: 'lat01', label: 'Ask me later', status: 'bogus' },
        ],
    }], seq)[0];
check('button meanings are kept, unknown ones dropped', rq.options.map((o) => o.status || '-').join(',') === 'going,maybe,cant,-');
check('a picked button sets the RSVP', (0, events_core_1.statusFromAnswer)(rq, ['yes01']) === 'going' && (0, events_core_1.statusFromAnswer)(rq, ['no001']) === 'cant');
check('a button with no meaning clears it', (0, events_core_1.statusFromAnswer)(rq, ['lat01']) === null && (0, events_core_1.statusFromAnswer)(rq, []) === null);
check('a question without meanings leaves the RSVP alone', (0, events_core_1.statusFromAnswer)(qs[0], [qs[0].options[0].id]) === undefined);
const multiMeaning = { ...rq, multi: true };
check('several picks: the strongest meaning wins', (0, events_core_1.statusFromAnswer)(multiMeaning, ['may01', 'yes01']) === 'going');
const synced = (0, events_core_1.answersForStatus)({}, [rq, qs[0]], 'ani', 'maybe');
check('a plain RSVP answers the meaning question to match', synced.ani.rsvpq[0] === 'may01' && !synced.ani[qs[0].id]);
check('clearing the RSVP clears that answer', !(0, events_core_1.answersForStatus)(synced, [rq], 'ani', null).ani);
const edited2 = (0, events_core_1.sanitizeQuestions)([{ id: 'rsvpq', text: 'Coming?', options: [
            { id: 'yes01', label: "I'm in" }, // older client: no status field → keep
            { id: 'may01', label: 'Maybe', status: '' }, // explicit "" → cleared
            { id: 'no001', label: "Can't", status: 'cant' },
        ] }], seq, [rq]);
check('an edit without meanings keeps them; "" clears one', edited2[0].options.map((o) => o.status || '-').join(',') === 'going,-,cant');
// ── alarms ──
check('offsets: whole minutes up to a month', (0, events_core_1.cleanOffset)(30) === 30 && (0, events_core_1.cleanOffset)(0) === 0 &&
    (0, events_core_1.cleanOffset)(-1) === null && (0, events_core_1.cleanOffset)(1.5) === null && (0, events_core_1.cleanOffset)(events_core_1.MAX_ALARM_OFFSET + 1) === null && (0, events_core_1.cleanOffset)(null) === null);
const plan = (0, events_core_1.cleanPlan)({ off: 'yes', shared: true, custom: [15, 15, 90, -3, 'x', 60, 5, 120, 240, 1] });
check('plans are cleaned (dupes, junk, the first 5, latest first)', plan.off === false && plan.shared === true && plan.custom.join(',') === '120,90,60,15,5');
check('participants follow the host by default', JSON.stringify((0, events_core_1.effectiveAlarms)(null, 30, true)) === '[{"offset":30,"kind":"shared"}]');
check('non-participants do not', (0, events_core_1.effectiveAlarms)(null, 30, false).length === 0);
check('no host alarm, nothing by default', (0, events_core_1.effectiveAlarms)(null, null, true).length === 0);
const withOwn = { chatId: 'g', custom: [60, 30], setAt: 0 };
check('own times are added, without doubling the host time', (0, events_core_1.effectiveAlarms)(withOwn, 30, true).map((a) => a.kind + a.offset).join(',') === 'shared30,custom60');
check('opting out of the host alarm keeps own times', (0, events_core_1.effectiveAlarms)({ ...withOwn, shared: false }, 30, true).map((a) => a.offset).join(',') === '60,30');
check('opting in works without participating', (0, events_core_1.effectiveAlarms)({ chatId: 'g', custom: [], shared: true, setAt: 0 }, 10, false).length === 1);
check('off means nothing rings', (0, events_core_1.effectiveAlarms)({ ...withOwn, off: true }, 30, true).length === 0);
const dir = fs_1.default.mkdtempSync(path_1.default.join(os_1.default.tmpdir(), 'alline-alarms-'));
// A v1 file: one offset per event.
fs_1.default.writeFileSync(path_1.default.join(dir, 'event-alarms.json'), JSON.stringify({
    ani: { ev1: { chatId: 'g1', offset: 30, setAt: 1, firedFor: '123:30' } },
}));
const st = new events_core_1.AlarmStore(dir);
check('v1 entries load as one own time', st.entry('ani', 'ev1').custom.join(',') === '30' && st.hasFired('ani', 'ev1', '123:30'));
st.setPlan('ani', 'ev2', 'g1', { off: false, shared: null, custom: [15] });
st.setSingle('bob', 'ev1', 'g1', 1440);
check('plans are per user', Object.keys(st.of('ani')).length === 2 && st.entry('bob', 'ev1').custom[0] === 1440 && st.entry('bob', 'ev1').shared === false);
check('holders of an event', st.holders('ev1').sort().join(',') === 'ani,bob');
st.setSingle('bob', 'ev1', 'g1', null);
check('the old "None" turns alarms off', st.entry('bob', 'ev1').off === true);
st.markFired('cid', 'ev3', 'g1', '999:10');
check('marking a shared alarm fired creates an entry', st.hasFired('cid', 'ev3', '999:10') && (0, events_core_1.planOf)(st.entry('cid', 'ev3')).custom.length === 0);
st.setPlan('ani', 'ev2', 'g1', { off: false, shared: null, custom: [] });
check('the default plan needs no entry', !st.entry('ani', 'ev2'));
st.setPlan('dan', 'ev1', 'g1', { off: true, shared: false, custom: [5] });
st.onRsvpChanged('dan', 'ev1', true);
const dan = (0, events_core_1.planOf)(st.entry('dan', 'ev1'));
check('becoming a participant turns alarms back on, following the host', dan.off === false && dan.shared === null && dan.custom[0] === 5);
const reloaded = new events_core_1.AlarmStore(dir);
check('persists across restarts, including fired markers', reloaded.hasFired('ani', 'ev1', '123:30') && reloaded.entry('bob', 'ev1').off === true);
reloaded.remove('bob', 'ev1');
check('remove drops an empty user entirely', Object.keys(reloaded.of('bob')).length === 0);
fs_1.default.rmSync(dir, { recursive: true, force: true });
console.log('\n' + passed + ' passed, ' + failed + ' failed');
process.exit(failed ? 1 : 0);
