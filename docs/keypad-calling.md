# Keypad controls

The current integration keeps green/red call handling, configurable softkeys,
back navigation, and incoming-call wake behavior. It uses Cheogram's existing
conversation and call screens. The custom dialpad activity, menu shortcut, and
launcher redirect have been removed; the stock SIP dialer serves bridged calls.
The earlier dialpad implementation remains in feature-branch history.

Device-specific key codes can be assigned under Settings → Interface. No fixed
Grandstream softkey codes are assumed.

The cleaned keypad proposal is merged into this branch. Standard Android Back
uses its normal dispatch path; custom back keys still navigate explicitly.
Power, sleep, and wake keys cannot be assigned as app softkeys. Ending a call
when the device sleeps is now opt-in (default off); an existing explicit user
preference is preserved. The shared RTP lookup/cancellation fixes and formatted
call-key tests from the proposal are retained.

The notes below describe earlier prototypes and their validation history.

# Keypad calling mode

This ports the physical-call-key and softkey work from Kirk Meyer's Conversations
commit `34c89b7f0`, with a direct number-entry screen and state-based call handling.
It uses the existing Cheogram XMPP/Jingle/WebRTC engine, not a SIP gateway or a
replacement Android system dialer. There are no manufacturer/model checks.

## Detection and settings

Settings → Interface → Keypad calling mode offers Automatic (default), On and Off.
Automatic enables the mode when Android reports no touchscreen feature, a
`TOUCHSCREEN_NOTOUCH` configuration, or a `KEYBOARD_12KEY` configuration. Checking
both feature declarations and configuration matters: the WP820 advertises a
touchscreen feature but reports `notouch` in its active configuration. An override
is available for other inaccurate vendor declarations.

The key-assignment preferences capture a physical key and also offer a reset
to standard Android codes. Use them if a vendor delivers proprietary softkey or
call-key codes. Numeric and D-pad navigation keys are reserved. In particular,
WP820's key layout uses SOFT1/SOFT2/SOFT3; assign its outside softkeys to left and
right rather than assuming those vendor codes are standard Android softkeys.

The new screen scrolls on small displays and respects the system font scale. It
does not change fonts or display density elsewhere in Android.

## Controls

* Launcher: open the phone dialpad after account setup when keypad mode is active.
* Green from another Cheogram activity: open the dialpad (does not dial).
* Dialpad: digits, star and pound insert characters; hold 0 to insert +. Green
  calls using the selected discovered PSTN gateway. Delete/Clear removes a digit;
  red clears the number, or exits if empty. Number normalization uses the existing
  country-detection mechanism; use a full +country-code number if uncertain.
* Incoming call: green answers and red rejects.
* Outgoing/active call: red cancels/hangs up; digits/star/pound send DTMF when
  connected. Repeated key-down events do not duplicate actions.
* Left softkey: move to the next focusable control. Right softkey: open the menu.
* Assign Back / third softkey to a spare softkey for Back. Back is also in the
  menu. In Settings, D-pad left goes back one level and right enters an item;
  text fields and sliders keep their arrow behavior. Preference choosers also
  accept the assigned Back key (or D-pad left outside text fields).
* Optional address-book key opens the existing contact picker. Optional speaker
  key switches only between routes Android reports; it cannot manufacture an
  earpiece missing from the vendor audio policy.
* The dialpad's Chats button and menu retain access to ordinary Cheogram features.

Green does not invoke retry, voicemail recording or a video-content acceptance
button on an ended/changed call screen. This differs intentionally from blindly
clicking whatever happens to occupy the green-button position.

Some systems intercept ENDCALL before delivering it to applications. This was
observed on the WP820: an injected red-key event put the phone to sleep. The
default-on (only effective in keypad mode) End calls when the phone sleeps option
therefore rejects/ends an incoming/active call when ACTION_SCREEN_OFF is received
and PowerManager reports the device noninteractive. Proximity screen blanking
while interactive is ignored. Disable this option if you want to put the phone
to sleep without ending a call. Direct call-key handling remains for devices that
deliver ENDCALL normally. This is a generic sleep fallback, not global interception
of the physical red key; other causes of true device sleep also end calls.

The first version dials ordinary telephone numbers through discovered PSTN
gateways. It does not implement short/service-code dialing, contacts/favorites,
global key interception from the system home screen, or modification of system
key-layout files. Android must deliver the assigned key events to the app.

