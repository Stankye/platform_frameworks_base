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

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.ext.settings.PinScramblingSettings
import android.view.KeyEvent.KEYCODE_0
import android.view.KeyEvent.KEYCODE_9
import android.view.KeyEvent.KEYCODE_DEL
import android.view.KeyEvent.KEYCODE_NUMPAD_0
import android.view.KeyEvent.KEYCODE_NUMPAD_9
import android.view.KeyEvent.isConfirmKey
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.android.app.tracing.coroutines.launchTraced as launch
import com.android.internal.util.ArrayUtils
import com.android.keyguard.PinShapeAdapter
import com.android.keyguard.domain.interactor.KeyguardKeyboardInteractor
import com.android.systemui.Flags
import com.android.systemui.Flags.focusAnythingOnBouncer2
import com.android.systemui.accessibility.domain.interactor.AccessibilityInteractor
import com.android.systemui.authentication.shared.model.AuthenticationMethodModel
import com.android.systemui.authentication.shared.model.PinSnapshot
import com.android.systemui.bouncer.domain.interactor.BouncerInteractor
import com.android.systemui.bouncer.domain.interactor.SimBouncerInteractor
import com.android.systemui.bouncer.ui.helper.BouncerHapticPlayer
import com.android.systemui.res.R
import com.android.systemui.user.domain.interactor.SelectedUserInteractor
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow

