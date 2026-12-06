// Alline Chat — Windows native core: typed REST API client (Phase 1 subset).
//
// Wraps the backend's JSON endpoints in typed calls. Mirrors what the web
// client (api.js) does: same paths, same request/response shapes, Bearer token.
#pragma once

#include <string>
#include <vector>
#include "alline/models.h"
#include "alline/e2e.h"

namespace alline {

struct DeviceChallenge { bool ok = false; std::string nonce; };
struct DeviceRegisterResult { bool ok = false; std::string status; std::string error; };

// One of the caller's own devices (GET /devices/me).
struct MyDevice {
  std::string deviceId, label, status, fingerprint;
  std::string publicKey, ikSign, ikDh;   // key transparency: what an approver signs
  bool pq = false;
  bool isThisDevice = false;
  std::string revokedBy, revokedLocation;
  long long revokedAt = 0;
};
struct DeviceActionResult { bool ok = false; std::string status; std::string error; };

// Result of POST /groups (create a group or channel).
struct GroupCreateResult {
  bool ok = false;
  std::string id, name, avatar, inviteCode, error;
};

// One member of a group (derived from groupDetail.participants + creator).
struct GroupMember {
  std::string username;      // lowercased
  bool isOwner = false;      // username == group.creator
  bool isMe = false;         // username == the signed-in user
};

// A countdown event pinned on a group.
struct GroupEvent {
  std::string id, title, at; // `at` is epoch-millis (as a string)
};

// Full group detail — the shared shape returned by GET /groups/:id and every
// group mutation endpoint (add/remove member, update, events, settings).
struct GroupDetail {
  bool ok = false;
  std::string id, name, avatar, description, creator, visibility, inviteCode, error;
  std::string eventBanner;   // group-level countdown-banner background image URL ("" = none)
  bool adminOnly = false, requireApproval = false, isChannel = false;
  std::vector<GroupMember> members;
  std::vector<GroupEvent> events;
};

// Aggregate counters for the group/channel info panel (GET /groups/:id/stats).
struct GroupStats {
  bool ok = false;
  std::string id;   // the group this describes (for stale-response matching)
  long long posts = 0, photos = 0, videos = 0, files = 0, links = 0, subscribers = 0;
};

// GET /billing/v1/subscription — server-verified Alline Plus entitlement.
// The client NEVER decides Plus status; it reads this + the 'plus:status'
// socket push (webhook-driven) after checkouts complete in the browser.
struct PlusStatus {
  bool ok = false;         // request reached the server
  bool plus = false;       // entitled right now
  std::string state;       // active | trialing | grace | on_hold | expired | none
  std::string provider;    // paddle | google | apple | promo
  long long until = 0;     // entitlement horizon (ms epoch)
  bool willRenew = false;
};

// GET /calls/config — is the LiveKit SFU (group calling) enabled server-side?
struct CallsConfig { bool ok = false; bool sfu = false; std::string url; };
// POST /calls/token {chatId} — a LiveKit access token to join a group's room.
struct CallToken {
  bool ok = false;
  std::string token, url, room, identity, error;
};

class Api {
 public:
  // base_url like "https://allinechat.com" (no trailing slash).
  explicit Api(std::string base_url);

  // POST /login  { email, password }  ->  { success, token, user } | { error }
  // `email_or_username` accepts email, username, or phone (server resolves).
  AuthResult login(const std::string& email_or_username, const std::string& password);

  // POST /register { username, email, phoneNumber, password }
  AuthResult regist(const std::string& username, const std::string& email,
                    const std::string& phone, const std::string& password);

  // GET /me -> current user (requires a token).
  AuthResult me();

  // GET /search?username= -> exact-username user lookup (for new conversations).
  // Returns success=false if not found.
  AuthResult search_user(const std::string& username);

  // GET /chats?username=<me>  -> the conversation list (most-recent first).
  std::vector<Chat> chats();

  // GET /messages for a 1:1 thread (with `peer`) or a group thread (`chatId`).
  std::vector<Message> messages_with(const std::string& peer);
  std::vector<Message> messages_group(const std::string& chat_id);

  // GET /presence?username= -> online + last-seen for a peer.
  Presence presence(const std::string& peer);

  // ── E2E device registration / key discovery ──
  // POST /devices/challenge -> a fresh nonce to sign.
  DeviceChallenge devices_challenge();
  // POST /devices/register {deviceId, publicKey, label, nonce, signature}.
  DeviceRegisterResult devices_register(const std::string& deviceId, const std::string& publicKey,
                                        const std::string& label, const std::string& nonce,
                                        const std::string& signature);
  // GET /devices/:username -> that user's trusted device public keys.
  std::vector<e2e::Device> devices_of(const std::string& username);
  // GET /devices/me -> all of my devices with status/fingerprint.
  std::vector<MyDevice> devices_me();
  // POST /devices/:id/approve — promote a pending (or unrevoke a revoked) device.
  // ktSig: the approving device's signature for the public key log (see e2e3::approvalSignature).
  DeviceActionResult device_approve(const std::string& deviceId, const std::string& password = {},
                                    const std::string& ktSig = {});
  // POST /devices/:id/revoke — revoke a device (password required for a trusted target).
  DeviceActionResult device_revoke(const std::string& deviceId, const std::string& password = {});

