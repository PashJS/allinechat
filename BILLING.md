# Alline Plus — Billing & Subscriptions

One backend service (`server/src/billing.ts`, API prefix **`/billing/v1`**) owns
subscription truth for every platform. Clients never decide entitlement — they
start a purchase, the **server verifies it with the payment provider**, stores
it in `data/subscriptions.json`, and pushes the new state to every signed-in
device over the `plus:status` socket event. `/me` also returns `plus` +
`plusInfo` for cold starts.

| Platform | Provider | Flow |
|---|---|---|
| Web | Paddle Billing | hosted-checkout redirect → webhook → status |
| Windows | Paddle Billing | system browser → poll + socket push |
| Android (Play build) | Google Play Billing | purchase token → server verify + acknowledge |
| Android (direct APK) | Paddle Billing | browser fallback (Play unavailable) → poll + socket push |
| iOS | Apple IAP (StoreKit 2) | signed transaction (JWS) → server verify |
| Any | Promo codes | server-granted time |

**Paddle is the only card processor** — there is deliberately no second one to
keep in sync. Paddle is also **merchant of record**: it collects and remits
sales tax/VAT worldwide, so nothing server-side computes tax.

> **Paddle Billing, not Paddle Classic.** This integration targets Paddle
> Billing (`api.paddle.com`, `pdl_*` API keys, `pri_*` price ids,
> `Paddle-Signature` HMAC webhooks). Confirm before go-live: if your dashboard
> URL is `vendors.paddle.com` and your credentials are a numeric `vendor_id` +
> `vendor_auth_code`, you're on **Classic** and this code will not work — ask
> Paddle to migrate the account, or open a new Billing account.

**Tier scaling:** every record/endpoint carries `tier` (currently `plus`).
Adding "Alline Pro" = new price/product IDs + a new tier string — no schema or
flow changes.

---

## Environment variables (server `.env` — never in clients)

```ini
# ── Paddle Billing (web + windows + android fallback) ──
PADDLE_API_KEY=pdl_live_...          # Paddle → Developer tools → Authentication
PADDLE_WEBHOOK_SECRET=pdl_ntfset_... # Notifications → the destination's secret key
PADDLE_PRICE_PLUS=pri_...            # the $6.99/mo recurring Price id
# PADDLE_ENV=sandbox                 # optional override; inferred from the key prefix
#                                    # (pdl_sdbx_… → sandbox-api.paddle.com)

# ── Google Play (Android) ──
GOOGLE_PLAY_PACKAGE=com.alline.chat
GOOGLE_PLAY_SA_JSON=/root/allinechat-server/google-play-sa.json   # service-account key file
GOOGLE_PLAY_PLUS_PRODUCT=alline_plus_monthly
GOOGLE_RTDN_TOKEN=<random-string>    # shared secret in the Pub/Sub push URL

# ── Apple (iOS) ──
APPLE_BUNDLE_ID=chat.alline.AllineChat     # must match the Xcode bundle id
APPLE_PLUS_PRODUCT=chat.alline.plus.monthly
# APPLE_ROOT_CA_PATH=/path/AppleRootCA-G3.cer   # optional; auto-downloaded from apple.com once

# ── Options ──
PLUS_TRIAL_DAYS=0            # DISPLAY ONLY — every provider configures trials store-side
                             # (Paddle: on the Price; Play: base-plan offer; Apple: intro offer)
PLUS_GRACE_DAYS=3            # grace window for failed payments (Paddle past_due; fallback for stores)
PUBLIC_BASE_URL=https://allinechat.com   # absolute base for checkout return URLs
BILLING_ADMIN_KEY=<random-string>        # X-Admin-Key for POST /billing/v1/promo/create
```

Until a provider's variables are set, its endpoints answer
`503 {error:"billing_unavailable"}` and every client shows its graceful
"coming soon" path — safe to deploy dark.

## Go-live checklists

**Paddle** (unlocks web + Windows + direct-APK Android immediately):
1. Verify your Paddle account (they review the business before live selling —
   start this early; sandbox works meanwhile).
2. Catalog → Products → "Alline Plus" → add a **recurring $6.99/month Price**
   → `PADDLE_PRICE_PLUS`. Trials, if any, go on this Price.
3. Developer tools → Authentication → create an API key → `PADDLE_API_KEY`.
4. Developer tools → Notifications → New destination
   `https://allinechat.com/billing/v1/webhooks/paddle`, **format: Paddle Billing**,
   with events: `subscription.created/activated/updated/trialing/past_due/paused/resumed/canceled`,
   `transaction.completed`, `transaction.payment_failed`, `adjustment.created`
   → copy the destination's secret key to `PADDLE_WEBHOOK_SECRET`.
5. Checkout settings → set the **default payment link** to
   `https://allinechat.com/plus/return` (Paddle requires one before hosted
   checkouts will open).
6. Restart pm2. Test against sandbox first with a `pdl_sdbx_…` key — the server
   auto-targets `sandbox-api.paddle.com` for those, so nothing else changes.

