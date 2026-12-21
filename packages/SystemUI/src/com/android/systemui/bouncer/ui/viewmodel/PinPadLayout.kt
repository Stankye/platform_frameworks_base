// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.bouncer.ui.viewmodel

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** One keypad snapshot. Positions are numbered by their digits on the standard keypad. */
class PinPadLayout private constructor(private val random: Random?) {
    constructor(scrambled: Boolean) : this(if (scrambled) SecureRandom().asKotlinRandom() else null)

    private val digits = IntArray(10) { it }.apply { if (random != null) shuffle(random) }

    operator fun get(position: Int): Int = digits[position]

    // Allow a digit to stay put by chance. Forcing a move would reveal information about repeats.
    fun afterEdit(): PinPadLayout = if (random == null) this else PinPadLayout(random)
}
