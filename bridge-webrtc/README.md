# Network audio adapter

Pinned WebRTC 129.0.0 native binaries remain unchanged. `build.py` replaces only
Java audio record/track classes with opt-in PCM hooks. Without an attached
`BridgeAudio.Endpoint`, original Android audio paths run normally.

Upstream files are from WebRTC branch-heads/6668 (Chromium 129):
https://webrtc.googlesource.com/src/+/refs/branch-heads/6668/sdk/android/src/java/org/webrtc/audio/
They retain their upstream BSD copyright notices. Changes are generated rather
than applied to the archived originals. No speech is written to disk.
