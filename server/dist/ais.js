"use strict";
// ═══════════════════════════════════════════════════════════════════════════
//  AIS — Alline Immune System
// ═══════════════════════════════════════════════════════════════════════════
//
// An intrusion detection and response system scoped to this deployment.
//
// It is deliberately NOT an antivirus. Antivirus asks "have I seen this exact
// malware before?", which only ever catches what somebody already catalogued
// and is defeated by renaming a file. AIS asks a better question: "is this
// server doing something it has never legitimately done?"
//
// Three layers, ordered by how hard they are to evade — strongest first:
//
//  1. EXECUTION GUARD (no false positives, cannot be renamed around)
//     This server never legitimately spawns a process. Not once, anywhere in
//     the codebase — the only shell call in the whole project is a hardcoded
//     `df -kP /` in the SEPARATE admin process. So any attempt to spawn from
//     inside this process is, with certainty, not us.
//
//     That matters because it is not a heuristic about a payload: every
//     webshell, reverse shell, crypto-miner dropper and post-exploitation tool
//     must eventually run a command. They can obfuscate their source, encrypt
//     their traffic and rename their binary, but they cannot avoid this call.
//     We hook it at the module level, so it fires no matter which library,
//     eval'd string or injected file attempts it.
//
//  2. FILE INTEGRITY (catches the implant, even if it never runs)
//     A SHA-256 baseline of every file we ship. Anything added, changed or
//     removed outside a deploy is reported. This is what catches a webshell
//     dropped into public/ before anyone requests it.
//
//  3. SIGNATURES (the weakest net, so it goes last)
//     Content patterns for reverse shells and webshells, scanned only in files
//     that layer 2 has already flagged as new or modified. Useful, but anyone
//     can rewrite a payload to dodge a pattern — which is exactly why it is
//     the backstop rather than the strategy.
//
// Responses are: alert always, quarantine on request, and never delete —
// a security tool that destroys evidence is worse than one that does nothing.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.rebaseline = rebaseline;
exports.scan = scan;
exports.verifyServed = verifyServed;
exports.quarantine = quarantine;
exports.inspectUpload = inspectUpload;
exports.acceptDeploy = acceptDeploy;
exports.reportIdentityRotation = reportIdentityRotation;
exports.reportKeySubstitution = reportKeySubstitution;
exports.inspectEnvelope = inspectEnvelope;
exports.getEvents = getEvents;
exports.status = status;
exports.start = start;
const crypto_1 = __importDefault(require("crypto"));
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
// ─── Configuration ──────────────────────────────────────────────────────────
/**
 * Directories whose contents are ours and should never change on their own.
 * `data/` is excluded because it is the live database — it changes constantly
 * by design. node_modules is excluded for cost; supply-chain compromise there
 * is real but hashing 400MB every few minutes is not the way to find it.
 */
const WATCH_DIRS = ['dist', 'public', 'admin'];
const WATCH_ROOT_FILES = ['package.json', 'package-lock.json'];
const SKIP_DIR = /(^|\/)(node_modules|\.git|data|logs|\.cache|coverage)(\/|$)|^public\/apk(\/|$)/;
// public/apk is release artifacts published by publish_release.js, not code:
// the app checks every APK's SHA-256 (and signer) before installing it, and
// hashing 100 MB files on every scan bought nothing but false alarms.
/** Files that legitimately change at runtime and are not code. */
const SKIP_FILE = /\.(log|tmp|lock|pid|sock)$|(^|\/)\.(DS_Store|gitkeep)$|\.tmp$/;
const SCAN_INTERVAL_MS = 5 * 60 * 1000;
const MAX_EVENTS = 400;
const MAX_SCAN_BYTES = 2 * 1024 * 1024; // don't read huge blobs for signatures
/**
 * Reverse shells and webshells, as content patterns.
 *
 * Kept deliberately tight. A loose pattern here means crying wolf on our own
 * source, and an IDS that cries wolf gets muted — at which point it protects
 * nothing at all.
 */