## Incoming calls from standby

The existing call notification and call activity's lock-screen/wake flags remain.
In keypad mode on Android 6–9, Show incoming calls from standby additionally opens
the call activity on the initial incoming notification. Disable this option if a
device already handles full-screen notifications correctly. Quiet hours remain
respected. Android 10+ retains the notification-based path because background
activity starts are restricted.

This does not guarantee that a vendor will keep the XMPP process/network alive
in deep sleep. Incoming-call delivery, wakeup, ringing and physical key behavior
must be verified on each handset. No framework resources, Telecom registrations,
Grandstream SDK calls, or global default-dialer settings are changed.

## Build and verification

Use JDK 17 and Android SDK 36 (locally `/opt/android-sdk`, set in ignored
`local.properties`):

```sh
./gradlew assembleCheogramFreeDebug
./gradlew testCheogramFreeDebugUnitTest --tests '*KeypadCallActionTest'
```

The regular APK uses `com.cheogram.android`; a signing-key mismatch with an
installed F-Droid/Play build prevents an in-place update. Do not uninstall a
configured copy without exporting its backup first.

For an independent test install, or an LG firmware that requires a particular
package namespace, override the application ID explicitly:

```sh
./gradlew -PkeypadApplicationId=com.cheogram.android.keypad assembleCheogramFreeDebug
# If required by the LG firmware:
./gradlew -PkeypadApplicationId=com.android.cts.cheogram assembleCheogramFreeDebug
```

The alternate package is labeled Cheogram Keypad and has independent account data.
The override does not claim to remove any other vendor installation restriction.

`KeypadCallActionTest` checks call-state behavior, including the no-voicemail/retry
green-key rule, proximity/sleep fallback policy, and no action before session state is known. `KeypadDialerTest` is
an instrumentation test for digit input with another control focused, red/delete,
and repeat suppression. Run it on an independent test package; it does not place
calls or add accounts.

The upstream screenshot/database instrumentation tests currently reference removed
APIs. Build only this device check with:

```sh
./gradlew -PkeypadTestsOnly assembleCheogramFreeDebugAndroidTest
adb shell am instrument -w -e class eu.siacs.conversations.test.KeypadDialerTest,eu.siacs.conversations.test.KeypadSettingsNavigationTest \
  com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
```

Hardware acceptance checks (require a real account/caller):

1. Launch, enter an international number using physical keys, green to call.
2. Red during ringing cancels; red during conversation hangs up.
3. Digits reach an IVR as DTMF; microphone, earpiece and speaker work.
4. Incoming call after screen-off standby presents the call screen, rings, and
   accepts/rejects with green/red. Repeat after prolonged idle and reconnect.
5. Automatic mode works on WP820 and LG L125DL; On/Off overrides take effect;
   normal touchscreen navigation remains unchanged when Off.

## Verification on 2026-12-10

* Built the ARM64 debug APK with JDK 17 and `/opt/android-sdk` and installed on WP820.
* Four call-key/sleep-policy unit tests passed.
* Both keypad instrumentation tests passed on the WP820 (input with a button
  focused, delete/red handling inside the activity, and repeat suppression).
* An ADB-injected standard CALL event opened the dialpad through the system input
  path. An ENDCALL event put the device to sleep instead of reaching the activity;
  this motivated the separately configurable sleep fallback.
* Visually inspected the 240×320 screen; controls fit/scroll without changing the
  system's font scale or density.
* Live outgoing/incoming calls, standby delivery, real-call sleep fallback, audio,
  DTMF and LG hardware behavior still need testing. No calling account was configured
  in the installed test app and no calls were placed by these tests.

After sign-in, logs exposed an existing empty-conversation redirect loop:
ConversationsActivity asked SignupUtils for the next setup destination, received
ConversationsActivity for a configured account, and restarted itself with CLEAR_TASK
about five times per second. The empty-list path now routes that self-destination
to KeypadDialerActivity in keypad mode, or StartConversationActivity otherwise.
The updated APK was installed in place, preserving the signed-in account, and its
launcher was observed opening the dialpad. A user test call connected with receive
audio, but the remote cellphone could not hear the WP820; microphone/uplink audio
is a separate unresolved issue under investigation.

