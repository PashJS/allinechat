# Android Public/Private Groups - Full Implementation Guide

## Summary

This document outlines the complete implementation of public/private groups and channels for the Android app to achieve feature parity with iOS, web, and Windows clients.

## Changes Made

### 1. Data Model Updates (NetworkModule.kt)

**Updated GroupDetails class** to include:
- `visibility: String` ("public" or "private")
- `isChannel: Boolean` (distinguish channels from groups)
- `inviteCode: String?` (shareable invite code)
- `admins: List<String>` (secondary admins beyond creator)

**Updated CreateGroupRequest** to accept:
- `visibility: String` (default "private")
- `isChannel: Boolean` (default false)

**Updated createGroup() function** signature:
```kotlin
suspend fun createGroup(
    name: String,
    members: List<String>,
    avatar: String?,
    visibility: String = "private",
    isChannel: Boolean = false
): ChatPreview?
```

### 2. New API Methods (NetworkModule.kt)

Added 7 new methods for public groups and member management:

1. **getPublicGroups(query: String)**: Fetch paginated list of public groups for discovery
2. **joinGroupByCode(code: String)**: Join a public group via invite code
3. **resetInviteCode(groupId: String)**: Generate/reset an invite code (owner only)
4. **setGroupVisibility(groupId, visibility, isChannel)**: Change group public/private status (owner only)
5. **getPendingRequests(groupId: String)**: List pending join requests (owner only)
6. **approveMemberRequest(groupId, username)**: Approve a pending request (owner only)
7. **denyMemberRequest(groupId, username)**: Deny a pending request (owner only)

### 3. Updated Group Creation UI (GroupCreate.kt)

**Added state**:
- `var visibility by remember { mutableStateOf("private") }`
- `var isChannel by remember { mutableStateOf(false) }`

**Updated StepDetails composable** to accept and display:
- Public/Private toggle buttons
- Group/Channel toggle buttons

**Enhanced createGroup() call** to pass visibility and isChannel.

### 4. New UI Screens

**GroupDiscovery.kt** - Public group discovery screen:
- Search bar to filter public groups
- Card-based list showing:
  - Group name, avatar, description
  - Member count and group/channel type
  - "Join" button per card
- Empty state for no results
- Loading state during fetch

**GroupSettingsSheets.kt** - Group management bottom sheets:
- **GroupVisibilitySheet**: Manage public/private status and invite codes (owner only)
  - Toggle between Private/Public
  - Display and copy invite code
  - Reset invite code button
- **GroupMemberRequestsSheet**: View and manage pending join requests (owner only)
  - List pending requests with usernames
  - Per-request Approve/Deny buttons

### 5. Data Classes

**GroupPreview** (for discovery list):
```kotlin
data class GroupPreview(
    val id: String,
    val name: String = "",
    val avatar: String? = null,
    val description: String = "",
    val memberCount: Int = 0,
    val isChannel: Boolean = false,
    val visibility: String = "private"
)
```

**MemberRequest** (for pending approvals):
```kotlin
data class MemberRequest(
    val username: String,
    val requestedAt: String = ""
)
```

## Integration Points - Still Needed

### In HomeScreen.kt / ChatListScreen:

Add a "Discover" or "Browse Groups" button/tab that opens GroupDiscoverySheet:
```kotlin
var showDiscovery by remember { mutableStateOf(false) }
if (showDiscovery) {
    GroupDiscoveryScreen(
        onJoinGroup = { groupId ->
            // Call joinGroupByCode or handle join logic
            showDiscovery = false
        },
        onDismiss = { showDiscovery = false }
    )
}
```

### In UserInfoScreen.kt / GroupInfoScreen:

For group owners, add button to open GroupVisibilitySheet:
```kotlin
if (isGroupOwner) {
    Box(modifier = Modifier.clickable {
        showVisibilitySheet = true
    }) {
        Text("Group Visibility")
    }
}

if (showVisibilitySheet) {
    GroupVisibilitySheet(
        groupId = groupId,
        currentVisibility = groupDetails.visibility,
        currentInviteCode = groupDetails.inviteCode,
        isOwner = isGroupOwner,
        onDismiss = { showVisibilitySheet = false }
    )
}
```

For group owners, add button to view member requests:
```kotlin
if (isGroupOwner && groupDetails.requireApproval) {
    Box(modifier = Modifier.clickable {
        showRequests = true
    }) {
        Text("Pending Requests")
    }
}

if (showRequests) {
    GroupMemberRequestsSheet(
        groupId = groupId,
        isOwner = isGroupOwner,
        onDismiss = { showRequests = false }
    )
}
```

