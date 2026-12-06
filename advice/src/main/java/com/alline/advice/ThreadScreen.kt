@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.alline.advice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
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

@Composable
fun ThreadScreen(threadId: String, onBack: () -> Unit) {
    var thread by remember { mutableStateOf<ThreadDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reply by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    suspend fun load(scrollToEnd: Boolean) {
        when (val r = Network.thread(threadId)) {
            is Network.Result.Ok -> {
                error = null
                val prevCount = thread?.messages?.size ?: -1
                thread = r.value
                if (scrollToEnd || r.value.messages.size != prevCount) {
                    if (r.value.messages.isNotEmpty()) listState.animateScrollToItem(r.value.messages.size - 1)
                }
            }
            is Network.Result.Err -> error = r.message
        }
    }

    LaunchedEffect(threadId) { load(scrollToEnd = true) }
    // A conversation you have open deserves fresher polling than the inbox list.
    LaunchedEffect(threadId) {
        while (true) {
            delay(5_000)
            load(scrollToEnd = false)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text(
                            thread?.let { if (it.isGuest) it.user else "@${it.user}" } ?: "…",
                            fontWeight = FontWeight.Bold, fontSize = 16.sp
                        )
                        thread?.let {
                            Text(it.subject, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                        }
                    }
                },
                actions = {
                    Box {
                        AssistChip(
                            onClick = { statusMenu = true },
                            label = { Text(thread?.status ?: "…") }
                        )
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            STATUS_OPTIONS.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s) },
                                    onClick = {
                                        statusMenu = false
                                        scope.launch {
                                            when (val r = Network.setStatus(threadId, s)) {
                                                is Network.Result.Ok -> thread = r.value
                                                is Network.Result.Err -> error = r.message
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
            )
        },
        bottomBar = {
            Column {
                thread?.guestIp?.let {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "Guest · $it",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = reply,
                        onValueChange = { reply = it },
                        placeholder = { Text("Reply…") },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        enabled = reply.isNotBlank() && !sending,
                        onClick = {
                            val text = reply.trim()
                            sending = true
                            scope.launch {
                                when (val r = Network.reply(threadId, text)) {
                                    is Network.Result.Ok -> {
                                        thread = r.value
                                        reply = ""
                                        if (r.value.messages.isNotEmpty()) {
                                            listState.animateScrollToItem(r.value.messages.size - 1)
                                        }
                                    }
                                    is Network.Result.Err -> error = r.message
                                }
                                sending = false
                            }
                        }
                    ) {
                        if (sending) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = AllineAccent)
                    }
                }
            }
        }
    ) { padding ->
        val t = thread
        if (t == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error)
                else CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(t.messages) { m -> MessageBubble(m) }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: SupportMsg) {
    val fromStaff = m.from == "staff"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromStaff) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = if (fromStaff) 18.dp else 4.dp,
                        bottomEnd = if (fromStaff) 4.dp else 18.dp
                    )
                )
                .background(if (fromStaff) AllineAccent else MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                m.text,
                color = if (fromStaff) Color.White else MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp
            )
        }
    }
}
