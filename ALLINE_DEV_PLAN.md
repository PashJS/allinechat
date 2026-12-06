# Alline Dev — Product & Architecture Plan

> Status: **spec only, nothing built** (as of 2026-08-10)
> Companion doc to `PUBLIC_SPACES_PLAN.md`.

---

## Part 1 — The product vision (as specified)

Alline Dev is the official **desktop-only** development platform for building, testing,
validating, packaging and publishing **Alline Mini Apps**.

Core philosophy:

> **Developers control the logic. Alline controls the platform.**

Mini Apps must feel like native parts of Alline, not websites embedded in Alline.

### 1.1 Not a VS Code replacement

```
VS Code  →  Alline Dev VS Code Extension  →  Alline Mini App SDK
         →  Alline Dev  →  Build / Validate / Test / Package / Publish
```

VS Code is the coding environment. Alline Dev is the Alline-specific environment
*around* the project. Alline Dev must **not** become: a VS Code clone, a generic web
IDE, a mobile coding app, a generic app builder, an unrestricted browser.

### 1.2 Controlled UI, not arbitrary HTML

Developers never hand-write HTML/CSS and try to make it look like Alline. They
instantiate Alline components:

```js
let button = new AllineButton({ text: "Click me" })
new AllineText("Hello")
new AllineField("Enter your name")
new AllineDropdown("Edit", "Mute", "Delete")
new AllineBackButton()
```

