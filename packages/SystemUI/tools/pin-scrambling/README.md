# Testing per-digit PIN scrambling

This experiment changes the existing [GrapheneOS PIN scrambling](https://grapheneos.org/features#pin-scrambling)
switches in SystemUI on `17-qpr2`. When a switch is on, the keypad starts scrambled and
reshuffles after each accepted digit, deletion or user-initiated clear. Switching it off
keeps the standard layout. The previous once-per-entry behavior remains available on
the unmodified branch. There is no new Settings option.

The primary lock screen, fingerprint second factor and SIM PIN/PUK use their respective
settings. The system device-credential prompt used by apps follows the credential
owner's primary setting. This change does not affect custom keypads drawn by apps.
Delete and Enter stay put. Hardware number keys keep their literal values.

Read the [threat model and memory lifecycle](THREAT_MODEL.md) for the assumptions,
remaining exposure and checks required before deployment.

## What changes for an observer

Consider someone who can see where a finger taps but cannot read the labels. With one
layout for the whole PIN, two successive taps in the same slot always mean a repeated
digit. With a fresh independent permutation, the next intended digit is equally likely
to be in any of the ten slots. This holds even when the digit repeats.

| Chance of returning to the same slot | Repeated digit | Different digit |
| --- | ---: | ---: |
| One shuffle per entry | 100% | 0% |
| Independent shuffle after each edit | 10% | 10% |

The calculation assumes accurate taps. A label may stay in its old position by chance.
Forcing every label to move would make a same-slot tap evidence that the digit changed.

This removes the direct link between digit repetition and finger travel. **The timing
benefit is an open question.** People may still prepare or visually locate repeated
digits faster. Anyone who can read the labels and follow the taps can still see the
input. The PIN's entropy and verification rules are unchanged.

## Run the layout check

From the root of `frameworks/base` with a JDK and Kotlin compiler installed, run

```sh
kotlinc packages/SystemUI/src/com/android/systemui/bouncer/ui/viewmodel/PinPadLayout.kt \
  packages/SystemUI/tools/pin-scrambling/CheckLayout.kt -include-runtime -d /tmp/check-layout.jar
java -jar /tmp/check-layout.jar
```

The check exercises the production Kotlin layout without an Android build. It checks
the fixed keypad and one million scrambled updates for complete permutations and stable
previous snapshots. For each position it compares a repeat with a different digit, cycling
through all nine alternatives. The one-layout row is the exact baseline. The two sampled
frequencies should be close to 10% and will vary across runs.

## Reproduce the cancellation check

Use the Kotlin distribution's coroutines JAR. On Linux or macOS, set `KOTLIN_HOME`
to the directory containing the compiler's `lib` directory and run

```sh
coroutines="$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar"
kotlinc -cp "$coroutines" \
  packages/SystemUI/src/com/android/systemui/bouncer/ui/viewmodel/AuthenticationRequestQueue.kt \
  packages/SystemUI/tools/pin-scrambling/CheckCancellation.kt -d /tmp/check-cancellation.jar
kotlin -cp "/tmp/check-cancellation.jar:$coroutines" CheckCancellationKt
```

This test submits 100 synthetic buffers in each of 55 runs. It stops the consumer at
different points while the queue is handing off a new request and cancelling the
previous one. Every buffer must be wiped exactly once. This checks ownership under
cancellation and queue overflow. Native erasure still needs a device test.

## Compare tapping rhythm and usability

Open [study.html](study.html) locally in a phone browser. Use only the six-digit codes
it generates. The page runs offline, keeps summary data in memory and has no network
dependencies. Reload to clear it. SystemUI itself collects no study data.

1. Use the same phone, hand, finger and posture throughout. Enter the 16 codes at a
   natural pace. The sixth tap submits automatically.
2. The page randomly chooses ABBA or BAAB, in blocks of four. A shuffles once per code
   and B shuffles after each edit. In each mode the targets balance repeats and changes
   at every adjacent pair of positions. Eight clean entries give 20 gaps of each kind.
3. For each mode, compare the mean time between clicks for changed digits with the mean
   for repeated digits. Only correct entries without corrections contribute to these
   means. Compare the **absolute gap difference** between modes. A smaller gap with B
   supports the hypothesis for that session. Also compare total entry time, first-try
   success, wrong codes and deletes. Excluding mistakes can bias the gap measurement.
4. For a stronger test, run both orders across multiple consenting participants. Report
   the paired change in the absolute gap for each person and a confidence interval
   resampled by participant. Decide in advance what increase in time and errors is
   acceptable. Repeat with memorized throwaway codes on a separate test keypad. Seeing
   a prompted code in a browser differs from unlocking a phone from memory.

Similar means alone do not establish that all timing information is gone. Do not
instrument real unlocks, record credentials or collect raw touch traces.

## Check the Android integration

Use a full matching GrapheneOS source tree with the changes in `frameworks/base`.
After initializing the Android build environment and selecting the test target, run

```sh
m SystemUI
atest SystemUiRoboTests:com.android.systemui.bouncer.ui.viewmodel.PinInputViewModelTest \
      SystemUiRoboTests:com.android.systemui.bouncer.ui.viewmodel.PinBouncerViewModelTest \
      SystemUiRoboTests:com.android.systemui.bouncer.PinBouncerIntegrationTest \
      SystemUiRoboTests:com.android.systemui.bouncer.domain.interactor.BouncerInteractorTest \
      SystemUiRoboTests:com.android.systemui.authentication.domain.interactor.AuthenticationInteractorTest \
      SystemUiRoboTests:com.android.systemui.deviceentry.domain.interactor.BiometricSecondFactorInteractorTest
atest SystemUITests:com.android.systemui.bouncer.ui.composable.PinBouncerTest \
      SystemUITests:com.android.systemui.biometrics.ui.view.CredentialPinViewTest
```

On a test build, use disposable credentials and a simulated SIM. Check the following
before relying on the change.

- Exercise each setting independently, both on and off, including a second user.
  Verify repeated digits, zero, deletion, long-press clear, retry and auto-confirm.
- Confirm that pressing down, dragging away, an empty deletion, lockout and a rejected
  extra digit leave the layout alone. Hold a digit, type a hardware digit, then release
  the held key. Only the hardware digit should be added.
- Confirm that keyboard focus stays on the same slot and Enter uses the visible label.
  Check TalkBack labels, enhanced PIN privacy, large text, rotation and both orientations
  of the device-credential prompt. Watch for missed taps and lingering press highlights.

## Evidence and precedent

[WINK, section 7.2](https://www.cs.ou.edu/~songf/papers/CCS22_extend.pdf#page=12)
proposes per-digit randomization as a defense against position and timing cues.
[PIN Scrambler](https://eprints.gla.ac.uk/282931/) found that scrambling once per entry
slowed entry and improved resistance to observation. Neither establishes how much this
GrapheneOS change reduces timing differences.

[SECURAM's SafeLogic Stealth](https://securamsys.com/products/products-safelogic-stealth-lock-set-standard)
supports a randomized safe keypad. Its product page does not specify automatic changes
after each digit. The [Payment Pebble security policy, page 13](https://www.pcisecuritystandards.org/ptsdocs/4-60228PL-THB-18322_Rev1.11_Security_Policy_for_Payment_Pebble_tCR2.1_PED-1611348979.24527.pdf#page=13)
explicitly describes a fresh layout after each digit or correction on a two-device
payment terminal.
