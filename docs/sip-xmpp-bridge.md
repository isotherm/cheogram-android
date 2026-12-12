# On-phone SIP ↔ XMPP bridge

The optional bridge runs inside Cheogram and reuses its XMPP account, Jingle,
ICE, TURN, DTLS and SRTP implementation. Grandstream's stock SIP dialer owns the
microphone, speaker, incoming-call display and physical call buttons. Android
Telecom registration and Android microphone capture are not used for these calls.

Open an existing account's settings → **Local SIP bridge** and enable the bridge
for that account.
Each account retains a unique SIP signaling port (allocated from 25060–29999,
including reservations for disabled bridges). The themed account card shows an enable switch, the UDP endpoint, and
registration status. Bridge preferences persist without
reconnecting XMPP. Disabling or deleting an account closes its listener and ends
its bridged call; re-enabling retains the port.

Configure a SIP dialer on the same device with **127.0.0.2**, the displayed port,
**UDP**, any username (for example `bridge`), and no password. SIP authentication
is not required; the listener binds only loopback and accepts only local-device source addresses. Ordinary settings do
not configure a vendor dialer. No Grandstream SDK is used by production code;
the old provisioning helper and SDK probes live only in test sources. The existing WP820 Account 2 setup is migrated by
the explicit hardware test, retaining `sip-bridge-account.parcel` for restoration;
Account 1 is not changed. Do not clear app data or uninstall before restoring any
vendor account whose original settings you need to retain.

Dialing on a port uses only its associated XMPP account's discovered PSTN gateway;
an offline account cannot borrow another account's gateway. Incoming calls from
that gateway use that account's registered SIP dialer. One bridged call is allowed
across all accounts; competing SIP calls receive Busy Here. Call waiting, hold and
multiple simultaneous calls are deferred. Dial +E.164; US/Canada ten-digit and
1+ten-digit numbers are also accepted. Native answer accepts Jingle; BYE/CANCEL
ends the other leg. Native RFC2833 events and SIP INFO map to XMPP DTMF.

The production `-PnativeG711` build passes G.711 PCMU/PCMA encoded payloads through
the original WebRTC library without PCM transcoding. Explicit IPv4 RTP and the
bounded local UDP port-unreachable retry remain enabled. The retry preserves
packet bytes and applies only to validated local destinations. Speech is held in
bounded memory and is never recorded to disk. Without an attached bridge audio
endpoint, ordinary Cheogram audio remains in use, including on the LG-125DL.

The old global bridge preference migrates once to the first enabled account.
Historical experiments and measurements below describe earlier implementations.

Validation commands:

```sh
./gradlew --offline -PkeypadTestsOnly -PnativeG711 assembleCheogramFreeDebug assembleCheogramFreeDebugAndroidTest
adb shell am instrument -w -e class eu.siacs.conversations.sip.KeypadBridgeAccountsTest,eu.siacs.conversations.sip.KeypadSipMediaTest com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class eu.siacs.conversations.sip.KeypadRtpTrialTest -e rtpTrial production-repeat -e requireZero true com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class eu.siacs.conversations.sip.KeypadRtpTrialTest -e rtpTrial production-xmpp -e requireZero true com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
```

December 11 account-setting validation on WP820:

- 12 instrumentation cases discovered: 10 passed; two PCM-only cases skipped in
  the native G.711 build. Covered password-free registration on independent ports,
  stable reserved ports, no gateway fallback from an offline account, global busy
  handling, release/reuse, byte-identical UDP repair, and media pacing.
- After changing the local rejection retry bound to **100ms / 128 attempts**,
  three automatic native local echo calls sent 1094 / 1089 / 796 packets. All
  11 receiver reports had zero cumulative loss and zero fraction loss. No repair
  entries expired. An earlier run with the old 60ms bound lost 4/1095 packets,
  matching four expired entries; this motivated the longer bound. It remains a
  bounded workaround for the firmware's local UDP rejection, not a kernel fix.
- A full stock-dialer → selected XMPP account → JMP echo call sent 1095 packets;
  all four native receiver reports showed zero loss. 1450 local rejections were
  retried, none expired (maximum observed retry delay 34ms). Cleanup completed
  and the spare native account registered again.
