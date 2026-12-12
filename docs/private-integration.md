# Private integration branches

`master` is the local private integration branch. `origin/master` remains the
upstream tracking reference; these local changes have not been pushed.

- The cleaned `keypad-upstream` proposal is merged into the handset branch. Its
  commits remain in the integration history; the separate branch is redundant.
- `feature/keypad-device-support`: the handset work, followed by removal of the
  custom dialpad. Green/red call handling, configurable softkeys, and standby
  ringing remain. Earlier dialpad code is available in this branch's history.
- `feature/local-sip-bridge`: the account-scoped SIP bridge, based on the handset
  branch and its shared call-cancellation fixes. The bridge implementation and
  settings have no dependency on Grandstream APIs. Vendor setup helpers and
  hardware probes are test-only.

Both feature branches are merged into `master` with merge commits so their
boundaries remain visible. Commit subjects target 50 characters and bodies wrap
at 72 characters.

The native G.711 build currently targets arm64 and uses the SDK/NDK locations
recorded in `native-g711/build_native.py`. See `sip-xmpp-bridge.md` for build and
handset validation commands.
