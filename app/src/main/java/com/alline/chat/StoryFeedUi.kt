package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

/**
 * The horizontal stories row shown at the top of the inbox: a "Your Story" cell
 * (tap to add a story instantly) followed by every contact/chat peer who has an
 * active story, unseen first. Data comes from [StoryFeedState].
 */
@Composable
fun InboxStoriesRow(
    user: UserInfo,
    onAddStory: () -> Unit,
    onOpenUser: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val authors = StoryFeedState.orderedAuthors()
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        // ── Your Story ──
        item(key = "__your_story__") {
            StoryCell(
                label = androidx.compose.ui.res.stringResource(R.string.chats_your_story),
                labelColor = AppTheme.textPrimary
            ) {
                Box(
                    contentAlignment = Alignment.BottomEnd,
                    modifier = Modifier.onGloballyPositioned {
                        StoryFeedState.cellBounds[user.username.lowercase()] = it.boundsInRoot()
                    }
                ) {
                    StoryRingAvatar(
                        name = user.username,
                        // Live value, not the login-time snapshot — this is the
                        // ring that kept showing the previous picture.
                        avatarUrl = MyProfileState.avatarOr(user.avatar),
                        hasStory = StoryFeedState.myHasStory.value,
                        seen = false,
                        size = 58.dp,
                        fontSize = 22.sp,
                        // Whirls while a story is uploading, settles when live.
                        spinning = StoryFeedState.publishing.value,
                        onClick = if (StoryFeedState.myHasStory.value)
                            ({ onOpenUser(user.username) }) else onAddStory
                    )
                    // "+" badge — the always-there "add without thinking" affordance.
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(AppTheme.screenBg)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(AppTheme.accent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onAddStory
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Add, "Add story", tint = Color.White, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
        // ── Contacts with stories ──
        items(items = authors, key = { it.username }) { entry ->
            StoryCell(
                label = entry.displayName.ifBlank { entry.username },
                labelColor = if (StoryFeedState.isUnseen(entry.username))
                    AppTheme.textPrimary else AppTheme.textSecondary
            ) {
                StoryRingAvatar(
                    name = entry.displayName.ifBlank { entry.username },
                    avatarUrl = entry.avatar,
                    hasStory = true,
                    seen = !StoryFeedState.isUnseen(entry.username),
                    size = 58.dp,
                    fontSize = 22.sp,
                    modifier = Modifier.onGloballyPositioned {
                        StoryFeedState.cellBounds[entry.username.lowercase()] = it.boundsInRoot()
                    },
                    onClick = { onOpenUser(entry.username) }
                )
            }
        }
        // ── FOMO preview: fake story circles (no real story behind them) ──
        if (FomoState.enabled) {
            items(items = FomoState.storyNames, key = { "fomo_$it" }) { name ->
                StoryCell(label = name, labelColor = AppTheme.textPrimary) {
                    StoryRingAvatar(
                        name = name,
                        avatarUrl = null,
                        hasStory = true,
                        seen = false,
                        size = 58.dp,
                        fontSize = 22.sp,
                        onClick = {}
                    )
                }
            }
        }
    }
}

/** A small red count badge (FOMO preview) — used over tab icons. */
@Composable
fun FomoBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 17.dp, minHeight = 17.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(Color(0xFFFF3B30))
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SFFontFamily
        )
    }
}

/** FOMO preview: an "event happening soon" reminder pill under the stories row. */
@Composable
fun FomoReminderBanner(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.accent.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = FomoState.reminder,
            color = AppTheme.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = SFFontFamily,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "Join",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SFFontFamily,
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(AppTheme.accent)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun StoryCell(
    label: String,
    labelColor: Color,
    avatar: @Composable () -> Unit
) {
    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        avatar()
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            color = labelColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = SFFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Full-screen viewer for a user's active stories — the full experience lives
 * in [StoryPagerViewer]: open/close scale animation from the tapped circle,
 * segmented progress, hold-to-pause, cube swipes between authors, private
 * replies, likes and comments.
 */
@Composable
fun UserStoriesViewer(
    username: String,
    me: String,
    onDismiss: () -> Unit
) {
    val uLc = username.trim().lowercase()
    val isMe = uLc == me.trim().lowercase()
    // Cube-swipe order: the feed's author order (unseen first). Your own story
    // views alone; a tapped author not in the feed (edge case) views alone too.
    val users = remember(uLc) {
        if (isMe) listOf(uLc)
        else {
            val ordered = StoryFeedState.orderedAuthors().map { it.username }
            if (ordered.contains(uLc)) ordered else listOf(uLc) + ordered
        }
    }
    StoryPagerViewer(
        users = users,
        startIndex = users.indexOf(uLc).coerceAtLeast(0),
        me = me,
        sourceBounds = StoryFeedState.cellBounds[uLc],
        onDismiss = onDismiss
    )
}
