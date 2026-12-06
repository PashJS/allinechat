package com.alline.chat

import kotlinx.coroutines.flow.MutableSharedFlow

/** Bus for deep-link group invite codes (allinechat://invite/{code}). */
object GroupInviteBus {
    val code = MutableSharedFlow<String>(extraBufferCapacity = 1)
}
