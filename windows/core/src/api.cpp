#include "alline/api.h"

#include "alline/http.h"
#include <nlohmann/json.hpp>

using json = nlohmann::json;

namespace alline {
namespace {

// Parse a body into json, tolerating empty/garbage (returns null json).
json parse(const std::string& body) {
  return json::parse(body, nullptr, /*allow_exceptions=*/false);
}

std::string str(const json& j, const char* key) {
  if (j.is_object() && j.contains(key) && j[key].is_string()) return j[key].get<std::string>();
  return {};
}
bool boolean(const json& j, const char* key) {
  return j.is_object() && j.contains(key) && j[key].is_boolean() && j[key].get<bool>();
}

// Percent-encode a query-parameter value (RFC 3986 unreserved stay literal).
std::string url_encode(const std::string& s) {
  static const char* hex = "0123456789ABCDEF";
  std::string out;
  for (unsigned char c : s) {
    if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
        (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
      out += (char)c;
    } else {
      out += '%'; out += hex[c >> 4]; out += hex[c & 0xF];
    }
  }
  return out;
}

// Shared shaping for /login and /register (identical response shape).
AuthResult shape_auth(const http::Response& r) {
  AuthResult out;
  out.status = r.status;
  if (!r.network_ok) { out.error = r.error.empty() ? "Network error" : r.error; return out; }
  json j = parse(r.body);
  if (r.ok() && j.is_object() && j.value("success", false)) {
    out.success = true;
    out.token = str(j, "token");
    if (j.contains("user") && j["user"].is_object()) {
      out.user.id = str(j["user"], "id");
      out.user.username = str(j["user"], "username");
      out.user.avatar = str(j["user"], "avatar");
    }
    return out;
  }
  out.banned = j.is_object() && j.value("banned", false);
  out.error = str(j, "error");
  if (out.error.empty()) out.error = "HTTP " + std::to_string(r.status);
  return out;
}

}  // namespace

Api::Api(std::string base_url) : base_(std::move(base_url)) {}

AuthResult Api::login(const std::string& email_or_username, const std::string& password) {
  json body = {{"email", email_or_username}, {"password", password}};
  auto r = http::post_json(base_ + "/login", body.dump());
  auto out = shape_auth(r);
  if (out.success) { token_ = out.token; username_ = out.user.username; }
  return out;
}

AuthResult Api::regist(const std::string& username, const std::string& email,
                       const std::string& phone, const std::string& password) {
  json body = {{"username", username}, {"email", email},
               {"phoneNumber", phone}, {"password", password}};
  auto r = http::post_json(base_ + "/register", body.dump());
  auto out = shape_auth(r);
  if (out.success) { token_ = out.token; username_ = out.user.username; }
  return out;
}

AuthResult Api::me() {
  auto r = http::get(base_ + "/me", token_);
  AuthResult out;
  out.status = r.status;
  if (!r.network_ok) { out.error = r.error; return out; }
  json j = parse(r.body);
  if (r.ok() && j.is_object()) {
    out.success = true;
    out.user.id = str(j, "id");
    out.user.username = str(j, "username");
    out.user.avatar = str(j, "avatar");
  } else {
    out.error = str(j, "error");
    if (out.error.empty()) out.error = "HTTP " + std::to_string(r.status);
  }
  return out;
}

AuthResult Api::search_user(const std::string& username) {
  AuthResult out;
  auto r = http::get(base_ + "/search?username=" + url_encode(username), token_);
  out.status = r.status;
  json j = parse(r.body);
  if (r.ok() && j.is_object() && j.value("success", false) && j.contains("user") && j["user"].is_object()) {
    out.success = true;
    out.user.id = str(j["user"], "id");
    out.user.username = str(j["user"], "username");
    out.user.avatar = str(j["user"], "avatar");
  }
  return out;
}

std::vector<Chat> Api::chats() {
  std::vector<Chat> out;
  if (username_.empty()) return out;
  auto r = http::get(base_ + "/chats?username=" + url_encode(username_), token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  if (!j.is_array()) return out;
  for (const auto& c : j) {
    Chat ch;
    ch.id = str(c, "id");
    ch.name = str(c, "name");
    ch.displayName = str(c, "displayName");
    if (ch.displayName.empty()) ch.displayName = ch.name;
    ch.lastMessage = str(c, "lastMessage");
    ch.time = str(c, "time");
    ch.lastTimestamp = str(c, "lastTimestamp");
    ch.avatar = str(c, "avatar");
    ch.isGroup = boolean(c, "isGroup");
    ch.isChannel = boolean(c, "isChannel");
    ch.status = str(c, "status");
    out.push_back(std::move(ch));
  }
  return out;
}

namespace {
std::vector<Message> parse_messages(const std::string& body) {
  std::vector<Message> out;
  json j = parse(body);
  if (!j.is_array()) return out;
  for (const auto& m : j) {
    Message msg;
    msg.id = str(m, "id");
    msg.sender = str(m, "sender");
    msg.recipient = str(m, "recipient");
    msg.chatId = str(m, "chatId");
    msg.text = str(m, "text");
    msg.timestamp = str(m, "timestamp");
    msg.readAt = str(m, "readAt");
    msg.replyToId = str(m, "replyToId");
    msg.replyToSender = str(m, "replyToSender");
    msg.replyToText = str(m, "replyToText");
    msg.isDeleted = boolean(m, "isDeleted");
    msg.isEdited = boolean(m, "isEdited");
    out.push_back(std::move(msg));
  }
  return out;
}
}  // namespace

std::vector<Message> Api::messages_with(const std::string& peer) {
  if (username_.empty()) return {};
  auto r = http::get(base_ + "/messages?user1=" + url_encode(username_) +
                     "&user2=" + url_encode(peer), token_);
  return r.ok() ? parse_messages(r.body) : std::vector<Message>{};
}

std::vector<Message> Api::messages_group(const std::string& chat_id) {
  auto r = http::get(base_ + "/messages?chatId=" + url_encode(chat_id), token_);
  return r.ok() ? parse_messages(r.body) : std::vector<Message>{};
}

Presence Api::presence(const std::string& peer) {
  Presence out;
  auto r = http::get(base_ + "/presence?username=" + url_encode(peer), token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  out.online = boolean(j, "online");
  out.lastSeenAt = str(j, "lastSeenAt");
  return out;
}

std::string Api::fetch_bytes(const std::string& url) {
  auto r = http::get(url, token_);
  return r.ok() ? r.body : std::string{};
}

std::string Api::upload_media(const std::string& endpoint, const std::string& bytes, const std::string& content_type) {
  auto r = http::post_raw(base_ + endpoint, bytes, content_type, token_);
  if (!r.ok()) return {};
  json j = parse(r.body);
  return str(j, "url");
}

DeviceChallenge Api::devices_challenge() {
  DeviceChallenge out;
  auto r = http::post_json(base_ + "/devices/challenge", "{}", token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  out.nonce = str(j, "nonce");
  out.ok = !out.nonce.empty();
  return out;
}

DeviceRegisterResult Api::devices_register(const std::string& deviceId, const std::string& publicKey,
                                           const std::string& label, const std::string& nonce,
                                           const std::string& signature) {
  DeviceRegisterResult out;
  json body = {{"deviceId", deviceId}, {"publicKey", publicKey}, {"label", label},
               {"nonce", nonce}, {"signature", signature}};
  auto r = http::post_json(base_ + "/devices/register", body.dump(), token_);
  json j = parse(r.body);
  if (r.ok()) { out.ok = true; out.status = str(j, "status"); }
  else out.error = str(j, "error");
  return out;
}

std::vector<e2e::Device> Api::devices_of(const std::string& username) {
  std::vector<e2e::Device> out;
  auto r = http::get(base_ + "/devices/" + url_encode(username), token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  if (!j.is_object() || !j.contains("devices") || !j["devices"].is_array()) return out;
  for (const auto& d : j["devices"]) {
    e2e::Device dev; dev.deviceId = str(d, "deviceId"); dev.publicKey = str(d, "publicKey");
    if (d.contains("e2e") && d["e2e"].is_number_integer()) dev.e2e = d["e2e"].get<int>();
    dev.ikDh = str(d, "ikDh"); dev.ikSign = str(d, "ikSign"); dev.pq = boolean(d, "pq");
    if (!dev.deviceId.empty() && !dev.publicKey.empty()) out.push_back(std::move(dev));
  }
  return out;
}

// ── E2E3 prekeys ───────────────────────────────────────────────────────────
bool Api::e2e3_publish(const std::string& json_body) {
  return http::post_json(base_ + "/devices/prekeys", json_body, token_).ok();
}
int Api::e2e3_prekey_count() {
  auto r = http::get(base_ + "/devices/prekeys/count", token_);
  if (!r.ok()) return -1;
  json j = parse(r.body);
  if (!j.is_object() || !j.contains("remaining") || !j["remaining"].is_number_integer()) return -1;
  return j["remaining"].get<int>();
}
std::string Api::e2e3_prekey_status() {
  auto r = http::get(base_ + "/devices/prekeys/count", token_);
  return r.ok() ? r.body : std::string();
}
bool Api::e2e3_rotate(const std::string& json_body) {
  return http::post_json(base_ + "/devices/prekeys/rotate", json_body, token_).ok();
}
std::string Api::e2e3_bundle(const std::string& username, const std::string& deviceId) {
  auto r = http::get(base_ + "/devices/" + url_encode(username) + "/" + url_encode(deviceId) + "/bundle", token_);
  return r.ok() ? r.body : std::string();
}

// ── Alline Plus billing ───────────────────────────────────────────────────────
static PlusStatus parsePlus(const json& j) {
  PlusStatus s;
  if (!j.is_object()) return s;
  s.ok = true;
  s.plus = boolean(j, "plus");
  s.state = str(j, "state");
  s.provider = str(j, "provider");
  if (j.contains("until") && j["until"].is_number()) s.until = j["until"].get<long long>();
  s.willRenew = boolean(j, "willRenew");
  return s;
}

PlusStatus Api::plus_status() {
  auto r = http::get(base_ + "/billing/v1/subscription", token_);
  if (!r.ok()) return {};
  return parsePlus(parse(r.body));
}

std::string Api::plus_checkout(std::string* err) {
  json body; body["platform"] = "windows";
  auto r = http::post_json(base_ + "/billing/v1/paddle/checkout", body.dump(), token_);
  json j = parse(r.body);
  if (r.ok() && j.is_object() && j.contains("url") && j["url"].is_string()) {
    return j["url"].get<std::string>();
  }
  if (err) *err = j.is_object() ? str(j, "error") : std::string();
  return {};
}

std::string Api::plus_portal_url() {
  auto r = http::post_json(base_ + "/billing/v1/paddle/portal", "{}", token_);
  json j = parse(r.body);
  if (r.ok() && j.is_object() && j.contains("url") && j["url"].is_string()) {
    return j["url"].get<std::string>();
  }
  return {};
}

PlusStatus Api::plus_restore() {
  auto r = http::post_json(base_ + "/billing/v1/restore", "{}", token_);
  if (!r.ok()) return {};
  return parsePlus(parse(r.body));
}

std::vector<MyDevice> Api::devices_me() {
  std::vector<MyDevice> out;
  auto r = http::get(base_ + "/devices/me", token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  if (!j.is_object() || !j.contains("devices") || !j["devices"].is_array()) return out;
  for (const auto& d : j["devices"]) {
    MyDevice m;
    m.deviceId = str(d, "deviceId"); m.label = str(d, "label"); m.status = str(d, "status");
    m.fingerprint = str(d, "fingerprint"); m.isThisDevice = boolean(d, "isThisDevice");
    m.publicKey = str(d, "publicKey"); m.ikSign = str(d, "ikSign"); m.ikDh = str(d, "ikDh"); m.pq = boolean(d, "pq");
    m.revokedBy = str(d, "revokedBy"); m.revokedLocation = str(d, "revokedLocation");
    if (d.contains("revokedAt") && d["revokedAt"].is_number()) m.revokedAt = d["revokedAt"].get<long long>();
    out.push_back(std::move(m));
  }
  return out;
}

namespace {
DeviceActionResult shape_action(const http::Response& r) {
  DeviceActionResult out;
  json j = parse(r.body);
  if (r.ok() && j.value("success", false)) { out.ok = true; out.status = str(j, "status"); }
  else out.error = str(j, "error").empty() ? ("HTTP " + std::to_string(r.status)) : str(j, "error");
  return out;
}
}  // namespace

DeviceActionResult Api::device_approve(const std::string& deviceId, const std::string& password,
                                       const std::string& ktSig) {
  json body = json::object(); if (!password.empty()) body["password"] = password;
  if (!ktSig.empty()) body["ktSig"] = ktSig;
  auto r = http::post_json(base_ + "/devices/" + url_encode(deviceId) + "/approve", body.dump(), token_);
  return shape_action(r);
}
DeviceActionResult Api::device_revoke(const std::string& deviceId, const std::string& password) {
  json body = json::object(); if (!password.empty()) body["password"] = password;
  auto r = http::post_json(base_ + "/devices/" + url_encode(deviceId) + "/revoke", body.dump(), token_);
  return shape_action(r);
}

bool Api::emit_event(const std::string& event_json_array) {
  // 1) Engine.IO handshake (polling). Token rides the query so the server's
  //    io.use() auth middleware accepts the eventual Socket.IO connect.
  const std::string sio = base_ + "/socket.io/?EIO=4&transport=polling";
  auto hs = http::get(sio + "&token=" + url_encode(token_));
  if (!hs.network_ok || hs.body.empty()) return false;
  auto brace = hs.body.find('{');
  if (brace == std::string::npos) return false;
  json h = parse(hs.body.substr(brace));
  std::string sid = str(h, "sid");
  if (sid.empty()) return false;
  const std::string url = sio + "&sid=" + url_encode(sid);
  // 2) Socket.IO CONNECT packet ("40" = EngineIO message + SocketIO connect).
  http::request("POST", url, "40");
  // 3) The event itself ("42" = EngineIO message + SocketIO event).
  auto ev = http::request("POST", url, "42" + event_json_array);
  return ev.ok();
}

namespace {
void addReply(json& data, const std::string& id, const std::string& sender, const std::string& text) {
  if (!id.empty()) data["replyToId"] = id;
  if (!sender.empty()) data["replyToSender"] = sender;
  if (!text.empty()) data["replyToText"] = text;
}
}  // namespace

bool Api::send_group_message(const std::string& chat_id, const std::string& text,
                             const std::string& replyToId, const std::string& replyToSender,
                             const std::string& replyToText) {
  json data = { {"chatId", chat_id}, {"text", text} };
  addReply(data, replyToId, replyToSender, replyToText);
  json arr = json::array(); arr.push_back("send_message"); arr.push_back(data);
  return emit_event(arr.dump());
}

bool Api::send_dm(const std::string& recipient, const std::string& text,
                  const std::string& replyToId, const std::string& replyToSender,
                  const std::string& replyToText) {
  json data = { {"recipient", recipient}, {"text", text} };
  addReply(data, replyToId, replyToSender, replyToText);
  json arr = json::array(); arr.push_back("send_message"); arr.push_back(data);
  return emit_event(arr.dump());
}

bool Api::edit_message(const std::string& message_id, const std::string& text) {
  json data = { {"messageId", message_id}, {"text", text} };
  json arr = json::array(); arr.push_back("edit_message"); arr.push_back(data);
  return emit_event(arr.dump());
}

bool Api::delete_message(const std::string& message_id) {
  json data = { {"messageId", message_id} };
  json arr = json::array(); arr.push_back("delete_message"); arr.push_back(data);
  return emit_event(arr.dump());
}

bool Api::set_blocked(const std::string& target, bool block) {
  json body = { {"targetUsername", target} };
  auto r = http::post_json(base_ + (block ? "/block" : "/unblock"), body.dump(), token_);
  return r.ok();
}

std::vector<std::string> Api::blocked_users() {
  std::vector<std::string> out;
  auto r = http::get(base_ + "/blocked", token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  if (j.is_object() && j.contains("blocked") && j["blocked"].is_array())
    for (const auto& u : j["blocked"]) if (u.is_string()) out.push_back(u.get<std::string>());
  return out;
}

bool Api::leave_group(const std::string& group_id) {
  json body = { {"groupId", group_id} };
  auto r = http::post_json(base_ + "/groups/leave", body.dump(), token_);
  return r.ok();
}

std::vector<std::string> Api::media_flags(const std::vector<std::string>& urls) {
  std::vector<std::string> out;
  if (urls.empty()) return out;
  json body = { {"urls", urls} };
  auto r = http::post_json(base_ + "/media/flags", body.dump(), token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  if (j.is_object() && j.contains("sensitive") && j["sensitive"].is_array())
    for (const auto& u : j["sensitive"]) if (u.is_string()) out.push_back(u.get<std::string>());
  return out;
}

GroupCreateResult Api::create_group(const std::string& name, bool is_channel,
                                    const std::string& avatar, const std::string& description,
                                    bool is_public) {
  GroupCreateResult out;
  json body;
  body["name"] = name;
  body["members"] = json::array();                     // invite-link flow — no upfront members
  body["avatar"] = avatar.empty() ? json(nullptr) : json(avatar);
  body["description"] = description;
  body["visibility"] = is_public ? "public" : "private";
  if (is_channel) body["isChannel"] = true;            // groups omit the key entirely (matches web)
  auto r = http::post_json(base_ + "/groups", body.dump(), token_);
  json j = parse(r.body);
  if (r.ok()) {
    out.ok = true;
    out.id = str(j, "id");
    out.name = str(j, "name");
    out.avatar = str(j, "avatar");
    out.inviteCode = str(j, "inviteCode");
  } else {
    out.error = str(j, "error");
    if (out.error.empty()) out.error = "HTTP " + std::to_string(r.status);
  }
  return out;
}

namespace {
std::string to_lower(std::string s) { for (char& c : s) c = (char)tolower((unsigned char)c); return s; }

// Shape a groupDetail response (GET /groups/:id and every group mutation return it).
GroupDetail shape_group(const http::Response& r, const std::string& me_lc) {
  GroupDetail g;
  json j = parse(r.body);
  if (!r.ok()) {
    g.error = str(j, "error");
    if (g.error.empty()) g.error = "HTTP " + std::to_string(r.status);
    return g;
  }
  if (!j.is_object()) { g.error = "Bad response"; return g; }
  g.ok = true;
  g.id = str(j, "id"); g.name = str(j, "name"); g.avatar = str(j, "avatar");
  g.description = str(j, "description"); g.creator = str(j, "creator");
  g.visibility = str(j, "visibility"); g.inviteCode = str(j, "inviteCode");
  g.eventBanner = str(j, "eventBanner");
  g.adminOnly = boolean(j, "adminOnly"); g.requireApproval = boolean(j, "requireApproval");
  g.isChannel = boolean(j, "isChannel");
  const std::string creatorLc = to_lower(g.creator);
  if (j.contains("participants") && j["participants"].is_array())
    for (const auto& p : j["participants"]) if (p.is_string()) {
      GroupMember m; m.username = p.get<std::string>();
      m.isOwner = (to_lower(m.username) == creatorLc);
      m.isMe = (to_lower(m.username) == me_lc);
      g.members.push_back(std::move(m));
    }
  if (j.contains("events") && j["events"].is_array())
    for (const auto& e : j["events"]) if (e.is_object()) {
      GroupEvent ev; ev.id = str(e, "id"); ev.title = str(e, "title");
      if (e.contains("at")) {
        if (e["at"].is_string()) ev.at = e["at"].get<std::string>();
        else if (e["at"].is_number()) ev.at = std::to_string((long long)e["at"].get<double>());
      }
      g.events.push_back(std::move(ev));
    }
  return g;
}
}  // namespace

GroupDetail Api::group_detail(const std::string& group_id) {
  auto r = http::get(base_ + "/groups/" + url_encode(group_id), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::add_group_members(const std::string& group_id, const std::vector<std::string>& members) {
  json arr = json::array(); for (const auto& m : members) arr.push_back(m);
  json body = { {"groupId", group_id}, {"members", arr} };
  auto r = http::post_json(base_ + "/groups/members/add", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::remove_group_member(const std::string& group_id, const std::string& member) {
  json body = { {"groupId", group_id}, {"member", member} };
  auto r = http::post_json(base_ + "/groups/members/remove", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::update_group(const std::string& group_id, const std::string& name,
                              const std::string& description, const std::string& avatar) {
  json body; body["groupId"] = group_id;
  if (!name.empty()) body["name"] = name;
  body["description"] = description;              // always sent — "" clears it (matches web)
  if (!avatar.empty()) body["avatar"] = avatar;
  auto r = http::post_json(base_ + "/groups/update", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::add_group_event(const std::string& group_id, const std::string& title, const std::string& at_millis) {
  json body = { {"groupId", group_id}, {"title", title}, {"at", at_millis} };
  auto r = http::post_json(base_ + "/groups/events/add", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::remove_group_event(const std::string& group_id, const std::string& event_id) {
  json body = { {"groupId", group_id}, {"eventId", event_id} };
  auto r = http::post_json(base_ + "/groups/events/remove", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::update_group_settings(const std::string& group_id, bool admin_only, bool require_approval) {
  json body = { {"groupId", group_id}, {"adminOnly", admin_only}, {"requireApproval", require_approval} };
  auto r = http::post_json(base_ + "/groups/settings", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupDetail Api::set_event_banner(const std::string& group_id, const std::string& banner_url) {
  json body = { {"groupId", group_id}, {"eventBanner", banner_url} };
  auto r = http::post_json(base_ + "/groups/update", body.dump(), token_);
  return shape_group(r, to_lower(username_));
}

GroupStats Api::group_stats(const std::string& group_id) {
  GroupStats s; s.id = group_id;
  auto r = http::get(base_ + "/groups/" + url_encode(group_id) + "/stats", token_);
  if (!r.ok()) return s;
  json j = parse(r.body);
  if (!j.is_object()) return s;
  auto num = [&](const char* k) -> long long { return j.contains(k) && j[k].is_number() ? (long long)j[k].get<double>() : 0; };
  s.ok = true;
  s.posts = num("posts"); s.photos = num("photos"); s.videos = num("videos");
  s.files = num("files"); s.links = num("links"); s.subscribers = num("subscribers");
  return s;
}

bool Api::set_chat_muted(const std::string& chat_id, bool muted) {
  json body = { {"chatId", chat_id}, {"muted", muted} };
  auto r = http::post_json(base_ + "/chats/mute", body.dump(), token_);
  return r.ok();
}

CallsConfig Api::calls_config() {
  CallsConfig out;
  auto r = http::get(base_ + "/calls/config", token_);
  if (!r.ok()) return out;
  json j = parse(r.body);
  out.ok = true; out.sfu = boolean(j, "sfu"); out.url = str(j, "url");
  return out;
}

CallToken Api::calls_token(const std::string& chat_id) {
  CallToken out;
  json body = { {"chatId", chat_id} };
  auto r = http::post_json(base_ + "/calls/token", body.dump(), token_);
  json j = parse(r.body);
  if (r.ok()) {
    out.ok = true;
    out.token = str(j, "token"); out.url = str(j, "url");
    out.room = str(j, "room"); out.identity = str(j, "identity");
  } else {
    out.error = str(j, "error");
    if (out.error.empty()) out.error = "HTTP " + std::to_string(r.status);
  }
  return out;
}

}  // namespace alline
