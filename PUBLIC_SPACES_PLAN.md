# Public Groups & Channels — Design Plan

Status: **proposal / not built**. Decisions locked: public spaces are **NOT E2E** (server-stored
plaintext, Telegram-style); private 1:1 + small private groups stay E2E. **Web-first**; Android/iOS
follow later. Build order: **public groups → channels**.

---

## 1. Concepts

Four conversation kinds. The first two exist today; the last two are new.

| kind        | encrypted | who posts            | discovery        | scale        |
|-------------|-----------|----------------------|------------------|--------------|
| `dm`        | E2E       | both                 | private          | 2            |
| `group`     | E2E       | all members          | private (invite) | small        |
| `pubgroup`  | **plaintext** | all members      | public + link    | medium–large |
| `channel`   | **plaintext** | owner/admins only| public + link    | large        |

Key rule: **`encrypted: false` ⟺ public/server-stored.** A space never silently switches modes — a
group is created as one kind and stays that kind (converting E2E→plaintext would leak old ciphertext
semantics and is out of scope).

---

## 2. Data model

### 2.1 Space object (extends today's chat/group object in `chats.json`)
Reuse the existing `chats` array; add fields. New fields are additive so existing chats keep working.

```ts
{
  id: string,
  kind: 'dm' | 'group' | 'pubgroup' | 'channel',   // NEW (default derived: isGroup?‘group’:‘dm’)
  isGroup: boolean,            // keep for back-compat (true for group/pubgroup/channel)
  encrypted: boolean,          // NEW — false for pubgroup/channel
  visibility: 'private' | 'public',  // NEW
  handle: string | null,       // NEW — unique public address (e.g. "alline_devs"); null = unlisted
  name: string,
  avatar: string | null,
  banner: string | null,       // NEW — public spaces get a profile page like users
  description: string,         // already exists on groups
  creator: string,             // owner (lowercased username)
  admins: string[],            // NEW — usernames with post/manage rights (owner implicitly admin)
  memberCount: number,         // NEW — denormalized count (don’t walk membership store per list)
  bannedUsers: string[],       // NEW
  joinPolicy: 'open' | 'approval',  // NEW — open = instant join; approval = owner approves
  postPolicy: 'all' | 'admins',     // NEW — channels = 'admins'; pubgroup default 'all'
  slowModeSec: number,         // NEW (0 = off) — basic anti-spam for big rooms
  createdAt: string,
  mutedBy: string[],           // exists
  // participants[] is NOT used for public spaces (see membership store)
}
```

### 2.2 Membership store — NEW `memberships.json`
Private groups keep their inline `participants[]` (small). Public spaces can have thousands of
members, so membership moves to its own store, keyed by space:

```ts
// Map<spaceId, Map<usernameLc, { role: 'owner'|'admin'|'member', joinedAt, status: 'active'|'pending'|'banned' }>>
```
Rationale: avoids rewriting a giant `participants[]` array (and the whole chats.json) on every
join/leave; lets us page members. For MVP this can be an in-memory Map mirrored to JSON; flagged as
the first thing to move to a real DB if a space gets large (see §9).

### 2.3 Message object (plaintext path)
Public-space messages reuse `messages.json` with the existing shape, but:
- `text` is **raw plaintext** (no `[E2E2]…` envelope).
- add `encrypted: false` so clients know to skip decryption.
- `chatId` = space id (same as groups today).
- **No `readBy[]` and no `reactions{}` for channels** (they explode at scale) — pubgroups MAY keep
  reactions but not per-member read receipts.

```ts
{ id, chatId, sender, senderRole?, text /*plain*/, encrypted: false, timestamp, replyTo*?, isEdited?, isDeleted? }
```

---

## 3. Roles & permission matrix

| action                | member | admin | owner |
|-----------------------|:------:|:-----:|:-----:|
| read                  | ✓      | ✓     | ✓     |
| post (pubgroup)       | ✓\*    | ✓     | ✓     |
| post (channel)        | ✗      | ✓     | ✓     |
| react (pubgroup)      | ✓      | ✓     | ✓     |
| delete own msg        | ✓      | ✓     | ✓     |
| delete any msg        | ✗      | ✓     | ✓     |
| pin message           | ✗      | ✓     | ✓     |
| add/remove admin      | ✗      | ✗     | ✓     |
| ban/unban, edit space | ✗      | ✓     | ✓     |
| delete space          | ✗      | ✗     | ✓     |

\* unless `postPolicy:'admins'` or member is slow-mode-throttled.

Server enforces every rule (never trust the client); the web UI just hides what you can’t do.

---

## 4. Discovery & the handle namespace

**Decision needed (see §10-A):** I recommend a **unified handle namespace** — a public handle is
unique across *both* users and spaces — so `u.allinechat.com/<handle>` resolves to whichever exists.
This reuses the public-profile infra we already shipped and gives spaces a clean share link.

- **Registry:** `spaces.json` index of public spaces (id, handle, name, avatar, memberCount,
  description, kind) for search/browse. Owner opts in by setting a handle + `visibility:'public'`.
- **Public page:** extend the existing `u.allinechat.com/<handle>` page to render a space card
  (avatar, name, @handle, description, member count, **Join** / **View** button) when the handle is a
  space instead of a user. Same Apache→Node host routing already in place.
- **Search:** `/discover?q=` returns public spaces (name/handle/description match). Distinct from
  `/search` (which stays exact-username, privacy-preserving). Public spaces are opt-in listed, so
  this does **not** violate the “never list the user directory” rule.

---

## 5. HTTP endpoints (all under the existing auth wall unless noted)

