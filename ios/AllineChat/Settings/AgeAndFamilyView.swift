//
//  AgeAndFamilyView.swift
//  AllineChat
//
//  Settings -> Age Restrictions. Port of Android's "age" settings route
//  (SettingsScreens.kt:1170) plus the Parental Controls / Family Link / Screen
//  Time system (ParentalControls.kt, FamilyLink.kt, ScreenTime.kt), adapted for
//  the tiers that are real on iOS — see AgeVerificationState.swift's header
//  for exactly which and why.
//
//  A supervised account doesn't get the PARENTAL CONTROLS section at all —
//  not a disabled version, not an explanation. There's nothing there for a
//  child to act on.
//

import SwiftUI

struct AgeAndFamilyView: View {
    @Environment(AppState.self) private var appState
    @State private var age = AgeVerificationState.shared
    @State private var family = FamilyState.shared

    @State private var showDeclare = false
    @State private var showLinkExisting = false
    @State private var showCreateChild = false
    @State private var showScreenTimeFor: FamilyLinkEntry?
    @State private var busy = false

    var body: some View {
        Form {
            Section("YOUR AGE") {
                LabeledContent("Age status", value: age.verified ? "Verified (\(age.band))" : "Unverified")
                if age.verified {
                    Button("Remove verification", role: .destructive) {
                        Task { await age.reset(appState: appState) }
                    }
                } else {
                    Text(AgeVerificationState.platformSignalNote)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button("Declare your birthday") { showDeclare = true }
                }
                if let error = age.lastError {
                    Text(error).font(.footnote).foregroundStyle(.red)
                }
            }

            Section {
                Toggle("Show 18+ content", isOn: Binding(
                    get: { age.show18 }, set: { age.setShow18($0) }
                ))
                .disabled(!age.verified)
            } header: {
                Text("CONTENT")
            } footer: {
                Text("Requires age verification.")
            }

            if !family.isSupervised {
                Section("PARENTAL CONTROLS") {
                    ForEach(family.summary.children) { child in
                        childRow(child)
                    }
                    if !family.summary.pendingOutgoing.isEmpty {
                        ForEach(family.summary.pendingOutgoing) { pending in
                            HStack {
                                Text("@\(pending.child)")
                                Spacer()
                                Text("Pending").foregroundStyle(.secondary)
                            }
                        }
                    }
                    Button { showLinkExisting = true } label: {
                        Label("Add existing account", systemImage: "person.badge.plus")
                    }
                    Button { showCreateChild = true } label: {
                        Label("Create child account", systemImage: "person.crop.circle.badge.plus")
                    }
                }
            }

            if !family.summary.pendingIncoming.isEmpty {
                Section("SUPERVISION REQUESTS") {
                    ForEach(family.summary.pendingIncoming) { request in
                        incomingRequestRow(request)
                    }
                }
            }

            if family.isSupervised {
                Section {
                    ForEach(family.summary.guardians) { guardian in
                        Text("@\(guardian.parent)")
                    }
                } header: {
                    Text("YOUR GUARDIANS")
                } footer: {
                    Text("A guardian account manages your screen time and age settings.")
                }

                screenTimeSection(target: appState.currentUser?.username ?? "", policy: family.myScreenTime, editableByMe: false)
            }
        }
        .navigationTitle("Age Restrictions")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            await age.refresh(appState: appState)
            await family.refresh(appState: appState)
        }
        .sheet(isPresented: $showDeclare) {
            DeclareBirthdaySheet { date in
                Task {
                    busy = true
                    _ = await age.declare(birthDate: date, appState: appState)
                    busy = false
                    showDeclare = false
                }
            }
        }
        .sheet(isPresented: $showLinkExisting) {
            LinkExistingChildSheet { username, email, password in
                await family.requestLink(username: username, email: email, password: password, appState: appState)
            }
        }
        .sheet(isPresented: $showCreateChild) {
            CreateChildAccountSheet { username, email, password in
                await family.createChild(username: username, email: email, password: password, appState: appState)
            }
        }
        .sheet(item: $showScreenTimeFor) { child in
            NavigationStack {
                ChildScreenTimeView(child: child)
                    .environment(appState)
            }
        }
        .sheet(item: $acceptTarget) { request in
            AcceptFamilyLinkSheet(parentLabel: request.parentName.isEmpty ? "@\(request.parent)" : request.parentName) { password in
                await family.acceptIncoming(parent: request.parent, password: password, appState: appState)
            }
        }
    }

    private func childRow(_ child: FamilyLinkEntry) -> some View {
        Button {
            showScreenTimeFor = child
        } label: {
            HStack {
                Text(child.childName.isEmpty ? "@\(child.child)" : child.childName)
                    .foregroundStyle(.primary)
                Spacer()
                Text("Screen Time").foregroundStyle(.secondary)
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }
        }
        .swipeActions(edge: .trailing) {
            Button("Remove", role: .destructive) {
                Task { await family.unlink(username: child.child, appState: appState) }
            }
        }
    }

    private func incomingRequestRow(_ request: FamilyLinkEntry) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("@\(request.parent) wants to supervise your account")
                .font(.system(.subheadline, weight: .semibold))
            Text("They'll be able to set screen-time limits and manage age settings. This asks for your password again to confirm it's really you.")
                .font(.caption)
                .foregroundStyle(.secondary)
            HStack {
                Button("Decline", role: .destructive) {
                    Task { await family.declineIncoming(parent: request.parent, appState: appState) }
                }
                Spacer()
                Button("Accept") {
                    acceptIncoming(request)
                }
                .fontWeight(.semibold)
            }
        }
        .padding(.vertical, 4)
    }

    @State private var acceptTarget: FamilyLinkEntry?

    private func acceptIncoming(_ request: FamilyLinkEntry) {
        acceptTarget = request
    }

    @ViewBuilder
    private func screenTimeSection(target: String, policy: ScreenTimePolicy, editableByMe: Bool) -> some View {
        Section("SCREEN TIME") {
            if policy.rules.isEmpty {
                Text("No limits set.").foregroundStyle(.secondary)
            } else {
                ForEach(policy.rules) { rule in
                    ruleRow(rule)
                }
            }
        }
    }

    private func ruleRow(_ rule: ScreenTimeRule) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if rule.kind == "schedule" {
                Text("Blocked \(minutesOfDayLabel(rule.startMin)) – \(minutesOfDayLabel(rule.endMin))")
            } else {
                Text("\(rule.durationMin) min / day")
            }
        }
        .font(.system(.body, design: .rounded))
    }
}

