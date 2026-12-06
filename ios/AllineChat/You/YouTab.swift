//
//  YouTab.swift
//  AllineChat
//
//  The "You" tab. Port of Android's ProfileView (YouPage.kt:77).
//
//  Same header treatment as the peer profile page (UserProfilePage.swift):
//  the photo bleeds to the true top of the screen — behind the Dynamic
//  Island — once pulled open. No quick-action row here (or on the peer
//  page) — tapping the name opens Edit, tapping the song pill opens the
//  playlist, and "New" lives with the posts grid below.
//
//    • the labels (phone, username, display name, birthday) sit under the photo
//    • the song pill and playlist sheet
//    • posts grid + composer
//
//  The pull-to-expand header itself lives in ProfileHeader.swift.
//

import SwiftUI

// MARK: - Live profile values

/// Port of Android's MyProfileState (MyProfileState.kt).
///
/// `User.avatar` is a snapshot taken at LOGIN and never changes for the life of
/// the session, which is why every "my photo" surface kept showing the previous
/// picture after an upload. Everything that draws my own avatar reads this.
@MainActor
@Observable
final class MyProfileState {
    static let shared = MyProfileState()

    private(set) var avatar: String?
    private(set) var name: String?

    private init() {}

    /// The current photo, falling back to the session's login-time snapshot.
    func avatarOr(_ fallback: String?) -> String? { avatar ?? fallback }

    /// The display name, falling back to the username when none is set.
    func nameOr(_ fallback: String) -> String {
        if let name, !name.trimmingCharacters(in: .whitespaces).isEmpty { return name }
        return fallback
    }

    func set(avatar url: String?) { avatar = url }
    func set(name value: String?) { name = value }
    func clear() { avatar = nil; name = nil }
}

// MARK: - Tab

struct YouTab: View {
    @Environment(AppState.self) private var appState
    /// iPad split view: toggles the sidebar column. `nil` on iPhone.
    var sidebarToggle: (() -> Void)? = nil
    @State private var header = ProfileHeaderState()
    @State private var profile = MyProfileState.shared
    @State private var music = ProfileMusic.shared

    @State private var me: MeProfile?
    @State private var posts: [Post] = []
    @State private var atTop = true
    @State private var lastDrag: CGFloat = 0

    @State private var showEdit = false
    @State private var showPlaylist = false
    @State private var showComposer = false
    @State private var openPost: Post?

