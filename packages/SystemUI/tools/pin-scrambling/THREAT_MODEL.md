# Per-digit PIN scrambling in SystemUI

**Status. Experimental.** The goal is to reduce what an observer learns about
repeated digits from finger movement. A second goal is to limit how long SystemUI
keeps the digits in memory. Neither goal changes the PIN, its entropy, the verifier,
the configured attempt limits or lockout policy.

## What observers can learn

Assume the user enables scrambling, enters the intended digits correctly and waits
for each new layout. Trust Android's random generator, SystemUI and the credential
verification services. Consider an observer who knows the design.

| Observer or failure | Expected protection | Remaining exposure |
| --- | --- | --- |
| Someone sees tap positions but cannot read the labels | Each accepted edit draws a new permutation. The next intended digit is in the previous slot with probability 1/10, whether or not it repeats. | Number of taps, corrections, action keys and pauses remain visible. |
| Someone hears taps or measures time between them | Repeated digits no longer guarantee a short movement. | Recall and visual search may still be faster for a repeat. Timing resistance needs human measurements. |
| A camera sees the labels and the finger | No protection against a clear recording of both. | Each tap can be read directly. Moving targets can lengthen exposure and increase mistakes. |
| An accessibility service or a privileged process sees input | Enhanced PIN privacy masks added digits in text-change announcements. | With privacy off, an announcement can contain the latest digit. A service that sees labels and actions can observe input. A compromised OS can read live buffers. |
| A gesture crosses a layout change | Digit actions check the layout identity. A held Enter also needs matching focus and key events. | A very fast second tap may be discarded. A Compose commit does not prove a physical display has refreshed. |
| A different input path is used | The existing primary, second-factor and SIM settings remain separate. The Compose credential prompt uses the credential owner's primary setting. | Scrambling off, literal hardware keys, other UI implementations and app-owned keypads offer no such position guarantee. |

## Randomness and state

[PinPadLayout](../../src/com/android/systemui/bouncer/ui/viewmodel/PinPadLayout.kt)
starts from all ten digits and passes a private, shared
[SecureRandom](https://developer.android.com/reference/java/security/SecureRandom)
directly to [Collections.shuffle](https://developer.android.com/reference/java/util/Collections#shuffle(java.util.List,%20java.util.Random)).
The platform supplies the seed. There is no clock seed, deterministic fallback,
custom random arithmetic or forced movement. Requiring every label to move would
rule out a repeat whenever two taps land in the same slot. Even an identical
layout is valid by chance.

A layout contains no PIN and no link to its predecessor. A press can retain a
frame identifier without retaining the permutation. Compose and the graphics stack
can still hold old labels while a frame is in flight. The layout check in the
[test guide](README.md#run-the-layout-check) catches mapping and distribution
regressions. It cannot establish that future random values are unpredictable.

## Where PIN digits live

1. **Lock screen and second factor.** [PinBouncerViewModel](../../src/com/android/systemui/bouncer/ui/viewmodel/PinBouncerViewModel.kt)
   accepts 0–9 up to the platform length limit. Its private non-movable byte array
   holds the active digits. Delete overwrites one slot. Clear and deactivation
   wipe the array. A selected-user change clears the entry and reloads the new
   user's scrambling setting. Animation tokens carry dot identities and entry boundaries.
   Length, editing history and the timing of display changes are still observable.
2. **Verification.** A [PinSnapshot](../../src/com/android/systemui/authentication/shared/model/PinSnapshot.kt)
   owns a separate non-movable character array so edits cannot change a submitted
   attempt. It carries the original user ID, and its string representation is
   redacted. A stale owner or method causes the primary check to be skipped. The
   repository receives the owner's ID before dispatching the check to a background
   thread. The second factor checks the pending fingerprint's owner. The
   [request queue](../../src/com/android/systemui/bouncer/ui/viewmodel/AuthenticationRequestQueue.kt)
   discards rejected and undelivered requests and drains pending requests on
   shutdown. This includes a [handoff gap](README.md#reproduce-the-cancellation-check)
   while the consumer is cancelling its previous action. Once an
   application-scoped check starts, cancellation of the UI must not erase input
   still being read. The snapshot is wiped after
   [LockscreenCredential.createPin](../../../../core/java/com/android/internal/widget/LockscreenCredential.java)
   copies it, with completion cleanup for skipped or cancelled checks. The
   credential is closed after checking. With auto-confirm and a hidden length the
   verifier can receive partial PINs to check their length.
3. **System credential prompt.** [CredentialPinView](../../src/com/android/systemui/biometrics/ui/view/CredentialPinView.kt)
   keeps characters in a non-movable array and exposes the length to the dot
   display. It wipes the editable array on submission or disposal, including
   visibility and owner changes. The verifier borrows a read-only view of a separate
   array until its suspend call returns or throws. A finally block wipes that array.
4. **Limits.** [ArrayUtils.zeroize](../../../../core/java/com/android/internal/util/ArrayUtils.java)
   covers the arrays this code owns. This is no guarantee of erasure from registers,
   runtime temporaries, events, IPC, crash dumps or downstream services. SIM
   PIN/PUK handling uses existing string-based telephony APIs and can retain
   intermediate values across steps. Legacy generic list callers can still create
   strings. The experimental code adds no PIN logging, telemetry or touch recording.

## Before deployment

- Build the matching GrapheneOS tree and run the [Android tests](README.md#check-the-android-integration).
  Exercise both privacy settings, TalkBack, multiple users, screen off, rotation,
  keyboard focus, rapid and overlapping taps, cancellation, retries and lockouts.
  Confirm stale input never reaches a new user or a different authentication method.
- On a disposable test build, verify native zeroization at delete, clear, deactivation,
  failed sends, skipped checks and normal, exceptional and cancelled verification.
  Use synthetic credentials and assert buffer contents in the test process. Keep
  secrets and raw input out of logs and test artifacts.
- Run the [counterbalanced timing study](README.md#compare-tapping-rhythm-and-usability)
  with throwaway codes. Measure errors, total time and the within-person change in
  repeat timing. A smaller average difference alone cannot establish that timing
  is safe. Check accessibility and lockout risk before changing any default.