Because Alline owns the implementation, Alline controls: visual consistency,
accessibility, animation, touch behaviour, per-platform behaviour, dark/light theme,
localization, sizing, navigation, security, and **future redesigns** (a Mini App
written today inherits next year's Alline look for free).

Component set (initial target): `AllineButton`, `AllineText`, `AllineField`,
`AllineImage`, `AllineDropdown`, `AllineCard`, `AllineList`, `AllineRow`,
`AllineColumn`, `AllineModal`, `AllineBackButton`.

### 1.3 JavaScript stays JavaScript

No new language. `let`/`const`/`if`/`for`/`while`/functions/classes/arrays/objects/
`async`/`await`/promises all work as normal. The only difference is that a Mini App
receives a **controlled Alline API** instead of unrestricted host access.

```js
let username = await Alline.User.getUsername()
button.onClick(() => { console.log("Clicked") })
```

### 1.4 SDK surface (target)

| Namespace | APIs |
|---|---|
| UI | the `Alline*` component classes above |
| `Alline.User` | `getUsername()`, `getAvatar()`, `getUserId()` |
| `Alline.Storage` | `get()`, `set()`, `remove()` |
| `Alline.Notifications` | `throw()` |
| `Alline.Contacts` | `getList()` — permissioned |
| `Alline.Chat` | future: approved chat interactions |
| `Alline.Media` | future: images, video, audio, camera |
| `Alline.Payments` | `subscribe("pro")` — Alline-run billing |
| Ads | `RenderAllineAds()` |

### 1.5 Permissions

A Mini App never gets unrestricted access. It **declares** permissions; **Alline**
renders the permission prompt (developers can never draw a fake one). Candidate set:
`contacts`, `notifications`, `media`, `camera`, `microphone`, `location`, `storage`,
`chat`. Only expose what is genuinely necessary.

### 1.6 Security model

```
Mini App JavaScript → Alline SDK → Permission / Security Layer
                    → Alline Application → Operating System
```

A Mini App must never reach: the filesystem, native OS APIs, Alline's database,
auth credentials, encryption keys, other Mini Apps, unrestricted network, private
user data, or arbitrary native functionality.

### 1.7 VS Code extension

One of the most important dev tools. Provides: SDK autocomplete, API docs,
TypeScript definitions, inline parameter info, error detection, project templates,
snippets, manifest support, permission hints, SDK version support, build commands,
project detection, Alline Dev integration, optional live preview, Alline AI.

Hovering `Alline.Contacts.getList()` explains it requires the contacts permission.
Even for JS authors, strong `.d.ts` files drive the whole experience.

### 1.8 Alline Dev app surface

Create Mini App · Open Project · Live Preview · Build · Validate · Security Scan ·
Permissions · Assets · Manifest · Package · Publish · Analytics · Developer Account ·
Documentation · AI.

### 1.9 Live Preview

Critical. No repackage-and-upload loop to test a UI change. Preview must behave as
closely as possible to the real Alline client; eventually able to connect to a real
Alline device for platform-specific testing.

### 1.10 Alline AI

Alline publishes an official **`SKILL.md`** so external AIs fully understand the
Alline Dev APIs and UI components.

### 1.11 Publishing

**Every Mini App requires Alline Advice approval before it can reach users. There is
no self-publish path, ever** — not for updates, not for the first-party apps, not
behind a "trusted developer" flag. Automated validation is only the gate that decides
whether a submission is worth a human's time.

Validate before publish: manifest, SDK version, permissions, package structure,
assets, API usage, security, required metadata, app icon, version. Errors must be
*specific*, e.g.:

```
Cannot publish
Your Mini App uses:   Alline.Contacts.getList()
Required permission:  contacts
Add the contacts permission to your manifest.
```

### 1.12 Developer dashboard

Mini Apps, Projects, Published Apps, Users, Downloads, Usage, Revenue, Subscriptions,
Ads, Analytics, API Usage, Permissions, Reviews — so developers never need their own
backend dashboard.

### 1.13 Subscriptions

`await Alline.Payments.subscribe("pro")`. Products configured in the dashboard.
Alline handles processing, renewal, cancellation, receipts, platform billing,
payment security, payouts. The Mini App only asks *"does this user own it?"*.

### 1.14 Ads

`RenderAllineAds()` and nothing more. Developers cannot control placement, force
clicks, inject scripts, build ad profiles, track invasively, or mislead.

### 1.15 Pricing

**Alline Dev — $9.99/month**, includes Alline+ ($6.99/mo) benefits. Positioned as the
complete professional developer plan; Alline+ inclusion is a perk of being a
developer, not the reason to buy.

### 1.16 Desktop-only

No mobile Alline Dev, ever. Serious development needs keyboard, large display, file
management, terminal, IDE, debugging, project management and build tools.

---

## Part 2 — How this actually gets built

### 2.1 The one decision that determines everything: how components render

`new AllineButton()` must produce a real button on Android (Compose), iOS (SwiftUI),
Web (DOM) and Windows (Win32). Implementing every component 4× natively is the entire
cost of this project and would take months before a single Mini App runs.

**Recommendation: the SDK never touches the DOM or any native widget directly.**
It builds an in-memory **UI tree** and emits a **patch stream** over a bridge. The
host decides how to paint it.

```
Mini App JS ──builds──▶ UI tree ──patches──▶ bridge ──▶ host renderer
```

**Decision (2026-08-10): every platform gets a NATIVE renderer.** Android renders with
Jetpack Compose, iOS with SwiftUI, Windows with Win32/XAML, the web with DOM. Alline
is not trying to match Telegram or WhatsApp — a Mini App has to feel like part of
Alline, which means real platform scrolling, real text rendering, real controls and
real animations. A WebView-painted Mini App looks right and *moves* wrong, and that
gap is the whole product.

The developer API does not change at all. `new AllineButton({style:'primary'})` is
identical under every renderer, because the wire carries five ops and semantic props
(`style: 'destructive'`, `gap: 3` in Alline spacing units, `shape: 'circle'`) with
nothing web-specific in it. **A published Mini App runs unmodified on a renderer
written years after it shipped.** That is the entire reason for the indirection.

Cost, stated honestly: 12 components × 4 platforms = 48 implementations that must stay
in lockstep with the registry. That is affordable *only* because §2.4 generates the
per-platform tables from `registry.ts`; hand-maintaining four copies of "which props
does a button have" is what would make it unaffordable.

The DOM renderer stays — it is the web implementation, and the reference the others
are checked against.

**Where the JavaScript runs is a separate question from what paints it.** Phase A
keeps each platform's existing JS sandbox (WebView on Android, JavaScriptCore on iOS,
WebView2 on Windows) with its UI unused — an invisible JS host, the same split React
Native uses. That preserves every guarantee in §2.2 without rebuilding the sandbox.
Phase B can swap in a lighter engine (QuickJS/Hermes) per platform if startup time or
memory demands it; the patch protocol does not care either way.

