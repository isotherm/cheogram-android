# Keypad calling

Optional keypad navigation and telephone number entry for Cheogram. It uses the
existing XMPP/Jingle call engine and discovered PSTN gateways; it does not require
the Android default-dialer role or change the system's default outgoing account.

## Interface

Settings → Interface → Keypad calling mode offers Automatic, On and Off.
Automatic uses Android's touchscreen feature/configuration and 12-key keyboard
configuration, without manufacturer or model checks. Off preserves ordinary
navigation. On overrides inaccurate device feature declarations.

In keypad mode:

* The launcher opens the phone dialpad after account setup. Chats remain accessible.
* Digits, star and pound enter a telephone number; hold 0 for +. Green places a call
  through the selected PSTN gateway. Delete removes a digit; red clears the number
  or closes an empty dialpad. Full international numbers are recommended.
* Green answers an incoming call. Red rejects, cancels or hangs up according to
  the actual call state. Connected calls accept numeric keys as DTMF.
* Left softkey advances focus; right softkey opens the menu. A Back menu item is
  provided. Optional Back, contacts and speaker keys can be assigned.
* Settings accepts left to return and right/OK to open an item. Text fields and
  sliders keep their arrow-key behavior. Settings dialogs accept Back.

Key assignments are configurable for vendor key codes. Numeric/navigation keys
and power/sleep/wake keys cannot be assigned. Standard Android Back retains its
normal dispatch behavior. Mapping a key cannot override interception by Android.

The optional **End calls when the phone sleeps** fallback is disabled by default.
Enable it only on devices where Android consumes the red key and sleeps instead.
It ends/rejects a call on true device sleep, including sleep for other reasons;
interactive proximity blanking is ignored. This is not global key interception.

**Show incoming calls from standby** supplements the full-screen notification on
Android 6–9 in keypad mode, respecting quiet hours. Android 10+ keeps the existing
notification path. Delivery still depends on network and vendor background policy.

Number entry validates ordinary phone numbers, not short/service codes. Speaker
switching only uses routes reported by Android. Font sizes follow normal system
settings. This change does not add a smaller-font preference or microphone-source
workarounds.

## Build and verification

Build the standard application ID (`com.cheogram.android`) with JDK 17 and SDK 36:

```sh
./gradlew assembleCheogramFreeDebug
./gradlew testCheogramFreeDebugUnitTest \
  --tests '*KeypadCallActionTest' --tests '*RtpCancellationTest'
./gradlew -PkeypadTestsOnly assembleCheogramFreeDebugAndroidTest
adb shell am instrument -w \
  -e class eu.siacs.conversations.test.KeypadDialerTest,eu.siacs.conversations.test.KeypadSettingsNavigationTest \
  com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
```

`keypadTestsOnly` selects the keypad instrumentation classes because unrelated
legacy screenshot/database tests reference removed APIs. Instrumentation changes
restore modified preferences afterward and do not place calls or add accounts.
Use a test device/account; Android tests still launch activities.

Call-session handoff fixes are included because red must cancel the live session
when an outgoing proposal has already been consumed. Regression tests cover peer
lookup, cancellation across that handoff, and stale-session isolation.

Hardware acceptance still requires outgoing and incoming calls, two-way audio,
DTMF, green/red, vendor softkeys, standby delivery and reconnect. Previously six
instrumentation checks passed on WP820; LG app-managed echo audio worked but red
was intercepted. Neither observation establishes full compatibility for this
cleaned branch. Native Telecom integration is separate from the in-app controls.

Package cloning for restricted firmware is a downstream packaging operation,
performed after building the ordinary APK. It is intentionally absent from Gradle
configuration and this feature's runtime code.

## Validation of the cleaned branch (2026-12-10)

The normal debug APK and focused instrumentation APK both build. All seven
call-policy/cancellation unit tests pass. Instrumentation was compiled, not rerun
on hardware for this branch. The local linked worktree needs an external Gradle
init script to point the old grgit plugin at the original repository and to use
a writable debug-keystore copy; neither environment workaround is an upstream
source change.