- The original WebRTC shared library SHA-256 remains
  `7dfaa19a93ca2bb66b09f1b4f2fb1aaf15de1c76994572c19baa65d302706659`.
- The owned native Account 2 moved from 127.0.0.3 to 127.0.0.2:25060 with its
  original backup retained. Account 1 was untouched. No new incoming PSTN call
  was made during this validation; incoming routing is now pinned to the enabled
  account's listener, while existing answer/termination handling is retained.


On December 10, the WP820 passed both on-device media tests (G.711/PCM audio
in both directions over AF_INET, and rejection of a remote RTP destination).
Native SIP registration to the authenticated bridge also succeeded. A real
outgoing call reached XMPP CONNECTED in about five seconds and the native dialer
ACKed its SIP answer. Audio startup exposed an unhandled WebRTC playback-buffer
query, causing a native assertion after a Java null pointer. The network audio
adapter now supplies those buffer sizes without an Android AudioTrack, with a passing
on-device regression test (three media checks passed). A subsequent native-dialer call carried microphone audio to the 909 echo line,
returned audible speech to the handset, and ended correctly with the physical
red END key. The user reported patchy echo and a packet-drop announcement.

The follow-up adds a 60ms startup/rebuffer cushion, bounded queue, duplicate and
out-of-order rejection, even RTP/odd RTCP socket pairs, native receiver-report
logging, periodic RTCP sender reports, and WebRTC inbound loss/concealment counters.
Audio quality with this update and standby incoming calls still need validation.

This first implementation still needs real-call validation. SIP is deliberately
limited to UDP, one local registration and one voice call; transfers, hold/re-INVITE,
video and concurrent lines are unsupported. Local SIP Digest is not the XMPP
credential. Network changes during an active call are not yet recovered. Keep the
original SIP account available while validating the bridge.

## December 10: local return loss investigation

The buffered build still produced no useful audible echo on a subsequent call.
WebRTC inbound reported zero packets lost. Grandstream receiver reports for the
local return stream showed fractions 23–143/256 and cumulative loss 642 over
about 35 seconds; the bridge received native microphone RTP without sequence gaps.
This distinguishes the local return problem from XMPP inbound network loss.

The next build decouples RTP transmission from WebRTC callbacks with a dedicated
20ms sender and a short bounded PCM queue. It starts after SIP acknowledgement
and native microphone RTP, keeping the stream out of handset media startup.
WebRTC echo cancellation, gain control, noise suppression and high-pass filtering
are disabled only for bridge audio, since Grandstream owns the physical audio
path. The paced sender's RTP sequence and timestamps are tested across sequence
wraparound. This change needs another live call for loss/quality validation.

The paced/processing-disabled build passed all three on-device checks, including
RTP sequence 65534 → 65535 → 0 and 160-sample timestamp steps. On the next echo
call, the user heard echo with initial warning/gaps that improved. The call ran
about 14 seconds after CONNECTED. RTP send gap maximum was 24ms, with no capture
or playback underruns, no native-input sequence gaps, and no queue overruns.
Grandstream RTCP loss fractions fell 115/256 → 94/256 → 4/256 (cumulative 169).
WebRTC inbound still reported zero packets lost and returned speech energy was
substantially higher than the prior build. This supports improved two-way audio,
but startup loss remains unresolved. Incoming standby and longer steady-state
calls are the next validation steps.

An incoming standby test reached the bridge and sent a native SIP INVITE at
22:02:56.354. At 22:02:56.399, Jingle processed a reject through the
receiveRejectFromMyself path and transitioned to REJECTED, ending the bridge call
within about 50ms. The user saw an immediate missed call. This indicates a reject
from the same XMPP account (potentially another signed-in client or SIP companion),
rather than a timeout or failed XMPP delivery. Only one Cheogram client is installed
on the WP820. A diagnostic build adds native SIP response codes and same-account /
same-resource reject flags; it has built successfully but is not yet installed,
so the pending test with other clients offline remains on the paced build.

## Native encoded-audio investigation, December 11

