//
//  LoginView.swift
//  AllineChat
//
//  Multi-step liquid-glass auth flow. Mirrors the Android LoginScreen
//  state machine: START → AUTH_SELECTION → (sign in | create account)
//  → SUCCESS. Each step is its own SwiftUI view; transitions are
//  driven by the `step` enum on a single host.
//

import SwiftUI

enum LoginStep: Hashable {
    case start
    case authSelection
    case signInEmail
    case signInPassword
    case createUsername
    case createEmail
    case createPhone
    case createPassword
    case success
}

struct LoginView: View {
    @Environment(AppState.self) private var appState

    @State private var step: LoginStep = .start

    @State private var email = ""
    @State private var password = ""
    @State private var username = ""
    @State private var phoneNumber = ""
    @State private var acceptedTerms = false

    @State private var isLoading = false
    @State private var errorMessage: String?

    @State private var pendingUser: User?
    @State private var pendingToken: String?

    var body: some View {
        ZStack {
            LiquidLoginBackground()

            // Back button — only shown when there's a previous step to
            // return to. Sits in the top-left, refracting whatever
            // background bands are behind it.
            VStack {
                HStack {
                    if canGoBack {
                        Button(action: goBack) {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(.primary)
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(.plain)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                        .padding(.leading, 20)
                        .transition(.opacity.combined(with: .move(edge: .leading)))
                    }
                    Spacer()
                }
                Spacer()
            }
            .padding(.top, 8)
            .animation(.smooth(duration: 0.35), value: canGoBack)

            // Step content. The whole VStack swaps when `step`
            // changes — SwiftUI handles the fade + slide automatically
            // because we tag with `.id(step)` and apply a transition.
            GlassEffectContainer(spacing: 16) {
                stepBody
                    .id(step)
                    .transition(stepTransition)
            }
            .padding(.horizontal, 28)
            .animation(.spring(response: 0.55, dampingFraction: 0.85), value: step)
        }
    }

    // MARK: - Step body

    @ViewBuilder
    private var stepBody: some View {
        VStack(spacing: 24) {
            if let errorMessage {
                Text(errorMessage)
                    .font(.system(.subheadline, design: .rounded, weight: .medium))
                    .foregroundStyle(Color(red: 1.0, green: 0.23, blue: 0.19))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 12)
                    .transition(.scale.combined(with: .opacity))
            }

            switch step {
            case .start:                  startStep
            case .authSelection:          authSelectionStep
            case .signInEmail:            signInEmailStep
            case .signInPassword:         signInPasswordStep
            case .createUsername:         createUsernameStep
            case .createEmail:            createEmailStep
            case .createPhone:            createPhoneStep
            case .createPassword:         createPasswordStep
            case .success:                successStep
            }
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - Individual steps

    private var startStep: some View {
        VStack(spacing: 32) {
            LiquidChatLogo(size: 160)
                .padding(.top, 40)

            Text("Alline Chat")
                .font(.system(size: 44, weight: .heavy, design: .rounded))
                .tracking(2)
                .foregroundStyle(.primary)

            Button("Start Journey") {
                Haptics.light()
                go(to: .authSelection)
            }
            .buttonStyle(LiquidSecondaryButtonStyle())
            .padding(.top, 16)
        }
    }

    private var authSelectionStep: some View {
        VStack(spacing: 20) {
            Text("Welcome Back")
                .font(.system(size: 34, weight: .bold, design: .rounded))
                .foregroundStyle(.primary)
                .padding(.bottom, 28)

            Button("Sign In") {
                Haptics.light()
                go(to: .signInEmail)
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue))
            .frame(maxWidth: 280)

            Button("Create Account") {
                Haptics.light()
                go(to: .createUsername)
            }
            .buttonStyle(LiquidSecondaryButtonStyle())
            .frame(maxWidth: 280)
        }
    }

    // MARK: Sign in

    private var signInEmailStep: some View {
        VStack(spacing: 28) {
            AnimatedLiquidIcon(symbol: "envelope.fill")

            Text("Enter your email")
                .font(.system(.title3, design: .rounded))
                .foregroundStyle(.secondary)

            LiquidTextField(
                placeholder: "email@example.com",
                text: $email,
                keyboard: .emailAddress,
                submitLabel: .next,
                onSubmit: submitSignInEmail
            )

            Button {
                submitSignInEmail()
            } label: {
                HStack(spacing: 6) {
                    Text("Next")
                    Image(systemName: "arrow.right")
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: isValidEmail(email)))
            .disabled(!isValidEmail(email))
        }
    }

    private var signInPasswordStep: some View {
        VStack(spacing: 28) {
            AnimatedLiquidIcon(symbol: "lock.fill")

            Text("Account password")
                .font(.system(.title3, design: .rounded))
                .foregroundStyle(.secondary)

            LiquidTextField(
                placeholder: "••••••••",
                text: $password,
                isSecure: true,
                submitLabel: .go,
                onSubmit: submitSignInPassword
            )

            Button {
                submitSignInPassword()
            } label: {
                if isLoading {
                    ProgressView().tint(.white)
                } else {
                    Text("Sign In")
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: !password.isEmpty && !isLoading))
            .disabled(password.isEmpty || isLoading)
        }
    }

    // MARK: Create account

    private var createUsernameStep: some View {
        VStack(spacing: 28) {
            AnimatedLiquidIcon(symbol: "person.fill")
            Text("Choose a username")
                .font(.system(.title3, design: .rounded))
                .foregroundStyle(.secondary)

            LiquidTextField(
                placeholder: "@username",
                text: Binding(
                    get: { username },
                    set: { username = $0.filter { $0.isLetter || $0.isNumber || $0 == "_" || $0 == "." } }
                ),
                submitLabel: .next,
                onSubmit: submitUsername
            )

            Button {
                submitUsername()
            } label: {
                HStack(spacing: 6) {
                    Text("Continue")
                    Image(systemName: "arrow.right")
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: username.trimmed().count >= 3))
            .disabled(username.trimmed().count < 3)
        }
    }

    private var createEmailStep: some View {
        VStack(spacing: 28) {
            AnimatedLiquidIcon(symbol: "envelope.fill")
            Text("Add your email")
                .font(.system(.title3, design: .rounded))
                .foregroundStyle(.secondary)

            LiquidTextField(
                placeholder: "email@example.com",
                text: $email,
                keyboard: .emailAddress,
                submitLabel: .next,
                onSubmit: submitCreateEmail
            )

            Button {
                submitCreateEmail()
            } label: {
                HStack(spacing: 6) {
                    Text("Continue")
                    Image(systemName: "arrow.right")
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: isValidEmail(email)))
            .disabled(!isValidEmail(email))
        }
    }

    private var createPhoneStep: some View {
        VStack(spacing: 24) {
            AnimatedLiquidIcon(symbol: "phone.fill")
            Text("Register phone number")
                .font(.system(.title3, design: .rounded))
                .foregroundStyle(.secondary)

            LiquidTextField(
                placeholder: "000 000 0000",
                text: Binding(
                    get: { phoneNumber },
                    set: { phoneNumber = $0.filter { $0.isNumber || $0 == " " } }
                ),
                keyboard: .phonePad,
                submitLabel: .next
            )

            HStack {
                Text("Accept terms of service")
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.secondary)
                Spacer()
                Toggle("", isOn: $acceptedTerms)
                    .labelsHidden()
                    .tint(.blue)
            }
            .padding(.horizontal, 6)

            Button("Next Step") {
                Haptics.light()
                go(to: .createPassword)
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: acceptedTerms))
            .disabled(!acceptedTerms)
        }
    }

    private var createPasswordStep: some View {
        VStack(spacing: 24) {
            AnimatedLiquidIcon(symbol: "lock.shield.fill")
            VStack(spacing: 4) {
                Text("Secure your account")
                    .font(.system(.title3, design: .rounded))
                    .foregroundStyle(.secondary)
                Text("Minimum 6 characters")
                    .font(.system(.caption, design: .rounded))
                    .foregroundStyle(.tertiary)
            }

            LiquidTextField(
                placeholder: "New Password",
                text: $password,
                isSecure: true,
                submitLabel: .done,
                onSubmit: submitRegister
            )

            Button {
                submitRegister()
            } label: {
                if isLoading {
                    ProgressView().tint(.white)
                } else {
                    Text("Complete Sign Up")
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: .blue, enabled: password.count >= 6 && !isLoading))
            .disabled(password.count < 10 || isLoading)
        }
    }

    private var successStep: some View {
        VStack(spacing: 24) {
            AnimatedLiquidIcon(symbol: "checkmark.circle.fill", tint: .green)

            Text("Welcome, \(pendingUser?.username ?? "User")!")
                .font(.system(size: 28, weight: .bold, design: .rounded))
                .foregroundStyle(.primary)

            Button("Get Started") {
                Haptics.success()
                if let user = pendingUser, let token = pendingToken {
                    appState.signIn(user: user, token: token)
                }
            }
            .buttonStyle(LiquidPrimaryButtonStyle(tint: Color(red: 0.18, green: 0.82, blue: 0.35)))
        }
    }

    // MARK: - Submit handlers

    private func submitSignInEmail() {
        errorMessage = nil
        guard isValidEmail(email) else {
            errorMessage = "Enter a valid email (e.g. name@example.com)"
            Haptics.error()
            return
        }
        go(to: .signInPassword)
    }

    private func submitSignInPassword() {
        errorMessage = nil
        guard !password.isEmpty else {
            errorMessage = "Password is required"
            Haptics.error()
            return
        }
        Task { await runSignIn() }
    }

    private func submitUsername() {
        errorMessage = nil
        let trimmed = username.trimmed()
        guard trimmed.count >= 3 else {
            errorMessage = "Username must be at least 3 characters"
            Haptics.error()
            return
        }
        go(to: .createEmail)
    }

    private func submitCreateEmail() {
        errorMessage = nil
        guard isValidEmail(email) else {
            errorMessage = "Enter a valid email (e.g. name@example.com)"
            Haptics.error()
            return
        }
        go(to: .createPhone)
    }

    private func submitRegister() {
        errorMessage = nil
        guard password.count >= 6 else {
            errorMessage = "Password must be at least 10 characters"
            Haptics.error()
            return
        }
        Task { await runRegister() }
    }

    // MARK: - Network

    @MainActor
    private func runSignIn() async {
        isLoading = true
        defer { isLoading = false }
        let response = await NetworkAPI.shared.login(
            email: email.trimmingCharacters(in: .whitespaces),
            password: password
        )
        applyAuth(response: response, defaultError: "Invalid email or password")
    }

    @MainActor
    private func runRegister() async {
        isLoading = true
        defer { isLoading = false }
        let response = await NetworkAPI.shared.register(
            username: username.trimmingCharacters(in: .whitespaces),
            email: email.trimmingCharacters(in: .whitespaces),
            phone: phoneNumber.trimmingCharacters(in: .whitespaces),
            password: password
        )
        applyAuth(response: response, defaultError: "Registration failed")
    }

    @MainActor
    private func applyAuth(response: AuthResponse, defaultError: String) {
        if response.success, let user = response.user, let token = response.token, !token.isEmpty {
            pendingUser = user
            pendingToken = token
            Haptics.success()
            go(to: .success)
        } else if response.success && (response.token ?? "").isEmpty {
            errorMessage = "Server didn't issue an auth token. Update the server and try again."
            Haptics.error()
        } else {
            errorMessage = response.error ?? defaultError
            Haptics.error()
        }
    }

    // MARK: - Navigation

    private var canGoBack: Bool {
        switch step {
        case .start, .success: return false
        default: return true
        }
    }

    private var stepTransition: AnyTransition {
        .asymmetric(
            insertion: .opacity.combined(with: .move(edge: .bottom)),
            removal: .opacity.combined(with: .move(edge: .top))
        )
    }

    private func go(to next: LoginStep) {
        errorMessage = nil
        step = next
    }

    private func goBack() {
        Haptics.selection()
        errorMessage = nil
        switch step {
        case .authSelection:   step = .start
        case .signInEmail:     step = .authSelection
        case .signInPassword:  step = .signInEmail
        case .createUsername:  step = .authSelection
        case .createEmail:     step = .createUsername
        case .createPhone:     step = .createEmail
        case .createPassword:  step = .createPhone
        case .success, .start: break
        }
    }
}

// MARK: - Animated liquid icon

/// Big liquid-glass circle with a pulsing SF Symbol inside. Sits at
/// the top of each input step so the user always sees a clear visual
/// cue for what they're entering.
struct AnimatedLiquidIcon: View {
    let symbol: String
    var tint: Color = .blue
    @State private var pulse = false

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: 32, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 80, height: 80)
            .glassEffect(.regular.tint(tint).interactive(), in: Circle())
            .contentShape(Circle())
            .scaleEffect(pulse ? 1.05 : 1.0)
            .shadow(color: tint.opacity(0.25), radius: 18, x: 0, y: 8)
            .onAppear {
                withAnimation(.easeInOut(duration: 1.6).repeatForever(autoreverses: true)) {
                    pulse = true
                }
            }
    }
}

// MARK: - Helpers

private func isValidEmail(_ s: String) -> Bool {
    let trimmed = s.trimmingCharacters(in: .whitespaces)
    guard let at = trimmed.firstIndex(of: "@"),
          let dot = trimmed.lastIndex(of: ".") else { return false }
    return at < dot && !trimmed.hasPrefix("@") && !trimmed.hasSuffix(".")
}

private extension String {
    func trimmed() -> String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

#Preview {
    LoginView()
        .environment(AppState())
}
