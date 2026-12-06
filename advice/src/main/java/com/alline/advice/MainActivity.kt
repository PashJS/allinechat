package com.alline.advice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

/**
 * Standalone staff app for the Alline Advice inbox. Single-activity, three
 * screens (Login / Inbox / Thread), no navigation-compose dependency needed
 * for something this small — a sealed state held right here.
 */
class MainActivity : ComponentActivity() {

    private var pendingThreadId: String? = null

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SessionStore.init(this)
        pendingThreadId = intent?.getStringExtra("threadId")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            AdviceTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val loggedIn = SessionStore.token != null
                    var screen by remember { mutableStateOf<Screen>(if (loggedIn) Screen.Inbox else Screen.Login) }
                    var openThreadId by remember { mutableStateOf(pendingThreadId) }
                    val scope = rememberCoroutineScope()

                    // A notification tap while the app is already running (singleTop)
                    // updates `intent` on this Activity but doesn't recompose on its
                    // own — poll the field we stashed in onNewIntent.
                    LaunchedEffect(Unit) {
                        while (true) {
                            val id = pendingThreadId
                            if (id != null && SessionStore.token != null) {
                                openThreadId = id
                                pendingThreadId = null
                                screen = Screen.Thread(id)
                            }
                            kotlinx.coroutines.delay(400)
                        }
                    }

                    LaunchedEffect(SessionStore.token) {
                        if (SessionStore.token != null) {
                            FcmHelper.registerToken(this@MainActivity)
                            if (screen is Screen.Login) {
                                screen = openThreadId?.let { Screen.Thread(it) } ?: Screen.Inbox
                            }
                        }
                    }

                    when (val s = screen) {
                        is Screen.Login -> LoginScreen(
                            onLoggedIn = { screen = Screen.Inbox }
                        )
                        is Screen.Inbox -> InboxScreen(
                            onOpenThread = { screen = Screen.Thread(it) },
                            onLogout = {
                                scope.launch {
                                    Network.logout()
                                    FcmHelper.unregisterToken(this@MainActivity)
                                    SessionStore.clear()
                                    screen = Screen.Login
                                }
                            }
                        )
                        is Screen.Thread -> ThreadScreen(
                            threadId = s.id,
                            onBack = { screen = Screen.Inbox }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingThreadId = intent.getStringExtra("threadId") ?: pendingThreadId
    }
}

sealed class Screen {
    object Login : Screen()
    object Inbox : Screen()
    data class Thread(val id: String) : Screen()
}