The factory hooks can load an independent native adapter with the original WebRTC
binary. Both PCMU and PCMA passed encrypted, bidirectional byte-exact tests on the
WP820 (40 frames each way; zero codec decode calls). An experimental native variant
is integrated with `-PnativeG711`. It preserves encoded SIP payloads, selects the
matching XMPP codec and uses the existing IPv4 RTP sender, without patched WebRTC
Java audio classes or an altered WebRTC SO. Native ABI requirements and limitations
are documented in `native-g711/README.md`.

The PCM comparison APK was preserved at `/tmp/wp820-cheogram-pcm-baseline.apk`.
A live call is required to determine whether removing the speech PCM pipeline
changes the startup packet-drop warning. Bit-exact probe success alone does not
settle that hypothesis.

The native variant is installed on the WP820, with Account 2 configuration and
XMPP credentials preserved. The isolated probe app was removed after testing.
The native variant's applicable remote-destination transport check passed; the two
legacy PCM-patch-specific checks are skipped for the unpatched variant. Both codec
payload tests passed separately through ICE/DTLS/SRTP.

Live native PCMU test: CONNECTED 09:16:09.284, ACK 09:16:09.300, BYE 09:16:18.125,
released 09:16:18.311. At 09:16:13, native adapter counters were encoded=212,
received=216, decodeCalls=0; PCM capture/playout callbacks remained zero. SIP RTP
rx=212/tx=213, no sequence gaps or sender underruns, max send gap 23ms. XMPP inbound
lost=0. Native RTCP fractionLost=64/256, cumulativeLost=51 at about four seconds.
User heard clear initial echo, then warning/breakup, then improvement. Thus the
native passthrough is working in the real bridge, but removing the speech PCM
pipeline did not eliminate the warning. Handset receive timing/jitter/codec startup
remains to be isolated. The short call does not establish long-term steady-state
quality. Incoming standby rejection is a separate unresolved issue.

### 2026-12-11: RTP clock comparison

The retained 10:59 toll-free call used the native PCMU passthrough. XMPP inbound
reports showed zero loss (jitter 3–5ms), while native receiver reports showed
fractionLost 200/256 then 168/256, cumulative 187. Sender counters showed no
queue underruns and a maximum send gap of 44ms. This is evidence of a local
receiver problem, not proof of kernel packet loss.

The working EchoCall timestamps each packet from elapsed milliseconds at 8kHz.
SipMedia previously used a random initial timestamp and advanced by 160 only when
sending a packet, including across underrun pauses. Its fixed-rate executor could
also catch up overdue ticks in a burst. A compatibility experiment now matches
the echo server's elapsed-time clock (small initial timestamp), uses the same
clock for sender reports, and skips missed scheduling slots. G.711 payload bytes
remain untouched. This intentionally tests legacy receiver compatibility; elapsed
send-time timestamps are not a general replacement for a source sample clock.
New receiver logs include extended highest sequence, jitter, sender count and
last sequence to help distinguish sequence loss from timestamp/jitter effects.
Live audio and receiver-loss improvement still require a new handset call.

The elapsed-clock build compiled and was installed preserving app data. On-device
instrumentation passed three applicable checks (clock pause/wrap, encoded RTP
payload/sequence wrap with a deliberate 100ms sender stall and no catch-up burst,
and remote destination refusal); two PCM-only checks were skipped in this native
variant. The packaged original WebRTC ARM64 SHA-256 remains
7dfaa19a93ca2bb66b09f1b4f2fb1aaf15de1c76994572c19baa65d302706659.

The 14:19 live call did not resolve startup loss: native fractions 161/256
(62.9%, cumulative 111), 111/256 (43.4%, cumulative 219), then 0 (still cumulative
219). Each reported highest sequence matched the sender's current sequence;
reported jitter was zero. XMPP inbound loss stayed zero, sender queue underruns
zero, maximum send gap 63ms. User heard improvement after startup but the warning
remained. This does not establish where the receiver counted/discarded packets.
Reviewing the old successful 19:01 local echo also found startup loss: 70/256,
cumulative 42, followed by three zero-loss intervals. It was not loss-free.

For a controlled comparison, debug builds now intercept *8378 on the local SIP
account for encoded local echo. This uses SipMedia's current transport, timestamp
clock, scheduler, SDP and RTCP without starting an XMPP/WebRTC call. It introduces
only the existing three-frame (60ms) startup buffer; no voice leaves the phone.
The diagnostic number is intercepted only in debug builds, after SIP auth and
single-call checks, before gateway selection; production routing is unchanged.

