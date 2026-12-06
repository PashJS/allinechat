/**
 * Pure event logic shared by the routes in index.ts: custom questions, their
 * answers, and alarms. Kept out of index.ts so it can be tested without
 * booting a server (events-core.test.ts).
 *
 * Questions: the creator writes a question ("Are you coming?") and the buttons
 * people answer with ("I'm in", "Maybe", "Can't make it"). A button can carry a
 * meaning — participating, maybe, or not participating — and picking it sets
 * that person's RSVP, so the host's own words replace the generic
 * Going / Maybe / Can't go. Answers are visible to the group, like RSVPs —
 * this is planning, not a secret ballot.
 *
 * Alarms ring like an alarm clock. The host can set one for everyone who is
 * participating (a shared alarm, stored on the event); each person can then
 * keep it, turn it off, or add their own times (a plan, stored per account so
 * setting it on the web makes the phone ring too).
 */

import crypto from 'crypto';
import fs from 'fs';
import path from 'path';

// ─── Questions ──────────────────────────────────────────────────────────────

export type RsvpStatus = 'going' | 'maybe' | 'cant';
/** Strongest first: a multi-choice answer that says both "going" and "maybe" means going. */
export const OPTION_STATUSES: RsvpStatus[] = ['going', 'maybe', 'cant'];

export type QuestionOption = { id: string; label: string; status?: RsvpStatus };
export type EventQuestion = { id: string; text: string; options: QuestionOption[]; multi: boolean };
/** userLc → questionId → chosen option ids */
export type Answers = Record<string, Record<string, string[]>>;

export const MAX_QUESTIONS = 5;
export const MIN_OPTIONS = 2;
export const MAX_OPTIONS = 6;
export const MAX_QUESTION_TEXT = 140;
export const MAX_OPTION_LABEL = 40;

const ID_RE = /^[A-Za-z0-9_-]{3,16}$/;
const defaultId = () => crypto.randomBytes(6).toString('base64url');
const clean = (s: unknown, max: number) =>
  typeof s === 'string' ? s.replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, max) : '';

/**
 * Validate the questions a client sent. Unusable entries are dropped rather
 * than failing the whole save — a half-typed extra option should not lose the
 * event. Ids the client supplied are kept (so edits keep existing answers);
 * missing or malformed ones are generated here.
 *
 * A button's meaning is taken from its `status`: one of OPTION_STATUSES sets
 * it, "" (or anything else) clears it. A client that doesn't know about
 * meanings sends no `status` at all — then the meaning the same button had in
 * [prev] is kept, so editing on an older client can't silently wipe them.
 */
export function sanitizeQuestions(input: unknown, newId: () => string = defaultId, prev: EventQuestion[] = []): EventQuestion[] {
  if (!Array.isArray(input)) return [];
  const prevStatus = new Map<string, RsvpStatus>();
  for (const q of prev) for (const o of q.options || []) if (o.status) prevStatus.set(q.id + '/' + o.id, o.status);
  const out: EventQuestion[] = [];
  const qIds = new Set<string>();
  for (const q of input) {
    if (out.length >= MAX_QUESTIONS) break;
    if (!q || typeof q !== 'object') continue;
    const text = clean((q as any).text, MAX_QUESTION_TEXT);
    if (!text) continue;
    let id = typeof (q as any).id === 'string' && ID_RE.test((q as any).id) && !qIds.has((q as any).id) ? (q as any).id : newId();
    while (qIds.has(id)) id = newId();
    const opts: QuestionOption[] = [];
    const oIds = new Set<string>();
    const labels = new Set<string>();
    for (const o of Array.isArray((q as any).options) ? (q as any).options : []) {
      if (opts.length >= MAX_OPTIONS) break;
      const label = clean(typeof o === 'string' ? o : o && o.label, MAX_OPTION_LABEL);
      if (!label || labels.has(label.toLowerCase())) continue;
      let oid = o && typeof o.id === 'string' && ID_RE.test(o.id) && !oIds.has(o.id) ? o.id : newId();
      while (oIds.has(oid)) oid = newId();
      labels.add(label.toLowerCase());
      oIds.add(oid);
      const raw = o && typeof o === 'object' ? (o as any).status : undefined;
      const status: RsvpStatus | undefined = OPTION_STATUSES.includes(raw)
        ? raw
        : raw === undefined ? prevStatus.get(id + '/' + oid) : undefined;
      opts.push(status ? { id: oid, label, status } : { id: oid, label });
    }
    if (opts.length < MIN_OPTIONS) continue;
    qIds.add(id);
    out.push({ id, text, options: opts, multi: (q as any).multi === true });
  }
  return out;
}

