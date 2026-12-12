# Native G.711 payload adapter — experimental

Build the comparison variant with:

```
./gradlew --offline -PkeypadTestsOnly -PnativeG711 assembleCheogramFreeDebug
```

Without `-PnativeG711`, the existing PCM/Java audio adapter remains available for
comparison. Normal non-bridge Cheogram calls retain their usual audio module.
The experimental native adapter currently builds for ARM64 Android 7+.

## Proven on WP820

The isolated two-peer probe uses the original WebRTC 129.0.0 AAR, not the patched
Java audio classes. PCMU and PCMA each passed 40 frames per direction byte-for-byte
through actual ICE/DTLS/SRTP connections. Both reported one custom encoder and
decoder, 40 encoded frames, 40 received frames, and zero DecodeInternal calls.
The test app has no microphone permission. Peer teardown succeeded.

The native Cheogram APK's `libjingle_peerconnection_so.so` is byte-identical to the
published AAR's ARM64 library, SHA-256:

```
7dfaa19a93ca2bb66b09f1b4f2fb1aaf15de1c76994572c19baa65d302706659
```

A live SIP/JMP echo call used this path successfully: the user heard clear echo
at first, then a packet-drop warning/breakup, then improvement. Logs confirmed
native PCMU, zero codec decode calls, zero PCM bridge callbacks, zero XMPP inbound
packet loss, no sender underruns and a maximum send gap of 23ms. Grandstream's
first RTCP report showed 64/256 (25%) loss, cumulative 51. The call ran about
8.8 seconds after CONNECTED, so it supplies only one handset receiver report.
This rules out Cheogram G.711 decode/re-encode as a necessary cause of that warning,
but does not rule out handset codec/jitter-buffer warm-up or other receive timing.
The local return loss was subsequently traced to host-generated ICMP port-unreachable errors; see the local RTP repair section below.

## Audio path

* Native SIP RTP payloads are queued as encoded G.711 bytes.
* A custom `AudioEncoderFactoryFactory` returns an encoder that emits those bytes
  without companding, sample-rate conversion or speech processing.
* A clock-only native `AudioDeviceModule` feeds zero PCM to drive WebRTC's send
  scheduling. These zeros are not the call audio; no Android audio device opens.
* A custom decoder factory delivers received encoded payloads before NetEq
  decoding, which it bypasses. The existing paced IPv4 SIP sender carries them
  back to the handset. SIP and WebRTC retain independent RTP headers and RTCP.
* A bounded queue and intrusive session references protect teardown. App mute
  discards queued input and emits encoded silence; stock-dialer mute remains in
  the handset's audio path.

`NativeG711.Session` selects the same PCMU or PCMA codec on both legs. This first
version deliberately does not transcode to Opus or handle every possible codec
combination. Production hardening still needs timestamp-aware reordering/loss
handling at the encoded handoff, broader ABI builds, and incoming-call validation.

## Why the ABI settings matter

WebRTC's Java hooks accept C++ factory pointers, not a stable C ABI. This published
binary uses relative vtables and libc++'s trivial ABI for `unique_ptr` returns.
The installed NDK r23 compiler needs the relative-vtable option passed through
`-Xclang`; its old libc++ headers need an equivalent generated `trivial_abi`
declaration for unique_ptr. This changes only the adapter's compilation. No SDK
files or WebRTC library/source files are modified.

The build rejects any AAR other than the pinned SHA-1. Do not update the WebRTC
dependency without rebuilding and rerunning the ABI, encrypted payload, and
teardown tests. A production build should use a matching modern toolchain rather
than relying on the temporary NDK r23 header compatibility shim.

`fetch_headers.py` fetches the release-branch interface include closure and matching
Abseil headers. Generated/downloaded headers and build output are ignored. Headers
retain their upstream notices; WebRTC's license is included in LICENSE-WebRTC.

The self-contained probe is in `native-g711/probe`. Build it with
`bash native-g711/probe/build.sh`, install `native-g711/probe/build/g711probe.apk`,
and start `org.keypad.g711probe/.ProbeActivity` with integer extra `law=0` or
`law=8`. Use activity flags `0x10008000` to create a fresh test activity between
runs. The probe shares the production native adapter and JNI API; it checks actual
bidirectional encoded payloads, not merely SDP negotiation. It automatically closes
its PeerConnections and native audio clock devices when the check finishes.


## Local RTP repair (December 11)

The WP820 intermittently returns ICMP port-unreachable errors for UDP RTP sent
to its own advertised, bound media port. Packet-header-only error tracing matched
these rejected sequence numbers to the handset's receiver-reported loss. Socket
buffer errors stayed zero. The precise firmware/kernel cause remains unknown.

`udp_repair.cc` works around that behavior only on the local SIP media leg. It
uses IP_RECVERR and an event-driven worker to retry the exact rejected G.711 RTP
packet, preserving sequence, timestamp, SSRC and payload. The destination is pinned
and must be a local IPv4 address; this is not general Internet RTP retransmission.
Retries expire after 100ms or 128 attempts. The account-listener validation
exposed occasional native stalls longer than the original 60ms window. Synchronous local refusal is queued
without introducing a missing sequence. Normal packet timing uses the sample
clock. A call-scoped partial wake lock and Android audio thread priority protect
the media worker; teardown joins it and closes its duplicate socket descriptor.

Automatic native-dialer tests with this final worker completed three local echo
calls with 1,083, 868 and 1,097 original packets sent. All twelve native receiver
reports showed zero cumulative and interval loss. Two earlier integrated tests
also had zero loss, while a third expired four retries at the former 40ms bound;
that is why the scheduling and deadline were refined. Kernel NoPorts still counts
rejected attempts, including retries; use receiver reports for final delivery loss.

The optional hardware harness is `KeypadRtpTrialTest`, with `rtpTrial=production`
or `production-repeat`. `requireZero=true` fails on any nonzero cumulative loss
or report fraction. `production-xmpp` calls only the previously used 909 echo
service on the owned native bridge account after XMPP/gateway readiness, and ends
only that identified call. Raw elapsed/sample and interface experiments remain
opt-in diagnostics, not the normal bridge configuration. Build test-only native
observation helpers with `bash native-g711/diagnostics/build.sh`; production uses
the separately built adapter and never loads that test asset.

The final on-device regression suite passed eight applicable checks; two PCM-only
checks were skipped. Coverage includes byte-identical recovery of a rejected
packet, source-port preservation, local/pinned destinations, descriptor teardown,
RTP pacing/sequence wrap, receiver metrics and literal/escaped plus dialing.

Full-path verification also passed with `rtpTrial=production-xmpp` and
`requireZero=true`: 1,094 original local RTP packets, four native receiver reports,
all cumulative/interval loss zero. Repair recovered 1,925 explicit rejections,
expired zero frames, and reached a maximum retry delay of 50ms at worker nice -16.
XMPP reception separately reported one lost packet among 1,054 received (~0.1%).
The call used native G.711 passthrough with zero decode calls and automatically
ended SIP and XMPP. The original WebRTC binary was not patched.
