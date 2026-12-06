// Alline Chat — Windows native core: realtime Socket.IO client.
//
// A persistent Socket.IO (Engine.IO v4) client over a WebSocket, built on the
// WinHTTP WebSocket API (Windows 8+, ships with the OS — no extra deps). Unlike
// the one-shot polling emit in api.cpp, this maintains a live bidirectional
// connection so the app can RECEIVE server-pushed events (incoming calls,
// WebRTC offers/answers/ICE, presence, …) as well as emit them.
//
// Threading: start() spawns a background thread that owns the connection and
// runs the receive loop; it auto-reconnects with backoff until stop(). Event
// and state callbacks fire on that background thread — marshal to the UI thread
// (PostMessage) inside the handler. emit() is safe to call from any thread.
#pragma once

#include <string>
#include <functional>
#include <thread>
#include <atomic>
#include <mutex>

namespace alline {

class SocketIO {
 public:
  // (event name, JSON-encoded args object as a string). For an event
  //   42["incoming_call",{"sender":"bob","kind":"audio"}]
  // the handler gets ("incoming_call", "{\"sender\":\"bob\",\"kind\":\"audio\"}").
  using EventHandler = std::function<void(const std::string& event, const std::string& dataJson)>;
  using StateHandler = std::function<void(bool connected)>;

  SocketIO();
  ~SocketIO();

  // base_url like "https://allinechat.com". token rides the handshake query so
  // the server's io.use() auth middleware accepts the connection.
  void configure(std::string base_url, std::string token);
  void on_event(EventHandler h) { onEvent_ = std::move(h); }
  void on_state(StateHandler h) { onState_ = std::move(h); }

  // Connect (idempotent). Spawns the background connect/receive/reconnect loop.
  void start();
  // Disconnect and join the background thread.
  void stop();

  // Emit a Socket.IO event. dataJson must be a JSON object string ("{...}").
  // No-op (returns false) if not currently connected.
  bool emit(const std::string& event, const std::string& dataJson);

  bool connected() const { return connected_.load(); }

 private:
  void run();               // background loop: connect → receive → reconnect
  bool connectOnce();       // one attempt; blocks in the receive loop until closed
  void watch();             // liveness watchdog: force-close a silent (zombie) WS
  bool sendFrame(const std::string& frame);  // raw Engine.IO/Socket.IO frame
  void closeSocket();       // tear down the current WS + request handles
  void dispatch(const std::string& msg);     // parse one text message

  std::string base_, token_;
  EventHandler onEvent_;
  StateHandler onState_;

  std::thread thread_;
  std::thread watchdog_;
  std::atomic<bool> running_{false};
  std::atomic<bool> connected_{false};
  std::atomic<unsigned long long> lastRx_{0};  // tick of the last received frame

  std::mutex sendMx_;       // serialize WinHttpWebSocketSend calls
  std::mutex handleMx_;     // guards the handle pointers across threads
  void* session_ = nullptr; // HINTERNET
  void* conn_ = nullptr;    // HINTERNET
  void* request_ = nullptr; // HINTERNET
  void* ws_ = nullptr;      // HINTERNET (web socket)
};

}  // namespace alline
