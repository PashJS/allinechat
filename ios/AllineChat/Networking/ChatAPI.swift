//
//  ChatAPI.swift
//  AllineChat
//
//  Extends NetworkAPI with the chat-related HTTP endpoints. Same paths
//  the Android NetworkModule talks to:
//
//      GET  /chats?username=...               → [ChatPreview]
//      GET  /messages?user1=...&user2=...     → [Message]
//      GET  /users                            → [User]
//      GET  /search?username=...              → AuthResponse (user wrapped)
//      POST /chats/accept    {chatId}         → 200/204
//      POST /chats/delete    {chatId, alsoForPeer}  → 200/204
//
//  Sending and receiving live messages goes through Socket.IO (see
//  SocketClient.swift). Sending also has an HTTP fallback below so the
//  app stays functional even if the socket isn't connected yet.
//

import Foundation

extension NetworkAPI {

    // MARK: - Chat list

    func getChats(username: String, token: String) async -> [ChatPreview] {
        await getJSON(path: "/chats",
                      query: [("username", username)],
                      token: token,
                      defaultValue: [])
    }

    /// Same call, but nil on failure instead of an empty array. Callers that
    /// cache need to tell "the request died" apart from "you have no chats" —
    /// collapsing both to `[]` is what blanks the inbox when offline.
    func getChatsOrNil(username: String, token: String) async -> [ChatPreview]? {
        await getOptionalJSON(path: "/chats", query: [("username", username)], token: token)
    }

    // MARK: - Message history

    func getMessages(user1: String, user2: String, token: String) async -> [Message] {
        await getJSON(path: "/messages",
                      query: [("user1", user1), ("user2", user2)],
                      token: token,
                      defaultValue: [])
    }

    // MARK: - Push tokens

    /// Register this device's FCM token so the server can push us new
    /// messages / calls. Same endpoint + field Android uses (POST
    /// /fcm/register {token}, Bearer-authed → stored under the username).
    func registerFcmToken(_ fcmToken: String, authToken: String) async {
        _ = await postEmpty(path: "/fcm/register", body: ["token": fcmToken], token: authToken)
    }

    /// Drop this token (logout) so the next account on this phone doesn't
    /// inherit our pushes.
    func unregisterFcmToken(_ fcmToken: String, authToken: String) async {
        _ = await postEmpty(path: "/fcm/unregister", body: ["token": fcmToken], token: authToken)
    }

    // MARK: - Presence

    /// One-shot presence fetch on chat open (live updates then arrive via
    /// the `presence_update` socket event). Matches Android's
    /// `getPresenceDetails` → GET /presence?username=...
    func getPresence(username: String, token: String) async -> PresenceResponse {
        await getJSON(
            path: "/presence",
            query: [("username", username)],
            token: token,
            defaultValue: PresenceResponse(username: username)
        )
    }

    // MARK: - Groups

    /// Create a group. Returns the created group as a ChatPreview (isGroup=true,
    /// participants set), or nil on failure (e.g. <2 valid Alline members).
    func createGroup(name: String, members: [String], avatar: String?, token: String,
                     visibility: String? = nil, description: String? = nil,
                     isChannel: Bool = false) async -> ChatPreview? {
        await createSpace(name: name, members: members, avatar: avatar, token: token,
                          visibility: visibility, description: description,
                          isChannel: isChannel).space
    }

