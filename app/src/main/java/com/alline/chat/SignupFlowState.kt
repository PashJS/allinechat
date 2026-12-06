package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One-shot flag: the user just finished creating an account, so the inbox
 * should greet them with the birthday sheet. Process-scoped on purpose — it
 * must not survive a restart and re-ask.
 */
object SignupFlowState {
    var justRegistered by mutableStateOf(false)
}
