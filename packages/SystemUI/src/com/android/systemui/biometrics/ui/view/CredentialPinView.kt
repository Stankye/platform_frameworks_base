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

package com.android.systemui.biometrics.ui.view

import android.app.admin.DevicePolicyManager
import android.ext.settings.PinScramblingSettings
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import com.android.internal.util.ArrayUtils
import com.android.systemui.Flags.focusAnythingOnBouncer2
import com.android.systemui.bouncer.ui.viewmodel.ActionButtonAppearance
import com.android.systemui.bouncer.ui.viewmodel.PinBouncerButton
import com.android.systemui.bouncer.ui.viewmodel.PinPadConfirmKey
import com.android.systemui.bouncer.ui.viewmodel.PinPadLayout
import com.android.systemui.res.R
import java.nio.CharBuffer
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** [onVerify] must consume the PIN before returning. The view wipes its buffer on return. */
@Composable
fun CredentialPinView(
    onVerify: suspend (CharSequence) -> ByteArray?,
    onSuccess: (ByteArray) -> Unit,
    onPinPress: () -> Unit,
    isVisible: Boolean,
    userId: Int,
    isPinEnhancedPrivacyEnabled: Boolean,
    error: String = "",
    isKeyboardConnected: Boolean = false,
    focusRequester: FocusRequester = remember { FocusRequester() },
) = key(userId, isVisible) {
    // Changing owner or hiding the prompt disposes this input and cancels its verification.
    val pin = remember { ArrayUtils.newNonMovableCharArray(DevicePolicyManager.MAX_PASSWORD_LENGTH) }
    var pinLength by remember { mutableIntStateOf(0) }
    DisposableEffect(pin) { onDispose { ArrayUtils.zeroize(pin) } }
    val scope = rememberCoroutineScope()
    var isFocused by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    val borderColor = colorResource(R.color.bouncer_password_focus_color)
    var focusedButton by remember { mutableStateOf<PinBouncerButton?>(null) }
    val confirmKey = remember { PinPadConfirmKey() }

    val view = LocalView.current
    val context = LocalContext.current
    val accessibilityManager = remember(context) { AccessibilityManager.getInstance(context) }
    var digitMap by remember {
        mutableStateOf(PinPadLayout(PinScramblingSettings.PRIMARY_PIN.get(context, userId)))
    }
    val displayedId = digitMap.id

    // Check the scope at event time, including for actions retained by accessibility services.
    fun inputEnabled() = isVisible && scope.isActive && !isSubmitting

    fun addDigit(digit: Char, playHaptic: Boolean) {
        if (!inputEnabled() || pinLength == pin.size) return
        val previousLength = pinLength
        pin[previousLength] = digit
        pinLength = previousLength + 1
        digitMap = digitMap.afterEdit()
        view.notifyPinTextChanged(
            accessibilityManager = accessibilityManager,
            previousLength = previousLength,
            isPinEnhancedPrivacyEnabled = isPinEnhancedPrivacyEnabled,
            addedDigit = digit,
        )
        if (playHaptic) onPinPress()
    }

    fun deleteDigit(playHaptic: Boolean) {
        if (!inputEnabled() || pinLength == 0) return
        val previousLength = pinLength
        pin[previousLength - 1] = '\u0000'
        pinLength = previousLength - 1
        digitMap = digitMap.afterEdit()
        view.notifyPinTextChanged(
            accessibilityManager = accessibilityManager,
            isPinEnhancedPrivacyEnabled = isPinEnhancedPrivacyEnabled,
            previousLength = previousLength,
        )
        if (playHaptic) onPinPress()
    }

    fun submitPin(playHaptic: Boolean = false) {
        if (!inputEnabled() || pinLength == 0) return
        isSubmitting = true
        scope.launch {
            // Verification reads on a background dispatcher. Disposal must not change its input.
            val submitted = ArrayUtils.newNonMovableCharArray(pinLength)
            val attestation =
                try {
                    pin.copyInto(submitted, endIndex = pinLength)
                    ArrayUtils.zeroize(pin)
                    onVerify(CharBuffer.wrap(submitted).asReadOnlyBuffer())
                } finally {
                    ArrayUtils.zeroize(submitted)
                    pinLength = 0
                    isSubmitting = false
                }
            if (isActive && attestation != null) onSuccess(attestation)
        }
        if (playHaptic) onPinPress()
    }

    LaunchedEffect(isVisible) {
        if (isVisible) focusRequester.requestFocus()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier =
            Modifier.fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { _ -> focusRequester.requestFocus() })
                }
                .testTag("cred_pin_pad")
                .onKeyEvent { event ->
                    if (!inputEnabled()) return@onKeyEvent false
                    val digit = event.getDigitClicked()
                    if (digit != null) {
                        addDigit(digit, playHaptic = false)
                        return@onKeyEvent true
                    }

                    if (event.isBackspace()) {
                        deleteDigit(playHaptic = false)
                        return@onKeyEvent true
                    }

                    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
                        val button = if (focusAnythingOnBouncer2()) focusedButton else null
                        if (
                            confirmKey.shouldActivate(
                                event.type,
                                event.nativeKeyEvent.keyCode,
                                button,
                                displayedId,
                                digitMap,
                            )
                        ) {
                            when (button) {
                                is PinBouncerButton.Digit ->
                                    addDigit(digitMap[button.position].digitToChar(), playHaptic = true)
                                is PinBouncerButton.Backspace -> deleteDigit(playHaptic = true)
                                else -> submitPin()
                            }
                        }
                        return@onKeyEvent true
                    }

                    false
                },
    ) {
        PromptErrorText(error = error)

        val showBorder = isFocused && isKeyboardConnected
        val roundedShape = remember { RoundedCornerShape(16.dp) }
        PinDisplay(
            pinLength = pinLength,
            isKeyboardConnected = isKeyboardConnected,
            modifier =
                Modifier.padding(bottom = 16.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { isFocused = it.isFocused }
                    .focusable()
                    .then(
                        if (showBorder) {
                            Modifier.border(width = 3.dp, color = borderColor, shape = roundedShape)
                        } else {
                            Modifier
                        }
                    ),
        )

        CredentialPinPad(
            onDigitClick = { digit ->
                if (displayedId === digitMap.id) {
                    addDigit(digit.digitToChar(), playHaptic = true)
                }
            },
            onDeleteClick = { deleteDigit(playHaptic = true) },
            onEnterClick = { submitPin(playHaptic = true) },
            isInputEnabled = inputEnabled(),
            deleteButtonAppearance = ActionButtonAppearance.Shown,
            digitMap = digitMap,
            isDigitButtonAnimationEnabled = !isPinEnhancedPrivacyEnabled,
            onButtonFocusChanged = { button, isFocused ->
                if (isFocused) {
                    focusedButton = button
                } else {
                    focusedButton = null
                }
            },
        )
    }
}

