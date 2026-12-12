#!/usr/bin/env python3
"""Keep the pinned native WebRTC binary; add opt-in Java PCM transport hooks."""
import pathlib,zipfile,subprocess,tempfile,hashlib,io,sys
root=pathlib.Path(__file__).resolve().parent
cache=pathlib.Path.home()/'.gradle/caches/modules-2/files-2.1/im.conversations.webrtc/webrtc-android/129.0.0'
aar=pathlib.Path(sys.argv[1]) if len(sys.argv)>1 else next(cache.glob('*/webrtc-android-129.0.0.aar'))
assert hashlib.sha1(aar.read_bytes()).hexdigest()=='65f5fa0dc7059dce71f3570f8035126d07ffaf53'
out=root/'build';out.mkdir(exist_ok=True)
with tempfile.TemporaryDirectory() as td:
 t=pathlib.Path(td); original=zipfile.ZipFile(aar);(t/'original.jar').write_bytes(original.read('libs/libwebrtc.jar'))
 sources=[]
 for name,kind,native in [('WebRtcAudioRecord','Recording','nativeAudioRecord'),('WebRtcAudioTrack','Playout','nativeAudioTrack')]:
  s=(root/'upstream'/f'{name}.java').read_text()
  s=s.replace('import androidx.annotation.Nullable;', '').replace('import androidx.annotation.RequiresApi;', '')
  import re
  s=re.sub(r'@RequiresApi\([^)]*\)', '', s).replace('@Nullable', '')
  s=s.replace(f'class {name} {{',f'class {name} {{\n  private BridgeAudio.Endpoint bridge;\n  private final BridgeAudio.Pump bridgePump = new BridgeAudio.Pump();\n  private int bridgeRate, bridgeChannels;')
  signature='private int initRecording(int sampleRate, int channels) {' if kind=='Recording' else 'private int initPlayout(int sampleRate, int channels, double bufferSizeFactor) {'
  if kind=='Playout':
   s=s.replace('private int getBufferSizeInFrames() {', 'private int getBufferSizeInFrames() { if (bridge != null) return bridgeRate / 100;')
   s=s.replace('private int getInitialBufferSizeInFrames() {', 'private int getInitialBufferSizeInFrames() { if (bridge != null) return bridgeRate / 100;')
  s=s.replace(signature,signature+f'''
    bridge = BridgeAudio.current();
    if (bridge != null) {{
      bridgeRate = sampleRate; bridgeChannels = channels;
      byteBuffer = ByteBuffer.allocateDirect(sampleRate / 100 * channels * 2);
      nativeCacheDirectBufferAddress({native}, byteBuffer);
      return sampleRate / 100;
    }}
''')
  tick='byteBuffer.clear(); bridge.capture(byteBuffer, bridgeRate, bridgeChannels); nativeDataIsRecorded(nativeAudioRecord, byteBuffer.capacity(), System.nanoTime());' if kind=='Recording' else 'nativeGetPlayoutData(nativeAudioTrack, byteBuffer.capacity()); byteBuffer.clear(); bridge.playout(byteBuffer, bridgeRate, bridgeChannels);'
  sig=f'private boolean start{kind}() {{'
  s=s.replace(sig,sig+'\n    if (bridge != null) { bridgePump.start(() -> { '+tick+' }); return true; }')
  sig=f'private boolean stop{kind}() {{'
  s=s.replace(sig,sig+'\n    if (bridge != null) { bridgePump.stop(); bridge = null; return true; }')
  p=t/f'{name}.java';p.write_text(s);sources.append(str(p))
 sources.append(str(root/'src/org/webrtc/audio/BridgeAudio.java'))
 subprocess.run(['javac','-source','8','-target','8','-cp',str(t/'original.jar')+':/opt/android-sdk/platforms/android-36/android.jar','-d',str(t/'classes')]+sources,check=True)
 buf=io.BytesIO()
 with zipfile.ZipFile(buf,'w',zipfile.ZIP_DEFLATED) as jar:
  for item in zipfile.ZipFile(t/'original.jar').infolist():
   if item.filename.startswith(('org/webrtc/audio/WebRtcAudioRecord','org/webrtc/audio/WebRtcAudioTrack')):continue
   jar.writestr(item,zipfile.ZipFile(t/'original.jar').read(item.filename))
  for p in (t/'classes').rglob('*.class'):jar.write(p,p.relative_to(t/'classes').as_posix())
 with zipfile.ZipFile(out/'webrtc-bridge.aar','w',zipfile.ZIP_DEFLATED) as dest:
  for item in original.infolist():dest.writestr(item,buf.getvalue() if item.filename=='libs/libwebrtc.jar' else original.read(item.filename))
print(out/'webrtc-bridge.aar')
