# Android Public Groups - Integration Code Snippets

Quick copy-paste snippets to wire the new functionality into existing screens.

## 1. HomeScreen.kt - Add "Discover Groups" Tab

In the main navigation/tab layout, add:

```kotlin
// In HomeScreen composable
var showGroupDiscovery by remember { mutableStateOf(false) }

if (showGroupDiscovery) {
    GroupDiscoveryScreen(
        onJoinGroup = { groupId ->
            // Navigate to the joined group
            scope.launch {
                selectChat(groupId)
                showGroupDiscovery = false
            }
        },
        onDismiss = { showGroupDiscovery = false }
    )
}

// In your tab/button row:
Box(
    modifier = Modifier
        .clickable { showGroupDiscovery = true }
        .padding(16.dp)
) {
    Icon(AppIcons.Compass, null, tint = AppTheme.accent)
    Text("Discover", fontSize = 12.sp, fontFamily = SFFontFamily)
}
```

## 2. UserInfoScreen.kt - Add Group Visibility Settings (In GroupInfoScreen)

Add these state variables at the top of GroupInfoScreen:

```kotlin
var showVisibilitySheet by remember { mutableStateOf(false) }
var showMemberRequests by remember { mutableStateOf(false) }

val isGroupOwner = groupDetails?.creator?.equals(currentUser.username, ignoreCase = true) ?: false
```

Add button to settings section:

```kotlin
if (isGroupOwner && groupDetails != null) {
    Divider()
    
    // Visibility settings row
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showVisibilitySheet = true }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                "Group Visibility",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary,
                fontFamily = SFFontFamily
            )
            Text(
                groupDetails!!.visibility.capitalize(),
                fontSize = 13.sp,
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontFamily = SFFontFamily
            )
        }
        Icon(AppIcons.ChevronRight, null, tint = AppTheme.accent)
    }
    
    // Pending requests row (if approval is required)
    if (groupDetails!!.requireApproval) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showMemberRequests = true }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Pending Requests",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary,
                fontFamily = SFFontFamily
            )
            Icon(AppIcons.ChevronRight, null, tint = AppTheme.accent)
        }
    }
}

// Add sheet handlers after the main Column
if (showVisibilitySheet && groupDetails != null && isGroupOwner) {
    GroupVisibilitySheet(
        groupId = groupDetails!!.id,
        currentVisibility = groupDetails!!.visibility,
        currentInviteCode = groupDetails!!.inviteCode,
        isOwner = isGroupOwner,
        onDismiss = { 
            showVisibilitySheet = false
            // Refresh group details
            scope.launch { refreshGroupDetails() }
        }
    )
}

if (showMemberRequests && groupDetails != null && isGroupOwner) {
    GroupMemberRequestsSheet(
        groupId = groupDetails!!.id,
        isOwner = isGroupOwner,
        onDismiss = { showMemberRequests = false }
    )
}
```

## 3. ChatScreen.kt - Handle Group Visibility Badge

In the group header, add visibility indicator:

```kotlin
if (chatPreview.isGroup) {
    val groupDetails = remember { mutableStateOf<GroupDetails?>(null) }
    
    LaunchedEffect(chatPreview.id) {
        groupDetails.value = NetworkModule.getGroupDetails(chatPreview.id)
    }
    
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(chatPreview.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        
        // Visibility badge
        val badge = when (groupDetails.value?.visibility) {
            "public" -> "🔓"
            else -> "🔒"
        }
        Text(badge, fontSize = 14.sp)
    }
}
```

## 4. ChatScreen.kt - Handle Deep Link Group Joins

Add this to the Chat message handling section:

```kotlin
// At the start of ChatScreen, check if we're joining via invite code
val inviteCode = remember { extractInviteCodeFromIntent(intent) }

LaunchedEffect(inviteCode) {
    if (inviteCode != null && inviteCode.isNotEmpty()) {
        val group = NetworkModule.joinGroupByCode(inviteCode)
        if (group != null) {
            // Successfully joined, navigate to the group
            selectChat(group.id)
        } else {
            showError("Could not join group. Invalid or expired invite code.")
        }
    }
}

// Helper function to extract code from intent/deep link
fun extractInviteCodeFromIntent(intent: Intent?): String? {
    return intent?.data?.lastPathSegment?.takeIf { it.length > 5 }
}
```

## 5. MainActivity.kt - Register Deep Link Scheme

In the MainActivity AndroidManifest.xml (or in Intent Filter if using programmatic approach):

```xml
<activity android:name=".MainActivity">
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="allinechat" android:path="/invite/*" />
        <data android:scheme="https" android:host="allinechat.com" android:path="/join/*" />
    </intent-filter>
</activity>
```

## 6. SettingsScreens.kt - Wire Up Existing UI Stubs

In the settings screens, update these onToggleChanged callbacks:

```kotlin
// For "Allow member invites" toggle
val allowMemberInvites = remember { mutableStateOf(true) }
onToggleChanged = { value ->
    allowMemberInvites.value = value
    // Save to group settings (server call needed)
}

// For "Only admins can pin" toggle
val onlyAdminsCanPin = remember { mutableStateOf(false) }
onToggleChanged = { value ->
    onlyAdminsCanPin.value = value
    // Save to group settings (server call needed)
}

// For "Who can send messages" dropdown
val canSendMessages = remember { mutableStateOf("everyone") }  // or "members-only", "admins-only"
onSelected = { value ->
    canSendMessages.value = value
    // Save to group settings (server call needed)
}
```

## 7. Add GroupVisibilityBadge Composable (Optional Helper)

```kotlin
@Composable
fun GroupVisibilityBadge(
    visibility: String,
    isChannel: Boolean = false
) {
    val (icon, text, color) = when {
        visibility == "public" -> Triple("🔓", "Public", AppTheme.accent)
        else -> Triple("🔒", "Private", AppTheme.textPrimary.copy(alpha = 0.6f))
    }
    
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.1f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(icon, fontSize = 12.sp)
        Text(
            text + (if (isChannel) " Channel" else ""),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            fontFamily = SFFontFamily
        )
    }
}

// Usage in GroupInfoScreen:
GroupVisibilityBadge(
    visibility = groupDetails?.visibility ?: "private",
    isChannel = groupDetails?.isChannel ?: false
)
```

## Testing URLs / Deep Links

To test deep links:

```
# Android internal intent
adb shell am start -a android.intent.action.VIEW -d "allinechat://invite/abc123xyz"

# Via web
https://allinechat.com/join/abc123xyz
```

## Error Handling Template

```kotlin
try {
    val result = NetworkModule.joinGroupByCode(inviteCode)
    when {
        result == null -> showError("Invalid or expired invite code")
        result.requireApproval -> showInfo("Your request to join has been sent for approval")
        else -> {
            showSuccess("You've joined the group!")
            selectChat(result.id)
        }
    }
} catch (e: Exception) {
    showError("Failed to join group: ${e.message}")
}
```

## Summary of Changes

| File | Change | Priority |
|------|--------|----------|
| HomeScreen.kt | Add "Discover" tab/button | HIGH |
| UserInfoScreen.kt | Add visibility settings button + sheets | HIGH |
| ChatScreen.kt | Show visibility badge + handle deep links | MEDIUM |
| MainActivity.kt | Register deep link intent filters | MEDIUM |
| SettingsScreens.kt | Wire up permission toggles (API calls) | MEDIUM |
| GroupCreate.kt | ✅ Already updated | DONE |
| NetworkModule.kt | ✅ Already updated | DONE |
| GroupDiscovery.kt | ✅ New file created | DONE |
| GroupSettingsSheets.kt | ✅ New files created | DONE |