A subsequent call exposed proposal/session handoff bugs: looking up an active RTP
connection compared the peer with the local account address, bare-JID RTP updates
were treated as proposal-only updates, and canceling a consumed proposal could
leave the live call running after its UI closed. Active lookup now matches the
remote peer, the UI binds actual sessions even for bare-JID gateways, and targeted
cancellation selects the pending proposal or live connection under the same lock
as the proceed handoff. The screen retains its session ID and ignores updates for
different sessions. Three regression tests passed for peer lookup, cancellation
after proposal consumption, and stale-screen isolation; the four keypad policy
tests also passed. Actual red-key cancellation still needs a new handset call test.

Audio-policy inspection found that Android advertises only a speaker output on this
WP820, and the existing AppRTC earpiece check also requires cellular telephony.
No nonexistent earpiece device is synthesized. Settings → Interface → Microphone
input now selects the standard VOICE_COMMUNICATION (unchanged default), MIC, or
VOICE_RECOGNITION capture source for the next call. This is a generic handset
workaround selector, not a verified fix for this phone's outgoing silence.

The navigation update passed all six WP820 instrumentation checks: two dialpad
checks and four settings checks covering assigned Back, D-pad left, the Back menu
item, and dismissing a preference dialog without leaving its settings page. The
temporary test package was removed afterward. The installed app includes optional
Back/third-softkey, speakerphone, and address-book mappings. Physical vendor-key
assignments and microphone input on a fresh call still need user verification.

Outgoing audio remains silent in the user's subsequent cellphone test. Debug
builds now log five-second aggregate PCM capture peaks/sample counts and audio
WebRTC source/outbound/remote-receiver counters. No sample bytes, recordings,
addresses, or session identifiers are logged by these diagnostics. These distinguish
silence at capture from an RTP delivery problem; they do not alter routing or
constitute an audio fix. The polling stops when the peer connection closes.

The 14:32 test confirmed MIC (source 1), 48 kHz capture, but aggregate PCM peaks
only 21–25/32768 during speech. Outbound RTP rose by 250 packets/40000 bytes per
five seconds. This establishes near-silence before WebRTC encoding; transmitted
packet counters alone do not establish delivery at the gateway. The vendor
capture log opens ALSA card 0, PCM 1, and `/proc/asound/cards` identifies card 0
as Loopback; physical audio is card 1 (`mtsndcard`). This suggests Grandstream's
audio service must feed the Android capture loopback. Both fallback and MT8163
vendor HAL libraries exist, so the fallback library's presence alone proves
nothing about the active driver.

The installed `boot-gsapi.oat` contains a vendor integration candidate:
`com.gs.phone.manager.AudioRouteManager` (public no-argument constructor), with
`requestAudioFocus()`, `releaseAudioFocus()`, `getInUseAudioRoute()`,
`getAllUsableAudioRoutes()`, and `switchVoiceToHandset()`. It resolves
`gs_service_audio` through `com.gs.common.core.ServiceManager`. The static facade
`com.gs.phone.api.audio.AudioRouteApi` requires an initialized `ApiClient`.
No vendor routing methods have been invoked yet; initialization, permissions,
and their effect on the loopback require verification. Any eventual adapter
must be optional/capability-detected, leaving LG and standard Android routing
independent.

LG L125DL USB installation: Android 8.1, armeabi-v7a, non-touch/dpad configuration.
The standard package was rejected with INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES.
Rebuilt the same code with `-PkeypadApplicationId=com.android.cts.cheogram` and
installed its armeabi-v7a APK successfully as Cheogram Keypad, alongside the
existing `com.android.cts.conversations` port. LG call behavior remains unverified.

User subsequently verified WWV receive audio and a successful two-way echo test
on the LG. Red END did not terminate the app-managed call; mapping it to PWR
has system side effects. LG Telecom already registered both the self-managed
XMPP account and a disabled managed PSTN gateway provider. Enabled the latter
with `telecom set-phone-account-enabled` using its existing gateway handle;
`dumpsys telecom` confirms CallProvider enabled, supporting `tel`. Kept the native
`com.android.contacts` default dialer and outgoing default unchanged. LG's
PhoneAccountSettingsActivity crashes in onCreate because getActionBar() is null,
so the supported Telecom command was used instead of that settings screen.
Native-dialer calls and physical END handling still require a user call test.

