// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.bouncer.ui.viewmodel

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow

/** Owns each request until the single active bouncer starts processing it. */
internal class AuthenticationRequestQueue<T : Any>(private val discard: (T) -> Unit) {
    private val channel = Channel<T>(Channel.BUFFERED, onUndeliveredElement = discard)

    fun submit(request: T) {
        // A failed trySend does not invoke onUndeliveredElement.
        if (channel.trySend(request).isFailure) discard(request)
    }

    /** Once [process] starts, it owns the request even if its caller is cancelled. */
    suspend fun collectLatest(process: suspend (T) -> Unit) {
        // collectLatest can suspend while cancelling its previous action. During that gap
        // the request has left the channel, but no verifier owns it yet.
        var pending: T? = null
        val requests = channel.receiveAsFlow().onEach { pending = it }
        try {
            requests.collectLatest { request ->
                pending = null
                process(request)
            }
        } finally {
            pending?.let(discard)
            // Never replay queued attempts when the bouncer reopens.
            while (true) {
                val queued = channel.tryReceive().getOrNull() ?: break
                discard(queued)
            }
        }
    }
}
