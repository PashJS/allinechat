/**
 * Parental controls — `/family/v1/*`
 *
 * A guardian link between two accounts. Two ways to make one:
 *
 *  - **Create a child account.** The parent registers the account themselves,
 *    so the link is active immediately — there is nobody to ask.
 *  - **Link an existing account.** The parent proves they know the child's
 *    username, email AND password, which creates a *pending* request. It only
 *    becomes active when the child accepts it on their own device.
 *
 * ── Why both halves ────────────────────────────────────────────────────────
 * Knowing the password alone is not treated as sufficient. Someone who
 * shoulder-surfs or phishes a password could otherwise silently attach
 * themselves as guardian to a stranger's account and start reading their
 * settings. Requiring an accept from an already-authenticated session on the
 * child's own device means an attacker needs the credentials *and* the unlocked
 * phone. The client additionally gates the accept behind biometrics and a
 * password re-entry.
 *
 * ── This endpoint is a password oracle, and is treated as one ──────────────
 * `link/request` takes a username + email + password and reports whether they
 * match. That is a login endpoint wearing a different hat, so it carries the
 * same defences: the shared auth rate limiter, per-target exponential backoff
 * on repeated failures, and a single generic error that never distinguishes
 * "no such user" from "wrong password".
 */
import type { Express, Response } from 'express';

export interface ScreenTimeRule {
  id: string;
  /** 'schedule' = blocked between two clock times; 'manual' = a daily budget. */
  kind: 'schedule' | 'manual';
  startMin: number;
  endMin: number;
  durationMin: number;
  createdAt: number;
  createdBy: string;
  active: boolean;
}

export interface ScreenTimePolicy {
  rules: ScreenTimeRule[];
  history: ScreenTimeRule[];
}

export interface FamilyLink {
  parent: string;          // lowercase username
  child: string;           // lowercase username
  status: 'pending' | 'active';
  requestedAt: number;
  acceptedAt?: number;
}

interface FamilyDeps {
  dataDir: string;
  readJsonOrBackup: <T>(file: string, fallback: T) => T;
  writeJsonAtomic: (file: string, data: unknown) => void;
  getUser: (usernameLc: string) => any;
  verifyPassword: (user: any, supplied: any) => Promise<boolean>;
  createAccount: (
    username: any, email: any, password: any
  ) => Promise<{ user?: any; status?: number; error?: string; banned?: boolean }>;
  emitToUser: (usernameLc: string, event: string, payload: unknown) => void;
  /** Shared per-account failure backoff, so this can't be brute-forced. */
  isBackedOff: (usernameLc: string, endpoint: string) => boolean;
  recordFailure: (usernameLc: string, endpoint: string) => void;
  clearFailures: (usernameLc: string, endpoint: string) => void;
  /** Express rate limiter reused from the auth routes. */
  authLimiter: any;
}

const path = require('path') as typeof import('path');

const ENDPOINT = 'family-link';

