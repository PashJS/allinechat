/**
 * Age assurance — `/age/v1/*`
 *
 * Establishes whether an account belongs to an adult, so 18+ media can be
 * uncovered. Deliberately layered cheapest-and-least-invasive first:
 *
 *   1. `platform`  — the app store's own age band. Apple's Declared Age Range
 *                    API and Google Play's Age Signals API hand the client a
 *                    band (0-12 / 13-15 / 16-17 / 18+) with no birthdate, no
 *                    document and no selfie. Free, and already an obligation
 *                    under the state App Store Accountability Acts.
 *   2. `card`      — an active Alline Plus subscription. A settled card charge
 *                    is an accepted adult signal (Ofcom lists credit-card
 *                    checks among its "highly effective" methods).
 *   3. `facial`    — third-party facial age estimation. NOT implemented here;
 *                    the endpoints below are shaped for it so the vendor can be
 *                    dropped in without touching any client.
 *   4. `declared`  — self-declared date of birth. Explicitly NOT sufficient on
 *                    its own for anything regulators care about, kept only as a
 *                    last resort on surfaces with no better signal (web).
 *
 * ── The data rule ──────────────────────────────────────────────────────────
 * This server never receives, stores or forwards a face image, a document
 * scan, or a date of birth. It stores a verdict: verified / band / method /
 * timestamp. When facial estimation is added, the client SDK must talk to the
 * vendor directly and this server only ever sees a signed attestation. That
 * boundary is what keeps us from being a biometric data controller (Illinois
 * BIPA has a private right of action and statutory damages — it is the single
 * largest legal risk in this feature).
 */
import type { Express, Request, Response } from 'express';

export type AgeMethod = 'platform' | 'card' | 'facial' | 'declared';

export interface AgeRecord {
  /** 18+ established. The only thing enforcement actually reads. */
  verified: boolean;
  /** Human-readable band, e.g. "18+" or "13-15". Never an exact age. */
  band: string;
  method: AgeMethod;
  /** Where a platform band came from, e.g. "android" | "ios". Diagnostic only. */
  source?: string;
  at: number;
}

interface AgeDeps {
  dataDir: string;
  readJsonOrBackup: <T>(file: string, fallback: T) => T;
  writeJsonAtomic: (file: string, data: unknown) => void;
  /** Tier 2: is this account a paying Alline Plus subscriber right now? */
  isPlus: (usernameLc: string) => boolean;
}

const path = require('path') as typeof import('path');

export function createAge(deps: AgeDeps) {
  const FILE = path.join(deps.dataDir, 'age.json');
  const records = new Map<string, AgeRecord>(
    deps.readJsonOrBackup<[string, AgeRecord][]>(FILE, [])
  );
  function save() {
    try { deps.writeJsonAtomic(FILE, Array.from(records.entries())); } catch {}
  }

  /**
   * Verified-adult verdict for an account.
   *
   * A live Plus subscription counts on its own, so a subscriber is never asked
   * to prove anything twice — but it is evaluated fresh each call rather than
   * frozen into the record, so a lapsed subscription stops carrying the claim.
   */
  function isVerified(usernameLc: string): boolean {
    const lc = (usernameLc || '').toLowerCase();
    if (!lc) return false;
    const rec = records.get(lc);
    if (rec?.verified) return true;
    return deps.isPlus(lc);
  }

  function statusFor(usernameLc: string): AgeRecord & { verified: boolean } {
    const lc = (usernameLc || '').toLowerCase();
    const rec = records.get(lc);
    if (rec?.verified) return rec;
    if (deps.isPlus(lc)) {
      return { verified: true, band: '18+', method: 'card', at: rec?.at || 0 };
    }
    return rec || { verified: false, band: '', method: 'platform', at: 0 };
  }

  function record(usernameLc: string, rec: AgeRecord) {
    const lc = (usernameLc || '').toLowerCase();
    if (!lc) return;
    records.set(lc, rec);
    save();
  }

  /** Formats a band from the store's [lower, upper) pair. */
  function bandLabel(lower: number | null, upper: number | null): string {
    if (lower == null && upper == null) return 'unknown';
    if (lower != null && upper == null) return `${lower}+`;
    if (lower == null && upper != null) return `0-${upper}`;
    return `${lower}-${upper}`;
  }

  function registerAuthedRoutes(app: Express) {
    // Current verdict for the signed-in account.
    app.get('/age/v1/status', (req: any, res: Response) => {
      res.json(statusFor(req.auth?.username || ''));
    });

    /**
     * Tier 1. The client posts the band its app store reported.
     *
     * We trust it because the alternative is worse: the raw signal is only
     * obtainable by the app itself from a Play/App Store API, there is no
     * server-to-server equivalent to re-check it against, and a user who wants
     * to lie can already patch the client. It is a meaningful barrier for the
     * people this is meant to protect, which is the actual goal.
     *
     * Nothing here is a birthdate — only a bucket boundary.
     */
    app.post('/age/v1/platform-signal', (req: any, res: Response) => {
      const username = req.auth?.username;
      if (!username) return res.status(401).json({ error: 'unauthorized' });

      const rawLower = req.body?.ageLower;
      const rawUpper = req.body?.ageUpper;
      const lower = Number.isFinite(rawLower) ? Math.trunc(rawLower) : null;
      const upper = Number.isFinite(rawUpper) ? Math.trunc(rawUpper) : null;
      const source = String(req.body?.source || '').slice(0, 32) || undefined;

      if (lower == null && upper == null) {
        // Play returns an empty band in two very different situations, so the
        // client must disambiguate: after an explicit SHARED grant an absent
        // band means "verified adult who isn't disclosing a bracket", which is
        // a positive claim. Anything else carries no claim at all — leave any
        // existing record alone rather than recording a false negative.
        if (req.body?.sharedAdult === true) {
          record(username, {
            verified: true, band: '18+', method: 'platform', source, at: Date.now(),
          });
        }
        return res.json(statusFor(username));
      }

      const rec: AgeRecord = {
        verified: lower != null && lower >= 18,
        band: bandLabel(lower, upper),
        method: 'platform',
        source,
        at: Date.now(),
      };

      // Never downgrade a stronger, already-established verdict.
      const existing = records.get((username || '').toLowerCase());
      if (existing?.verified && !rec.verified) return res.json(statusFor(username));

      record(username, rec);
      res.json(statusFor(username));
    });

    /**
     * Tier 4 fallback for surfaces with no platform signal (web/desktop).
     * Accepts a computed age, never the date of birth itself — the client does
     * the arithmetic so we never hold the DOB.
     */
    app.post('/age/v1/declare', (req: any, res: Response) => {
      const username = req.auth?.username;
      if (!username) return res.status(401).json({ error: 'unauthorized' });
      const age = Number(req.body?.age);
      if (!Number.isFinite(age) || age < 0 || age > 130) {
        return res.status(400).json({ error: 'invalid_age' });
      }
      if (age < 18) {
        record(username, { verified: false, band: `0-17`, method: 'declared', at: Date.now() });
        return res.status(403).json({ error: 'under_18', ...statusFor(username) });
      }
      record(username, { verified: true, band: '18+', method: 'declared', at: Date.now() });
      res.json(statusFor(username));
    });

    /** Lets a user drop the claim (and re-cover their own media). */
    app.post('/age/v1/reset', (req: any, res: Response) => {
      const username = req.auth?.username;
      if (!username) return res.status(401).json({ error: 'unauthorized' });
      records.delete((username || '').toLowerCase());
      save();
      res.json(statusFor(username));
    });
  }

  return { registerAuthedRoutes, isVerified, statusFor };
}
