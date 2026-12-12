package eu.siacs.conversations.sip;

import org.webrtc.*;
import org.webrtc.audio.AudioDeviceModule;
import org.webrtc.audio.BridgeAudio;
import java.util.*;

/** Encoded G.711 endpoints. No Android AudioRecord/AudioTrack or speech PCM conversion. */
public final class NativeG711 {
    public interface Endpoint extends BridgeAudio.Endpoint { Session encodedSession(); }
    public static Session current() {
        return BridgeAudio.current() instanceof Endpoint ? ((Endpoint)BridgeAudio.current()).encodedSession() : null;
    }
    public static final class Session implements AutoCloseable {
        private long pointer;
        private int law;
        private final byte[] partial = new byte[160];
        private int partialSize;
        public Session() {
            try { pointer=NativeG711Hooks.newSession(0); }
            catch(UnsatisfiedLinkError e){throw new IllegalStateException("Native G.711 adapter unavailable for this ABI",e);}
        }
        private long requirePointer(){if(pointer==0)throw new IllegalStateException("Encoded session closed");return pointer;}
        public synchronized void setLaw(int law){this.law=law;NativeG711Hooks.setLaw(requirePointer(),law);}
        public synchronized String codecName(){return law==8?"PCMA":"PCMU";}
        public synchronized void enqueue(byte[] bytes){
            if(pointer==0)return;
            int offset=0;
            while(offset<bytes.length){int count=Math.min(160-partialSize,bytes.length-offset);
                System.arraycopy(bytes,offset,partial,partialSize,count);partialSize+=count;offset+=count;
                if(partialSize==160){NativeG711Hooks.enqueue(pointer,partial);partialSize=0;}
            }
        }
        public synchronized byte[] poll(){return pointer==0?null:NativeG711Hooks.poll(pointer);}
        public synchronized String stats(){return pointer==0?"closed":NativeG711Hooks.sessionStats(pointer);}
        public synchronized void mute(boolean muted){if(pointer!=0)NativeG711Hooks.setMuted(pointer,muted);}
        public synchronized AudioDeviceModule createClock(){return new Clock(NativeG711Hooks.newClock(requirePointer()));}
        public synchronized AudioEncoderFactoryFactory encoderFactory(){final long p=requirePointer();return ()->NativeG711Hooks.wrapEncoder(new BuiltinAudioEncoderFactoryFactory().createNativeAudioEncoderFactory(),p);}
        public synchronized AudioDecoderFactoryFactory decoderFactory(){final long p=requirePointer();return ()->NativeG711Hooks.wrapDecoder(new BuiltinAudioDecoderFactoryFactory().createNativeAudioDecoderFactory(),p);}
        public void preferCodec(PeerConnectionFactory factory,PeerConnection pc){
            List<RtpCapabilities.CodecCapability> preferred=new ArrayList<>();
            for(var codec:factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO).codecs)
                if(codecName().equalsIgnoreCase(codec.name) || ("telephone-event".equalsIgnoreCase(codec.name) && codec.clockRate!=null && codec.clockRate==8000))preferred.add(codec);
            if(preferred.isEmpty())throw new IllegalStateException("Negotiated SIP codec unavailable in WebRTC");
            for(var transceiver:pc.getTransceivers())if(transceiver.getMediaType()==MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO)
                transceiver.setCodecPreferences(preferred);
        }
        @Override public synchronized void close(){if(pointer!=0){NativeG711Hooks.releaseSession(pointer);pointer=0;}}
    }
    private static final class Clock implements AudioDeviceModule {
        private long pointer;
        Clock(long pointer){this.pointer=pointer;}
        public synchronized long getNativeAudioDeviceModulePointer(){return pointer;}
        public synchronized void release(){if(pointer!=0){NativeG711Hooks.releaseClock(pointer);pointer=0;}}
        public void setSpeakerMute(boolean muted){}
        public void setMicrophoneMute(boolean muted){}
    }
}
