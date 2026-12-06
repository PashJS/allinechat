# @alline/sdk

The official JavaScript/TypeScript client for **Alline APIs** — the backend
pieces most apps end up building twice: authentication, user profiles,
conversations and realtime messaging, file storage, a document database, push
notifications, presence and analytics.

Use it in your own website, mobile app, game, SaaS or backend. It has nothing to
do with Alline Mini Apps, which run *inside* the Alline Chat client — this is the
other direction: Alline as infrastructure for **your** product.

```bash
npm install @alline/sdk
# realtime events (optional, but you almost certainly want it):
npm install socket.io-client
```

Create a project at **[developer.allinechat.com](https://developer.allinechat.com)** to get
your keys.

---

## Quick start

```js
import { Alline } from "@alline/sdk";

const alline = new Alline({
  appId: "app_123",
  publicKey: "alline_pk_..."
});

const chat = await alline.messages.createConversation({
  participants: ["usr_123", "usr_456"]
});

await chat.send("Hello!");

chat.on("message", message => {
  console.log(message);
});
```

## The one rule

You get two keys. They are not interchangeable.

| Key | Where it belongs | What it can do |
|---|---|---|
| `alline_pk_live_…` **publishable** | Browser, mobile app, anywhere your users can see | Acts as **one** user — whoever the user token names. Origin-allowlisted. |
| `alline_sk_live_…` **secret** | Your server, and nowhere else | Full project access. May act as any user. |

**Never put the secret key in client-side code.** If you do, every visitor can
read it and act as any of your users. Three separate things stop this:

1. The SDK **throws in the constructor** if a secret key is used in a browser.
2. The server **rejects** any request that presents a secret key with a browser
   `Origin` or `Referer` header — so patching the SDK doesn't help.
3. The console shows the secret key **exactly once**; it is stored hashed and
   cannot be recovered, only rotated.

If a secret key has already shipped, revoke it in the console. Revocation takes
effect on the very next request.

## Authentication

You already know who your users are. Alline doesn't need to — it needs a token
your client can hold. Mint it on your server, hand it to your client:

```js
// ── your server ──────────────────────────────────────────────
import { Alline } from "@alline/sdk";
const alline = new Alline({ secretKey: process.env.ALLINE_SECRET_KEY });

app.post("/alline-token", async (req, res) => {
  const me = await authenticateHoweverYouAlreadyDo(req);   // your logic
  const { token } = await alline.auth.createToken({
    userId: me.id,                 // your own id; the Alline user is created on first use
    displayName: me.name,
    avatarUrl: me.avatar
  });
  res.json({ token });
});
```

```js
// ── your client ──────────────────────────────────────────────
const alline = new Alline({ publicKey: "alline_pk_live_..." });
const { token } = await fetch("/alline-token").then(r => r.json());
alline.auth.setToken(token);

const me = await alline.auth.me();
```

Tokens last an hour by default (`expiresInSeconds` to change it). For a
prototype or a public demo, anonymous sessions need no backend at all:

```js
await alline.auth.signInAnonymously({ displayName: "Guest" });
```

---

## Services

### `alline.auth`

```js
alline.auth.createToken({ userId, displayName?, avatarUrl?, email?, metadata?, expiresInSeconds? })  // server only
alline.auth.signInAnonymously({ displayName? })
alline.auth.setToken(token)     // adopt a token from your server
alline.auth.me()
alline.auth.signOut()
```

### `alline.users`

```js
alline.users.list({ limit?, q? })     // server only
alline.users.get(id)                  // or "me"
alline.users.me()
alline.users.update(id, { displayName?, avatarUrl?, email?, metadata? })
alline.users.delete(id)               // server only
```

A publishable key may only edit the profile of the user it is acting as.

### `alline.messages`

```js
const chat = await alline.messages.createConversation({ participants: ["usr_…"], name?, metadata? });

await chat.send("Hello!");
await chat.send({ text: "See this", attachments: [{ fileId, url, mime, name }] });

const history = await chat.messages({ limit: 50 });   // oldest first, ready to render
const unsubscribe = chat.on("message", m => render(m));

await alline.messages.edit(messageId, "new text");
await alline.messages.delete(messageId);
await alline.messages.listConversations();
```

The caller is always added to a conversation they create. A conversation of
exactly two people with no name is **deduplicated** — a retry or a double-click
returns the existing thread instead of forking it.

Events: `message`, `message.updated`, `message.deleted`, `typing`, and on the
service itself `conversation.created`.

### `alline.storage`

```js
const file = await alline.storage.upload({
  data: blobOrBufferOrBase64,
  name: "photo.jpg",
  visibility: "public"       // default "private" — owner only
});

file.url          // public files carry an unguessable token: works in <img src>
await alline.storage.list();
await alline.storage.download(file.id);
await alline.storage.delete(file.id);
```

### `alline.database`

A document store, scoped to your project. The default rule is **owner-only**:
a publishable key can read and write only the acting user's own documents.
Open a collection up deliberately in the console (Project → Database rules).

```js
const tasks = alline.database.collection("tasks");

const doc = await tasks.create({ title: "Ship it", done: false });
await tasks.update(doc.id, { done: true });          // merges, doesn't replace
await tasks.list({ where: { done: false }, limit: 20, order: "desc" });
await tasks.delete(doc.id);
```

TypeScript users can type the collection: `alline.database.collection<Task>("tasks")`.

### `alline.notifications`

```js
await alline.notifications.registerDevice({ token: fcmToken, platform: "android" });
alline.notifications.on(n => toast(n.title, n.body));

// server only:
const r = await alline.notifications.send({ to: ["usr_…"], title: "Hi", body: "You have a message" });
r.deliveredRealtime   // reached a connected client
r.offline             // not reached — see r.note
```

Delivery today is over the realtime channel. Recipients who are offline are
reported as `offline` rather than quietly dropped; device tokens are collected
now so native push can be switched on without a code change.

### `alline.presence`

```js
await alline.presence.set("online");            // connecting already does this
await alline.presence.get(["usr_a", "usr_b"]);
alline.presence.on(({ userId, status }) => …);
```

### `alline.analytics`

```js
alline.analytics.track("level_complete", { level: 3 });   // batched over 2s
await alline.analytics.flush();
await alline.analytics.summary(30);                       // server only
```

Analytics never throws into your app — a failed flush is warned, not raised.

---

## Errors

Every failure is an `AllineError` with a stable `type` and `code`:

```js
import { AllineError } from "@alline/sdk";

try {
  await chat.send("hi");
} catch (e) {
  if (e instanceof AllineError && e.type === "rate_limit_error") {
    setTimeout(retry, e.retryAfterSeconds * 1000);
  }
}
```

`type` is one of `authentication_error`, `permission_error`, `invalid_request`,
`not_found`, `rate_limit_error`, `quota_error`, `service_disabled`, `conflict`,
`server_error`, `network_error`.

The SDK retries a rate limit once the server says the window has cleared, and
retries a network blip on reads only — a failed `POST` is never replayed, because
the SDK cannot know whether the server already committed it.

Realtime problems aren't attached to any one call, so they arrive separately:

```js
alline.onError(e => console.error(e.message));   // rejected key, expired token, …
```

Without a handler these are warned to the console. A rejected credential stops
reconnecting rather than retrying forever in silence.

## Rate limits and quotas

Every response carries them, so you can back off before you're cut off:

```
X-RateLimit-Limit / X-RateLimit-Remaining      per minute, per project
X-Quota-Limit     / X-Quota-Remaining          per month, per project
```

## Realtime

Realtime uses Socket.IO. `socket.io-client` is an **optional** peer dependency,
resolved in this order:

1. an installed `socket.io-client` (bundler or Node),
2. a `<script>` tag loaded from the Alline host, in a browser with no bundler,
3. **polling every 3 seconds** if neither is available.

The fallback keeps `on("message")` working rather than silently never firing, and
warns once so you know you're on it. Install `socket.io-client` in production.

Pass `{ realtime: false }` if you only want REST.

## REST

The SDK is a thin wrapper — nothing is SDK-only. Use Alline from any language:

```bash
curl https://allinechat.com/v1/messages/conversations \
  -H "Authorization: Bearer alline_sk_live_..." \
  -H "Content-Type: application/json" \
  -d '{"participants":["usr_123","usr_456"]}'
```

Headers: `Authorization: Bearer <key>` (or `X-Alline-Key`),
`X-Alline-User-Token` to act as a user, and `X-Alline-Act-As: usr_…` to do the
same with a secret key. Full reference at
[developer.allinechat.com/docs](https://developer.allinechat.com/docs/apis/rest).

## Node, browsers, bundlers

ESM and CommonJS builds ship together, with TypeScript declarations. Node 18+
(anything with global `fetch`); on older Node pass one:
`new Alline({ …, fetch: require("node-fetch") })`.

## Licence

MIT
