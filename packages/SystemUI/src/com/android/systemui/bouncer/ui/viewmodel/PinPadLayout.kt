// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.bouncer.ui.viewmodel

import java.security.SecureRandom
import java.util.Collections

/** One keypad snapshot. Positions are numbered by their digits on the standard keypad. */
class PinPadLayout(private val scrambled: Boolean) {
    // A gesture can identify the frame it started on without retaining that frame's keypad.
    val id = Any()

    private val digits = MutableList(10) { it }

    init {
        if (scrambled) Collections.shuffle(digits, secureRandom)
    }

    operator fun get(position: Int): Int = digits[position]

    // Allow a digit to stay put by chance. Forcing a move would reveal information about repeats.
    fun afterEdit(): PinPadLayout = if (scrambled) PinPadLayout(scrambled = true) else this

    private companion object {
        val secureRandom = SecureRandom()
    }
}