The local echo diagnostic was built and installed preserving account data.
On-device instrumentation passed four applicable checks (the previous three plus
byte-identical local encoded echo without WebRTC); two PCM checks were skipped.
The phone-wide pre-test UDP counters were InErrors=109/RcvbufErrors=109 and
SndbufErrors=0. These are global totals, not per-call proof of where loss occurs.

### Automatic local transport trials

`KeypadRtpTrialTest` is an opt-in hardware diagnostic, skipped unless the explicit
`rtpTrial` instrumentation argument is present. It checks idle audio/line state,
finds the registered owned spare account (never slot 0), and uses Grandstream's
SDK to call only *8378. The bridge ends that local dialog after the measurement;
a 30-second debug watchdog also bounds this diagnostic call. No external number
or XMPP session is dialed and no account configuration is changed.

The result includes sent/received packets, count of native receiver reports,
cumulative native loss, and maximum/final fraction. Missing reports fail the test
rather than count as success. Four controlled modes are `elapsed`,
`elapsed-no-rtcp`, `sample`, and `sample-no-rtcp`; the normal elapsed mode is
restored after each trial. The SR timestamp uses the corresponding clock.

Run on an idle registered handset with:

```
adb shell am instrument -w -e class eu.siacs.conversations.sip.KeypadRtpTrialTest -e rtpTrial elapsed com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
```

Each measured call runs 22 seconds after connection, with startup/registration
waits bounded separately. Automated receiver reports can detect transport
regressions without a person speaking; they cannot establish microphone quality
or prove subjective speech intelligibility.

### Automatic trial results, December 11

The harness successfully made and ended four sequential native local calls with
no human speech or button input. Initial harness failures were SDK double init,
stale native registration (403 before fresh REGISTER), and a shadowed report
counter. Those were corrected. A synthetic receiver-report regression now checks
the exact count/loss fields; five applicable media checks passed, two PCM skipped.

First full batch (22 seconds each; one sample per mode, not a statistical ranking):

| Mode | Sent | Native cumulative lost | Max fraction /256 | Final fraction /256 |
| --- | ---: | ---: | ---: | ---: |
| elapsed | 1090 | 584 | 186 | 153 |
| elapsed-no-rtcp | 1093 | 472 | 184 | 73 |
| sample | 1089 | 224 | 128 | 128 |
| sample-no-rtcp | 1092 | 374 | 115 | 58 |

The phone-wide UDP RcvbufErrors/InErrors remained 109 across the measurements;
SndbufErrors remained zero. NoPorts increased, but the interval includes other
traffic, so per-trial kernel counters were added. No tested clock/RTCP mode cured
the problem. The next `rtpTrial=routes` batch compares sample/elapsed clocks on
Wi-Fi-address and 127.0.0.3-bound advertised RTP sockets, retaining the same SIP
account and loopback SIP listener. `rtpTrial=all` still runs the original four
clock/RTCP variants. Each trial restores the normal default after finishing.

The first route batch produced a Wi-Fi/sample result: sent=721, rx=724,
reports=3, cumulativeLost=339, maxFraction=173, finalFraction=154,
UDP NoPorts delta=391, InErrors/RcvbufErrors delta=0. The subsequent alias/sample
trial negotiated 127.0.0.3 as the bridge media address but counted no accepted
RTP and no receiver reports; the harness failed and ended the call, rather than
mistaking no data for an improvement. Later modes in that batch were not run.
The exact cause is not yet established: the strict RTP source address/port check
may reject native packets whose source changes when the SDP address is loopback,
or the native stack may not send usable media to that address. Future diagnostics
should log the first rejected packet's source and inspect native UDP port bindings
during a Wi-Fi trial. The NoPorts delta is a lead, not yet packet-by-packet proof.
The normal elapsed/Wi-Fi behavior remains the default; no experimental route or
clock mode was promoted as a fix. All diagnostic calls were ended. Audio loss is
still unresolved; the automatic measurement/iteration harness now works.

### December 11: tracing and repairing host-rejected RTP

