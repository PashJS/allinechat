"use strict";
var __createBinding = (this && this.__createBinding) || (Object.create ? (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    var desc = Object.getOwnPropertyDescriptor(m, k);
    if (!desc || ("get" in desc ? !m.__esModule : desc.writable || desc.configurable)) {
      desc = { enumerable: true, get: function() { return m[k]; } };
    }
    Object.defineProperty(o, k2, desc);
}) : (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    o[k2] = m[k];
}));
var __setModuleDefault = (this && this.__setModuleDefault) || (Object.create ? (function(o, v) {
    Object.defineProperty(o, "default", { enumerable: true, value: v });
}) : function(o, v) {
    o["default"] = v;
});
var __importStar = (this && this.__importStar) || (function () {
    var ownKeys = function(o) {
        ownKeys = Object.getOwnPropertyNames || function (o) {
            var ar = [];
            for (var k in o) if (Object.prototype.hasOwnProperty.call(o, k)) ar[ar.length] = k;
            return ar;
        };
        return ownKeys(o);
    };
    return function (mod) {
        if (mod && mod.__esModule) return mod;
        var result = {};
        if (mod != null) for (var k = ownKeys(mod), i = 0; i < k.length; i++) if (k[i] !== "default") __createBinding(result, mod, k[i]);
        __setModuleDefault(result, mod);
        return result;
    };
})();
Object.defineProperty(exports, "__esModule", { value: true });
exports.createInbox = createInbox;
/**
 * The Alline Developer inbox.
 *
 * One list per account of the things that happened to their apps, keys and
 * plan, plus what Alline announces to every developer. It replaces a
 * "Messages" page that was two links: the events existed already (a review
 * decision, a rotated key, a project near its quota), but they surfaced only
 * if someone happened to open the right page at the right time.
 *
 *   notify(owner, item)   — record an event as it happens (idempotent by id)
 *   list(owner)           — personal items + announcements, newest first
 *   markRead(owner, ids)  — or every item, with 'all'
 *
 * Announcements and betas are shared, kept in their own file that Alline
 * edits; read state for them is per account. Joining a beta records a flag
 * the feature itself checks — nothing here pretends a beta exists.
 */
const path = __importStar(require("path"));
const MAX_ITEMS = 300;
function createInbox(deps) {
    const FILE = path.join(deps.dataDir, 'dev-inbox.json');
    const SHARED_FILE = path.join(deps.dataDir, 'dev-announcements.json');
    const BETAS_FILE = path.join(deps.dataDir, 'dev-betas.json');
    const store = deps.readJsonOrBackup(FILE, { users: {} });
    if (!store.users)
        store.users = {};
    let dirty = false;
    const flush = () => {
        if (!dirty)
            return;
        dirty = false;
        try {
            deps.writeJsonAtomic(FILE, store);
        }
        catch (e) {
            console.error('[inbox] save failed', e);
        }
    };
    setInterval(flush, 5_000).unref?.();
    process.once('beforeExit', flush);
    function box(owner) {
        const k = String(owner || '').toLowerCase();
        if (!store.users[k])
            store.users[k] = { items: [], readShared: [], state: {} };
        const b = store.users[k];
        b.items = b.items || [];
        b.readShared = b.readShared || [];
        b.state = b.state || {};
        return b;
    }
    /** Record an event. Recording the same id again does nothing. */
    function notify(owner, item) {
        if (!owner)
            return false;
        const b = box(owner);
        if (b.items.some((i) => i.id === item.id))
            return false;
        b.items.push({ ...item, at: item.at || new Date().toISOString(), read: false });
        // Oldest go first; an inbox is not an archive.
        if (b.items.length > MAX_ITEMS)
            b.items.sort((x, y) => x.at.localeCompare(y.at)).splice(0, b.items.length - MAX_ITEMS);
        dirty = true;
        return true;
    }
    /** Read and remember a fact; true when it changed since the last look. */
    function changed(owner, key, value) {
        const b = box(owner);
        const first = !(key in b.state);
        const before = b.state[key];
        if (first || before !== value) {
            b.state[key] = value;
            dirty = true;
        }
        return { changed: !first && before !== value, first, before };
    }
    // Read from disk each time so Alline can publish an announcement by
    // editing the file, without a restart.
    function shared() {
        const list = deps.readJsonOrBackup(SHARED_FILE, []);
        return Array.isArray(list) ? list : [];
    }
    function betas() {
        return deps.readJsonOrBackup(BETAS_FILE, {});
    }
    function joinedBetas(owner) {
        return betas()[String(owner || '').toLowerCase()] || [];
    }
    function setBeta(owner, key, join) {
        const all = betas();
        const k = String(owner || '').toLowerCase();
        const mine = new Set(all[k] || []);
        if (join)
            mine.add(key);
        else
            mine.delete(key);
        all[k] = Array.from(mine);
        deps.writeJsonAtomic(BETAS_FILE, all);
        return all[k];
    }
    function list(owner) {
        const b = box(owner);
        const joined = new Set(joinedBetas(owner));
        const sharedItems = shared().map((a) => ({
            id: 'ann:' + a.id, kind: a.kind, title: a.title, body: a.body, href: a.href, cta: a.cta, at: a.at,
            level: 0, read: b.readShared.includes(a.id),
            betaKey: a.betaKey, joined: a.betaKey ? joined.has(a.betaKey) : undefined,
        }));
        const items = [...b.items, ...sharedItems].sort((x, y) => String(y.at).localeCompare(String(x.at)));
        return { items, unread: items.filter((i) => !i.read).length };
    }
    function markRead(owner, ids) {
        const b = box(owner);
        const want = ids === 'all' ? null : new Set(ids);
        for (const i of b.items)
            if (!want || want.has(i.id))
                i.read = true;
        for (const a of shared()) {
            const id = 'ann:' + a.id;
            if ((!want || want.has(id)) && !b.readShared.includes(a.id))
                b.readShared.push(a.id);
        }
        dirty = true;
    }
    function unread(owner) { return list(owner).unread; }
    return { notify, changed, list, markRead, unread, setBeta, joinedBetas, shared, flush };
}