    /// Same call, but hands back the server's refusal text too.
    ///
    /// Channels have a per-account cap the server enforces (`channel_limit`),
    /// and "couldn't create it, try again" is the wrong thing to tell someone
    /// who has simply hit that ceiling — retrying will never work.
    func createSpace(
        name: String, members: [String], avatar: String?, token: String,
        visibility: String? = nil, description: String? = nil, isChannel: Bool = false
    ) async -> (space: ChatPreview?, error: String?) {
        var req = URLRequest(url: baseURL.appendingPathComponent("/groups"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        var body: [String: Any] = ["name": name, "members": members]
        if let avatar { body["avatar"] = avatar }
        // Presence of `visibility` switches the server to the invite-based flow
        // (no member minimum) and returns an inviteCode on the created group.
        // `isChannel` does the same, and additionally marks the space
        // owner-broadcast.
        if let visibility { body["visibility"] = visibility }
        if let description { body["description"] = description }
        if isChannel { body["isChannel"] = true }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else { return (nil, nil) }
            guard (200...299).contains(http.statusCode) else {
                let msg = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["error"] as? String
                return (nil, msg)
            }
            return (try? decoder.decode(ChatPreview.self, from: data), nil)
        } catch {
            return (nil, nil)
        }
    }

    /// Join a group by its invite code. Returns the joined group (as ChatPreview)
    /// or nil if the code is invalid.
    func joinGroup(inviteCode: String, token: String) async -> ChatPreview? {
        var req = URLRequest(url: baseURL.appendingPathComponent("/groups/join"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["inviteCode": inviteCode])
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            return try? decoder.decode(ChatPreview.self, from: data)
        } catch {
            return nil
        }
    }

    /// A group thread's history (GET /messages?chatId=...).
    func getGroupMessages(chatId: String, token: String) async -> [Message] {
        await getJSON(path: "/messages",
                      query: [("chatId", chatId)],
                      token: token,
                      defaultValue: [])
    }

    // MARK: - User directory / search

    func getUsers(token: String) async -> [User] {
        await getJSON(path: "/users", query: [], token: token, defaultValue: [])
    }

    func searchUser(username: String, token: String) async -> AuthResponse {
        await getJSON(
            path: "/search",
            query: [("username", username)],
            token: token,
            defaultValue: AuthResponse(success: false, error: "Nothing found", user: nil, token: nil)
        )
    }

    // MARK: - Chat actions

    // MARK: - Message requests

    func getRequests(username: String, token: String) async -> [ChatRequest] {
        await getJSON(path: "/requests",
                      query: [("username", username)],
                      token: token,
                      defaultValue: [])
    }

    /// Accept an incoming message request. Endpoint matches Android
    /// (NetworkModule.kt:969 → POST /accept_chat {chatId}); the previous
    /// "/chats/accept" path was wrong and silently failed.
    func acceptChat(chatId: String, token: String) async -> Bool {
        await postEmpty(path: "/accept_chat",
                        body: ["chatId": chatId],
                        token: token)
    }

    func deleteChat(chatId: String, alsoForPeer: Bool, token: String) async -> Bool {
        await postEmpty(
            path: "/chats/delete",
            body: ["chatId": chatId, "alsoForPeer": "\(alsoForPeer)"],
            token: token
        )
    }

    /// Per-chat disappearing-message timer. `ttlMs` of 0 turns it off.
    /// Addressed by `peer` rather than `chatId` when the thread may not exist
    /// server-side yet — the server creates it, exactly as it does for a first
    /// message (see `/chats/disappearing`).
    func setDisappearing(peer: String?, chatId: String?, ttlMs: Int, token: String) async -> Bool {
        var body: [String: String] = ["ttlMs": "\(ttlMs)"]
        if let chatId, !chatId.isEmpty { body["chatId"] = chatId }
        if let peer, !peer.isEmpty { body["peer"] = peer }
        return await postEmpty(path: "/chats/disappearing", body: body, token: token)
    }

    /// HTTP fallback for sending a message when the socket isn't up.
    /// The server accepts the same shape over `POST /messages` that it
    /// accepts over the socket's `send_message` event.
    func sendMessageHTTP(sender: String,
                        recipient: String,
                        text: String,
                        token: String) async -> Bool {
        await postEmpty(
            path: "/messages",
            body: ["sender": sender, "recipient": recipient, "text": text],
            token: token
        )
    }
}

// MARK: - Internal HTTP helpers

extension NetworkAPI {

    func getJSON<T: Decodable>(
        path: String,
        query: [(String, String)],
        token: String?,
        defaultValue: T
    ) async -> T {
        var components = URLComponents(
            url: baseURL.appendingPathComponent(path),
            resolvingAgainstBaseURL: false
        )!
        if !query.isEmpty {
            components.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) }
        }
        var req = URLRequest(url: components.url!)
        req.httpMethod = "GET"
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }

        do {
            let (data, _) = try await session.data(for: req)
            return (try? decoder.decode(T.self, from: data)) ?? defaultValue
        } catch {
            return defaultValue
        }
    }

    func postEmpty(path: String, body: [String: String], token: String?) async -> Bool {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (_, response) = try await session.data(for: req)
            return (response as? HTTPURLResponse).map { (200...299).contains($0.statusCode) } ?? false
        } catch {
            return false
        }
    }
}
