// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.biometrics.ui.view

import android.ext.settings.PinScramblingSettings
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.compose.theme.PlatformTheme
import com.android.systemui.SysuiTestCase
import com.android.systemui.res.R
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class CredentialPinViewTest : SysuiTestCase() {
    @get:Rule val composeTestRule = createComposeRule()

    private fun showPrompt(
        userId: () -> Int = { context.userId },
        isVisible: () -> Boolean = { true },
        onPinPress: () -> Unit = {},
        onSuccess: (ByteArray) -> Unit = {},
        onVerify: suspend (CharSequence) -> ByteArray?,
    ) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                PlatformTheme {
                    CredentialPinView(
                        onVerify = onVerify,
                        onSuccess = onSuccess,
                        onPinPress = onPinPress,
                        isVisible = isVisible(),
                        userId = userId(),
                        isPinEnhancedPrivacyEnabled = true,
                    )
                }
            }
        }
    }

    private fun submit() {
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.keyboardview_keycode_enter))
            .performClick()
    }

    @Test
    fun scrambledPrompt_ignoresOldActionsAndWipesFailedSubmission() {
        PinScramblingSettings.PRIMARY_PIN.put(context, true)
        var submitted: CharSequence? = null
        showPrompt {
            assertThat(it.contentEquals("007")).isTrue()
            submitted = it
            null
        }

        val oldKey = composeTestRule.onNodeWithText("0").fetchSemanticsNode()
        val oldClick = oldKey.config[SemanticsActions.OnClick].action!!
        composeTestRule.runOnIdle {
            oldClick()
            oldClick()
        }
        composeTestRule.onNodeWithText("0").performClick()
        composeTestRule.onNodeWithText("2").performClick()
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.keyboardview_keycode_delete))
            .performClick()
        composeTestRule.onNodeWithText("7").performClick()
        submit()
        composeTestRule.runOnIdle { assertThat(submitted!!.all { it == '\u0000' }).isTrue() }
    }

    @Test
    fun successfulSubmission_wipesBeforeNotifyingCaller() {
        var submitted: CharSequence? = null
        var notified = false
        showPrompt(
            onSuccess = {
                assertThat(submitted!!.all { it == '\u0000' }).isTrue()
                notified = true
            }
        ) {
            assertThat(it.contentEquals("9")).isTrue()
            submitted = it
            byteArrayOf(1)
        }
        composeTestRule.onNodeWithText("9").performClick()
        submit()
        composeTestRule.runOnIdle { assertThat(notified).isTrue() }
    }

    @Test
    fun hidingPrompt_cancelsVerificationAndWipesItsInput() {
        var visible by mutableStateOf(true)
        var submitted: CharSequence? = null
        showPrompt(isVisible = { visible }) {
            submitted = it
            awaitCancellation()
        }
        composeTestRule.onNodeWithText("4").performClick()
        submit()
        composeTestRule.runOnIdle {
            assertThat(submitted!!.contentEquals("4")).isTrue()
            visible = false
        }
        composeTestRule.runOnIdle { assertThat(submitted!!.all { it == '\u0000' }).isTrue() }
    }

    @Test
    fun changingOwner_discardsPendingDigitsAndDisablesOldActions() {
        var owner by mutableIntStateOf(context.userId)
        Settings.Secure.putIntForUser(
            context.contentResolver,
            Settings.Secure.SCRAMBLE_PIN_LAYOUT_PRIMARY,
            0,
            owner + 1,
        )
        var presses = 0
        var submissions = 0
        showPrompt(userId = { owner }, onPinPress = { presses++ }) {
            submissions++
            null
        }
        composeTestRule.onNodeWithText("1").performClick()
        val oldKey = composeTestRule.onNodeWithText("2").fetchSemanticsNode()
        val oldClick = oldKey.config[SemanticsActions.OnClick].action!!
        composeTestRule.runOnIdle { owner++ }
        composeTestRule.runOnIdle { oldClick() }
        submit()
        composeTestRule.runOnIdle {
            assertThat(presses).isEqualTo(1)
            assertThat(submissions).isEqualTo(0)
        }
    }
}
