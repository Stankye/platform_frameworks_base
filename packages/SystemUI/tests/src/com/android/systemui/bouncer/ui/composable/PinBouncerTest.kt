/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.systemui.bouncer.ui.composable

import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.compose.theme.PlatformTheme
import com.android.systemui.SysuiTestCase
import com.android.systemui.authentication.shared.model.AuthenticationMethodModel
import com.android.systemui.bouncer.ui.viewmodel.PinBouncerViewModel
import com.android.systemui.bouncer.ui.viewmodel.pinBouncerViewModelFactory
import com.android.systemui.haptics.msdl.bouncerHapticPlayer
import com.android.systemui.res.R
import com.android.systemui.testKosmos
import com.android.systemui.user.domain.interactor.selectedUserInteractor
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SmallTest
class PinBouncerTest : SysuiTestCase() {

    private val kosmos = testKosmos()

    @get:Rule val composeTestRule = createComposeRule()

    private fun showPad(scrambled: Boolean): PinBouncerViewModel {
        Settings.Secure.putIntForUser(
            context.contentResolver,
            Settings.Secure.SCRAMBLE_PIN_LAYOUT_PRIMARY,
            if (scrambled) 1 else 0,
            kosmos.selectedUserInteractor.getSelectedUserId(),
        )
        val viewModel =
            kosmos.pinBouncerViewModelFactory.create(
                isInputEnabled = { true },
                onIntentionalUserInput = {},
                authenticationMethod = AuthenticationMethodModel.Pin,
                bouncerHapticPlayer = kosmos.bouncerHapticPlayer,
            )
        composeTestRule.setContent {
            PlatformTheme {
                PinPad(
                    viewModel = viewModel,
                    verticalSpacing = 12.dp,
                    modifier = Modifier.size(400.dp),
                )
            }
        }
        composeTestRule.waitForIdle()
        return viewModel
    }

    @Test
    fun scrambledPad_repeatedTapsByLabelEnterTheDisplayedDigit() {
        val viewModel = showPad(scrambled = true)
        repeat(2) {
            val before = viewModel.digitMap
            composeTestRule.onNodeWithText("0").performClick()
            composeTestRule.waitForIdle()
            assertThat(viewModel.digitMap).isNotSameInstanceAs(before)
            for (digit in 0..9) {
                composeTestRule.onNodeWithText(digit.toString()).assertExists()
            }
        }
        assertThat(viewModel.pinInput.value.length).isEqualTo(2)
    }

    @Test
    fun scrambledPad_releasingHeldKeyAfterLayoutChangeDoesNotEnterAnotherDigit() {
        val viewModel = showPad(scrambled = true)
        val initial = viewModel.digitMap
        composeTestRule.onNodeWithText("3").performTouchInput { down(center) }
        composeTestRule.runOnIdle {
            assertThat(viewModel.digitMap).isSameInstanceAs(initial)
            viewModel.onPinButtonClicked(7)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onRoot().performTouchInput { up() }
        composeTestRule.waitForIdle()
        assertThat(viewModel.pinInput.value.length).isEqualTo(1)
    }

    @Test
    fun cancelledTouchAndLongPress_doNotBlockNextTap() {
        val viewModel = showPad(scrambled = true)
        val before = viewModel.digitMap
        composeTestRule.onNodeWithText("5").performTouchInput {
            down(center)
            cancel()
        }
        composeTestRule.runOnIdle { assertThat(viewModel.digitMap).isSameInstanceAs(before) }
        composeTestRule.onNodeWithText("5").performClick()
        composeTestRule.onNodeWithText("6").performClick()
        val delete =
            composeTestRule.onNodeWithContentDescription(
                context.getString(R.string.keyboardview_keycode_delete)
            )
        delete.performTouchInput { longClick() }
        composeTestRule.runOnIdle { assertThat(viewModel.pinInput.value.length).isEqualTo(0) }
        composeTestRule.onNodeWithText("6").performClick()
        composeTestRule.onNodeWithText("5").performClick()
        delete.performClick()
        composeTestRule.runOnIdle { assertThat(viewModel.pinInput.value.length).isEqualTo(1) }
    }

    @Test
    fun pinPad_buttonsHaveCorrectSemantics() {
        showPad(scrambled = false)

        // Check digit buttons
        for (i in 0..9) {
            val digitNode =
                composeTestRule
                    .onNodeWithText(i.toString())
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }

        // Check action buttons
        val deleteDescription = context.getString(R.string.keyboardview_keycode_delete)
        composeTestRule
            .onNodeWithContentDescription(deleteDescription)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

        val enterDescription = context.getString(R.string.keyboardview_keycode_enter)
        composeTestRule
            .onNodeWithContentDescription(enterDescription)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }
}
