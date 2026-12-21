/*
 * Copyright (C) 2023 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.bouncer.ui.viewmodel

import androidx.annotation.VisibleForTesting
import com.android.systemui.bouncer.ui.viewmodel.EntryToken.ClearAll
import com.android.systemui.bouncer.ui.viewmodel.EntryToken.Digit

/**
 * Immutable animation state for the PIN display. Digit values stay out of this model.
 *
 * Each [Digit] identifies a dot. A [ClearAll] marker starts each entry, including the first.
 * The display keeps tokens for up to two entries so it can finish animating a rejected attempt
 * while the user starts the next one.
 */
data class PinInputViewModel(
    @get:VisibleForTesting(otherwise = VisibleForTesting.PRIVATE) val input: List<EntryToken>
) {
    init {
        require(input.firstOrNull() is ClearAll) { "input does not begin with a ClearAll token" }
        require(input.zipWithNext().all { it.first < it.second }) {
            "EntryTokens are not sorted by their sequenceNumber"
        }
    }

    /** Number of dots following the most recent [ClearAll] marker. */
    val length: Int = input.lastIndex - input.indexOfLast { it is ClearAll }

    /** Append [newToken], retaining only the entries needed for animation. */
    private constructor(
        previousInput: List<EntryToken>,
        newToken: EntryToken
    ) : this(
        buildList {
            addAll(
                previousInput.subList(previousInput.indexOfLastClearAllToKeep(), previousInput.size)
            )
            add(newToken)
        }
    )

    fun append(): PinInputViewModel = PinInputViewModel(input, Digit())

    /**
     * Delete last digit.
     *
     * This removes the last digit from the input. Returns `this` if the last token is [ClearAll].
     */
    fun deleteLast(): PinInputViewModel {
        if (isEmpty()) return this
        return PinInputViewModel(input.take(input.size - 1))
    }

    /**
     * Appends a [ClearAll] watermark, completing the current pin.
     *
     * Returns `this` if the last token is [ClearAll].
     */
    fun clearAll(): PinInputViewModel {
        if (isEmpty()) return this
        return PinInputViewModel(input, ClearAll())
    }

    fun isEmpty(): Boolean = length == 0

    /**
     * The dot tokens following the specified [ClearAll] marker, up to the next marker or the
     * end of the input.
     *
     * Returns an empty list if the [ClearAll] is not in the input.
     */
    fun getDigits(clearAllMarker: ClearAll): List<Digit> {
        val startIndex = input.indexOf(clearAllMarker) + 1
        if (startIndex == 0 || startIndex == input.size) return emptyList()

        return input.subList(startIndex, input.size).takeWhile { it is Digit }.map { it as Digit }
    }

    /** The most recent [ClearAll] marker. */
    fun mostRecentClearAll(): ClearAll {
        return input.last { it is ClearAll } as ClearAll
    }

    companion object {
        fun empty() = PinInputViewModel(listOf(ClearAll()))
    }
}

/**
 * Pin bouncer entry token with a [sequenceNumber] to indicate input event ordering.
 *
 * Since the model only allows appending/removing [Digit]s from the end, the [sequenceNumber] is
 * strictly increasing in input order of the pin, but not guaranteed to be monotonic or start at a
 * specific number.
 */
sealed interface EntryToken : Comparable<EntryToken> {
    val sequenceNumber: Int

    /** A unique animation key, including when a deleted dot is replaced in the same slot. */
    data class Digit(override val sequenceNumber: Int = nextSequenceNumber++) : EntryToken

    /**
     * Marker to indicate the input is completely cleared, and subsequent [EntryToken]s mark a new
     * pin entry.
     */
    data class ClearAll(override val sequenceNumber: Int = nextSequenceNumber++) : EntryToken

    override fun compareTo(other: EntryToken): Int =
        compareValuesBy(this, other, EntryToken::sequenceNumber)

    companion object {
        private var nextSequenceNumber = 1
    }
}

/**
 * Index of the last [ClearAll] token to keep for a new [PinInputViewModel], so that after appending
 * another [EntryToken], there are at most two pin inputs in the [PinInputViewModel].
 */
private fun List<EntryToken>.indexOfLastClearAllToKeep(): Int {
    require(isNotEmpty() && first() is ClearAll)

    var seenClearAll = 0
    for (i in size - 1 downTo 0) {
        if (get(i) is ClearAll) {
            seenClearAll++
            if (seenClearAll == 2) {
                return i
            }
        }
    }

    // The first element is guaranteed to be a ClearAll marker.
    return 0
}
