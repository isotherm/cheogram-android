#!/usr/bin/env python3
"""Fetch the pinned public-interface include closure, not a WebRTC binary fork."""
import base64,concurrent.futures,pathlib,re,urllib.request
ROOT=pathlib.Path(__file__).resolve().parent/'upstream'
WEBRTC='https://webrtc.googlesource.com/src/+/refs/branch-heads/6668/'
THIRD='https://chromium.googlesource.com/chromium/src/third_party/+/24ddd8992187aaeb0a126879252cabce42fec51e/abseil-cpp/'
seeds=['api/audio_codecs/audio_encoder_factory.h','api/audio_codecs/audio_decoder_factory.h','modules/audio_device/include/audio_device.h','api/audio_codecs/audio_encoder.cc','api/audio_codecs/audio_decoder.cc','api/audio_codecs/audio_format.cc']
seen=set(); pending=set(seeds)
def fetch(name):
 p=ROOT/name
 if not p.exists():
  url=(THIRD if name.startswith('absl/') else WEBRTC)+name+'?format=TEXT'
  data=base64.b64decode(urllib.request.urlopen(url,timeout=30).read());p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(data)
 text=p.read_text()
 includes=re.findall(r'^\s*#\s*include\s*["<]([^">]+)[">]',text,re.M)
 return [x for x in includes if x.startswith(('api/','rtc_base/','modules/','system_wrappers/','common_audio/','absl/'))]
with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
 while pending:
  batch=sorted(pending-seen);pending=set();seen.update(batch)
  for name,result in zip(batch,pool.map(fetch,batch)):
   pending.update(set(result)-seen)
  print('Headers/source fetched:',len(seen),flush=True)