export function createFamily(deps: FamilyDeps) {
  const FILE = path.join(deps.dataDir, 'family.json');
  let links: FamilyLink[] = deps.readJsonOrBackup<FamilyLink[]>(FILE, []);
  const save = () => { try { deps.writeJsonAtomic(FILE, links); } catch {} };

  const lc = (s: any) => String(s || '').trim().toLowerCase();

  function find(parent: string, child: string): FamilyLink | undefined {
    return links.find((l) => l.parent === parent && l.child === child);
  }

  /** Everything the signed-in account is party to, from both directions. */
  function summaryFor(meLc: string) {
    const view = (l: FamilyLink) => ({
      parent: l.parent, child: l.child, status: l.status,
      requestedAt: l.requestedAt, acceptedAt: l.acceptedAt || 0,
      childName: deps.getUser(l.child)?.name || l.child,
      parentName: deps.getUser(l.parent)?.name || l.parent,
    });
    return {
      // Accounts I supervise.
      children: links.filter((l) => l.parent === meLc && l.status === 'active').map(view),
      // Accounts supervising me.
      guardians: links.filter((l) => l.child === meLc && l.status === 'active').map(view),
      // Requests I sent that are still waiting.
      pendingOutgoing: links.filter((l) => l.parent === meLc && l.status === 'pending').map(view),
      // Requests waiting on MY accept — what the child's device prompts about.
      pendingIncoming: links.filter((l) => l.child === meLc && l.status === 'pending').map(view),
    };
  }

  /**
   * Refuses arrangements that make no sense or create a loop: supervising
   * yourself, supervising your own guardian, or a duplicate of either.
   */
  function linkageProblem(parent: string, child: string): string | null {
    if (parent === child) return 'You cannot add your own account.';
    if (find(parent, child)) return 'That account is already linked or awaiting acceptance.';
    if (find(child, parent)) return 'That account already supervises yours.';
    // A supervised account shouldn't be handing out supervision of its own.
    if (links.some((l) => l.child === parent && l.status === 'active')) {
      return 'A supervised account cannot add a child account.';
    }
    return null;
  }

  function registerAuthedRoutes(app: Express) {
    app.get('/family/v1/links', (req: any, res: Response) => {
      res.json(summaryFor(lc(req.auth?.username)));
    });

    // ── Link an existing account ────────────────────────────────────────────
    app.post('/family/v1/link/request', deps.authLimiter, async (req: any, res: Response) => {
      const parent = lc(req.auth?.username);
      if (!parent) return res.status(401).json({ error: 'unauthorized' });

      const child = lc(req.body?.username);
      const email = lc(req.body?.email);
      const password = req.body?.password;
      if (!child || !email || !password) {
        return res.status(400).json({ error: 'Username, email and password are required.' });
      }
      if (deps.isBackedOff(child, ENDPOINT)) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.' });
      }

      const problem = linkageProblem(parent, child);
      if (problem) return res.status(400).json({ error: problem });

      const u = deps.getUser(child);
      // Always run the password compare even when the user is missing, so a
      // wrong username and a wrong password take the same time to answer.
      const ok = await deps.verifyPassword(u, password);
      const emailOk = !!u && lc(u.email) === email;
      if (!u || !ok || !emailOk) {
        deps.recordFailure(child, ENDPOINT);
        // Deliberately one message for all three failures.
        return res.status(401).json({ error: 'Those account details did not match.' });
      }
      deps.clearFailures(child, ENDPOINT);

      const link: FamilyLink = { parent, child, status: 'pending', requestedAt: Date.now() };
      links.push(link);
      save();

      // The child's devices prompt on this.
      deps.emitToUser(child, 'family:request', {
        parent, parentName: deps.getUser(parent)?.name || parent, requestedAt: link.requestedAt,
      });
      console.log(`[family] link requested ${parent} -> ${child}`);
      res.json({ status: 'pending', ...summaryFor(parent) });
    });

    /**
     * The child accepts. Authenticated as the child, and re-verifies their own
     * password — the client also demands biometrics before calling this, but a
     * server that trusts the client to have done so isn't enforcing anything.
     */
    app.post('/family/v1/link/accept', deps.authLimiter, async (req: any, res: Response) => {
      const child = lc(req.auth?.username);
      const parent = lc(req.body?.parent);
      if (!child || !parent) return res.status(400).json({ error: 'Missing parent.' });
      if (deps.isBackedOff(child, ENDPOINT)) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.' });
      }

      const ok = await deps.verifyPassword(deps.getUser(child), req.body?.password);
      if (!ok) {
        deps.recordFailure(child, ENDPOINT);
        return res.status(401).json({ error: 'Incorrect password.' });
      }
      deps.clearFailures(child, ENDPOINT);

      const link = find(parent, child);
      if (!link || link.status !== 'pending') {
        return res.status(404).json({ error: 'No pending request from that account.' });
      }
      link.status = 'active';
      link.acceptedAt = Date.now();
      save();

      deps.emitToUser(parent, 'family:linked', { parent, child, acceptedAt: link.acceptedAt });
      deps.emitToUser(child, 'family:linked', { parent, child, acceptedAt: link.acceptedAt });
      console.log(`[family] link accepted ${parent} -> ${child}`);
      res.json(summaryFor(child));
    });

    app.post('/family/v1/link/decline', (req: any, res: Response) => {
      const child = lc(req.auth?.username);
      const parent = lc(req.body?.parent);
      const before = links.length;
      links = links.filter((l) => !(l.parent === parent && l.child === child && l.status === 'pending'));
      if (links.length !== before) {
        save();
        deps.emitToUser(parent, 'family:declined', { parent, child });
      }
      res.json(summaryFor(child));
    });

    // ── Create a child account ──────────────────────────────────────────────
    // No accept step: the parent is creating the account, so there is no
    // existing owner whose consent could be meaningful.
    app.post('/family/v1/child/create', deps.authLimiter, async (req: any, res: Response) => {
      const parent = lc(req.auth?.username);
      if (!parent) return res.status(401).json({ error: 'unauthorized' });
      if (links.some((l) => l.child === parent && l.status === 'active')) {
        return res.status(403).json({ error: 'A supervised account cannot add a child account.' });
      }

      const made = await deps.createAccount(req.body?.username, req.body?.email, req.body?.password);
      if (!made.user) return res.status(made.status || 400).json({ error: made.error });

      const link: FamilyLink = {
        parent, child: lc(made.user.username), status: 'active',
        requestedAt: Date.now(), acceptedAt: Date.now(),
      };
      links.push(link);
      save();
      console.log(`[family] child account created ${parent} -> ${link.child}`);
      res.status(201).json({ created: link.child, ...summaryFor(parent) });
    });

    /**
     * Only the guardian may remove an accepted link.
     *
     * A supervised account that could drop its own guardian would make the
     * whole control advisory. The child's say happens earlier and is real: an
     * incoming request can be declined outright, and nothing is imposed until
     * they accept it on their own device.
     *
     * Enforced here rather than only in the UI — hiding the button on Android
     * would leave the endpoint open to anything else that can send a POST.
     */
    app.post('/family/v1/unlink', (req: any, res: Response) => {
      const me = lc(req.auth?.username);
      const other = lc(req.body?.username);

      if (links.some((l) => l.parent === other && l.child === me && l.status === 'active')) {
        return res.status(403).json({ error: 'Only the guardian can remove this link.' });
      }

      const before = links.length;
      links = links.filter((l) => !(l.parent === me && l.child === other));
      if (links.length !== before) {
        save();
        deps.emitToUser(other, 'family:unlinked', { by: me });
        console.log(`[family] unlinked ${me} -> ${other}`);
      }
      res.json(summaryFor(me));
    });
  }

  // ── Screen time ──────────────────────────────────────────────────────────
  // Policies live against the account they APPLY to, not the one that wrote
  // them, so every device only ever has to ask "what applies to me?".
  const ST_FILE = path.join(deps.dataDir, 'screentime.json');
  let policies: Record<string, ScreenTimePolicy> =
    deps.readJsonOrBackup<Record<string, ScreenTimePolicy>>(ST_FILE, {});
  const saveST = () => { try { deps.writeJsonAtomic(ST_FILE, policies); } catch {} };

  const emptyPolicy = (): ScreenTimePolicy => ({ rules: [], history: [] });

  /** Can `me` write screen-time rules for `target`? */
  function mayEdit(me: string, target: string): boolean {
    if (me === target) {
      // You may limit yourself — unless a guardian is already doing it, in
      // which case letting you rewrite it would defeat the point.
      return !links.some((l) => l.child === me && l.status === 'active');
    }
    return links.some((l) => l.parent === me && l.child === target && l.status === 'active');
  }

  function registerScreenTimeRoutes(app: Express) {
    // What applies to me (every client calls this), or to a child I supervise.
    app.get('/family/v1/screentime', (req: any, res: Response) => {
      const me = lc(req.auth?.username);
      const target = lc(req.query?.user) || me;
      if (target !== me && !links.some((l) => l.parent === me && l.child === target && l.status === 'active')) {
        return res.status(403).json({ error: 'Not your account to read.' });
      }
      const p = policies[target] || emptyPolicy();
      res.json({ target, rules: p.rules, history: p.history, editable: mayEdit(me, target) });
    });

    // Add a rule. History is append-only — "save it in history" means the
    // record survives the rule being switched off or replaced.
    app.post('/family/v1/screentime', (req: any, res: Response) => {
      const me = lc(req.auth?.username);
      const target = lc(req.body?.target) || me;
      if (!mayEdit(me, target)) {
        return res.status(403).json({ error: 'You cannot set limits for that account.' });
      }

      const kind = String(req.body?.kind || '');
      if (kind !== 'schedule' && kind !== 'manual') {
        return res.status(400).json({ error: 'Unknown limit type.' });
      }
      const clampDay = (n: any) => Math.min(Math.max(Math.trunc(Number(n) || 0), 0), 24 * 60 - 1);

      const rule: ScreenTimeRule = {
        id: Math.random().toString(36).slice(2, 10),
        kind,
        startMin: kind === 'schedule' ? clampDay(req.body?.startMin) : 0,
        endMin: kind === 'schedule' ? clampDay(req.body?.endMin) : 0,
        // A manual budget of 0 would be a permanent lockout; require a minute.
        durationMin: kind === 'manual'
          ? Math.min(Math.max(Math.trunc(Number(req.body?.durationMin) || 0), 1), 24 * 60)
          : 0,
        createdAt: Date.now(),
        createdBy: me,
        active: true,
      };
      if (kind === 'schedule' && rule.startMin === rule.endMin) {
        return res.status(400).json({ error: 'Start and end cannot be the same time.' });
      }

      const p = policies[target] || emptyPolicy();
      p.rules.push(rule);
      p.history.unshift(rule);
      if (p.history.length > 50) p.history.length = 50;
      policies[target] = p;
      saveST();

      deps.emitToUser(target, 'screentime:updated', { target });
      console.log(`[family] screen-time ${kind} set by ${me} for ${target}`);
      res.json({ target, rules: p.rules, history: p.history, editable: true });
    });

    app.post('/family/v1/screentime/remove', (req: any, res: Response) => {
      const me = lc(req.auth?.username);
      const target = lc(req.body?.target) || me;
      if (!mayEdit(me, target)) {
        return res.status(403).json({ error: 'You cannot change limits for that account.' });
      }
      const id = String(req.body?.id || '');
      const p = policies[target] || emptyPolicy();
      p.rules = p.rules.filter((r) => r.id !== id);
      // The history entry stays, marked inactive — that is the point of a log.
      p.history = p.history.map((r) => (r.id === id ? { ...r, active: false } : r));
      policies[target] = p;
      saveST();
      deps.emitToUser(target, 'screentime:updated', { target });
      res.json({ target, rules: p.rules, history: p.history, editable: true });
    });
  }

  /** True when this account is supervised — used to gate a child's settings. */
  function isSupervised(usernameLc: string): boolean {
    return links.some((l) => l.child === lc(usernameLc) && l.status === 'active');
  }

  function guardiansOf(usernameLc: string): string[] {
    return links.filter((l) => l.child === lc(usernameLc) && l.status === 'active').map((l) => l.parent);
  }

  return { registerAuthedRoutes, registerScreenTimeRoutes, isSupervised, guardiansOf, summaryFor };
}