Automatic per-call ICMP tracing established that the phone itself returns ICMP
Destination Unreachable/Port Unreachable (type 3/code 3) for actual RTP packets
sent to the native advertised address and port. One traced call logged 539 quoted
RTP sequence numbers and native cumulative loss 538; another logged 446 native
loss and UDP NoPorts delta 450. The native root-owned UDP socket remains bound
with the same inode/address, no connected peer, and zero socket drops during the
errors. This is not evidence of network congestion, PCM warm-up, or receive-buffer
overflow. The precise firmware/kernel reason for the intermittent UDP lookup
failure remains unknown. Raw IPv4 sockets are also present on wlan0, but their
ownership/purpose was not established; they do not prove a custom SIP IP stack.

Test-only diagnostics are in `native-g711/diagnostics/`. Build their test asset
with `bash native-g711/diagnostics/build.sh` before assembling Android tests.
ICMP traces record addresses, ports and RTP headers only, never audio payloads.
Forced outgoing Wi-Fi routing and a distinct loopback source did not cure loss.
Fully loopback-advertised media produced no accepted RTP/reports, including after
correcting the test's loopback source filtering. Socket-diagnostic netlink lookups
returned ENOENT, so the receiver's bound interface was not established. A proposed
UDP sink could not bind the occupied native port and was abandoned without
changing the native socket. All calls and transient diagnostic sockets were ended.

A bounded ICMP-directed retry experiment reduced native loss from hundreds of
packets to 9/1090. Those nine were seven retry-limit expirations and two failed
synchronous sends. Extending the retry budget to at most 40ms/64 attempts and
handling synchronous refusal produced a three-call batch of native cumulative
loss 3, 0, 0; both zero-loss calls had four receiver reports, all zero. The test
attached after call setup, so the first packets could still be unprotected.

The normal bridge now enables an event-driven repair before any RTP transmission.
`native-g711/udp_repair.cc` duplicates and owns the RTP socket reference, enables
IP_RECVERR, and waits in poll for errors or a bounded retry timer. It retries only
our exact 172-byte PCMU/PCMA RTP packets, quoted in ICMP type 3/code 3 errors from
the pinned local destination; it preserves RTP headers and encoded payload bytes.
It handles synchronous ECONNREFUSED without introducing a missing RTP sequence.
The repair rejects non-local destinations and expires retries after 40ms or 64
attempts. Closing wakes/joins the worker and releases its duplicate descriptor.
No original WebRTC code or binary is changed; normal timestamps use sample count.
The existing elapsed/sample/address test modes retain raw transport for comparison.

The integrated build passed seven applicable on-device media/repair tests; two
PCM-only tests were skipped. Checks include exact packet recovery after an
initially closed receiver port, unchanged source port, refusal of non-local or
changed repair destinations, pacing after a stall, sequence wrap, receiver-report
metrics and descriptor release/rebind. Native-dialer repeatability verification of
the integrated implementation is recorded below once complete.


The first integrated batch measured native cumulative loss 0, 4, 0. Repair stats
accounted for all four as 40ms expirations; successful retry delay reached 39ms.
The worker was then given Android audio priority, retry limits became 60ms/128
attempts, and Dialog acquired/released a partial wake lock for its lifetime.
The revised batch sent 1,083, 868 and 1,097 original frames: all twelve receiver
reports showed zero interval and cumulative loss. Eight applicable regression
checks pass (two PCM-only skipped).

Full XMPP verification exposed two harness/setup issues before an external call
began: the restarted XMPP account/gateway was not yet ready (SIP 480), and a literal
plus in the SIP user part was incorrectly treated as form-encoded whitespace
(SIP 484). The runner now waits for the online PSTN gateway; SIP decoding preserves
literal '+' and still decodes %2B. A regression covers both plus forms and plain
national digits. `requireZero=true` makes hardware verification fail on any nonzero
native cumulative/interval loss. The full-path result follows when complete.

Final full-path verification passed with `rtpTrial=production-xmpp` and
`requireZero=true`. The owned native Account 2 called the previously tested
+19093900003 echo service through the signed-in XMPP gateway, remained connected
for the measurement, then ended both the native SIP and XMPP sessions
successfully. Native statistics: sent=1094, received=1097, four reports, cumulative
loss=0, maximum/final fraction=0. Repair: rejected=1925, retried=1925, expired=0,
maxRetryMs=50, workerNice=-16. All speech used native G.711 passthrough with zero
decode calls. XMPP inbound reported one packet lost among 1,054 received (about
0.1%); this is separate from the severe local RTP loss and was not concealed by
claiming a loss-free Internet path. Account 1 was not changed.