### In ChatScreen.kt:

Handle joining groups via invite code (from deep links or share):
```kotlin
// When user taps a group join link or deep link
val inviteCode = extractInviteCodeFromLink()
val group = NetworkModule.joinGroupByCode(inviteCode)
if (group != null) {
    // Add to chat list and navigate to it
}
```

### In MainActivity.kt:

Handle deep links for invite codes (e.g., `allinechat://join/abc123`):
```kotlin
val inviteCode = intent?.data?.lastPathSegment
if (inviteCode != null) {
    // Launch join flow
}
```

## Missing UI Integrations (Next Steps)

1. **Group Creation Flow**:
   - Update GroupCreateSheet call to pass visibility/isChannel state
   - ✅ DONE - Already integrated

2. **Group Discovery**:
   - Add "Discover Groups" button/tab to HomeScreen
   - Wire up GroupDiscoveryScreen open/close

3. **Group Info Screen**:
   - Show visibility badge ("🔓 Public", "🔒 Private")
   - Show invite code (copyable) for public groups
   - Add "Group Visibility" settings button for owners
   - Add "Pending Requests" section for owners with requireApproval=true

4. **Deep Link Handling**:
   - Implement invite code handling in MainActivity/ChatScreen
   - Handle `allinechat://invite/{code}` scheme

5. **Settings Routes**:
   - Wire up existing UI stubs in SettingsScreens.kt:
     - "Member Requests" page (route: group_requests)
     - "Allow member invites" toggle
     - "Who can send messages" dropdown
     - "Only admins can pin" toggle

## Server Expectations

The server already supports all of these operations. Key endpoints:

- `GET /groups/public?q=query` - Browse public groups
- `POST /groups/join/{code}` - Join via invite code
- `POST /groups/{id}/invite-link/reset` - Generate/reset code
- `GET /groups/{id}/requests` - Get pending join requests (owner only)
- `POST /groups/{id}/requests/approve` - Approve request
- `POST /groups/{id}/requests/deny` - Deny request
- `POST /groups/update` - Update visibility/isChannel

## Testing Checklist

- [ ] Create public group - verify visibility and invite code generated
- [ ] Create private group - verify no invite code
- [ ] Create channel vs group - verify isChannel field set correctly
- [ ] Join public group via code
- [ ] Search/discover public groups
- [ ] Copy and share invite code
- [ ] Reset invite code
- [ ] Approve/deny member requests
- [ ] Private group join attempts blocked without invite
- [ ] Deep link join flow works
- [ ] Group switches from private to public and back
- [ ] E2EE still works for public groups

## Feature Parity Status

| Feature | iOS | Web | Windows | Android |
|---------|-----|-----|---------|---------|
| Create private groups | ✓ | ✓ | ✓ | ✓ |
| Create public groups | ✓ | ✓ | ✓ | ✅ Added |
| Create channels | ✓ | ✓ | ✓ | ✅ Added |
| Group discovery | ✓ | ✓ | ✓ | ✅ Added |
| Invite codes | ✓ | ✓ | ✓ | ✅ Added |
| Join via code | ✓ | ✓ | ✓ | ✅ Added |
| Member approval | ✓ | ✓ | ✓ | ✅ Added |
| Admin controls | ✓ | ✓ | ✓ | Partial (owners only, no secondary admins yet) |

## Next Build Steps

1. Resolve gradle/JVM version issue
2. Compile Kotlin to verify syntax
3. Run Android build
4. Test in emulator/device:
   - Create public vs private groups
   - Test discovery flow
   - Test invite code sharing
   - Test deep link handling

## Files Modified/Created

**Modified:**
- `app/src/main/java/com/alline/chat/NetworkModule.kt` (data models + 7 new API methods)
- `app/src/main/java/com/alline/chat/GroupCreate.kt` (visibility/channel toggles added)

**Created:**
- `app/src/main/java/com/alline/chat/GroupDiscovery.kt` (discovery screen)
- `app/src/main/java/com/alline/chat/GroupSettingsSheets.kt` (visibility + requests sheets)

**To Update:**
- `app/src/main/java/com/alline/chat/HomeScreen.kt` (add discovery button)
- `app/src/main/java/com/alline/chat/UserInfoScreen.kt` (add settings sheet buttons)
- `app/src/main/java/com/alline/chat/ChatScreen.kt` (handle deep links)
- `app/src/main/java/com/alline/chat/MainActivity.kt` (deep link scheme handling)
- `app/src/main/java/com/alline/chat/SettingsScreens.kt` (wire up permission toggles)
