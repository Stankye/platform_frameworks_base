// SPDX-License-Identifier: Apache-2.0

package com.android.systemui.biometrics.ui.view

import android.ext.settings.PinScramblingSettings
import androidx.compose.runtime.CompositionLocalProvider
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class CredentialPinViewTest : SysuiTestCase() {
    @get:Rule val composeTestRule = createComposeRule()

    @Test
    fun scrambledPrompt_ignoresOldActionsAndSubmitsDisplayedDigits() {
        PinScramblingSettings.PRIMARY_PIN.put(context, true)
        var submitted: String? = null
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                PlatformTheme {
                    CredentialPinView(
                        onVerify = {
                            submitted = it.toString()
                            null
                        },
                        onSuccess = {},
                        onPinPress = {},
                        isVisible = true,
                        userId = context.userId,
                        isPinEnhancedPrivacyEnabled = true,
                    )
                }
            }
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
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.keyboardview_keycode_enter))
            .performClick()
        composeTestRule.runOnIdle { assertThat(submitted).isEqualTo("007") }
    }
}