/**
 * Drop answers that no longer point anywhere: a removed question, a removed
 * option, or a question switched from multi to single choice (first kept).
 */
export function pruneAnswers(answers: unknown, questions: EventQuestion[]): Answers {
  const out: Answers = {};
  if (!answers || typeof answers !== 'object') return out;
  const byId = new Map(questions.map((q) => [q.id, q]));
  for (const [user, perQ] of Object.entries(answers as Record<string, unknown>)) {
    if (!perQ || typeof perQ !== 'object') continue;
    const kept: Record<string, string[]> = {};
    for (const [qid, picks] of Object.entries(perQ as Record<string, unknown>)) {
      const q = byId.get(qid);
      if (!q || !Array.isArray(picks)) continue;
      const valid = new Set(q.options.map((o) => o.id));
      let chosen = picks.filter((p): p is string => typeof p === 'string' && valid.has(p));
      chosen = Array.from(new Set(chosen));
      if (!q.multi) chosen = chosen.slice(0, 1);
      if (chosen.length) kept[qid] = chosen;
    }
    if (Object.keys(kept).length) out[user.toLowerCase()] = kept;
  }
  return out;
}

/** Set (or, with no options, clear) one person's answer to one question. */
export function applyAnswer(
  answers: unknown,
  questions: EventQuestion[],
  userLc: string,
  questionId: unknown,
  optionIds: unknown
): { ok: true; answers: Answers } | { ok: false; error: string } {
  const q = questions.find((x) => x.id === questionId);
  if (!q) return { ok: false, error: 'Question not found' };
  const picks = Array.isArray(optionIds) ? optionIds : [];
  if (picks.some((p) => typeof p !== 'string')) return { ok: false, error: 'Invalid answer' };
  const valid = new Set(q.options.map((o) => o.id));
  const chosen = Array.from(new Set(picks as string[]));
  if (chosen.some((p) => !valid.has(p))) return { ok: false, error: 'Invalid answer' };
  if (!q.multi && chosen.length > 1) return { ok: false, error: 'Pick one answer' };
  const next = pruneAnswers(answers, questions);
  const mine = Object.assign({}, next[userLc] || {});
  if (chosen.length) mine[q.id] = chosen; else delete mine[q.id];
  if (Object.keys(mine).length) next[userLc] = mine; else delete next[userLc];
  return { ok: true, answers: next };
}

/**
 * What an answer says about taking part. undefined: this question's buttons
 * carry no meaning, so the RSVP is left alone. null: the picks mean nothing
 * (or were cleared), so the RSVP is cleared. Otherwise the strongest meaning
 * among the picked buttons.
 */
export function statusFromAnswer(q: EventQuestion, picks: string[]): RsvpStatus | null | undefined {
  if (!q.options.some((o) => o.status)) return undefined;
  const said = q.options.filter((o) => picks.includes(o.id) && o.status).map((o) => o.status as RsvpStatus);
  for (const s of OPTION_STATUSES) if (said.includes(s)) return s;
  return null;
}

/**
 * The other direction, for a plain RSVP (older clients still send one): every
 * question whose buttons carry meanings is answered with the button that means
 * the same, or cleared when none does — so the question and the RSVP never
 * disagree.
 */
export function answersForStatus(answers: unknown, questions: EventQuestion[], userLc: string, status: RsvpStatus | null): Answers {
  const next = pruneAnswers(answers, questions);
  const mine = Object.assign({}, next[userLc] || {});
  for (const q of questions) {
    if (!q.options.some((o) => o.status)) continue;
    const opt = status ? q.options.find((o) => o.status === status) : undefined;
    if (opt) mine[q.id] = [opt.id]; else delete mine[q.id];
  }
  if (Object.keys(mine).length) next[userLc] = mine; else delete next[userLc];
  return next;
}

