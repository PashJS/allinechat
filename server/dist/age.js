"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.createAge = createAge;
const path = require('path');
function createAge(deps) {
    const FILE = path.join(deps.dataDir, 'age.json');
    const records = new Map(deps.readJsonOrBackup(FILE, []));
    function save() {
        try {
            deps.writeJsonAtomic(FILE, Array.from(records.entries()));
        }
        catch { }
    }
    /**
     * Verified-adult verdict for an account.
     *
     * A live Plus subscription counts on its own, so a subscriber is never asked
     * to prove anything twice — but it is evaluated fresh each call rather than
     * frozen into the record, so a lapsed subscription stops carrying the claim.
     */
    function isVerified(usernameLc) {
        const lc = (usernameLc || '').toLowerCase();
        if (!lc)
            return false;
        const rec = records.get(lc);
        if (rec?.verified)
            return true;
        return deps.isPlus(lc);
    }
    function statusFor(usernameLc) {
        const lc = (usernameLc || '').toLowerCase();
        const rec = records.get(lc);
        if (rec?.verified)
            return rec;
        if (deps.isPlus(lc)) {
            return { verified: true, band: '18+', method: 'card', at: rec?.at || 0 };
        }
        return rec || { verified: false, band: '', method: 'platform', at: 0 };
    }
    function record(usernameLc, rec) {
        const lc = (usernameLc || '').toLowerCase();
        if (!lc)
            return;
        records.set(lc, rec);
        save();
    }
    /** Formats a band from the store's [lower, upper) pair. */
    function bandLabel(lower, upper) {
        if (lower == null && upper == null)
            return 'unknown';
        if (lower != null && upper == null)
            return `${lower}+`;
        if (lower == null && upper != null)
            return `0-${upper}`;
        return `${lower}-${upper}`;
    }
    function registerAuthedRoutes(app) {
        // Current verdict for the signed-in account.
        app.get('/age/v1/status', (req, res) => {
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
        app.post('/age/v1/platform-signal', (req, res) => {
            const username = req.auth?.username;
            if (!username)
                return res.status(401).json({ error: 'unauthorized' });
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
            const rec = {
                verified: lower != null && lower >= 18,
                band: bandLabel(lower, upper),
                method: 'platform',
                source,
                at: Date.now(),
            };
            // Never downgrade a stronger, already-established verdict.
            const existing = records.get((username || '').toLowerCase());
            if (existing?.verified && !rec.verified)
                return res.json(statusFor(username));
            record(username, rec);
            res.json(statusFor(username));
        });
        /**
         * Tier 4 fallback for surfaces with no platform signal (web/desktop).
         * Accepts a computed age, never the date of birth itself — the client does
         * the arithmetic so we never hold the DOB.
         */
        app.post('/age/v1/declare', (req, res) => {
            const username = req.auth?.username;
            if (!username)
                return res.status(401).json({ error: 'unauthorized' });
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
        app.post('/age/v1/reset', (req, res) => {
            const username = req.auth?.username;
            if (!username)
                return res.status(401).json({ error: 'unauthorized' });
            records.delete((username || '').toLowerCase());
            save();
            res.json(statusFor(username));
        });
    }
    return { registerAuthedRoutes, isVerified, statusFor };
}
