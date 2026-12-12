package org.keypad.g711probe;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import android.widget.TextView;
import java.util.*;
import org.webrtc.*;
import org.webrtc.audio.AudioDeviceModule;
import static eu.siacs.conversations.sip.NativeG711Hooks.*;

/** Isolated encrypted two-peer test; no XMPP credentials or Android audio permissions. */
public class ProbeActivity extends Activity {
 final Handler handler=new Handler(Looper.getMainLooper());
 TextView output;Endpoint[] endpoints=new Endpoint[2];boolean testing,destroyed;
 List<byte[]>[] expected=new List[]{new ArrayList<>(),new ArrayList<>()};
 int[] received={0,0};int rounds;
 void note(String text){Log.i("G711Probe",text);runOnUiThread(()->output.append(text+"\n"));}
 class Clock implements AudioDeviceModule {
  long pointer;Clock(long session){pointer=newClock(session);}
  public long getNativeAudioDeviceModulePointer(){return pointer;}
  public void release(){if(pointer!=0){releaseClock(pointer);pointer=0;}}
  public void setSpeakerMute(boolean b){}
  public void setMicrophoneMute(boolean b){}
 }
 class Endpoint {
  final int index;final long session;final Clock clock;final PeerConnectionFactory factory;final PeerConnection pc;
  final List<IceCandidate> pending=new ArrayList<>();boolean remoteSet,connected,closed;
  Endpoint(int index,int law){
   this.index=index;session=newSession(law);clock=new Clock(session);
   factory=PeerConnectionFactory.builder().setAudioDeviceModule(clock)
    .setAudioEncoderFactoryFactory(()->wrapEncoder(new BuiltinAudioEncoderFactoryFactory().createNativeAudioEncoderFactory(),session))
    .setAudioDecoderFactoryFactory(()->wrapDecoder(new BuiltinAudioDecoderFactoryFactory().createNativeAudioDecoderFactory(),session))
    .createPeerConnectionFactory();
   PeerConnection.RTCConfiguration config=new PeerConnection.RTCConfiguration(Collections.emptyList());
   config.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;
   pc=factory.createPeerConnection(config,new PeerConnection.Observer(){
    public void onSignalingChange(PeerConnection.SignalingState s){}
    public void onIceConnectionChange(PeerConnection.IceConnectionState s){}
    public void onConnectionChange(PeerConnection.PeerConnectionState s){handler.post(()->{note("Peer "+index+" "+s);connected=s==PeerConnection.PeerConnectionState.CONNECTED;maybeTest();});}
    public void onIceConnectionReceivingChange(boolean v){}
    public void onIceGatheringChange(PeerConnection.IceGatheringState s){}
    public void onIceCandidate(IceCandidate c){handler.post(()->{Endpoint other=endpoints[1-index];if(other!=null){if(other.remoteSet)other.pc.addIceCandidate(c);else other.pending.add(c);}});}
    public void onIceCandidatesRemoved(IceCandidate[] c){}
    public void onAddStream(MediaStream s){}
    public void onRemoveStream(MediaStream s){}
    public void onDataChannel(DataChannel c){}
    public void onRenegotiationNeeded(){}
   });
   AudioSource source=factory.createAudioSource(new MediaConstraints());
   AudioTrack track=factory.createAudioTrack("network"+index,source);
   pc.addTrack(track,Collections.singletonList("probe"));
   RtpTransceiver transceiver=pc.getTransceivers().get(0);
   List<RtpCapabilities.CodecCapability> selected=new ArrayList<>();
   for(RtpCapabilities.CodecCapability codec:factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO).codecs)
    if(codec.name.equalsIgnoreCase(law==8?"PCMA":"PCMU"))selected.add(codec);
   transceiver.setCodecPreferences(selected);
  }
  void remoteReady(){remoteSet=true;for(IceCandidate c:pending)pc.addIceCandidate(c);pending.clear();}
  void close(){if(closed)return;closed=true;pc.dispose();factory.dispose();clock.release();releaseSession(session);}
 }
 abstract class Observer implements SdpObserver {
  public void onCreateSuccess(SessionDescription s){}
  public void onSetSuccess(){}
  public void onCreateFailure(String e){note("FAIL create: "+e);}
  public void onSetFailure(String e){note("FAIL set: "+e);}
 }
 public void onCreate(Bundle b){super.onCreate(b);output=new TextView(this);output.setTextSize(12);setContentView(output);
  try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.FileReader(new java.io.File(getFilesDir(),"native-stderr.txt")))) {
   String line;while((line=reader.readLine())!=null)note("PREVIOUS NATIVE: "+line);
  }catch(java.io.IOException ignored){}
  try{
   redirectErrors(getFilesDir()+"/native-stderr.txt");
   PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions());
   int law=getIntent().getIntExtra("law",0);
   note("Original unmodified WebRTC; testing "+(law==8?"PCMA":"PCMU"));
   endpoints[0]=new Endpoint(0,law);endpoints[1]=new Endpoint(1,law);
   Endpoint a=endpoints[0],z=endpoints[1];
   a.pc.createOffer(new Observer(){public void onCreateSuccess(SessionDescription offer){
    a.pc.setLocalDescription(new Observer(){public void onSetSuccess(){
     z.pc.setRemoteDescription(new Observer(){public void onSetSuccess(){handler.post(()->z.remoteReady());
      z.pc.createAnswer(new Observer(){public void onCreateSuccess(SessionDescription answer){
       for(String line:answer.description.split("\r?\n"))if(line.startsWith("a=rtpmap:"))note(line);
       z.pc.setLocalDescription(new Observer(){public void onSetSuccess(){
        a.pc.setRemoteDescription(new Observer(){public void onSetSuccess(){handler.post(()->a.remoteReady());}},answer);
       }},answer);
      }},new MediaConstraints());
     }},offer);
    }},offer);
   }},new MediaConstraints());
  }catch(Throwable e){note("FAIL: "+e);}
 }
 void maybeTest(){if(testing||endpoints[0]==null||endpoints[1]==null||!endpoints[0].connected||!endpoints[1].connected)return;testing=true;
  for(int direction=0;direction<2;direction++)for(int frame=0;frame<40;frame++) {
   byte[] data=new byte[160];for(int j=0;j<160;j++)data[j]=(byte)(frame*37+j+direction*101);
   expected[1-direction].add(data);enqueue(endpoints[direction].session,data);
  }
  handler.postDelayed(this::check,100);
 }
 void check(){if(destroyed)return;boolean mismatch=false;
  for(int index=0;index<2;index++){byte[] data;while((data=poll(endpoints[index].session))!=null){
   if(received[index]>=40 || !Arrays.equals(data,expected[index].get(received[index])))mismatch=true;received[index]++;
  }}
  if(mismatch){note("FAIL payload mismatch");handler.postDelayed(this::closeEndpoints,500);return;}
  if(received[0]>=40&&received[1]>=40){note("BIT-EXACT PASSTHROUGH PASSED: 40/40 frames each direction");for(Endpoint e:endpoints)note(sessionStats(e.session));note(counters());handler.postDelayed(this::closeEndpoints,500);return;}
  if(++rounds>=100){note("FAIL timeout rx="+received[0]+","+received[1]);for(Endpoint e:endpoints)note(sessionStats(e.session));handler.postDelayed(this::closeEndpoints,500);return;}
  handler.postDelayed(this::check,100);
 }
 void closeEndpoints(){for(Endpoint e:endpoints)if(e!=null)e.close();}
 public void onDestroy(){destroyed=true;handler.removeCallbacksAndMessages(null);for(Endpoint e:endpoints)if(e!=null)e.close();super.onDestroy();}
}