// ─── Alarms ─────────────────────────────────────────────────────────────────

/** Minutes before the start that the old one-alarm clients offer. */
export const ALARM_OFFSETS = [0, 5, 10, 15, 30, 60, 120, 1440];
/** Any whole minute from the start back to a month before it. */
export const MAX_ALARM_OFFSET = 30 * 24 * 60;
export const MAX_CUSTOM_ALARMS = 5;

/** A usable "minutes before the start", or null. */
export function cleanOffset(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null;
  const n = Number(v);
  return Number.isInteger(n) && n >= 0 && n <= MAX_ALARM_OFFSET ? n : null;
}

function cleanOffsets(v: unknown): number[] {
  const out: number[] = [];
  for (const x of Array.isArray(v) ? v : []) {
    const n = cleanOffset(x);
    if (n !== null && !out.includes(n)) out.push(n);
  }
  return out.slice(0, MAX_CUSTOM_ALARMS).sort((a, b) => b - a);
}

/**
 * One person's alarms for one event.
 *   off     — no alarms at all for this event.
 *   shared  — follow the host's alarm: true/false if they chose, null to
 *             follow the default (on while participating).
 *   custom  — their own times, minutes before the start.
 */
export type AlarmPlan = { off: boolean; shared: boolean | null; custom: number[] };
export type AlarmEntry = { chatId: string; custom: number[]; shared?: boolean; off?: boolean; setAt: number; fired?: string[] };
export type AlarmSlot = { offset: number; kind: 'shared' | 'custom' };

/** Read an entry written by any version (v1 held a single `offset`). */
function normalizeEntry(raw: any): AlarmEntry | null {
  if (!raw || typeof raw !== 'object' || typeof raw.chatId !== 'string' || !raw.chatId) return null;
  const e: AlarmEntry = {
    chatId: raw.chatId,
    custom: cleanOffsets(Array.isArray(raw.custom) ? raw.custom : typeof raw.offset === 'number' ? [raw.offset] : []),
    setAt: Number(raw.setAt) || 0,
  };
  if (typeof raw.shared === 'boolean') e.shared = raw.shared;
  if (raw.off === true) e.off = true;
  const fired = Array.isArray(raw.fired) ? raw.fired : typeof raw.firedFor === 'string' ? [raw.firedFor] : [];
  const keep = fired.filter((s: unknown) => typeof s === 'string').slice(-20);
  if (keep.length) e.fired = keep;
  return e;
}

export function planOf(e: AlarmEntry | null | undefined): AlarmPlan {
  return { off: !!(e && e.off), shared: e && typeof e.shared === 'boolean' ? e.shared : null, custom: e ? e.custom.slice() : [] };
}

/** Validate a plan a client sent. */
export function cleanPlan(v: any): AlarmPlan {
  return {
    off: !!(v && v.off === true),
    shared: v && typeof v.shared === 'boolean' ? v.shared : null,
    custom: cleanOffsets(v && v.custom),
  };
}

/**
 * The times that actually ring for one person: the host's alarm when they
 * follow it, plus their own — none at all when they turned alarms off.
 */
export function effectiveAlarms(entry: AlarmEntry | null | undefined, hostOffset: number | null | undefined, participating: boolean): AlarmSlot[] {
  if (entry && entry.off) return [];
  const out: AlarmSlot[] = [];
  const follow = entry && typeof entry.shared === 'boolean' ? entry.shared : participating;
  if (typeof hostOffset === 'number' && follow) out.push({ offset: hostOffset, kind: 'shared' });
  for (const c of (entry && entry.custom) || []) if (!out.some((s) => s.offset === c)) out.push({ offset: c, kind: 'custom' });
  return out;
}

export class AlarmStore {
  private file: string;
  private data = new Map<string, Record<string, AlarmEntry>>(); // userLc → eventId → entry