private fun KeyEvent.getDigitClicked(): Char? {
    if (this.type != KeyEventType.KeyDown) return null
    return utf16CodePoint.toChar().takeIf { it.isDigit() }
}

private fun KeyEvent.isBackspace(): Boolean {
    if (type != KeyEventType.KeyDown) return false
    return key == Key.Backspace || key == Key.Delete
}

private const val PIN_BULLET = "\u2022"

private fun View.notifyPinTextChanged(
    accessibilityManager: AccessibilityManager,
    previousLength: Int,
    isPinEnhancedPrivacyEnabled: Boolean,
    addedDigit: Char? = null,
) {
    val isDeletion = addedDigit == null
    if (!accessibilityManager.isEnabled || (isDeletion && previousLength <= 0)) return

    val bulletString = PIN_BULLET.repeat(previousLength)

    val event =
        AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED).apply {
            isEnabled = true
            isPassword = true
            beforeText = bulletString

            if (addedDigit != null) {
                val newText = if (isPinEnhancedPrivacyEnabled) PIN_BULLET else addedDigit.toString()
                text.add(bulletString + newText)
                addedCount = 1
                removedCount = 0
                fromIndex = previousLength
            } else {
                text.add(PIN_BULLET.repeat(previousLength - 1))
                addedCount = 0
                removedCount = 1
                fromIndex = previousLength - 1
            }
        }

    sendAccessibilityEventUnchecked(event)
}