*Discounts:* create them in Paddle → Discounts; the hosted checkout shows a
coupon field automatically (no server flag, unlike Stripe's `allow_promotion_codes`).

**Google Play** (needs the app published on Play):
1. Play Console → Monetize → Subscriptions → create `alline_plus_monthly`
   ($6.99/mo base plan; offers/trials configured here).
2. Cloud project: enable **Google Play Android Developer API**, create a service
   account, download its JSON key → `GOOGLE_PLAY_SA_JSON`; grant it access in
   Play Console → Users & permissions (Financial data + app access).
3. Monetize → Real-time developer notifications: Pub/Sub topic with a **push
   subscription** to `https://allinechat.com/billing/v1/webhooks/google?token=<GOOGLE_RTDN_TOKEN>`.

**Apple** (needs the app in App Store Connect):
1. App Store Connect → In-App Purchases → Auto-Renewable Subscription
   `chat.alline.plus.monthly` at $6.99/mo (group "Alline Plus"; trials/offers here).
2. App Information → App Store Server Notifications **V2** →
   `https://allinechat.com/billing/v1/webhooks/apple` (production + sandbox).
3. Set `APPLE_BUNDLE_ID`. Verification is pure JWS (x5c chain to the pinned
   Apple Root CA-G3) — no shared secret needed.
4. Xcode: add `PlusStore.swift` to the target + the In-App Purchase capability.

---

## API (v1, all JSON)

Public (no session):
- `GET  /billing/v1/config` — providers/price/trial info for paywall UIs.
- `POST /billing/v1/webhooks/paddle` — raw-body HMAC-verified (`Paddle-Signature: ts=…;h1=…` over `ts:body`, 5-min replay window).
- `POST /billing/v1/webhooks/google` — Pub/Sub push; `?token=` gate; body treated as a *poke* (state re-read from the Play API).
- `POST /billing/v1/webhooks/apple` — App Store Server Notifications V2 (signed payload verified).
- `GET  /plus/return?state=success|cancel` — browser landing page after app-platform checkouts.

Authenticated (Bearer token or session cookie + CSRF; rate-limited):
- `GET  /billing/v1/subscription` → `{plus, tier, state, provider, until, willRenew, platform}`
  - `state`: `active | trialing | grace | on_hold | expired | none`
- `POST /billing/v1/paddle/checkout {platform}` → `{url}` (hosted checkout; `custom_data.username` ties the transaction to the account)
- `POST /billing/v1/paddle/portal` → `{url}` (Paddle customer portal: payment method, invoices, cancel)
- `POST /billing/v1/google/verify {purchaseToken, productId}` → status (server verifies with Play API, checks `obfuscatedExternalAccountId` = sha256("alline:"+user), binds the token to the account, **acknowledges** server-side)
- `POST /billing/v1/apple/verify {signedTransaction}` → status (JWS chain→Apple root; bundle/product/`appAccountToken` checks; original-transaction bound to the account)
- `POST /billing/v1/restore {purchaseToken?|signedTransaction?}` → status (store re-verify, else Paddle re-sync)
- `POST /billing/v1/cancel` → Paddle: cancels **at period end** server-side (`effective_from: next_billing_period`); stores: returns the store's manage `url`
- `POST /billing/v1/promo/redeem {code}` → status
- `POST /billing/v1/promo/create {days, code?, maxUses?, expiresAt?, note?}` — header `X-Admin-Key: $BILLING_ADMIN_KEY`

## Security model

- **Never trust the client**: entitlement flips only on webhook/API-verified
  provider state. Checkout redirects and Play/StoreKit client callbacks are
  UI hints only.
- **Webhooks**: Paddle HMAC over the exact raw body (+timestamp tolerance);
  Google push gated by URL token AND re-verified against the Play API; Apple
  payloads are ES256 JWS chained to the pinned Apple Root CA-G3.
- **Idempotency/replay**: processed event ids (`billing-events.json`) are
  skipped; Paddle timestamps outside ±5 min rejected; re-processing converges
  (state is absolute, not incremental).
- **Wrong account / token reuse**: purchases carry an account tag
  (Google `obfuscatedAccountId`, Apple `appAccountToken` — sha256/UUID of the
  username) and each store credential binds to exactly one Alline account →
  `409 wrong_account` otherwise.
- **Double-billing**: starting a new paid subscription while another paid
  provider is active → `409 already_subscribed`.
- **Refunds/chargebacks**: Paddle `adjustment.created` (`refund`/`chargeback`)/
  Apple `REFUND|REVOKE`/Google voids revoke Plus immediately (a Paddle refund
  also cancels the subscription immediately).
- **Expiry sweep**: 6-hourly job re-verifies overdue records with the provider
  before expiring them (a missed webhook can't strand a paying user), then
  removes Plus. **User data and uploaded files are never deleted** — only
  premium features switch off.
- Rate limits: 30/min authed billing, 5/min promo redeem, 240/min webhooks.

## Data (`server/data/`)

- `subscriptions.json` — one record per user: tier, provider, state,
  `currentPeriodEnd`, willRenew, provider ids (customer/subscription/token/
  original-transaction), timestamps. Never secrets.
- `billing-events.json` — processed webhook ids (30-day retention).
- `promo-codes.json` — code, days, maxUses, uses, redeemedBy, expiry.

## Client integration

- **Android** — `PlusBilling.kt` (Billing Library 7, obfuscatedAccountId,
  server acknowledge, pending purchases, restore via `queryPurchasesAsync`) +
  `PlusState` (socket-synced). Subscribe pill on the Alline Plus page runs
  Play → Paddle-browser → coming-soon gracefully.
- **iOS** — `PlusStore.swift` (StoreKit 2: `purchase(options:[.appAccountToken])`,
  `Transaction.updates`, `AppStore.sync()`, unfinished-transaction retry until
  the server answers definitively) + `AllinePlusView` (Settings → Account).
- **Web** — Settings → Account → ALLINE PLUS card (`home.js`): hosted-checkout
  redirect, customer-portal manage, `?plus=success` poll, socket toast.
- **Windows** — Account page card (`main.cpp`): browser checkout + 4s poll
  (5-min cap) + `plus:status` handler; `Api::plus_*` in `core`.
- Server-side feature gates can call `billing.isPlus(username)` (exported from
  `createBilling`) — e.g. future storage-quota bump, paid messages, badges.