**Do not** let Mini Apps supply HTML/CSS as an escape hatch, even "temporarily" — that
is the door that can never be closed again, and it is exactly what would force the
WebView to stay forever.

### 2.2 The security boundary is the host, not the SDK

The SDK runs inside the Mini App's own JS context, so it is **ergonomics, not
security**. Anything the SDK checks, a malicious Mini App can patch out.

Isolation:
- Mini App code runs in a locked-down WebView / sandboxed `iframe`
  (`sandbox="allow-scripts"`, no `allow-same-origin`).
- CSP `default-src 'none'` — no network from Mini App code at all. All I/O goes
  through the bridge.
- The only channel out is `postMessage` RPC to the host.
- Two logical channels: **UI patches** (in) and **API calls** (out).

**Every permission is enforced host-side, and again server-side for anything that
touches the account.** The SDK check exists only to give a nice error.

### 2.3 Static permission analysis cannot be the enforcement

`Alline["Cont" + "acts"].getList()` defeats any scanner. So:

- The **manifest declares** permissions.
- The **runtime denies** any undeclared API call, always.
- The publish-time scan is a *helpful warning* that catches honest mistakes, never
  the security control.

The spec's example error message stays exactly as written — it just becomes a lint,
not a gate.

### 2.4 One registry, five outputs

The fastest way to kill this project is drift between the SDK, the docs, the `.d.ts`,
the validator and `SKILL.md`. Prevent it structurally:

```
sdk/api-registry.ts   (single source of truth: every API, its args,
                       its permission, its since-version)
        │
        ├──▶ alline-sdk.d.ts        (VS Code autocomplete)
        ├──▶ host permission table  (runtime enforcement)
        ├──▶ validator API list     (publish checks)
        ├──▶ docs site
        └──▶ SKILL.md               (Alline AI)
```

`SKILL.md` becomes nearly free, which is why it should land early rather than last.

### 2.5 Packaging

`.allineapp` = zip containing `manifest.json`, `bundle.js` (esbuild output), assets,
icon. Developer-signed, Alline-countersigned at publish. Manifest pins the SDK version
so old Mini Apps keep working when the SDK moves.

### 2.6 Alline Dev implementation

Desktop-only but cross-platform (Win/mac/Linux) — so **not** Win32, despite the
existing native Windows client. Electron is the pragmatic pick here because the entire
toolchain (bundler, validator, packager, preview server) is Node/TS and can be shared
verbatim with the CLI; Tauri would give a smaller binary at the cost of duplicating
that plumbing.

Alline Dev is best understood as **a GUI over the CLI**, not a new engine.

### 2.7 Review — the Alline Advice gate

**Hard requirement: nothing ships to users without human approval in Alline Advice.**

Do not build a parallel review system. Alline Advice already is one: `support.json`
holds `SupportThread`s with `type: 'support' | 'appeal' | 'report'`, a status field,
a staff/user message log, an arbitrary `meta` bag, unread flags, and *two* front ends
(the browser admin panel and the Alline Advice Android app) reading the same file.

A Mini App submission is a **fourth thread type**:

```ts
type: 'support' | 'appeal' | 'report' | 'miniapp'
meta: {
  appId, version, sdkVersion,
  permissions: string[],        // declared in the manifest
  bundleHash, bundleSize,
  submittedBy, previousVersion,
  autoChecks: { … }             // validator output, pass/fail per check
}
```