    private var user: User? { appState.currentUser }
    private var displayName: String {
        guard let user else { return "" }
        return me?.name.isEmpty == false ? me!.name : profile.nameOr(user.username)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
                scroll
            }
            // Hiding the bar entirely (the iPhone treatment — the custom
            // photo header stands in for it) also hides the sidebar toggle
            // the split view puts in this SAME bar on iPad. Keeping the bar
            // around (transparent, titleless) is all that's needed — the
            // system supplies the toggle itself, exactly like it already
            // does for Chats/Contacts/Discover/Settings; no custom button.
            //
            // Gated on `sidebarToggle != nil`, NOT `horizontalSizeClass ==
            // .regular` — this view lives in a NavigationSplitView CONTENT
            // column, and that column's own environment reports its own
            // (narrow) width, not the whole iPad's. It reads `.compact`
            // there even on a full-size iPad, so the size-class check was
            // silently always picking `.hidden` and no bar ever appeared.
            .toolbar(sidebarToggle != nil ? .visible : .hidden, for: .navigationBar)
            .toolbarBackground(.hidden, for: .navigationBar)
            .navigationBarTitleDisplayMode(.inline)
            .task { await reload() }
        }
        .sheet(isPresented: $showEdit) {
            EditProfilePage(me: me, fallbackUsername: user?.username ?? "") {
                Task { await reload() }
            }
            .environment(appState)
        }
        .sheet(isPresented: $showPlaylist) {
            ProfilePlaylistSheet().environment(appState)
        }
        .sheet(isPresented: $showComposer) {
            PostComposerSheet { Task { await reload() } }.environment(appState)
        }
        .fullScreenCover(item: $openPost) { post in
            PostDetailOverlay(post: post) { openPost = nil }
                .background(ClearCoverBackground())
        }
        .fullScreenCover(isPresented: Binding(
            get: { header.viewerOpen },
            set: { if !$0 { header.viewerOpen = false; header.reset() } }
        )) {
            ProfilePhotoViewer(
                avatarURL: profile.avatarOr(me?.avatar ?? user?.avatar),
                title: displayName,
                onClose: { header.viewerOpen = false; header.reset() }
            )
            .background(ClearCoverBackground())
        }
    }

    // MARK: scroll

    private var scroll: some View {
        ScrollView {
            VStack(spacing: 0) {
                headerBlock
                labelsCard
                postsSection
                Spacer(minLength: 130)
            }
            .background(
                GeometryReader { proxy in
                    Color.clear.onChange(of: proxy.frame(in: .named("you")).minY) { _, y in
                        atTop = y >= -0.5
                    }
                }
            )
        }
        .coordinateSpace(name: "you")
        // Same as the peer profile page: the header needs to be free to
        // render above the ScrollView's own top edge once fully pulled
        // open, or the viewport clips it at the safe-area line regardless
        // of what the header's own offset math says.
        .ignoresSafeArea(edges: .top)
        .scrollDisabled(header.stretch > 0)
        // Read the drag here rather than through the scroll view, so a pull
        // past the top grows the photo instead of bouncing — the equivalent of
        // Android's nestedScroll connection.
        .simultaneousGesture(
            DragGesture(minimumDistance: 4)
                .onChanged { value in
                    header.drag(value.translation.height - lastDrag, atTop: atTop)
                    lastDrag = value.translation.height
                }
                .onEnded { _ in
                    lastDrag = 0
                    header.settle()
                }
        )
    }

    @ViewBuilder
    private var headerBlock: some View {
        if let user {
            ProfileExpandingHeader(
                header: header,
                avatarURL: profile.avatarOr(me?.avatar ?? user.avatar),
                name: displayName,
                handle: "@\(user.username.lowercased())",
                bio: me?.bio ?? "",
                onPhotoTap: { header.viewerOpen = true },
                onNameTap: { showEdit = true },
                showRing: StoryFeedState.shared.myHasStory,
                // The ScrollView now ignores the top safe area itself (see
                // `scroll`), so this header sits at the same coordinate
                // origin real safe-area-aware siblings do — pass the true
                // inset, not nil.
                safeTopOverride: UIApplication.shared.safeAreaTop,
                placeholder: {
                    ZStack {
                        Rectangle().fill(
                            LinearGradient(colors: [.blue, .purple],
                                           startPoint: .topLeading, endPoint: .bottomTrailing)
                        )
                        Text(displayName.prefix(1).uppercased())
                            .font(.system(size: 40, weight: .bold, design: .rounded))
                            .foregroundStyle(.white)
                    }
                },
                musicLine: { onPhoto in
                    ProfileMusicLine(onPhoto: onPhoto) { showPlaylist = true }
                }
            )
        }
    }

    // MARK: labels

    /// Phone number, username, display name and birthday — the labels under
    /// the picture. Tapping any of them opens the same edit page.
    private var labelsCard: some View {
        VStack(spacing: 0) {
            InfoCardRow(systemImage: "person.text.rectangle.fill", title: "Display name",
                        value: displayName.isEmpty ? "—" : displayName)
            Divider().padding(.leading, 56)
            InfoCardRow(systemImage: "at", title: "Username",
                        value: user.map { "@\($0.username.lowercased())" } ?? "—")
            Divider().padding(.leading, 56)
            InfoCardRow(systemImage: "phone.fill", title: "Phone number",
                        value: me?.phoneNumber?.isEmpty == false ? me!.phoneNumber! : "Not set")
            Divider().padding(.leading, 56)
            InfoCardRow(systemImage: "gift.fill", title: "Birthday",
                        value: BirthdayStore.display ?? "Not set")
        }
        .padding(.vertical, 6)
        .background(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .fill(Color(uiColor: .secondarySystemGroupedBackground))
        )
        .padding(.horizontal, 20)
        .contentShape(Rectangle())
        .onTapGesture { showEdit = true }
    }

    // MARK: posts

    private var postsSection: some View {
        VStack(spacing: 0) {
            HStack {
                Text("POSTS")
                    .font(.system(size: 12, weight: .semibold))
                    .kerning(0.6)
                    .foregroundStyle(.primary.opacity(0.4))
                Spacer()
                Button {
                    showComposer = true
                } label: {
                    Label("New", systemImage: "plus")
                        .font(.system(size: 13, weight: .semibold, design: .rounded))
                }
                .buttonStyle(.plain)
                .foregroundStyle(Color.accentColor)
            }
            .padding(.horizontal, 28)
            .padding(.top, 26)
            .padding(.bottom, 8)

            PostsGrid(posts: posts) { openPost = $0 }
                .padding(.horizontal, 20)
        }
    }

    // MARK: data

    private func reload() async {
        guard let user, let token = appState.authToken else { return }
        async let profileTask = NetworkAPI.shared.getMe(token: token)
        async let postsTask = NetworkAPI.shared.getPosts(username: user.username, token: token)
        let (fetched, fetchedPosts) = await (profileTask, postsTask)
        if let fetched {
            me = fetched
            // /me is the authority on the current photo and name; seed the
            // shared values so every other screen stops trusting the
            // login-time snapshot.
            profile.set(avatar: fetched.avatar)
            profile.set(name: fetched.name.isEmpty ? nil : fetched.name)
        }
        posts = fetchedPosts
    }
}

/// Android's `InfoCardRow` (YouPage.kt:1900).
struct InfoCardRow: View {
    let systemImage: String
    let title: String
    let value: String

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: systemImage)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Color.accentColor)
                .frame(width: 28)
            Text(title)
                .font(.system(size: 16, design: .rounded))
            Spacer()
            Text(value)
                .font(.system(size: 16, design: .rounded))
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }
}
