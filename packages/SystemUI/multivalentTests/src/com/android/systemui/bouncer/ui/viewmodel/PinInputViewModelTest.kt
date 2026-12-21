package com.android.systemui.bouncer.ui.viewmodel

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.systemui.SysuiTestCase
import com.android.systemui.bouncer.ui.viewmodel.EntryToken.ClearAll
import com.android.systemui.bouncer.ui.viewmodel.EntryToken.Digit
import com.android.systemui.bouncer.ui.viewmodel.PinInputSubject.Companion.assertThat
import com.android.systemui.bouncer.ui.viewmodel.PinInputViewModel.Companion.empty
import com.google.common.truth.Fact
import com.google.common.truth.FailureMetadata
import com.google.common.truth.Subject
import com.google.common.truth.Subject.Factory
import com.google.common.truth.Truth.assertAbout
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** The test notation uses D for a dot and C for a [ClearAll] marker. */
@SmallTest
@RunWith(AndroidJUnit4::class)
class PinInputViewModelTest : SysuiTestCase() {

    @Test
    fun create_emptyList_throws() {
        assertThrows(IllegalArgumentException::class.java) { PinInputViewModel(emptyList()) }
    }

    @Test
    fun create_inputWithoutLeadingClearAll_throws() {
        val exception =
            assertThrows(IllegalArgumentException::class.java) {
                PinInputViewModel(listOf(Digit()))
            }
        assertThat(exception).hasMessageThat().contains("does not begin with a ClearAll token")
    }

    @Test
    fun create_inputNotInAscendingOrder_throws() {
        val sentinel = ClearAll()
        val first = Digit()
        val second = Digit()
        // [first] is created before [second] is created, thus their sequence numbers are ordered.
        check(first.sequenceNumber < second.sequenceNumber)

        val exception =
            assertThrows(IllegalArgumentException::class.java) {
                // Passing the [Digit] tokens in reverse order throws.
                PinInputViewModel(listOf(sentinel, second, first))
            }
        assertThat(exception).hasMessageThat().contains("EntryTokens are not sorted")
    }

    @Test
    fun append_digitToEmptyInput() {
        val result = empty().append()
        assertThat(result).matches("CD")
    }

    @Test
    fun append_digitToExistingPin() {
        val subject = pinInput("CD")
        assertThat(subject.append()).matches("CDD")
    }

    @Test
    fun append_withTwoCompletePinsEntered_dropsFirst() {
        val subject = pinInput("CDCDDC")
        val result = subject.append()
        assertThat(result).matches("CDDCD")
        assertThat(result.input.first()).isSameInstanceAs(subject.input[2])
        assertThat(result.length).isEqualTo(1)
    }

    @Test
    fun deleteLast_removesLastDigit() {
        val subject = pinInput("CDD")
        assertThat(subject.deleteLast()).matches("CD")
    }

    @Test
    fun deleteLast_thenAppend_assignsNewAnimationKeyOnlyToReplacedDot() {
        val original = empty().append().append()
        val updated = original.deleteLast().append()
        assertThat(updated.length).isEqualTo(original.length)
        assertThat(updated.input[1]).isSameInstanceAs(original.input[1])
        assertThat(updated.input.last().sequenceNumber)
            .isGreaterThan(original.input.last().sequenceNumber)
    }

    @Test
    fun deleteLast_onEmptyInput_returnsSameInstance() {
        val subject = empty()
        assertThat(subject.deleteLast()).isSameInstanceAs(subject)
    }

    @Test
    fun deleteLast_onInputEndingInClearAll_returnsSameInstance() {
        val subject = pinInput("CDDC")
        assertThat(subject.deleteLast()).isSameInstanceAs(subject)
    }

    @Test
    fun clearAll_appendsClearAllEntryToExistingInput() {
        val subject = pinInput("CDD")
        assertThat(subject.clearAll()).matches("CDDC")
    }

    @Test
    fun clearAll_onInputEndingInClearAll_returnsSameInstance() {
        val subject = pinInput("CDDC")
        assertThat(subject.clearAll()).isSameInstanceAs(subject)
    }

    @Test
    fun clearAll_retainsUpToTwoPinEntries() {
        val subject = pinInput("CDCDD")
        assertThat(subject.clearAll()).matches("CDCDDC")
    }

    @Test
    fun isEmpty_onEmptyInput_returnsTrue() {
        val subject = empty()
        assertThat(subject.isEmpty()).isTrue()
    }

    @Test
    fun isEmpty_whenLastEntryIsDigit_returnsFalse() {
        val subject = pinInput("CDDDD")
        assertThat(subject.isEmpty()).isFalse()
    }