  // ── Alline Plus billing (Paddle via the system browser; the server owns
  //    entitlement — see /billing/v1 in BILLING.md) ──
  PlusStatus plus_status();
  // POST /billing/v1/paddle/checkout {platform:"windows"} → hosted-checkout
  // URL to open in the browser ("" on failure; *err gets the error code,
  // e.g. "billing_unavailable" until Paddle keys are configured).
  std::string plus_checkout(std::string* err = nullptr);
  // POST /billing/v1/paddle/portal → Paddle customer-portal URL (manage/cancel).
  std::string plus_portal_url();
  // POST /billing/v1/restore → provider-agnostic re-sync of this account.
  PlusStatus plus_restore();

  // GET an arbitrary URL (e.g. an avatar). Returns raw bytes ("" on failure).
  std::string fetch_bytes(const std::string& url);

  // Upload raw bytes to an /upload/* endpoint with the given content type.
  // Returns the resulting media URL (e.g. "/images/ab.png"), or "" on failure.
  std::string upload_media(const std::string& endpoint, const std::string& bytes, const std::string& content_type);

  // Send a message through Socket.IO over Engine.IO long-polling (no WebSocket
  // needed). Group/channel text is plaintext; returns true if the event POST
  // was accepted. DMs require E2E encryption (not yet available natively).
  bool send_group_message(const std::string& chat_id, const std::string& text,
                          const std::string& replyToId = {}, const std::string& replyToSender = {},
                          const std::string& replyToText = {});
  // Send a 1:1 message (text should already be the E2E envelope).
  bool send_dm(const std::string& recipient, const std::string& text,
               const std::string& replyToId = {}, const std::string& replyToSender = {},
               const std::string& replyToText = {});
  // Edit / delete one of your own messages (by id).
  bool edit_message(const std::string& message_id, const std::string& text);
  bool delete_message(const std::string& message_id);

  // ── Profile-panel actions ──
  bool set_blocked(const std::string& target, bool blocked);   // POST /block | /unblock
  std::vector<std::string> blocked_users();                    // GET /blocked
  // Which of these media URLs are classified 18+ (server-side NSFW/violence).
  std::vector<std::string> media_flags(const std::vector<std::string>& urls);  // POST /media/flags
  bool leave_group(const std::string& group_id);               // POST /groups/leave

  // ── Group / channel creation ──
  // POST /groups — create a group (is_channel=false) or channel (is_channel=true).
  // `avatar` is an uploaded /images/... path ("" = none). Mirrors the web client.
  GroupCreateResult create_group(const std::string& name, bool is_channel,
                                 const std::string& avatar, const std::string& description,
                                 bool is_public);

  // ── Group management (all return the full, updated GroupDetail) ──
  GroupDetail group_detail(const std::string& group_id);                      // GET /groups/:id
  GroupDetail add_group_members(const std::string& group_id,                  // POST /groups/members/add
                                const std::vector<std::string>& members);
  GroupDetail remove_group_member(const std::string& group_id,               // POST /groups/members/remove
                                  const std::string& member);
  // POST /groups/update — name/avatar apply only when non-empty; description is
  // always sent (pass the current value; "" clears it).
  GroupDetail update_group(const std::string& group_id, const std::string& name,
                           const std::string& description, const std::string& avatar);
  GroupDetail add_group_event(const std::string& group_id,                   // POST /groups/events/add
                              const std::string& title, const std::string& at_millis);
  GroupDetail remove_group_event(const std::string& group_id,                // POST /groups/events/remove
                                 const std::string& event_id);
  // POST /groups/settings — creator only. Sends both flags (server updates each).
  GroupDetail update_group_settings(const std::string& group_id, bool admin_only, bool require_approval);
  // POST /groups/update {groupId, eventBanner} — set the countdown-banner image ("" clears).
  GroupDetail set_event_banner(const std::string& group_id, const std::string& banner_url);
  GroupStats group_stats(const std::string& group_id);                       // GET /groups/:id/stats
  bool set_chat_muted(const std::string& chat_id, bool muted);               // POST /chats/mute

  // ── Group calling (LiveKit SFU) ──
  CallsConfig calls_config();                                                // GET /calls/config
  CallToken   calls_token(const std::string& chat_id);                       // POST /calls/token

  const std::string& token() const { return token_; }

  // ── E2E3 prekeys. Bodies are built by e2e3.cpp (ordered, exact JSON). ──
  bool e2e3_publish(const std::string& json_body);           // POST /devices/prekeys (body has nonce+signature)
  int e2e3_prekey_count();                                   // GET /devices/prekeys/count; -1 on failure
  std::string e2e3_prekey_status();                          // the whole count answer (JSON), or ""
  bool e2e3_rotate(const std::string& json_body);            // POST /devices/prekeys/rotate
  std::string e2e3_bundle(const std::string& username, const std::string& deviceId);  // body, or "" on failure
  void set_token(std::string t) { token_ = std::move(t); }
  const std::string& username() const { return username_; }
  void set_username(std::string u) { username_ = std::move(u); }
  const std::string& base() const { return base_; }

 private:
  // Fire one Socket.IO event (JSON array like ["send_message", {...}]) via a
  // fresh Engine.IO polling handshake+connect.
  bool emit_event(const std::string& event_json_array);

  std::string base_;
  std::string token_;
  std::string username_;
};

}  // namespace alline
