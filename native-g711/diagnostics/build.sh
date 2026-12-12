#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p build/generated/rtpDiagnostics/assets
/opt/android-ndk-r23b/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang -shared -fPIC -O2 native-g711/diagnostics/udp_errors.c -o build/generated/rtpDiagnostics/assets/rtpdiag.so
