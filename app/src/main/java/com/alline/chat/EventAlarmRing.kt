package com.alline.chat

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * The screen an event alarm rings on. Shows over the lock screen and turns
 * the display on, the way a clock app's alarm does. It owns nothing: the
 * sound, the timeout and the state all live in [EventAlarmService], so this
 * can be closed, reopened from the notification, or never shown at all
 * (phone in use → heads-up notification instead) without the alarm changing.
 */
class AlarmRingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val eventId = intent.getStringExtra(EventAlarms.EXTRA_EVENT_ID) ?: ""

        setContent {
            val ringing by EventAlarmService.ringing.collectAsState()
            // Stopped from the notification (or it timed out): nothing left to show.
            var seen by remember { mutableStateOf(false) }
            LaunchedEffect(ringing) {
                if (ringing != null) seen = true
                else if (seen) finish()
                else { delay(1_500); if (EventAlarmService.ringing.value == null) finish() }
            }
            val a = ringing ?: EventAlarms.of(this, eventId)
            if (a != null) {
                AlarmRingScreen(
                    alarm = a,
                    onSnooze = {
                        startService(EventAlarmService.intent(this, EventAlarmService.ACTION_SNOOZE, a.key))
                        finish()
                    },
                    onStop = {
                        startService(EventAlarmService.intent(this, EventAlarmService.ACTION_STOP, a.key))
                        finish()
                    },
                    onOpen = {
                        startService(EventAlarmService.intent(this, EventAlarmService.ACTION_STOP, a.key))
                        startActivity(EventAlarms.openEventIntent(this, a.chatId, a.eventId))
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun AlarmRingScreen(
    alarm: EventAlarms.Local,
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    onOpen: () -> Unit
) {
    val look = EventAppearances.of(alarm.appearance)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }

    // Entrance: the content rises and settles.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val rise by animateFloatAsState(if (shown) 0f else 40f, spring(dampingRatio = 0.72f, stiffness = 220f), label = "rise")
    val fade by animateFloatAsState(if (shown) 1f else 0f, tween(420), label = "fade")

    val t = rememberInfiniteTransition(label = "ring")
    val swing by t.animateFloat(
        initialValue = 0f, targetValue = 0f,
        animationSpec = infiniteRepeatable(keyframes {
            durationMillis = 1_100
            0f at 0; 16f at 110; -14f at 220; 10f at 330; -6f at 440; 0f at 600; 0f at 1_100
        }),
        label = "swing"
    )
    val waves = (0 until 3).map { i ->
        t.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart, StartOffset(i * 800)),
            label = "wave$i"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(look.colors))
    ) {
        // Keep the white type legible on every look, the pale Minimal included.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (look.id == "minimal") 0.6f else 0.32f)))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp)
                .graphicsLayer { translationY = rise.dp.toPx(); alpha = fade },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(modifier = Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                for (w in waves) {
                    val p = w.value
                    Box(
                        Modifier
                            .size(110.dp)
                            .graphicsLayer { scaleX = 1f + p * 1.4f; scaleY = 1f + p * 1.4f; alpha = (1f - p) * 0.8f }
                            .border(2.dp, Color.White.copy(alpha = 0.6f), CircleShape)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(110.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f))
                        .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Notifications, null, tint = Color.White,
                        modifier = Modifier.size(50.dp).graphicsLayer {
                            rotationZ = swing
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.12f)
                        }
                    )
                }
            }
            Spacer(Modifier.height(30.dp))
            Text(
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)),
                color = Color.White, fontSize = 68.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2).sp
            )
            Spacer(Modifier.height(10.dp))
            Text(
                alarm.title.ifBlank { "Event alarm" },
                color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                EventAlarms.whenLine(alarm, now) + if (alarm.locationName.isNotBlank()) " · " + alarm.locationName else "",
                color = Color.White.copy(alpha = 0.82f), fontSize = 15.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(44.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RingButton("Snooze 5 min", solid = false, modifier = Modifier.width(150.dp), onClick = onSnooze)
                RingButton("Stop", solid = true, modifier = Modifier.width(150.dp), onClick = onStop)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Open event",
                color = Color.White.copy(alpha = 0.88f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun RingButton(label: String, solid: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, spring(stiffness = 600f), label = "press")
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(50))
            .background(if (solid) Color.White else Color.White.copy(alpha = 0.2f))
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(vertical = 17.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (solid) Color(0xFF1C1C1E) else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}