/** Holds UI state and handles user input for the PIN code bouncer UI. */
class PinBouncerViewModel
@AssistedInject
constructor(
    private val applicationContext: Context,
    private val selectedUserInteractor: SelectedUserInteractor,
    interactor: BouncerInteractor,
    private val simBouncerInteractor: SimBouncerInteractor,
    keyguardKeyboardInteractor: KeyguardKeyboardInteractor,
    a11yInteractor: AccessibilityInteractor,
    @Assisted bouncerHapticPlayer: BouncerHapticPlayer,
    @Assisted isInputEnabled: () -> Boolean,
    @Assisted private val onIntentionalUserInput: () -> Unit,
    @Assisted override val authenticationMethod: AuthenticationMethodModel,
) :
    AuthMethodBouncerViewModel(
        interactor = interactor,
        isInputEnabled = isInputEnabled,
        traceName = "PinBouncerViewModel",
        bouncerHapticPlayer = bouncerHapticPlayer,
    ) {
    val isTouchExplorationEnabled by a11yInteractor.isTouchExplorationEnabled.hydratedStateOf(false)

    /**
     * Whether the sim-related UI in the pin view is showing.
     *
     * This UI is used to unlock a locked sim.
     */
    val isSimAreaVisible = authenticationMethod == AuthenticationMethodModel.Sim
    val isLockedEsim: StateFlow<Boolean?> = simBouncerInteractor.isLockedEsim
    val errorDialogMessage: StateFlow<String?> = simBouncerInteractor.errorDialogMessage

    val isPinDisplayBorderVisible: Flow<Boolean> =
        keyguardKeyboardInteractor.isAnyKeyboardConnected.map { isAnyKeyboardConnected ->
            isAnyKeyboardConnected && Flags.pinInputFieldStyledFocusState()
        }

    val isSimUnlockingDialogVisible: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val pinShapes = PinShapeAdapter(applicationContext)

    /** Whether this is the PIN pad of the biometric second factor. */
    private val isBiometricSecondFactor =
        authenticationMethod == AuthenticationMethodModel.BiometricSecondFactorPin

    private val isAutoConfirmEnabled: StateFlow<Boolean> =
        if (isBiometricSecondFactor) {
            interactor.isBiometricSecondFactorAutoConfirmEnabled
        } else {
            interactor.isAutoConfirmEnabled
        }

    val isPinEnhancedPrivacyEnabled: StateFlow<Boolean> =
        if (isBiometricSecondFactor) {
            interactor.isBiometricSecondFactorPinEnhancedPrivacyEnabled
        } else {
            interactor.isPinEnhancedPrivacyEnabled
        }

    private val hintedPinLengthSetting: StateFlow<Int?> =
        if (isBiometricSecondFactor) {
            interactor.biometricSecondFactorHintedPinLength
        } else {
            interactor.hintedPinLength
        }

    private var ownerId = selectedUserInteractor.getSelectedUserId()

    private fun newLayout() =
        PinPadLayout(isPinScramblingEnabled(applicationContext, authenticationMethod, ownerId))

    var digitMap by mutableStateOf(newLayout())
        private set

    // Hardware Enter can arrive between a layout change and the next composition.
    private var displayedLayoutId = digitMap.id

    fun onLayoutDisplayed(id: Any) {
        displayedLayoutId = id
    }

    // Only animation markers leave the view model via pinInput. Never put PIN values in Compose.
    private val pin = ArrayUtils.newNonMovableByteArray(DevicePolicyManager.MAX_PASSWORD_LENGTH)
    private val mutablePinInput = MutableStateFlow(PinInputViewModel.empty())
    val pinInput = mutablePinInput.asStateFlow()
    val enteredPinLength by pinInput.map { it.length }.hydratedStateOf(initialValue = 0)

    private val _hintedPinLength = MutableStateFlow<Int?>(null)
    /** The length of the PIN for which we should show a hint. */
    val hintedPinLength: StateFlow<Int?> = _hintedPinLength.asStateFlow()

    /**
     * If `true`, some element of PinBouncer currently has keyboard focus.
     *
     * This is unused if the [com.android.systemui.Flags.focusAnythingOnBouncer2] flag is enabled.
     */
    private var isLegacyFocused: Boolean by mutableStateOf(false)

    /** If `true`, some element of BouncerContent currently has keyboard focus. */
    private var bouncerContentHasFocus: Boolean by mutableStateOf(false)

    /** If `true`, the [PinInputDisplay] is focused ([bouncerContentHasFocus] will be true too). */
    private var pinInputIsFocused: Boolean by mutableStateOf(false)

    /** If `true`, the [PinInputDisplay] should be re-focused. */
    private var refocusPinInput: Boolean by mutableStateOf(false)

    private var pinInputGainedFocusAtLeastOnce: Boolean by mutableStateOf(false)

    /** Whether explicitly focusing the PinInputDisplay is allowed. */
    private val allowExplicitPinInputFocus: Boolean
        get() =
            focusAnythingOnBouncer2() &&
                isInputEnabled() &&
                // Explicitly changing focus causes an announcement when touch exploration is
                // enabled, so only do it once in that case.
                // Note that this has the drawback of losing keyboard focus after mouse presses (if
                // touch exploration is enabled) due to b/460186780.
                (!isTouchExplorationEnabled || !pinInputGainedFocusAtLeastOnce)

    /** Whether the PinBouncer UI should request keyboard focus. */
    val isPinInputFocusRequested: Boolean
        get() =
            focusAnythingOnBouncer2() &&
                allowExplicitPinInputFocus &&
                (!bouncerContentHasFocus || (!pinInputIsFocused && refocusPinInput)) &&
                !wasSuccessfullyAuthenticated

    /** Whether the PinBouncer UI should request keyboard focus. */
    val isLegacyFocusRequested: Boolean
        get() =
            !focusAnythingOnBouncer2() &&
                isInputEnabled() &&
                !isLegacyFocused &&
                !wasSuccessfullyAuthenticated

    private var focusedButton: PinBouncerButton? = null
    private val confirmKey = PinPadConfirmKey()

    /** Appearance of the backspace button. */
    val backspaceButtonAppearance: ActionButtonAppearance by
        combine(mutablePinInput, isAutoConfirmEnabled, ::computeBackspaceButtonAppearance)
            .hydratedStateOf(
                initialValue =
                    computeBackspaceButtonAppearance(
                        mutablePinInput.value,
                        isAutoConfirmEnabled.value,
                    )
            )

    /** Appearance of the confirm button. */
    val confirmButtonAppearance: ActionButtonAppearance by
        isAutoConfirmEnabled
            .map { confirmButtonAppearance(it) }
            .hydratedStateOf(
                traceName = "confirmButtonAppearance",
                initialValue = confirmButtonAppearance(isAutoConfirmEnabled.value),
            )

    override val lockoutMessageId = R.string.kg_too_many_failed_pin_attempts_dialog_message

    private val requests = Channel<Request>(Channel.BUFFERED)

    override suspend fun onActivated(): Nothing {
        pinInputGainedFocusAtLeastOnce = false
        coroutineScope {
            launch { super.onActivated() }
                .invokeOnCompletion { simBouncerInteractor.resetSimPukUserInput() }
            launch {
                // A switch between two PIN users can keep the same view model alive.
                selectedUserInteractor.selectedUser.collect { userId ->
                    if (userId != ownerId) {
                        ownerId = userId
                        resetKeypad()
                        if (isSimAreaVisible) simBouncerInteractor.resetSimPukUserInput()
                    }
                }
            }
            launch {
                requests.receiveAsFlow().collect { request ->
                    when (request) {
                        is OnErrorDialogDismissed -> {
                            simBouncerInteractor.onErrorDialogDismissed()
                        }
                        is OnAuthenticateButtonClickedForSim -> {
                            isSimUnlockingDialogVisible.value = true
                            try {
                                snapshot().use { simBouncerInteractor.verifySim(it) }
                            } finally {
                                isSimUnlockingDialogVisible.value = false
                                clearInput()
                            }
                        }
                    }
                }
            }
            launch { simBouncerInteractor.subId.collect { onResetSimFlow() } }
            launch {
                if (isSimAreaVisible) {
                        flowOf(null)
                    } else {
                        hintedPinLengthSetting
                    }
                    .collect { _hintedPinLength.value = it }
            }
            launch { mutablePinInput.collect { readyToTryAuthenticate = !it.isEmpty() } }
            launch {
                isPinEnhancedPrivacyEnabled
                    .map { !it }
                    .collect { _isDigitButtonAnimationEnabled.value = it }
            }
            awaitCancellation()
        }
    }

    private fun resetKeypad() {
        clearInput()
        confirmKey.reset()
        focusedButton = null
        digitMap = newLayout()
    }

    override suspend fun onDeactivated() {
        resetKeypad()
        if (isBiometricSecondFactor) {
            interactor.onBiometricSecondFactorUiHidden()
        }
    }

    /** Notifies that the user dismissed the sim pin error dialog. */
    fun onErrorDialogDismissed() {
        requests.trySend(OnErrorDialogDismissed)
    }

    private val _isDigitButtonAnimationEnabled =
        MutableStateFlow(!isPinEnhancedPrivacyEnabled.value)
    /**
     * Whether the digit buttons should be animated when touched. Note that this doesn't affect the
     * delete or enter buttons; those should always animate.
     */
    val isDigitButtonAnimationEnabled: StateFlow<Boolean> =
        _isDigitButtonAnimationEnabled.asStateFlow()

    /** Returns the previous length for accessibility, or null if the input was rejected. */
    fun onPinButtonClicked(input: Int): Int? {
        if (ownerId != selectedUserInteractor.getSelectedUserId()) return null
        val state = pinInput.value
        val hint = hintedPinLength.value
        if (!isInputEnabled() || input !in 0..9 || state.length >= pin.size) return null
        if (hint != null && state.length >= hint) return null

        onIntentionalUserInput()
        pin[state.length] = input.toByte()
        mutablePinInput.value = state.append()
        digitMap = digitMap.afterEdit()
        // Only some lengths have a visible hint. Otherwise the verifier checks the actual length.
        val canAutoConfirm = hint == null || state.length + 1 == hint
        if (!isSimAreaVisible && isAutoConfirmEnabled.value && canAutoConfirm) {
            tryAuthenticate(useAutoConfirm = true)
        }
        return state.length
    }

    /** Notifies that the user clicked the backspace button. */
    fun onBackspaceButtonClicked() {
        val state = pinInput.value
        if (!isInputEnabled() || state.isEmpty()) return
        pin[state.length - 1] = 0
        mutablePinInput.value = state.deleteLast()
        digitMap = digitMap.afterEdit()
    }

    fun onBackspaceButtonPressed() {
        onDown()

        bouncerHapticPlayer.playDeleteKeyPressFeedback()
    }

    /** Notifies that the user long-pressed the backspace button. */
    fun onBackspaceButtonLongPressed() {
        bouncerHapticPlayer.playDeleteKeyLongPressedFeedback()
        if (!isInputEnabled() || mutablePinInput.value.isEmpty()) return
        clearInput()
        digitMap = digitMap.afterEdit()
    }

    /** Notifies that the user clicked the "enter" button. */
    fun onAuthenticateButtonClicked() {
        if (!isInputEnabled() || ownerId != selectedUserInteractor.getSelectedUserId()) return
        if (authenticationMethod == AuthenticationMethodModel.Sim) {
            requests.trySend(OnAuthenticateButtonClickedForSim)
        } else {
            tryAuthenticate(useAutoConfirm = false)
        }
    }

    fun onDisableEsimButtonClicked() {
        simBouncerInteractor.disableEsim()
    }

    /** Resets the sim screen and shows a default message. */
    private fun onResetSimFlow() {
        simBouncerInteractor.resetSimPukUserInput()
        clearInput()
    }

    override fun clearInput() {
        ArrayUtils.zeroize(pin)
        mutablePinInput.value = mutablePinInput.value.clearAll()
    }

    private fun snapshot() = PinSnapshot(pin, pinInput.value.length, ownerId)

    override fun getInput(): List<Any> = snapshot()

    private fun computeBackspaceButtonAppearance(
        pinInput: PinInputViewModel,
        isAutoConfirmEnabled: Boolean,
    ): ActionButtonAppearance {
        val isEmpty = pinInput.isEmpty()

        return when {
            isAutoConfirmEnabled && isEmpty -> ActionButtonAppearance.Hidden
            isAutoConfirmEnabled -> ActionButtonAppearance.Subtle
            else -> ActionButtonAppearance.Shown
        }
    }

    /**
     * Notifies that a key event has occurred.
     *
     * @return `true` when the [KeyEvent] was consumed as user input on bouncer; `false` otherwise.
     */
    override fun onKeyEvent(type: KeyEventType, keyCode: Int): Boolean {
        if (isConfirmKey(keyCode)) {
            val button = if (focusAnythingOnBouncer2()) focusedButton else null
            if (confirmKey.shouldActivate(type, keyCode, button, displayedLayoutId, digitMap)) {
                when (button) {
                    is PinBouncerButton.Digit -> onPinButtonClicked(digitMap[button.position])
                    is PinBouncerButton.Backspace -> onBackspaceButtonClicked()
                    else -> onAuthenticateButtonClicked()
                }
            }
            return true
        }

        if (type != KeyEventType.KeyDown) return false

        return when (keyCode) {
            KEYCODE_DEL -> {
                onBackspaceButtonClicked()
                ensurePinInputIsFocused()
                true
            }
            in KEYCODE_0..KEYCODE_9 -> {
                onPinButtonClicked(keyCode - KEYCODE_0)
                ensurePinInputIsFocused()
                true
            }
            in KEYCODE_NUMPAD_0..KEYCODE_NUMPAD_9 -> {
                onPinButtonClicked(keyCode - KEYCODE_NUMPAD_0)
                ensurePinInputIsFocused()
                true
            }
            else -> false
        }
    }

    /**
     * Re-focuses the PinInputDisplay, even if some other part of BounceerContent has focus.
     *
     * This is used e.g. after a PIN digit has been entered by keyboard, so pressing "Enter"
     * afterwards has the desired effect of confirming the input.
     */
    private fun ensurePinInputIsFocused() {
        if (!focusAnythingOnBouncer2()) {
            return
        }

        if (allowExplicitPinInputFocus && !pinInputIsFocused) {
            refocusPinInput = true
        }
    }

    /**
     * Notifies that the user has pressed down on a digit button. This function also performs haptic
     * feedback.
     */
    fun onDigitButtonDown() {
        // This ends up calling FalsingInteractor#avoidGesture() each time a PIN button is touched.
        // It helps make sure that legitimate touch in the PIN bouncer isn't treated as false touch.
        super.onDown()

        bouncerHapticPlayer.playNumpadKeyFeedback()
    }

    /**
     * Invoked when keyboard focus state of PinBouncer changes.
     *
     * @param isFocused `true` means that any element of PinBouncer has keyboard focus.
     */
    fun onLegacyFocusChanged(isFocused: Boolean) {
        this.isLegacyFocused = isFocused
    }

    /**
     * Invoked when keyboard focus state of a PinBouncer PIN Pad button changes.
     *
     * @param button describes which button has gained/lost focus
     * @param isFocused `true` means that that [button] is now focused.
     */
    fun onButtonFocusChanged(button: PinBouncerButton, isFocused: Boolean) {
        if (!focusAnythingOnBouncer2()) {
            return
        }

        focusedButton = if (isFocused) button else null
    }

    override fun onBouncerContentFocusChanged(hasFocus: Boolean) {
        if (!focusAnythingOnBouncer2()) {
            return
        }

        this.bouncerContentHasFocus = hasFocus
        if (hasFocus) {
            this.pinInputGainedFocusAtLeastOnce = true
        }
    }

    fun onPinInputFocusChanged(isFocused: Boolean) {
        if (!focusAnythingOnBouncer2()) {
            return
        }

        this.pinInputIsFocused = isFocused
        this.refocusPinInput = false
    }

    private fun confirmButtonAppearance(isAutoConfirmEnabled: Boolean): ActionButtonAppearance {
        return if (isAutoConfirmEnabled) {
            ActionButtonAppearance.Hidden
        } else {
            ActionButtonAppearance.Shown
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(
            isInputEnabled: () -> Boolean,
            onIntentionalUserInput: () -> Unit,
            authenticationMethod: AuthenticationMethodModel,
            bouncerHapticPlayer: BouncerHapticPlayer,
        ): PinBouncerViewModel
    }

    private sealed interface Request

    private data object OnErrorDialogDismissed : Request

    private data object OnAuthenticateButtonClickedForSim : Request
}

private fun isPinScramblingEnabled(
    context: Context,
    authenticationMethod: AuthenticationMethodModel,
    userId: Int,
): Boolean {
    val setting = when (authenticationMethod) {
        AuthenticationMethodModel.Pin ->
            PinScramblingSettings.PRIMARY_PIN
        AuthenticationMethodModel.BiometricSecondFactorPin ->
            PinScramblingSettings.SECONDARY_PIN
        AuthenticationMethodModel.Sim ->
            PinScramblingSettings.SIM_PIN
        else ->
            return false
    }
    return setting.get(context, userId)
}

/** Appearance of pin-pad action buttons. */
enum class ActionButtonAppearance {
    /** Button must not be shown. */
    Hidden,

    /** Button is shown, but with no background to make it less prominent. */
    Subtle,

    /** Button is shown. */
    Shown,
}

/** Represents a button on the PIN pad of the PinBouncer. */
sealed interface PinBouncerButton {
    // Focus stays at the same position when the labels change.
    data class Digit(val position: Int) : PinBouncerButton

    class Backspace : PinBouncerButton

    class Confirm : PinBouncerButton
}

/** A held confirm key must never activate a different button or a newly displayed digit. */
internal class PinPadConfirmKey {
    private class Press(val code: Int, val button: PinBouncerButton?, val layoutId: Any)

    private var press: Press? = null

    fun reset() {
        press = null
    }

    fun shouldActivate(
        type: KeyEventType,
        code: Int,
        button: PinBouncerButton?,
        displayedId: Any,
        layout: PinPadLayout,
    ): Boolean {
        if (type == KeyEventType.KeyDown && press == null) {
            press = Press(code, button, displayedId)
        }
        if (type != KeyEventType.KeyUp) return false
        val down = press ?: return false
        reset()
        if (down.code != code || down.button != button) return false
        return button !is PinBouncerButton.Digit ||
            (down.layoutId === displayedId && displayedId === layout.id)
    }
}
