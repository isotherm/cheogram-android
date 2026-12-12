#!/usr/bin/env python3
"""Compile a separate ABI-matched plugin. The WebRTC AAR and its SO stay unchanged."""
import pathlib,subprocess,sys,hashlib
root=pathlib.Path(__file__).resolve().parent
out=pathlib.Path(sys.argv[1]).resolve();out.mkdir(parents=True,exist_ok=True)
if len(sys.argv)>2:
 assert hashlib.sha1(pathlib.Path(sys.argv[2]).read_bytes()).hexdigest()=='65f5fa0dc7059dce71f3570f8035126d07ffaf53'
ndk=pathlib.Path('/opt/android-ndk-r23b/toolchains/llvm/prebuilt/linux-x86_64')
if not (root/'upstream/api/audio_codecs/audio_encoder_factory.h').exists():
 subprocess.run([sys.executable,str(root/'fetch_headers.py')],check=True)
abi=root/'build/abi_include';abi.mkdir(parents=True,exist_ok=True)
s=(ndk/'sysroot/usr/include/c++/v1/memory').read_text();needle='class _LIBCPP_TEMPLATE_VIS unique_ptr';assert s.count(needle)==2
(abi/'memory').write_text(s.replace(needle,'class __attribute__((trivial_abi)) _LIBCPP_TEMPLATE_VIS unique_ptr'))
subprocess.run([str(ndk/'bin/aarch64-linux-android24-clang++'),'-O2','-std=c++17','-Xclang','-fexperimental-relative-c++-abi-vtables','-shared','-fPIC','-fno-rtti','-fno-exceptions','-DNDEBUG','-DWEBRTC_ANDROID','-DWEBRTC_POSIX','-I'+str(abi),'-I'+str(root/'upstream'),str(root/'factory_probe.cc'),str(root/'udp_repair.cc'),'-static-libstdc++','-Wl,--no-undefined','-o',str(out/'libcheogram_g711.so')],check=True)