```
POST   /spaces                      create {kind, name, handle?, visibility, joinPolicy, postPolicy, description?, avatar?}
PATCH  /spaces/:id                  edit (admin)  {name?, description?, avatar?, banner?, handle?, joinPolicy?, postPolicy?, slowModeSec?}
DELETE /spaces/:id                  delete (owner)
POST   /spaces/:id/join             join (open → active; approval → pending)
POST   /spaces/:id/leave            leave
GET    /spaces/:id/members?cursor=  paged member list (admin sees pending)
POST   /spaces/:id/members/:u/role  set role (owner)   {role:'admin'|'member'}
POST   /spaces/:id/members/:u/approve | /reject         (admin, approval joins)
POST   /spaces/:id/ban   {user}     ban + remove (admin)
POST   /spaces/:id/unban {user}
POST   /spaces/:id/pin   {messageId}| /unpin            (admin)
GET    /discover?q=&cursor=         search/browse public spaces
GET    /api/space/:handle           PUBLIC (no auth) — public card for the profile page (like /api/u/:username)
GET    /messages?chatId=            reused; returns plaintext for public spaces (already returns raw msgs)
```

`POST /groups` (today) becomes a thin wrapper over `POST /spaces` with `kind:'group'`.

---

## 6. Socket events

Posting reuses the existing `send_message` path with a branch: if the target `chatId` is a public
space, **skip E2E**, store plaintext, fan out to the space room.

```
emit  send_message {chatId, text}          // server checks postPolicy/slowmode/ban, stores plaintext
on    new_message {…, encrypted:false}      // clients skip decryption when encrypted===false
emit  space:join / space:leave  {spaceId}
on    space:member_count {spaceId, count}   // live count for the header
on    space:role_changed {spaceId, user, role}
on    space:banned {spaceId, user}          // kicked user’s client closes the room
on    space:pinned {spaceId, messageId|null}
```

Fan-out: members join socket room `space:<id>` on connect/join; `io.to('space:'+id).emit(...)`.
For very large channels, posting to a room with thousands of sockets is fine in Socket.IO; read
receipts are intentionally omitted so we don’t fan-in N acks per message.

---

## 7. Web client (home.js / styles.css / a new public page)

1. **Decryption branch:** `decodeMessage` / `decryptThread` skip decryption when `m.encrypted === false`
   (treat `text` as plaintext). This is the core client change.
2. **Composer gating:** in a channel, only show the composer to owner/admins; everyone else sees a
   muted/“only admins can post” bar (+ a Mute/Join button).
3. **Header:** show member count + Join/Joined state; admin gear → manage (roles, ban, pin, policies).
4. **Discovery UI:** a “Discover” entry (search + a few public spaces) — opt-in listings only.
5. **Join flow:** open space → see read-only preview (public) → Join → posting unlocked per role.
6. **Public page:** extend `u.allinechat.com/<handle>` to render a space card with a Join/View button
   when the handle is a space.
7. Reactions stay for pubgroups (already built); **disabled for channels**.

---

## 8. Security / abuse

- Server-enforced permission matrix (§3) on every post/manage action.
- `bannedUsers` checked on join + post; banned users can’t rejoin.
- Slow mode (`slowModeSec`) per member for big rooms; existing socket rate-limiter as a backstop.
- Plaintext is explicit: the **Create** dialog must say “Public groups & channels are not end-to-end
  encrypted.” Don’t let users assume E2E.
- Report endpoint (`POST /spaces/:id/report`) — optional, phase 2.
- DMs from strangers met in a public space still go through the existing message-request flow.

---

## 9. Persistence & scale (honest limits)

Today messages/chats are JSON files loaded fully into memory. That’s fine for an MVP and modest
public spaces, but:
- **Membership** moves to `memberships.json` (§2.2) so joins don’t rewrite chats.json.
- A channel with tens of thousands of members/messages will outgrow flat JSON + in-memory arrays.
  When that happens, the first migration target is **memberships + messages → SQLite/Postgres**
  (the access patterns here — paged members, paged messages by chatId — are exactly what an index
  gives you cheaply). Plan keeps the data model DB-friendly so this is a port, not a redesign.
- No per-member read receipts in channels (deliberate, see §2.3).

---

## 10. Open decisions for you

- **A. Handle namespace:** unified (users + spaces share `u.allinechat.com/<handle>`, one global
  uniqueness check) — *recommended* — vs. separate (`/c/<handle>` for spaces). Unified is the better
  UX and reuses shipped infra.
- **B. Who can create public spaces:** anyone, or gated (to limit spam/abuse early)? Recommend
  anyone-can-create-groups, but maybe rate-limit channel creation.
- **C. Default reactions in pubgroups:** on (recommended) or off.
- **D. Phase-1 surface for “discover”:** full search+browse, or just join-by-link for now (simpler,
  ship faster, add browse later).

---

## 11. Phasing

- **Phase 1 — Public groups (web):** `kind:'pubgroup'`, plaintext path, join-by-link, roles
  (owner/admin/member), open/approval join, ban, basic manage UI, plaintext decryption branch.
  Reuses ~80% of existing group code.
- **Phase 2 — Channels (web):** `postPolicy:'admins'`, read-only subscriber UX, pin, member count,
  discovery search, public space page. Builds directly on Phase 1.
- **Phase 3 — Mobile (Android/iOS):** port the plaintext path + roles UI (separate apps; they don’t
  even have reactions yet, so this is the longest pole).
- **Phase 0 (prereq, tiny):** the plaintext message path + `encrypted` flag end-to-end (server store
  + client decode branch). Everything else stacks on this.