// MARK: - Declare birthday

private struct DeclareBirthdaySheet: View {
    let onDeclare: (Date) async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var date = Calendar.current.date(byAdding: .year, value: -20, to: .now) ?? .now

    var body: some View {
        NavigationStack {
            Form {
                DatePicker("Birthday", selection: $date, in: ...Date(), displayedComponents: .date)
            }
            .navigationTitle("Your Birthday")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Confirm") { Task { await onDeclare(date) } }
                }
            }
        }
    }
}

// MARK: - Accept an incoming supervision request

/// Re-proves the child's own password before the link goes active — the
/// client's half of the same defence the server enforces at
/// /family/v1/link/accept: knowing a password once (from the parent's earlier
/// request) isn't enough, this has to happen from the child's own
/// already-authenticated session, again.
private struct AcceptFamilyLinkSheet: View {
    let parentLabel: String
    let onAccept: (String) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var password = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField("Your password", text: $password)
                } header: {
                    Text("CONFIRM IT'S YOU")
                } footer: {
                    Text("Accepting lets \(parentLabel) set your screen-time limits and manage your age settings.")
                }
                if let error { Text(error).foregroundStyle(.red).font(.footnote) }
            }
            .navigationTitle("Accept Supervision")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() }
                    else {
                        Button("Accept") {
                            Task {
                                busy = true
                                let ok = await onAccept(password)
                                busy = false
                                if ok { dismiss() } else { error = FamilyState.shared.lastError ?? "Incorrect password." }
                            }
                        }
                        .disabled(password.isEmpty)
                    }
                }
            }
        }
    }
}

// MARK: - Link an existing child account

private struct LinkExistingChildSheet: View {
    let onSubmit: (String, String, String) async -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var username = ""
    @State private var email = ""
    @State private var password = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Username", text: $username).textInputAutocapitalization(.never)
                    TextField("Email", text: $email).textInputAutocapitalization(.never).keyboardType(.emailAddress)
                    SecureField("Password", text: $password)
                } footer: {
                    Text("Proves you know this account's username, email AND password. A request goes to that account — nothing happens until they accept it on their own device.")
                }
                if let error { Text(error).foregroundStyle(.red).font(.footnote) }
            }
            .navigationTitle("Add Existing Account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() }
                    else {
                        Button("Send Request") {
                            Task {
                                busy = true
                                let ok = await onSubmit(username, email, password)
                                busy = false
                                if ok { dismiss() } else { error = FamilyState.shared.lastError ?? "Couldn't send the request." }
                            }
                        }
                        .disabled(username.isEmpty || email.isEmpty || password.isEmpty)
                    }
                }
            }
        }
    }
}

