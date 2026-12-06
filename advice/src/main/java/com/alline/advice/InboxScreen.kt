@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.alline.advice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TypeFilter(val label: String, val value: String?) {
    ALL("All", null), UNREAD("Unread", null),
    SUPPORT("Tickets", "support"), APPEAL("Appeals", "appeal"), REPORT("Reports", "report")
}

@Composable
fun InboxScreen(onOpenThread: (String) -> Unit, onLogout: () -> Unit) {
    var threads by remember { mutableStateOf<List<ThreadSummary>>(emptyList()) }
    var counts by remember { mutableStateOf(Counts()) }
    var filter by remember { mutableStateOf(TypeFilter.ALL) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        loading = true
        val type = if (filter == TypeFilter.UNREAD) null else filter.value
        when (val r = Network.threads(type, null, null)) {
            is Network.Result.Ok -> {
                error = null
                val list = r.value.threads
                threads = if (filter == TypeFilter.UNREAD) list.filter { it.unreadForStaff } else list
                counts = r.value.counts
            }
            is Network.Result.Err -> error = r.message
        }
        loading = false
    }

    LaunchedEffect(filter) { load() }
    // Foreground polling — the reliable fallback for accounts without push
    // notifications set up (see FcmHelper). 15s keeps the inbox current
    // without hammering the server for a single-user tool.
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            load()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Alline Advice", fontWeight = FontWeight.Bold)
                        if (counts.unread > 0) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier.clip(CircleShape).background(AllineAccent)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("${counts.unread}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { load() } }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Filled.Logout, contentDescription = "Log out")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TypeFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label) }
                    )
                }
            }

            if (loading && threads.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (error != null && threads.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error ?: "", color = MaterialTheme.colorScheme.error)
                }
            } else if (threads.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nothing here.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                }
            } else {
                LazyColumn {
                    items(threads, key = { it.id }) { t ->
                        ThreadRow(t, onClick = { onOpenThread(t.id) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadRow(t: ThreadSummary, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeBadge(t.type)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (t.isGuest) t.user else "@${t.user}",
                    fontWeight = if (t.unreadForStaff) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 15.sp
                )
                if (t.status != "open") {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "· ${t.status}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                t.subject,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                (if (t.lastFrom == "staff") "You: " else "") + t.lastText,
                fontSize = 13.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )
        }
        if (t.unreadForStaff) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(AllineAccent)
            )
        }
    }
}

@Composable
private fun TypeBadge(type: String) {
    val (label, color) = when (type) {
        "appeal" -> "Appeal" to Color(0xFFB8860B)
        "report" -> "Report" to Color(0xFFD64545)
        else -> "Ticket" to AllineAccent
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}