    @Test
    fun isEmpty_whenLastEntryIsClearAll_returnsTrue() {
        val subject = pinInput("CDDDDC")
        assertThat(subject.isEmpty()).isTrue()
    }

    @Test
    fun length_onEmptyInput_isZero() {
        assertThat(empty().length).isEqualTo(0)
    }

    @Test
    fun length_afterEdits_countsRemainingDots() {
        val subject = empty().append().append().deleteLast()
        assertThat(subject.length).isEqualTo(1)
    }

    @Test
    fun length_withMultipleEntries_countsOnlyCurrentDots() {
        val subject = pinInput("CDDDDCDD")
        assertThat(subject.length).isEqualTo(2)
    }

    @Test
    fun length_afterClearAll_isZeroWhilePreviousDotsAnimate() {
        val subject = pinInput("CDD")
        val cleared = subject.clearAll()
        assertThat(cleared.length).isEqualTo(0)
        assertThat(cleared.getDigits(subject.mostRecentClearAll())).hasSize(2)
    }

    @Test
    fun mostRecentClearAllMarker_onEmptyInput_returnsSentinel() {
        val subject = empty()
        val sentinel = subject.input[0] as ClearAll

        assertThat(subject.mostRecentClearAll()).isSameInstanceAs(sentinel)
    }

    @Test
    fun mostRecentClearAllMarker_whenLastEntryIsDigit_returnsSentinel() {
        val subject = pinInput("CDDDD")
        val sentinel = subject.input[0] as ClearAll

        assertThat(subject.mostRecentClearAll()).isSameInstanceAs(sentinel)
    }

    @Test
    fun mostRecentClearAllMarker_withMultiplePins_returnsLastMarker() {
        val subject = pinInput("CDDDDCDD")
        val lastMarker = subject.input[5] as ClearAll

        assertThat(subject.mostRecentClearAll()).isSameInstanceAs(lastMarker)
    }

    @Test
    fun mostRecentClearAllMarker_whenLastEntryIsClearAll_returnsLastEntry() {
        val subject = pinInput("CDDDDC")
        val lastEntry = subject.input[5] as ClearAll

        assertThat(subject.mostRecentClearAll()).isSameInstanceAs(lastEntry)
    }

    @Test
    fun getDigits_invalidClearAllMarker_onEmptyInput_returnsEmptyList() {
        val subject = empty()
        assertThat(subject.getDigits(ClearAll())).isEmpty()
    }

    @Test
    fun getDigits_invalidClearAllMarker_whenLastEntryIsDigit_returnsEmptyList() {
        val subject = pinInput("CDDDD")
        assertThat(subject.getDigits(ClearAll())).isEmpty()
    }

    @Test
    fun getDigits_firstMarker_returnsOnlyFirstEntryTokens() {
        val subject = pinInput("CDDDDCDD")
        val marker = subject.input[0] as ClearAll

        assertThat(subject.getDigits(marker)).isEqualTo(subject.input.subList(1, 5))
    }

    @Test
    fun getDigits_lastMarker_returnsOnlyCurrentEntryTokens() {
        val subject = pinInput("CDDDDCDD")
        val marker = subject.input[5] as ClearAll

        assertThat(subject.getDigits(marker)).isEqualTo(subject.input.drop(6))
    }

    @Test
    fun entryToken_equality() {
        val clearAll = ClearAll()
        val dot = Digit()

        assertThat(dot).isEqualTo(dot.copy())
        assertThat(dot).isNotEqualTo(Digit())
        assertThat(clearAll).isEqualTo(clearAll.copy())
        assertThat(clearAll).isNotEqualTo(ClearAll())
        assertThat(dot).isNotEqualTo(ClearAll(sequenceNumber = dot.sequenceNumber))
    }

    private fun pinInput(mnemonics: String): PinInputViewModel {
        return PinInputViewModel(
            mnemonics.map {
                when (it) {
                    'C' -> ClearAll()
                    'D' -> Digit()
                    else -> throw AssertionError()
                }
            }
        )
    }
}

private class PinInputSubject
private constructor(metadata: FailureMetadata, private val actual: PinInputViewModel?) :
    Subject(metadata, actual) {

    fun matches(mnemonics: String) {
        val actualMnemonics =
            actual?.input
                ?.map { entry ->
                    when (entry) {
                        is Digit -> 'D'
                        is ClearAll -> 'C'
                    }
                }
                ?.joinToString(separator = "")

        if (mnemonics != actualMnemonics) {
            failWithActual(
                Fact.simpleFact(
                    "expected pin input to be '$mnemonics' but is '$actualMnemonics' instead"
                )
            )
        }
    }

    companion object {
        fun assertThat(input: PinInputViewModel): PinInputSubject =
            assertAbout(Factory(::PinInputSubject)).that(input)
    }
}
