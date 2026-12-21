// SPDX-License-Identifier: Apache-2.0

import com.android.systemui.bouncer.ui.viewmodel.AuthenticationRequestQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/** Exercise the production queue with synthetic buffers and real coroutine cancellation. */
fun main() = runBlocking {
    fun wipe(buffer: ByteArray) {
        check(buffer[0] == 1.toByte()) { "Request discarded twice" }
        buffer.fill(0)
    }

    val queue = AuthenticationRequestQueue(::wipe)
    val runs = 55
    repeat(runs) { turns ->
        val buffers = List(100) { byteArrayOf(1) }
        val started = CompletableDeferred<Unit>()
        val consumer = launch {
            queue.collectLatest { buffer ->
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    wipe(buffer)
                }
            }
        }
        queue.submit(buffers.first())
        started.await()
        // Fill the queue while the first request is active. Stop at different points during
        // cancellation of the previous request and delivery of the next one.
        buffers.drop(1).forEach(queue::submit)
        repeat(turns) { yield() }
        consumer.cancelAndJoin()
        check(buffers.all { it[0] == 0.toByte() }) { "Unwiped request after $turns yields" }
    }
    println("All $runs cancellation runs wiped every synthetic request exactly once.")
}