const SIGNATURES = [
    { name: 'bash reverse shell', re: /bash\s+-i\s*>&\s*\/dev\/tcp\// },
    { name: 'dev/tcp redirect', re: /\/dev\/(tcp|udp)\/\d{1,3}(\.\d{1,3}){3}\/\d+/ },
    { name: 'netcat exec shell', re: /\bn(c|cat)\b[^\n]{0,40}\s-[a-z]*e\s+\/bin\/(ba)?sh/ },
    { name: 'python reverse shell', re: /socket\.socket\([^)]*\)[\s\S]{0,120}?(dup2|subprocess\.call)/ },
    { name: 'php webshell', re: /<\?php[\s\S]{0,200}?(system|passthru|shell_exec|proc_open|popen)\s*\(/i },
    { name: 'php eval of request', re: /eval\s*\(\s*(base64_decode\s*\(\s*)?\$_(GET|POST|REQUEST|COOKIE)/i },
    { name: 'obfuscated js eval', re: /\b(eval|Function)\s*\(\s*(atob|Buffer\.from)\s*\(/ },
    { name: 'node spawn of shell', re: /require\s*\(\s*['"]child_process['"]\s*\)[\s\S]{0,80}?(exec|spawn)\s*\(/ },
    { name: 'curl pipe to shell', re: /\b(curl|wget)\b[^\n]{0,80}\|\s*(ba)?sh\b/ },
    { name: 'crypto miner config', re: /\b(stratum\+tcp|xmrig|minerd|cryptonight)\b/i },
];
// ─── State ──────────────────────────────────────────────────────────────────
let ROOT = process.cwd();
let DATA_DIR = '';
let EVENTS_FILE = '';
let BASELINE_FILE = '';
let QUARANTINE_DIR = '';
let MAC_KEY = Buffer.alloc(0);
let enforce = true;
/**
 * Commands this process is genuinely allowed to run.
 *
 * The chat server's list is empty and must stay empty. The admin panel has
 * exactly one — a hardcoded `df` for the disk widget — and an allowlist of one
 * is still worth having, because it means everything else is still an alarm
 * rather than the guard being switched off wholesale for that process.
 */
let allowedCommands = [];
let events = [];
let baseline = null;
let notify = null;
// ─── Event log ──────────────────────────────────────────────────────────────
function persistEvents() {
    try {
        const tmp = EVENTS_FILE + '.tmp';
        fs_1.default.writeFileSync(tmp, JSON.stringify(events.slice(-MAX_EVENTS), null, 2), { mode: 0o600 });
        fs_1.default.renameSync(tmp, EVENTS_FILE);
    }
    catch { /* the log failing must never take the server with it */ }
}
function raise(e) {
    const ev = { at: Date.now(), ...e };
    events.push(ev);
    if (events.length > MAX_EVENTS)
        events = events.slice(-MAX_EVENTS);
    const tag = ev.severity === 'critical' ? 'AIS CRITICAL' : ev.severity === 'high' ? 'AIS HIGH' : 'AIS';
    console.warn(`[${tag}] ${ev.kind}: ${ev.detail}${ev.file ? ' — ' + ev.file : ''}`);
    persistEvents();
    try {
        notify?.(ev);
    }
    catch { /* a notifier must not break detection */ }
    return ev;
}
// ─── Layer 1 · execution guard ──────────────────────────────────────────────
/**
 * Hook every way Node can start a process.
 *
 * Patched on the module object returned by require('child_process'), which is
 * cached and shared — so this covers our own code, every dependency, and
 * anything injected at runtime, without either having to opt in.
 *
 * `fork` is included: it spawns a Node child, which is a perfectly good way to
 * run arbitrary code while looking less alarming than exec.
 */
function installExecutionGuard() {
    let cp;
    try {
        cp = require('child_process');
    }
    catch {
        return;
    }
    const METHODS = ['exec', 'execSync', 'execFile', 'execFileSync', 'spawn', 'spawnSync', 'fork'];
    for (const name of METHODS) {
        const original = cp[name];
        if (typeof original !== 'function')
            continue;
        cp[name] = function aisGuarded(...args) {
            const cmd = String(args[0] ?? '').slice(0, 200);
            // Declared, expected, boring. Let it through without an alarm.
            if (allowedCommands.some((re) => re.test(cmd))) {
                return original.apply(cp, args);
            }
            // The stack is the valuable part: it names the file and line that tried,
            // which is how you find an implant rather than merely knowing it exists.
            const trace = (new Error().stack || '')
                .split('\n').slice(2, 8).map((l) => l.trim()).join(' | ').slice(0, 900);
            raise({
                severity: 'critical',
                kind: 'exec-blocked',
                detail: `child_process.${name}() attempted: ${cmd || '(no command)'}`,
                trace,
            });
            if (enforce) {
                // Throwing beats returning a dummy: a dropper that silently "succeeds"
                // keeps going and may find another route. A hard failure stops it and
                // usually leaves a loud error in its own logs too.
                throw new Error('AIS: process execution is not permitted in this service');
            }
            return original.apply(cp, args);
        };
    }
}
// ─── Layer 2 · file integrity ───────────────────────────────────────────────
function sha256(file) {
    return crypto_1.default.createHash('sha256').update(fs_1.default.readFileSync(file)).digest('hex');
}
/**
 * Seal the manifest with an HMAC.
 *
 * This does not stop a root-level attacker — they hold the key too. It stops
 * the much commoner case: a compromise with file-write access but no ability to
 * read .env, which can no longer quietly rewrite the baseline to bless its own
 * implant. Tamper-evidence, not tamper-proofing, and worth being clear about.
 */
function sealBaseline(files) {
    return crypto_1.default.createHmac('sha256', MAC_KEY)
        .update(JSON.stringify(Object.keys(files).sort().map((k) => k + ':' + files[k])))
        .digest('hex');
}
function walk(dir, out) {
    let entries;
    try {
        entries = fs_1.default.readdirSync(dir, { withFileTypes: true });
    }
    catch {
        return;
    }
    for (const e of entries) {
        const full = path_1.default.join(dir, e.name);
        const rel = path_1.default.relative(ROOT, full).split(path_1.default.sep).join('/');
        if (SKIP_DIR.test(rel))
            continue;
        if (e.isDirectory())
            walk(full, out);
        else if (e.isFile() && !SKIP_FILE.test(rel))
            out.push(rel);
    }
}
function currentFiles() {
    const out = [];
    for (const d of WATCH_DIRS)
        walk(path_1.default.join(ROOT, d), out);
    for (const f of WATCH_ROOT_FILES) {
        const full = path_1.default.join(ROOT, f);
        if (fs_1.default.existsSync(full))
            out.push(f);
    }
    return out.sort();
}
/** Record the current state as known-good. Called after a legitimate deploy. */
function rebaseline(reason = 'manual') {
    servedCache.clear();
    servedAlerted.clear();
    const files = {};
    for (const rel of currentFiles()) {
        try {
            files[rel] = sha256(path_1.default.join(ROOT, rel));
        }
        catch { /* vanished mid-walk */ }
    }
    baseline = { createdAt: Date.now(), files, mac: sealBaseline(files) };
    try {
        fs_1.default.writeFileSync(BASELINE_FILE, JSON.stringify(baseline, null, 2), { mode: 0o600 });
    }
    catch (e) {
        console.error('AIS: could not write baseline', e);
    }
    raise({
        severity: 'info',
        kind: 'baseline',
        detail: `baseline set from ${Object.keys(files).length} files (${reason})`,
    });
    return { files: Object.keys(files).length };
}
function loadBaseline() {
    try {
        const b = JSON.parse(fs_1.default.readFileSync(BASELINE_FILE, 'utf8'));
        if (!b || typeof b !== 'object' || !b.files)
            return;
        if (b.mac !== sealBaseline(b.files)) {
            raise({
                severity: 'critical',
                kind: 'signature',
                detail: 'baseline HMAC mismatch — the integrity manifest itself was edited',
            });
            return; // refuse to trust it
        }
        baseline = b;
    }
    catch { /* none yet — first run establishes one */ }
}
/** Scan for anything added, changed or removed since the baseline. */
function scan() {
    if (!baseline)
        return { added: 0, changed: 0, removed: 0, checked: 0 };
    const now = currentFiles();
    const seen = new Set();
    let added = 0, changed = 0, removed = 0;
    for (const rel of now) {
        seen.add(rel);
        let hash = '';
        try {
            hash = sha256(path_1.default.join(ROOT, rel));
        }
        catch {
            continue;
        }
        const known = baseline.files[rel];
        if (!known) {
            added++;
            const ev = raise({
                severity: 'critical',
                kind: 'file-added',
                detail: 'a file that we never shipped appeared in the app tree',
                file: rel,
            });
            inspect(rel, ev);
        }
        else if (known !== hash) {
            changed++;
            const ev = raise({
                severity: 'critical',
                kind: 'file-changed',
                detail: 'a shipped file was modified outside a deploy',
                file: rel,
            });
            inspect(rel, ev);
        }
    }
    for (const rel of Object.keys(baseline.files)) {
        if (!seen.has(rel)) {
            removed++;
            raise({ severity: 'high', kind: 'file-removed', detail: 'a shipped file is missing', file: rel });
        }
    }
    return { added, changed, removed, checked: now.length };
}
// ─── Layer 2b · refuse to serve tampered web code ───────────────────────────
//
// The scan above notices a changed file within five minutes and raises an
// alarm. For most files that is enough. For the code this server hands to
// BROWSERS it is not: the worst attack on an end-to-end messenger is not a
// break-in, it is a modified e2e3.js served to every visitor, quietly sending
// their keys somewhere. An alarm five minutes later is four minutes fifty
// seconds of users already compromised.
//
// So web code is verified at the moment it is served, against the HMAC-sealed
// baseline, and a file that does not match is not served at all — the browser
// gets a 503 and the client fails closed. The page's Subresource Integrity
// cannot do this job: those hashes are computed from whatever is on disk at
// serve time, so they would faithfully vouch for a tampered file.
//
// A deploy rewrites these files on purpose, file by file, before the restart
// that re-baselines. deploy_fix.js opens a short window for that by dropping a
// marker in data/; the restart closes it, and the window expires on its own
// regardless, so a forgotten marker cannot leave enforcement off.
const SERVED_CODE = /^public\/(web|dev|sdk)\/.*\.(js|mjs|html|css|svg|wasm|json)$/i;
const DEPLOY_MARKER = 'ais-deploying';
const DEPLOY_WINDOW_MS = 10 * 60 * 1000;
const servedCache = new Map();
const servedAlerted = new Set();
function deploying() {
    try {
        const st = fs_1.default.statSync(path_1.default.join(DATA_DIR, DEPLOY_MARKER));
        return Date.now() - st.mtimeMs < DEPLOY_WINDOW_MS;
    }
    catch {
        return false;
    }
}
/**
 * May this file be served to a browser?
 *
 * true for anything that isn't web code, and for web code whose bytes match
 * the baseline. false — with a critical event — for web code that changed
 * since the deploy, or that was never deployed at all.
 *
 * With no trustworthy baseline (first boot, or a manifest whose HMAC failed,
 * which has already raised its own critical event) this fails OPEN: refusing
 * every file would take the whole site down on a corrupted manifest, which is
 * a denial of service any disk error could trigger.
 */
function verifyServed(abs) {
    if (!baseline)
        return true;
    const rel = path_1.default.relative(ROOT, abs).split(path_1.default.sep).join('/');
    if (rel.startsWith('..') || !SERVED_CODE.test(rel))
        return true;
    let st;
    try {
        st = fs_1.default.statSync(abs);
    }
    catch {
        return true;
    } // missing: let static 404 it
    if (!st.isFile())
        return true;
    const hit = servedCache.get(abs);
    let ok;
    if (hit && hit.size === st.size && hit.mtimeMs === st.mtimeMs) {
        ok = hit.ok;
    }
    else {
        let hash = '';
        try {
            hash = sha256(abs);
        }
        catch {
            return true;
        }
        const known = baseline.files[rel];
        ok = !!known && known === hash;
        servedCache.set(abs, { size: st.size, mtimeMs: st.mtimeMs, ok });
        if (!ok && !deploying() && !servedAlerted.has(rel)) {
            servedAlerted.add(rel);
            raise({
                severity: 'critical',
                kind: known ? 'file-changed' : 'file-added',
                detail: (known
                    ? 'web code no longer matches what was deployed'
                    : 'web code that was never deployed was requested') +
                    ' — withheld from browsers until a deploy re-baselines it',
                file: rel,
            });
        }
    }
    if (ok) {
        servedAlerted.delete(rel);
        return true;
    }
    return deploying();
}
// ─── Layer 3 · signatures ───────────────────────────────────────────────────
/**
 * Files whose whole purpose is to CONTAIN attack patterns.
 *
 * AIS quarantined itself the first time it scanned a deploy: its own signature
 * list names `xmrig|minerd|cryptonight`, so the "crypto miner config" pattern
 * matched the file that defines it, and the module got moved out of the app
 * tree. The server would have crashlooped on the next restart for want of the
 * very thing protecting it.
 *
 * Any scanner that reads its own rule file needs this exemption; the mistake is
 * classic enough that antivirus vendors have shipped it too. Narrow on purpose:
 * one file, matched at the end of the path, not a directory-wide pass.
 */
const SELF = /(^|\/)(ais)\.(ts|js)$/;
/** Read a suspect file and look for known-bad content. */
function inspect(rel, parent) {
    if (SELF.test(rel))
        return;
    const full = path_1.default.join(ROOT, rel);
    let text = '';
    try {
        const st = fs_1.default.statSync(full);
        if (st.size > MAX_SCAN_BYTES)
            return;
        text = fs_1.default.readFileSync(full, 'utf8');
    }
    catch {
        return;
    }
    for (const sig of SIGNATURES) {
        if (!sig.re.test(text))
            continue;
        const ev = raise({
            severity: 'critical',
            kind: 'signature',
            detail: `matches "${sig.name}"`,
            file: rel,
        });
        // A file that is both unexpected AND matches a payload signature is not
        // ambiguous. Take it out of the serving path, but keep it for analysis.
        const moved = quarantine(rel);
        if (moved) {
            ev.quarantined = moved;
            parent.quarantined = moved;
            persistEvents();
        }
        return;
    }
}
/**
 * Move a file out of reach. Never delete — evidence matters, and a false
 * positive must be recoverable.
 */
function quarantine(rel) {
    try {
        fs_1.default.mkdirSync(QUARANTINE_DIR, { recursive: true, mode: 0o700 });
        const safe = rel.replace(/[^A-Za-z0-9._-]/g, '_');
        const dest = path_1.default.join(QUARANTINE_DIR, `${Date.now()}_${safe}`);
        fs_1.default.renameSync(path_1.default.join(ROOT, rel), dest);
        fs_1.default.chmodSync(dest, 0o600);
        return dest;
    }
    catch {
        return null;
    }
}
// ─── Public surface ─────────────────────────────────────────────────────────
/**
 * Scan a buffer BEFORE it is written to disk.
 *
 * This is the layer that reaches the parts of the product a file-integrity scan
 * never sees: every avatar, attachment, voice note and mini-app bundle a user
 * uploads. Integrity scanning asks "did our files change?" — this asks "should
 * we accept this one at all?", which is the question at the moment of upload.
 *
 * Two checks, both cheap enough to run inline on the request path:
 *
 *   • Content signatures — the same patterns the integrity scanner uses.
 *   • Type/extension disagreement — a .png whose bytes begin with a script or
 *     an ELF header is not a picture that happens to be mislabelled. That is
 *     the shape of a polyglot upload, and it is the classic route to getting a
 *     payload past a naive filter.
 *
 * @returns null to accept, or a reason string to refuse.
 */
function inspectUpload(buf, filename, mime) {
    try {
        const name = String(filename || '').toLowerCase();
        // A file claiming to be media must actually look like it. Magic bytes are
        // checked rather than trusted extensions, because the extension is the part
        // an attacker controls for free.
        const head = buf.subarray(0, 512);
        const asText = head.toString('latin1');
        const claimsMedia = /\.(png|jpe?g|gif|webp|bmp|heic|mp4|mov|webm|m4a|mp3|ogg|opus|wav|pdf)$/.test(name) ||
            /^(image|video|audio)\//.test(String(mime || ''));
        if (claimsMedia) {
            const looksExecutable = asText.startsWith('\x7fELF') || // linux binary
                asText.startsWith('MZ') || // windows binary
                /^#!\s*\/(bin|usr)\//.test(asText) || // shebang script
                /<\?php/i.test(asText) || // php in a "picture"
                /<script[\s>]/i.test(asText); // html/js in a "picture"
            if (looksExecutable) {
                raise({
                    severity: 'critical',
                    kind: 'signature',
                    detail: 'upload refused — declared as media but the bytes are executable content',
                    file: name,
                });
                return 'This file does not match the type it claims to be.';
            }
        }
        // Only text-ish payloads are worth pattern-scanning; a real JPEG matching a
        // shell-script regex by coincidence is noise, not signal.
        const printable = asText.replace(/[^ -~\s]/g, '').length;
        if (printable > head.length * 0.7) {
            const text = buf.subarray(0, MAX_SCAN_BYTES).toString('utf8');
            for (const sig of SIGNATURES) {
                if (!sig.re.test(text))
                    continue;
                raise({
                    severity: 'critical',
                    kind: 'signature',
                    detail: `upload refused — content matches "${sig.name}"`,
                    file: name,
                });
                return 'This file was refused by security scanning.';
            }
        }
    }
    catch { /* never let the scanner break an upload path */ }
    return null;
}
/**
 * Accept the current tree as the new known-good state.
 *
 * Called right after a legitimate deploy. Without it, every deploy looks
 * exactly like tampering — which is worse than useless, because a monitor that
 * cries wolf on every release is one you learn to ignore, and then it is not
 * watching anything at all.
 */
function acceptDeploy() {
    return rebaseline('deploy');
}
// ─── Layer 4 · the crypto sentinel ──────────────────────────────────────────
//
// Watching the encryption itself, from the one vantage point that can see every
// conversation's METADATA without being able to read any of it.
//
// The server cannot decrypt a message — that is the whole point of the design —
// but it can see the SHAPE of one, and the shape is where these attacks show
// up. Three things it can check that no client can:
//
//   • Key substitution. Someone re-registering an existing deviceId under a new
//     public key is trying to become that device. Registration already refuses
//     it; this makes the refusal audible instead of a silent 409.
//
//   • Key injection. An envelope carries a wrap-map: one copy of the message
//     key per recipient device. If it names a device that is on NOBODY's
//     account, someone has added a reader. That is the classic ghost-participant
//     attack, and comparing the map against the real device lists is the only
//     place it is detectable.
//
//   • Downgrade. A pair that has been exchanging ciphertext suddenly sending
//     plaintext means either a tampered client or a stripped envelope. Either
//     way the user believes they are encrypted and are not.
//
// None of this requires reading anyone's messages, and none of it weakens the
// guarantee: an envelope's wrap-map is addressing, not content.
/** Pairs known to have exchanged real ciphertext, for downgrade detection. */
const e2ePairs = new Set();
/** Don't re-alarm on the same finding every few seconds. */
const cryptoCooldown = new Map();
const CRYPTO_COOLDOWN_MS = 60_000;
function cryptoThrottled(key) {
    const now = Date.now();
    const last = cryptoCooldown.get(key) || 0;
    if (now - last < CRYPTO_COOLDOWN_MS)
        return true;
    cryptoCooldown.set(key, now);
    if (cryptoCooldown.size > 500)
        cryptoCooldown.clear();
    return false;
}
/**
 * A device replaced its own E2E3 identity, proven by its device key.
 *
 * Not an attack — this is what clearing browser storage looks like — but every
 * peer's safety number for that device changes, and a steady trickle of these
 * on one account is exactly what a slow-motion takeover would look like. So it
 * is written down at `high`, not waved through silently.
 */
function reportIdentityRotation(user, deviceId) {
    if (cryptoThrottled('rot:' + user + ':' + deviceId))
        return;
    raise({
        severity: 'high',
        kind: 'crypto',
        detail: `E2E3 identity rotated on device ${deviceId.slice(0, 16)} — proven by the device key; peers' safety numbers change`,
        user,
    });
}
/** Someone tried to re-register an existing deviceId under a different key. */
function reportKeySubstitution(user, deviceId) {
    if (cryptoThrottled('sub:' + user + ':' + deviceId))
        return;
    raise({
        severity: 'critical',
        kind: 'crypto',
        detail: `key substitution refused — an existing device id was re-registered under a different public key (device ${deviceId.slice(0, 16)})`,
        user,
    });
}
/**
 * Check an outgoing envelope.
 *
 * @param text        the raw message body, encrypted or not
 * @param sender      lowercase username
 * @param recipient   lowercase username
 * @param knownDevices every device id legitimately belonging to either party
 */
function inspectEnvelope(text, sender, recipient, knownDevices, 
/** Devices belonging to the SENDER only, for checking E2E3's `from`. */
senderDevices) {
    try {
        const pair = sender < recipient ? sender + '|' + recipient : recipient + '|' + sender;
        const isE2E2 = text.startsWith('[E2E2]');
        const isE2E3 = text.startsWith('[E2E3]');
        if (!isE2E2 && !isE2E3) {
            // Downgrade: this pair has used ciphertext before, and now hasn't.
            if (e2ePairs.has(pair) && text.trim().length > 0) {
                if (cryptoThrottled('down:' + pair))
                    return;
                raise({
                    severity: 'critical',
                    kind: 'crypto',
                    detail: `encryption downgrade — ${sender} sent plaintext to ${recipient} on a conversation that was previously encrypted`,
                    user: sender,
                });
            }
            return;
        }
        e2ePairs.add(pair);
        // Who is this envelope addressed to? Addressing only — never content.
        let recipients = [];
        let fromDevice = null;
        if (isE2E2) {
            // [E2E2]<ct>|<iv>|<wrapMap>
            const parts = text.slice(6).split('|');
            if (parts.length < 3)
                return;
            try {
                recipients = Object.keys(JSON.parse(Buffer.from(parts[2], 'base64').toString('utf8')) || {});
            }
            catch {
                return;
            }
        }
        else {
            // [E2E3]<meta>|<body>|<iv>   meta = { v, from, to: { deviceId: ... } }
            const parts = text.slice(6).split('|');
            if (parts.length !== 3)
                return;
            try {
                const meta = JSON.parse(Buffer.from(parts[0], 'base64').toString('utf8'));
                recipients = meta && meta.to ? Object.keys(meta.to) : [];
                fromDevice = meta && typeof meta.from === 'string' ? meta.from : null;
            }
            catch {
                return;
            }
        }
        for (const devId of recipients) {
            if (knownDevices.has(devId))
                continue;
            if (cryptoThrottled('inj:' + pair + ':' + devId))
                continue;
            raise({
                severity: 'critical',
                kind: 'crypto',
                detail: `possible key injection — an envelope from ${sender} to ${recipient} is addressed to device ${devId.slice(0, 16)}, which belongs to neither account`,
                user: sender,
            });
        }
        // E2E3 names the sending device. It must be one the sender actually owns:
        // a message claiming to come from someone else's device is either a forgery
        // or a client that has lost track of its own identity.
        if (isE2E3 && fromDevice && senderDevices && !senderDevices.has(fromDevice)) {
            if (!cryptoThrottled('from:' + sender + ':' + fromDevice)) {
                raise({
                    severity: 'critical',
                    kind: 'crypto',
                    detail: `sender device mismatch — ${sender}'s message claims to come from device ${fromDevice.slice(0, 16)}, which is not on their account`,
                    user: sender,
                });
            }
        }
    }
    catch { /* a monitor must never break message delivery */ }
}
function getEvents() { return events.slice().reverse(); }
function status() {
    return {
        enforcing: enforce,
        baselineAt: baseline?.createdAt || null,
        baselineFiles: baseline ? Object.keys(baseline.files).length : 0,
        events: events.length,
        critical: events.filter((e) => e.severity === 'critical').length,
        lastEventAt: events.length ? events[events.length - 1].at : null,
    };
}
/**
 * AIS keeps its OWN key rather than borrowing one.
 *
 * It arms before almost anything else in the process, so depending on another
 * subsystem's key material would mean either initialising later — losing the
 * earliest window, which is exactly when a boot-time implant would run — or
 * reordering unrelated startup code around a security tool. Neither is worth
 * it for one HMAC secret.
 */
function keyFor(dataDir) {
    const f = path_1.default.join(dataDir, 'ais.key');
    try {
        return fs_1.default.readFileSync(f, 'utf8').trim();
    }
    catch { /* generate below */ }
    const k = crypto_1.default.randomBytes(32).toString('hex');
    try {
        fs_1.default.mkdirSync(dataDir, { recursive: true });
        fs_1.default.writeFileSync(f, k, { mode: 0o600 });
    }
    catch { /* in-memory only this boot; the baseline just re-seals next start */ }
    return k;
}
function start(opts) {
    ROOT = opts.root;
    DATA_DIR = opts.dataDir;
    EVENTS_FILE = path_1.default.join(opts.dataDir, 'ais-events.json');
    BASELINE_FILE = path_1.default.join(opts.dataDir, 'ais-baseline.json');
    QUARANTINE_DIR = path_1.default.join(opts.dataDir, 'ais-quarantine');
    MAC_KEY = crypto_1.default.createHash('sha256').update(keyFor(opts.dataDir)).digest();
    enforce = opts.enforce !== false;
    allowedCommands = opts.allowCommands || [];
    notify = opts.onEvent || null;
    try {
        const raw = JSON.parse(fs_1.default.readFileSync(EVENTS_FILE, 'utf8'));
        if (Array.isArray(raw))
            events = raw;
    }
    catch { /* first run */ }
    // Layer 1 goes in first and synchronously: from this line on, nothing in this
    // process can start a program without us hearing about it.
    installExecutionGuard();
    const wantScan = opts.scanFiles !== false;
    if (wantScan) {
        loadBaseline();
        if (!baseline)
            rebaseline('first run');
        // A deploy ends with this restart, so the deploy window it opened closes
        // here — from now on a served file that drifts from the baseline is held.
        try {
            fs_1.default.unlinkSync(path_1.default.join(opts.dataDir, DEPLOY_MARKER));
        }
        catch { /* none open */ }
        // Stagger the first scan past boot so startup I/O isn't competing with it.
        setTimeout(() => { try {
            scan();
        }
        catch { /* keep serving */ } }, 30_000).unref();
        setInterval(() => { try {
            scan();
        }
        catch { /* keep serving */ } }, SCAN_INTERVAL_MS).unref();
    }
    console.log(`[AIS] armed — ${enforce ? 'ENFORCING' : 'monitor only'}` +
        (wantScan ? `, ${baseline ? Object.keys(baseline.files).length : 0} files baselined`
            : ', execution guard only'));
}