LG's EnableAccountPreferenceActivity (shown as Call management) also crashes,
with a ClassCastException between Android PreferenceScreen and LG's custom
preference inflater. The provider remains enabled after this crash. Cheogram's
setup offer and account footer now check the actual PhoneAccount.isEnabled()
state; the offer and permission-result path avoid reopening system setup when
all relevant providers are already enabled. This does not repair LG system apps.

## Grandstream SDK probe

Standalone probe source and report: `../work/grandstream-sdk-probe/README.md`.
The ordinary app successfully initialized the SDK and queried handset/speaker
routes. No external-call-provider registration hook was found in the account,
call or line facades. The stock phone APK does not declare Android InCallService.
The voice-capable resource is still false; overriding it would require a
privileged system change and would not add the missing stock-dialer interface.

Speech tests with SDK focus/handset and SDK focus/speaker, each using MIC and
VOICE_COMMUNICATION, all retained near-silent capture (peak 25/32768, RMS about
4.774). Thus vendor route selection alone did not fix outgoing audio. A vendor
IN_CALL-mode experiment stalled and was removed; restored vendor idle mode and
speaker, then verified the final successful test restored vendorIdle=true and
Android MODE_NORMAL. Cheogram itself was not changed for these SDK experiments.

## WP820 Home selection check

Queried HOME candidates: Grandstream MainActivity priority 5, installed AOSP
Launcher3 priority 0, Settings FallbackHome priority -1000. The supported
`cmd package set-home-activity --user 0 com.android.launcher3/.Launcher` did not
change HOME resolution: it still selected Grandstream, and an injected HOME key
actually displayed Grandstream MainActivity. Restored the explicit Grandstream
preference afterward. HOME_SETTINGS resolves to Android AdvancedAppsActivity,
which exposes a Home-app preference, but this does not establish that selection
is effective. Direct Settings$HomeSettingsActivity is absent on this firmware.
No launcher was disabled and no firmware modification was attempted. Ordinary
Home replacement is therefore not demonstrated and the direct selection test
failed; do not build a replacement interface assuming it will become Home.

## On-phone SIP server registration probe

Source/report: `../work/grandstream-sip-probe/README.md`. An ordinary Android
foreground service on WP820 received a native SIP REGISTER and returned 200;
the native account API confirmed successful registration when the server address
was the handset's own `192.168.8.113:25060`. Routing to that address is local via
`lo`, so the server remains entirely on-phone. Literal 127.0.0.1 and hostname
localhost did not register in these tests, even with IPv4/IPv6 listeners and UDP
transport. The root cause of the loopback restriction is not established.

Used and privately backed up the otherwise empty second account. After testing,
restored its original settings and verified it was disabled/empty/unregistered;
the first account remained registered. This proves native SIP-to-app registration,
not media or XMPP interoperability. Next gate is native call setup plus RTP echo
against the on-phone service, followed by the XMPP/Jingle side of the bridge.

Follow-up correction: **127.0.0.3 does register**, with native REGISTER observed
and the vendor account reporting registered=true. The failures at 127.0.0.1 and
localhost did not establish a general loopback restriction.

Added native-dialer SIP/G.711 echo tests. Fully on-phone echo was inaudible even
though manual calls delivered strong microphone speech to the app (peak 19836
of 32768); the advertised receive and observed transmit RTP ports matched, so
correcting the echo destination-port assumption did not solve it. A LAN control
kept SIP on the phone and moved only RTP echo to this computer. The user heard
both tone and delayed voice echo; control logs show 664 packets received, 576
sent, peak microphone level 20860, and clean termination. This confirms native
capture/playback but **not fully on-phone media**. Native interface binding/local
routing is a hypothesis; Android echo implementation issues remain possible.
The spare account was restored and equality verified after the tests.

Local RTP return was subsequently **fixed** in the probe by creating the RTP
socket explicitly with Android `Os.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)`.
The native receiver is IPv4; Java DatagramSocket had selected an IPv6 socket
with an IPv4-mapped address. The exact underlying platform defect is not proven,
but explicit IPv4 passed the all-on-phone tone and voice-echo test. Both ordinary
Wi-Fi-source and 127.0.0.3-source phases worked; the latter is unnecessary.
RTCP receiver reports acknowledged the returned RTP. Native and app ports were
distinct (49848 and 49420), so there was no double bind. `RtpSocket.java` contains
the working wrapper, and the probe now defaults to it. The bridge's XMPP side
remains unimplemented; SIP registration, native call control and local media now
have working on-device proofs.