  constructor(dataDir: string) {
    this.file = path.join(dataDir, 'event-alarms.json');
    try {
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      for (const [u, m] of Object.entries(j || {})) {
        if (!m || typeof m !== 'object') continue;
        const kept: Record<string, AlarmEntry> = {};
        for (const [ev, raw] of Object.entries(m as Record<string, unknown>)) {
          const e = normalizeEntry(raw);
          if (e) kept[ev] = e;
        }
        if (Object.keys(kept).length) this.data.set(u, kept);
      }
    } catch { /* first run */ }
  }

  save(): void {
    const out: Record<string, Record<string, AlarmEntry>> = {};
    for (const [u, m] of this.data) if (Object.keys(m).length) out[u] = m;
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify(out));
      fs.renameSync(this.file + '.tmp', this.file);
    } catch (e) {
      console.warn('[alarms] could not save:', (e as Error).message);
    }
  }

  of(userLc: string): Record<string, AlarmEntry> { return this.data.get(userLc) || {}; }
  entry(userLc: string, eventId: string): AlarmEntry | null { return this.of(userLc)[eventId] || null; }

  private put(userLc: string, eventId: string, e: AlarmEntry | null): void {
    const m = Object.assign({}, this.of(userLc));
    if (e) m[eventId] = e; else delete m[eventId];
    if (Object.keys(m).length) this.data.set(userLc, m); else this.data.delete(userLc);
    this.save();
  }

  /**
   * Store a plan. The default plan (on, following the host, no own times)
   * needs no entry — unless something has already rung, which must be
   * remembered so it doesn't ring again.
   */
  setPlan(userLc: string, eventId: string, chatId: string, plan: AlarmPlan): void {
    const prev = this.entry(userLc, eventId);
    const e: AlarmEntry = { chatId, custom: plan.custom.slice(), setAt: Date.now() };
    if (plan.shared !== null) e.shared = plan.shared;
    if (plan.off) e.off = true;
    if (prev && prev.fired && prev.fired.length) e.fired = prev.fired.slice();
    const isDefault = !plan.off && plan.shared === null && !plan.custom.length;
    this.put(userLc, eventId, isDefault && !e.fired ? null : e);
  }

  /** The old one-alarm API: an offset is "this one alarm, not the host's"; null is "no alarm". */
  setSingle(userLc: string, eventId: string, chatId: string, offset: number | null): void {
    this.setPlan(userLc, eventId, chatId, offset === null
      ? { off: true, shared: null, custom: [] }
      : { off: false, shared: false, custom: [offset] });
  }

  /**
   * Someone's answer changed. Becoming a participant turns alarms back on at
   * the default (the host's alarm); any change drops an earlier choice about
   * the host's alarm, so it follows the new answer.
   */
  onRsvpChanged(userLc: string, eventId: string, participating: boolean): void {
    const e = this.entry(userLc, eventId);
    if (!e) return;
    const plan = planOf(e);
    plan.shared = null;
    if (participating) plan.off = false;
    this.setPlan(userLc, eventId, e.chatId, plan);
  }

  /** Everyone with an entry on this event. */
  holders(eventId: string): string[] {
    const out: string[] = [];
    for (const [u, m] of this.data) if (m[eventId]) out.push(u);
    return out;
  }

  entries(): { userLc: string; eventId: string; entry: AlarmEntry }[] {
    const out: { userLc: string; eventId: string; entry: AlarmEntry }[] = [];
    for (const [userLc, m] of this.data) for (const [eventId, entry] of Object.entries(m)) out.push({ userLc, eventId, entry });
    return out;
  }

  hasFired(userLc: string, eventId: string, key: string): boolean {
    const e = this.entry(userLc, eventId);
    return !!(e && e.fired && e.fired.includes(key));
  }

  markFired(userLc: string, eventId: string, chatId: string, key: string): void {
    const e = this.entry(userLc, eventId) || { chatId, custom: [], setAt: Date.now() };
    const fired = (e.fired || []).filter((k) => k !== key).concat([key]).slice(-20);
    this.put(userLc, eventId, Object.assign({}, e, { fired }));
  }

  remove(userLc: string, eventId: string): void {
    if (!this.entry(userLc, eventId)) return;
    this.put(userLc, eventId, null);
  }
}
