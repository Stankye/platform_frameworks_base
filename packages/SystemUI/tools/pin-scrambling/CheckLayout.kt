// SPDX-License-Identifier: Apache-2.0

import com.android.systemui.bouncer.ui.viewmodel.PinPadLayout
import java.util.Locale

/** Host-side check of the actual SystemUI layout code. Uses no credentials or input events. */
fun main() {
    val standard = PinPadLayout(scrambled = false)
    check((0..9).all { standard[it] == it })
    check(standard.afterEdit() === standard)

    val trials = 1_000_000
    var repeats = 0
    var changes = 0
    var layout = PinPadLayout(scrambled = true)
    repeat(trials) { trial ->
        val position = trial % 10
        val previousDigit = layout[position]
        val next = layout.afterEdit()
        check(next !== layout)
        check(layout[position] == previousDigit)
        var seen = 0
        for (slot in 0..9) {
            val digit = next[slot]
            check(digit in 0..9)
            seen = seen or (1 shl digit)
        }
        check(seen == 0x3ff)
        if (next[position] == previousDigit) repeats++
        val offset = 1 + (trial / 10) % 9
        if (next[position] == (previousDigit + offset) % 10) changes++
        layout = next
    }
    println("Checked $trials keypad updates. Same-position frequency by next digit:")
    println("One layout per entry: repeated 100%, different 0%")
    System.out.printf(
        Locale.ROOT,
        "One layout per edit:  repeated %.3f%%, different %.3f%%%n",
        100.0 * repeats / trials,
        100.0 * changes / trials,
    )
}