Reviewer replies become developer-facing review feedback through the messaging that
already exists. The thread `status` carries the verdict: `submitted` →
`in_review` → `approved` | `rejected` | `changes_requested`. One inbox, no new UI to
learn, and the operator's phone already receives push for new threads.

Deliberate constraints, following the precedent `advicestaff.ts` set by withholding
appeal approve/reject from the phone app ("a lost phone shouldn't be able to unban
someone"):

- **Approval is admin-panel-only.** The phone app may read submissions, discuss and
  request changes, but cannot publish. A lost phone must not be able to push code to
  every Alline user.
- **Every version is reviewed, not just the first.** Otherwise approval is a one-time
  cost that buys permanent unreviewed write access to users' clients.
- **Any permission change forces a full re-review** and is surfaced prominently in
  the thread — the classic attack is a benign v1 that adds `contacts` in v1.1.
- **Approval binds to the exact bundle hash.** The client refuses to run a bundle
  whose hash isn't the approved one, so the reviewed artifact and the shipped
  artifact cannot diverge.
- **Kill switch:** a server-side revocation list, checked at launch, that can pull an
  approved Mini App instantly without waiting for client updates.

Because review is a hard gate, the review tooling is not a Phase 4 nicety — it is on
the critical path for shipping *any* Mini App at all, and moves up the build order.

### 2.8 Build order

| Phase | Deliverable | Why here |
|---|---|---|
| 0 | SDK core + UI tree + bridge + DOM renderer + Mini App host in the **Android** client. A hand-written hello-world Mini App runs inside Alline. | If a Mini App can't run in Alline, nothing else matters. Alline Dev without a runtime is an IDE for nothing. |
| 1 | `create-alline-app` CLI, local dev server, live preview in a device frame, `.d.ts`, `SKILL.md` | ~90% of developer value at ~10% of the desktop-app cost. Real Mini Apps become buildable here. |
| 2 | Alline Dev desktop app (Electron) — project management, preview, validate, package, publish | Now the GUI has something real to wrap. |
| 3 | VS Code extension | Thin layer over the `.d.ts` that already exists. |
| 4 | Server: registry, upload, versioning, **`miniapp` threads + approval in Alline Advice**, bundle-hash pinning, revocation list, Mini App surface in **Discover** | Distribution — and the review gate is part of it, not after it. Nothing reaches a user before this exists. |
| 5 | Payments, subscriptions, analytics, dashboard | Requires real usage to be meaningful. |
| 6 | Ads | Needs an actual advertiser demand source; renders nothing without one. |

iOS / Windows / Web Mini App hosts slot in alongside Phase 4 — each is "embed the
same renderer + implement the bridge", not a rewrite.

### 2.9 Open questions / risks

1. **Pricing.** $9.99/mo up front on a platform that launches with zero Mini App
   users is a strong filter on indie developers. Every comparable ecosystem
   (Telegram, WeChat, Discord activities) is free to develop on and monetizes via
   revenue share. Worth considering: free SDK/CLI/runtime/extension/publishing, with
   Alline Dev Pro (or higher limits/analytics) as the $9.99 SKU, plus rev share.
   *Decision is the owner's — noting the trade-off, not overriding it.*
2. **Ads + Payments vs. app-store policy.** In-app ads combined with
   `Alline.Payments` inside a third-party Mini App is exactly the surface Apple
   scrutinises. Needs a policy read before Phase 5/6, not after.
3. **Review capacity.** Human approval is a hard requirement (§2.7), which makes
   reviewer throughput the ecosystem's real ceiling — one operator is a bottleneck
   long before the servers are. Mitigations to design in early: make the validator
   catch as much as possible so humans only see plausible submissions; keep a
   diff-only review path for updates that change no permissions; be honest publicly
   about review times rather than letting developers guess.
4. **Storage quotas** per Mini App, tied to the existing 10 GB account quota.
5. **What "connect to a real Alline device" means** — likely the existing QR device
   pairing flow reused to pair Alline Dev with a phone for live preview.
