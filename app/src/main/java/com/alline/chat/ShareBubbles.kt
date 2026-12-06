package com.alline.chat

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Cards for the two share types.
 *
 * Neither draws a real map tile. Fetching one would mean a keyed tile provider,
 * an image request per bubble, and a third party learning every place anyone
 * ever shares — which is a poor trade for decoration in an app that encrypts the
 * coordinates in the first place. The card shows the pin and the coordinates it
 * actually has, and hands off to whatever map app the person already uses.
 */
@Composable
fun LocationMessageBubble(text: String, isFromMe: Boolean) {
    val info = LocationShare.parse(text) ?: return
    LocationCard(
        lat = info.lat,
        lon = info.lon,
        title = info.label.ifBlank { "Shared location" },
        subtitle = null,
        isFromMe = isFromMe,
        live = false
    )
}

/**
 * A shared location, shaped like a message.
 *
 * Rounded square plus the same tail every other bubble now has, so it sits in
 * the conversation instead of beside it. The place name is laid over the map
 * rather than in a strip beneath it: the name and the place it names are the
 * same piece of information, and splitting them into two boxes made the card
 * twice as tall to say the same thing.
 */
@Composable
fun LocationCard(
    lat: Double,
    lon: Double,
    title: String,
    subtitle: String?,
    isFromMe: Boolean,
    live: Boolean
) {
    val context = LocalContext.current
    val shape = remember(isFromMe, AppTheme.bubbleCorner) { TailBubbleShape(isFromMe, AppTheme.bubbleCorner) }
    val surface = if (isFromMe) AppTheme.accent else AppTheme.incomingBubble

    Box(contentAlignment = if (isFromMe) Alignment.BottomEnd else Alignment.BottomStart) {
        // The tail sits behind the card, exactly as it does for a text bubble.
        BubbleTail(isFromMe, surface)

        Box(
            modifier = Modifier
                .width(232.dp)
                .height(176.dp)
                .clip(shape)
                .background(surface)
                .clickable {
                    val geo = android.net.Uri.parse(
                        "geo:$lat,$lon?q=$lat,$lon" +
                            if (title.isNotBlank()) "(${android.net.Uri.encode(title)})" else ""
                    )
                    val ok = runCatching {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, geo))
                        true
                    }.getOrDefault(false)
                    // geo: is the right intent, but a device with no map app
                    // would throw — the web URL always opens somewhere.
                    if (!ok) runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=16/$lat/$lon")
                            )
                        )
                    }
                }
        ) {
            MapPreview(lat = lat, lon = lon, modifier = Modifier.fillMaxSize())

            // The pin, dead centre — which is where the map is centred.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (live) Color(0xFF34C759) else AppTheme.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.LocationOn,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }

            if (live) {
                Text(
                    "LIVE",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = SFFontFamily,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFFFF3B30))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            // A scrim under the label. Map tiles are busy and light, and white
            // text on them is unreadable without something to sit on.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                        )
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    title,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = SFFontFamily,
                    maxLines = 1
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 12.sp,
                        fontFamily = SFFontFamily,
                        maxLines = 1
                    )
                }
            }
        }
    }
}


@Composable
fun ContactMessageBubble(text: String, isFromMe: Boolean) {
    val info = ContactShare.parse(text) ?: return
    val context = LocalContext.current
    val onBubble = if (isFromMe) Color.White else AppTheme.textPrimary
    val initial = info.name.trim().firstOrNull()?.uppercase() ?: "?"

    Column(modifier = Modifier.width(232.dp).padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(rememberAvatarBackdropColor(info.name.ifBlank { info.phone }, null)),
                contentAlignment = Alignment.Center
            ) {
                Text(initial, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    text = info.name.ifBlank { "Contact" },
                    color = onBubble,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (info.phone.isNotBlank()) {
                    Text(
                        text = info.phone,
                        color = onBubble.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }
        }
        if (info.phone.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ContactCardAction("Call", Modifier.weight(1f), onBubble) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_DIAL,
                                android.net.Uri.parse("tel:${info.phone}")
                            )
                        )
                    }
                }
                ContactCardAction("Save", Modifier.weight(1f), onBubble) {
                    // ACTION_INSERT rather than writing directly: the contacts
                    // app owns the confirmation, and the app never needs
                    // WRITE_CONTACTS.
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_INSERT).apply {
                                type = android.provider.ContactsContract.Contacts.CONTENT_TYPE
                                putExtra(android.provider.ContactsContract.Intents.Insert.NAME, info.name)
                                putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, info.phone)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactCardAction(
    label: String,
    modifier: Modifier,
    onBubble: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(onBubble.copy(alpha = 0.14f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = onBubble, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}