// MARK: - Create a new child account

private struct CreateChildAccountSheet: View {
    let onSubmit: (String, String, String) async -> (String?, String?)
    @Environment(\.dismiss) private var dismiss
    @State private var username = ""
    @State private var email = ""
    @State private var password = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Username", text: $username).textInputAutocapitalization(.never)
                    TextField("Email", text: $email).textInputAutocapitalization(.never).keyboardType(.emailAddress)
                    SecureField("Password", text: $password)
                } footer: {
                    Text("Creates a brand-new Alline account, linked to yours immediately — there's no one else to ask.")
                }
                if let error { Text(error).foregroundStyle(.red).font(.footnote) }
            }
            .navigationTitle("Create Child Account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() }
                    else {
                        Button("Create") {
                            Task {
                                busy = true
                                let (created, err) = await onSubmit(username, email, password)
                                busy = false
                                if created != nil { dismiss() } else { error = err ?? "Couldn't create the account." }
                            }
                        }
                        .disabled(username.isEmpty || email.isEmpty || password.count < 10)
                    }
                }
            }
        }
    }
}

// MARK: - A supervised child's screen time (guardian view)

private struct ChildScreenTimeView: View {
    let child: FamilyLinkEntry
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @State private var family = FamilyState.shared
    @State private var policy = ScreenTimePolicy()
    @State private var showAddSchedule = false
    @State private var showAddBudget = false

    var body: some View {
        Form {
            Section {
                if policy.rules.isEmpty {
                    Text("No limits set.").foregroundStyle(.secondary)
                } else {
                    ForEach(policy.rules) { rule in
                        HStack {
                            if rule.kind == "schedule" {
                                Text("Blocked \(minutesOfDayLabel(rule.startMin)) – \(minutesOfDayLabel(rule.endMin))")
                            } else {
                                Text("\(rule.durationMin) min / day")
                            }
                            Spacer()
                            Button(role: .destructive) {
                                Task {
                                    if let updated = await family.removeRule(target: child.child, id: rule.id, appState: appState) {
                                        policy = updated
                                    }
                                }
                            } label: {
                                Image(systemName: "trash")
                            }
                        }
                    }
                }
            } header: {
                Text("LIMITS FOR \(child.childName.isEmpty ? "@\(child.child)" : child.childName)")
            }

            Section {
                Button { showAddSchedule = true } label: {
                    Label("Add blocked hours", systemImage: "moon.fill")
                }
                Button { showAddBudget = true } label: {
                    Label("Add daily budget", systemImage: "hourglass")
                }
            }
        }
        .navigationTitle("Screen Time")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
        }
        .task {
            if let fetched = await family.screenTime(for: child.child, appState: appState) {
                policy = fetched
            }
        }
        .sheet(isPresented: $showAddSchedule) {
            AddScheduleSheet { start, end in
                if let updated = await family.setSchedule(target: child.child, startMin: start, endMin: end, appState: appState) {
                    policy = updated
                }
            }
        }
        .sheet(isPresented: $showAddBudget) {
            AddBudgetSheet { minutes in
                if let updated = await family.setBudget(target: child.child, durationMin: minutes, appState: appState) {
                    policy = updated
                }
            }
        }
    }
}

private struct AddScheduleSheet: View {
    let onAdd: (Int, Int) async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var start = Calendar.current.date(bySettingHour: 22, minute: 0, second: 0, of: .now) ?? .now
    @State private var end = Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: .now) ?? .now

    var body: some View {
        NavigationStack {
            Form {
                DatePicker("Blocked from", selection: $start, displayedComponents: .hourAndMinute)
                DatePicker("Until", selection: $end, displayedComponents: .hourAndMinute)
            }
            .navigationTitle("Blocked Hours")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") {
                        let cal = Calendar.current
                        let sMin = (cal.component(.hour, from: start) * 60) + cal.component(.minute, from: start)
                        let eMin = (cal.component(.hour, from: end) * 60) + cal.component(.minute, from: end)
                        Task { await onAdd(sMin, eMin); dismiss() }
                    }
                }
            }
        }
    }
}

private struct AddBudgetSheet: View {
    let onAdd: (Int) async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var minutes: Double = 60

    var body: some View {
        NavigationStack {
            Form {
                Stepper("\(Int(minutes)) minutes / day", value: $minutes, in: 1...(24*60), step: 15)
            }
            .navigationTitle("Daily Budget")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") { Task { await onAdd(Int(minutes)); dismiss() } }
                }
            }
        }
    }
}
