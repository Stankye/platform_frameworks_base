// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.authentication.shared.model

import com.android.internal.util.ArrayUtils
import com.android.internal.widget.LockscreenCredential
import java.nio.CharBuffer

/**
 * One verification attempt, independent of subsequent UI edits. The bouncer accepts Lists for all
 * authentication methods. Keep PIN digits in one wipeable array behind that interface.
 */
internal class PinSnapshot(pin: ByteArray, override val size: Int, val userId: Int) :
    AbstractList<Int>(), AutoCloseable {
    private val chars = ArrayUtils.newNonMovableCharArray(size)

    init {
        for (i in chars.indices) chars[i] = pin[i].toInt().digitToChar()
    }

    override fun get(index: Int): Int = chars[index].digitToInt()

    override fun toString(): String = "[redacted]"

    // createPin copies synchronously. No need to keep this copy through the verification IPC.
    fun toCredential(): LockscreenCredential =
        use { LockscreenCredential.createPin(CharBuffer.wrap(chars)) }

    override fun close() {
        // Also called on completion for attempts that never reached toCredential().
        ArrayUtils.zeroize(chars)
    }
}
