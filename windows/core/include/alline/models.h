// Alline Chat — Windows native core: data models (Phase 1 subset).
#pragma once
#include <string>
#include <vector>

namespace alline {

struct User {
  std::string id;
  std::string username;
  std::string avatar;
};

// Result of /login or /register.
struct AuthResult {
  bool success = false;
  long status = 0;
  std::string token;
  User user;
  std::string error;
  bool banned = false;   // server returned a moderation block (403 {banned})
};

// A row in the conversation list (GET /chats). Mirrors the server's shape.
struct Chat {
  std::string id;
  std::string name;         // peer username (DM) or group name
  std::string displayName;  // peer's editable display name (DM); falls back to name
  std::string lastMessage;
  std::string time;         // display-only HH:MM
  std::string lastTimestamp;// ISO, for sorting
  std::string avatar;       // avatar URL/path ("" = none → initial-letter fallback)
  bool isGroup = false;
  bool isChannel = false;
  std::string status;       // 'pending' | 'accepted'
};

// Presence for a peer (GET /presence).
struct Presence {
  bool online = false;
  std::string lastSeenAt;   // ISO or "" (null)
};

// A single message (GET /messages). DM `text` is an E2E ciphertext blob
// ("[E2E2]..."); group/channel `text` is plaintext.
struct Message {
  std::string id;
  std::string sender;
  std::string recipient;    // empty for group messages
  std::string chatId;       // set for group messages
  std::string text;
  std::string timestamp;
  std::string readAt;       // ISO time the peer read it ("" = unread) — drives the Read receipt
  // Reply context (set when this message quotes another).
  std::string replyToId, replyToSender, replyToText;
  bool isDeleted = false;   // tombstone ("This message was deleted")
  bool isEdited = false;    // shows an "edited" mark
};

}  // namespace alline
