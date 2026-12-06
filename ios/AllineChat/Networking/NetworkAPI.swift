//
//  NetworkAPI.swift
//  AllineChat
//
//  Thin async/await HTTP layer mirroring the Android NetworkModule's
//  /login and /register endpoints. Same JSON shapes, same base URL.
//
//  Server contract (from Android NetworkModule.kt):
//    POST /register   {username,email,phoneNumber,password} → AuthResponse
//    POST /login      {email,password}                       → AuthResponse
//    POST /logout     Authorization: Bearer <token>          → 204
//

import Foundation

actor NetworkAPI {
    static let shared = NetworkAPI()

    /// Same base URL the Android client uses (NetworkModule.kt:96).
    /// If we ever ship a debug build pointing at a local server, this
    /// is the single string to change.
    ///
    /// These three are `internal` (not `private`) on purpose: the chat
    /// endpoints live in an extension in ChatAPI.swift, and a same-module
    /// extension in another file can only reach `internal` members. This
    /// is what lets that extension share the one configured session /
    /// decoder instead of re-creating its own per call.
    let baseURL = URL(string: "https://allinechat.com")!

    let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = true
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 30
        return URLSession(configuration: config)
    }()

    private let encoder: JSONEncoder = {
        let e = JSONEncoder()
        e.keyEncodingStrategy = .useDefaultKeys
        return e
    }()

    let decoder: JSONDecoder = {
        let d = JSONDecoder()
        d.keyDecodingStrategy = .useDefaultKeys
        return d
    }()

    // MARK: - Auth

    private struct RegisterBody: Encodable {
        let username: String
        let email: String
        let phoneNumber: String
        let password: String
    }

    private struct LoginBody: Encodable {
        let email: String
        let password: String
    }

    func register(username: String, email: String, phone: String, password: String) async -> AuthResponse {
        await postJSON(
            path: "/register",
            body: RegisterBody(username: username, email: email, phoneNumber: phone, password: password)
        )
    }

    func login(email: String, password: String) async -> AuthResponse {
        await postJSON(
            path: "/login",
            body: LoginBody(email: email, password: password)
        )
    }

    func logout(token: String) async {
        var req = URLRequest(url: baseURL.appendingPathComponent("logout"))
        req.httpMethod = "POST"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        _ = try? await session.data(for: req)
    }

    // MARK: - Internals

    private func postJSON<Body: Encodable>(path: String, body: Body) async -> AuthResponse {
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        do {
            req.httpBody = try encoder.encode(body)
        } catch {
            return AuthResponse(success: false, error: "Encoding error: \(error.localizedDescription)", user: nil, token: nil)
        }

        do {
            let (data, response) = try await session.data(for: req)
            // Server may return a structured AuthResponse on both success
            // AND error (Android relies on this), so we always try to decode
            // first and only fall back to a synthetic error when decoding
            // fails entirely.
            if let parsed = try? decoder.decode(AuthResponse.self, from: data) {
                return parsed
            }
            let statusCode = (response as? HTTPURLResponse)?.statusCode ?? -1
            return AuthResponse(
                success: false,
                error: "Server error: \(statusCode)",
                user: nil,
                token: nil
            )
        } catch {
            return AuthResponse(
                success: false,
                error: "Network error: \(error.localizedDescription)",
                user: nil,
                token: nil
            )
        }
    }
}