The final normal bridge repair therefore passed three local calls (all twelve
receiver reports zero) and one full SIP/XMPP echo call (all four reports zero).
Eight applicable regression checks passed; two PCM-only checks were skipped.
The original WebRTC ARM64 binary remains byte-identical to the pinned AAR.
The firmware's intermittent local UDP rejection itself remains; the application
recovers those explicit rejections within the bounded real-time retry window.
No audio was written to disk. All diagnostic calls ended; the normal bridge was
reopened after instrumentation and the handset returned to native standby.

### December 11: TCP audio research and on-handset negotiation probes

The IPv4 loopback reservation is all of 127.0.0.0/8; 127.0.0.3 has no special
assigned service role. Its selection here was empirical: the native SIP client
registered to it where 127.0.0.1/localhost did not. IPv6's loopback address is ::1;
the current bridge is IPv4-only. References:
[IANA IPv4 special registry](https://www.iana.org/assignments/iana-ipv4-special-registry/),
[IANA IPv6 special registry](https://www.iana.org/assignments/iana-ipv6-special-registry/).

Grandstream documents TCP as a SIP signaling transport but no WP820 TCP audio
option was found. Standard framed RTP over TCP is specified by
[RFC 4571](https://www.rfc-editor.org/info/rfc4571/) with SDP `TCP/RTP/AVP` and
[RFC 4145](https://www.rfc-editor.org/info/rfc4145/) setup/connection attributes.
The public SipAccount API also exposes no media transport selector.

`KeypadTcpMediaProbeTest` performs opt-in local incoming SIP offers through a tap
on the working bridge's signaling socket. It verifies the spare account and idle
line state. It identifies each incoming probe by account, randomized caller number,
caller label and ringing state before invoking SDK acceptCall. The UDP control
and both TCP offers use the same G.711 formats. No XMPP/PSTN call is placed. Every
probe is ACKed/cancelled/ended, the original signaling socket is restored, and the
SDK idle-line count is checked. The installed normal Cheogram app was not changed.

Measured behavior after automatically answering, reproduced in a second batch:

| Offered audio | Setup role | SIP result | Answer transport | TCP connections | Received media |
| --- | --- | --- | --- | ---: | --- |
| RTP/AVP | none | 200 | RTP/AVP | 0 | 10 UDP RTP frames |
| TCP/RTP/AVP | passive | 200 | RTP/AVP | 0 | 10 UDP RTP frames on the advertised TCP port number |
| TCP/RTP/AVP | actpass | 200 | RTP/AVP | 0 | 10 UDP RTP frames on the advertised TCP port number |

Ringing/200 alone would have been a false positive for TCP support. The handset
silently answers UDP and actually transmits UDP, omitting TCP setup attributes.
This firmware/configuration did not negotiate RFC 4571 audio, so changing our
proxy alone cannot replace the UDP media leg with TCP. Working UDP repair remains
the current solution. These tests do not claim anything about future firmware or
undocumented vendor-specific transport modes.

Reproduce only on an idle handset with the owned spare account:

```
adb shell am instrument -w -e class eu.siacs.conversations.sip.KeypadTcpMediaProbeTest -e tcpMediaProbe true com.cheogram.android.test/androidx.test.runner.AndroidJUnitRunner
```

Without `tcpMediaProbe=true` the hardware research test is skipped.

A final standards-complete repeat also supplied paired even/odd TCP RTP and RTCP
listeners and explicitly advertised the RTCP port, as RFC 4571 requires a second
TCP flow unless both endpoints disable RTCP. Results were unchanged: UDP control
answered RTP/AVP and delivered 10 UDP frames; passive and actpass TCP offers each
answered RTP/AVP, established no TCP connection, and delivered 10 UDP frames to the
shadow UDP socket on the offered TCP port. Thus absence of an RTCP TCP listener
was not the explanation. The normal bridge configuration and application binary
were left unchanged by the research; all probe calls ended and normal standby
was restored afterward.
