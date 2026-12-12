package eu.siacs.conversations.sip;

import java.net.*;
import java.nio.*;
import java.util.*;
import org.webrtc.audio.BridgeAudio;

/** Bounded G.711 interconnect, with a PCM fallback. Audio stays in memory. */
final class SipMedia implements NativeG711.Endpoint, AutoCloseable {
    // Controlled only by opt-in instrumentation; normal calls retain the installed default.
    static volatile String debugTrial="production";
    private final String trial=eu.siacs.conversations.BuildConfig.DEBUG?debugTrial:"production";
    private long reports,reportedLost,maxFraction,lastFraction;
    synchronized long[] receiverResult(){return new long[]{sent,received,reports,reportedLost,maxFraction,lastFraction};}
    final RtpSocket socket;
    private final RtpSocket rtcp;
    final InetAddress local;
    private final InetAddress handsetAddress;
    private InetSocketAddress target;
    private int codec;
    private boolean negotiated;
    private long received, sent, captured, played, lastStats;
    private int inputPeak, outputPeak;
    private boolean buffered;
    private long underruns, overruns, missing, duplicates, reordered;
    private int lastSequence=-1;
    private long lastPacketNanos;
    private int telephoneEvent = -1;
    private long lastEventTimestamp = -1;
    private final java.util.function.Consumer<String> dtmf;
    private final ArrayDeque<Short> capture = new ArrayDeque<>();
    private final byte[] outgoing = new byte[172];
    private final ArrayDeque<Short> playback = new ArrayDeque<>();
    private final ArrayDeque<Byte> encodedPlayback = new ArrayDeque<>();
    private NativeG711.Session nativeSession;
    @Override public NativeG711.Session encodedSession(){return nativeSession;}
    private final java.util.concurrent.ScheduledExecutorService sender = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    private boolean ready, playbackBuffered, localEcho;
    private long playbackUnderruns, maxSendGapNanos;
    private int outputSamples, sequence = new Random().nextInt(65536);
    private long timestampOriginNanos, sampleTimestamp;
    private volatile boolean closed;
    private final int[] encode = new int[65536];
    SipMedia(InetAddress local, java.util.function.Consumer<String> dtmf) throws Exception {
        this.handsetAddress=local;
        this.local=trial.startsWith("alias-")?InetAddress.getByName("127.0.0.3"):local; this.dtmf = dtmf;
        RtpSocket rtpPair=null, rtcpPair=null;
        for(int attempt=0;attempt<32;attempt++) {
            RtpSocket candidate=new Ipv4RtpSocket(this.local,0);
            if((candidate.getLocalPort()&1)!=0){candidate.close();continue;}
            try{rtcpPair=new Ipv4RtpSocket(this.local,candidate.getLocalPort()+1);rtpPair=candidate;break;}
            catch(Exception e){candidate.close();}
        }
        if(rtpPair==null)throw new java.io.IOException("No free RTP/RTCP pair");
        socket=rtpPair;rtcp=rtcpPair;socket.setSoTimeout(250);rtcp.setSoTimeout(250);
        if(eu.siacs.conversations.BuildConfig.NATIVE_G711)try{nativeSession=new NativeG711.Session();}
        catch(RuntimeException e){socket.close();rtcp.close();throw e;}
        outgoing[0] = (byte)0x80;
        int ssrc = new Random().nextInt();
        for(int i=0;i<4;i++)outgoing[8+i]=(byte)(ssrc >> (24-i*8));
        new Thread(this::receive,"SIP-RTP-receive").start();
        new Thread(this::receiveRtcp,"SIP-RTCP-receive").start();
        sender.schedule(this::sendTick,20,java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    synchronized void remote(String sdp) throws Exception {
        String address=null; int port=0; boolean audio=false; int chosen=-1;
        for(String line:sdp.split("\\r?\\n")) {
            if(line.startsWith("c=IN IP4 "))address=line.substring(9).trim().split("/")[0];
            if(line.startsWith("m=")) {
                if(audio)break;
                audio=line.startsWith("m=audio ");
                if(audio) {
                    String[] parts=line.split(" +"); port=Integer.parseInt(parts[1]);
                    if(!parts[2].equals("RTP/AVP"))throw new IllegalArgumentException("Unsupported media");
                    for(int i=3;i<parts.length;i++)if(parts[i].equals("0"))chosen=0;
                    if(chosen<0)for(int i=3;i<parts.length;i++)if(parts[i].equals("8"))chosen=8;
                }
            }
            if(audio && line.matches("a=rtpmap:[0-9]+ telephone-event/8000.*"))telephoneEvent=Integer.parseInt(line.substring(9,line.indexOf(' ')));
        }
        if(address==null||port<1024||port>65535||chosen<0)throw new IllegalArgumentException("No usable audio");
        InetAddress peer=InetAddress.getByName(address);
        if(!peer.equals(local)&&!peer.equals(handsetAddress)&&!peer.isLoopbackAddress())throw new IllegalArgumentException("Non-local media refused");
        target=new InetSocketAddress(peer,port);codec=chosen;negotiated=true;
        if(eu.siacs.conversations.BuildConfig.NATIVE_G711&&trial.equals("production")){
            ((Ipv4RtpSocket)socket).enableLocalRepair(peer,port);
            android.util.Log.i("SipBridge","Local RTP repair enabled before media start");
        }
        android.util.Log.i("SipBridge","Native media negotiated codec="+codec+" localPort="+socket.getLocalPort()+" source="+local.getHostAddress()+" destination="+peer.getHostAddress()+":"+port);
        if(nativeSession!=null){nativeSession.setLaw(codec);return;}
        // Table construction happens once, outside the realtime pumps.
        for(int sample=-32768;sample<=32767;sample++) {
            int best=0,distance=Integer.MAX_VALUE;
            for(int n=0;n<256;n++) {int d=Math.abs(sample-decode(n,codec));if(d<distance){best=n;distance=d;}}
            encode[sample+32768]=best;
        }
    }
    String sdp() {
        return "v=0\r\no=bridge 1 1 IN IP4 "+local.getHostAddress()+"\r\ns=Call\r\nc=IN IP4 "+local.getHostAddress()+"\r\nt=0 0\r\nm=audio "+socket.getLocalPort()+" RTP/AVP "+(negotiated?codec+" 101":"0 8 101")+"\r\na=rtpmap:0 PCMU/8000\r\na=rtpmap:8 PCMA/8000\r\na=rtpmap:101 telephone-event/8000\r\na=fmtp:101 0-16\r\na=ptime:20\r\na=sendrecv\r\n";
    }
    private void receive() {
        byte[] bytes=new byte[2048];
        while(!closed)try {
            DatagramPacket p=new DatagramPacket(bytes,bytes.length);socket.receive(p);
            synchronized(this) {
                if(target==null||!p.getAddress().equals(target.getAddress())||p.getPort()!=target.getPort())continue;
                int len=p.getLength();if(len<12||(bytes[0]&0xc0)!=0x80)continue;
                int offset=12+(bytes[0]&15)*4;
                if((bytes[0]&16)!=0) {if(offset+4>len)continue;offset+=4+4*((bytes[offset+2]&255)*256+(bytes[offset+3]&255));}
                if((bytes[0]&32)!=0)len-=bytes[len-1]&255;
                if(offset>=len)continue;
                int seq=((bytes[2]&255)<<8)|(bytes[3]&255);
                if(lastSequence>=0) {
                    int delta=(seq-lastSequence)&65535;
                    if(delta==0){duplicates++;continue;}
                    if(delta>32768){reordered++;continue;}
                    if(delta>1)missing+=delta-1;
                }
                lastSequence=seq;
                int type=bytes[1]&127;
                if(type==telephoneEvent && offset+4<=len && (bytes[offset+1]&128)!=0) {
                    long stamp=0;for(int i=4;i<8;i++)stamp=(stamp<<8)|(bytes[i]&255);
                    if(stamp!=lastEventTimestamp) {lastEventTimestamp=stamp;int e=bytes[offset]&255;if(e<16)dtmf.accept("0123456789*#ABCD".substring(e,e+1));}
                } else if(type==codec) {
                    received++;
                    if(localEcho) {
                        for(int i=offset;i<len;i++)encodedPlayback.add(bytes[i]);
                        while(encodedPlayback.size()>1600){encodedPlayback.remove();overruns++;}
                    } else if(nativeSession!=null)nativeSession.enqueue(Arrays.copyOfRange(bytes,offset,len));
                    else {
                        if(capture.size()>1600){while(capture.size()>480)capture.remove();overruns++;}
                        for(int i=offset;i<len;i++){short sample=(short)decode(bytes[i]&255,codec);capture.add(sample);inputPeak=Math.max(inputPeak,Math.abs((int)sample));}
                    }
                }
            }
        }catch(SocketTimeoutException ignored){}catch(Exception e){if(!closed)android.util.Log.w("SipBridge","RTP receive error",e);}
    }
    @Override public synchronized void capture(ByteBuffer pcm,int rate,int channels) {
        pcm.order(ByteOrder.LITTLE_ENDIAN);
        if(rate!=8000||channels!=1)throw new IllegalStateException("Bridge requires 8kHz mono");
        if(!buffered && capture.size()>=480)buffered=true;
        if(buffered && capture.size()<pcm.remaining()/2){underruns++;buffered=false;}
        boolean consume=buffered;
        while(pcm.remaining()>=2)pcm.putShort(consume?capture.remove():0);captured++;
    }
    @Override public synchronized void playout(ByteBuffer pcm,int rate,int channels) {
        pcm.order(ByteOrder.LITTLE_ENDIAN);played++;
        while(pcm.remaining()>=2) {
            short sample=pcm.getShort();outputPeak=Math.max(outputPeak,Math.abs((int)sample));playback.add(sample);
        }
        while(playback.size()>1600)playback.remove();
    }
    synchronized void enableLocalEcho() { localEcho=true; }
    synchronized void start() { ready=true; }
    // Schedule against a monotonic deadline, skipping missed slots instead of emitting bursts.
    private long nextSendNanos;
    private void sendTick() {
        long now=android.os.SystemClock.elapsedRealtimeNanos();
        if(nextSendNanos==0)nextSendNanos=now;
        try { sendFrame(); }
        finally {
            nextSendNanos+=20000000L;
            now=android.os.SystemClock.elapsedRealtimeNanos();
            if(nextSendNanos<=now)nextSendNanos=now+20000000L;
            if(!closed)try {
                sender.schedule(this::sendTick,nextSendNanos-now,java.util.concurrent.TimeUnit.NANOSECONDS);
            }catch(java.util.concurrent.RejectedExecutionException ignored){}
        }
    }
    private synchronized void sendFrame() {
        if(closed)return;
        long nowMillis=android.os.SystemClock.elapsedRealtime();
        if(nowMillis-lastStats>5000){lastStats=nowMillis;android.util.Log.i("SipBridge","Media rx="+received+" tx="+sent+" capture="+captured+" playout="+played+" inputPeak="+inputPeak+" outputPeak="+outputPeak+" queued="+capture.size()+" underruns="+underruns+" overruns="+overruns+" missing="+missing+" duplicates="+duplicates+" reordered="+reordered+" playbackUnderruns="+playbackUnderruns+" maxSendGapMs="+(maxSendGapNanos/1000000));inputPeak=outputPeak=0;sendReport();if(nativeSession!=null)android.util.Log.i("SipBridge","Encoded G711 "+nativeSession.stats());}

        if(nativeSession!=null){
            byte[] payload;while((payload=nativeSession.poll())!=null)for(byte value:payload)encodedPlayback.add(value);
            while(encodedPlayback.size()>1600){encodedPlayback.remove();overruns++;}
        }
        if(!ready||target==null||received==0)return;
        int queued=nativeSession==null&&!localEcho?playback.size():encodedPlayback.size();
        if(!playbackBuffered && queued>=480)playbackBuffered=true;
        if(!playbackBuffered)return;
        if(queued<160){playbackUnderruns++;playbackBuffered=false;return;}
        for(int i=0;i<160;i++)outgoing[12+i]=nativeSession==null&&!localEcho?(byte)encode[playback.remove()+32768]:encodedPlayback.remove();
        outgoing[1]=(byte)codec;outgoing[2]=(byte)(sequence>>8);outgoing[3]=(byte)sequence++;
        // Normal calls use the encoded sample clock; elapsed timing remains a diagnostic control.
        long now=android.os.SystemClock.elapsedRealtimeNanos();
        if(timestampOriginNanos==0)timestampOriginNanos=now;
        long timestamp=(trial.equals("production")||trial.contains("sample"))?sampleTimestamp:elapsedRtpTimestamp(timestampOriginNanos,now);
        sampleTimestamp+=160;
        for(int i=0;i<4;i++)outgoing[4+i]=(byte)(timestamp>>(24-8*i));
        if(lastPacketNanos>0)maxSendGapNanos=Math.max(maxSendGapNanos,now-lastPacketNanos);
        lastPacketNanos=now;
        try{socket.send(new DatagramPacket(outgoing,outgoing.length,target));sent++;}
        catch(Exception e){if(!closed)android.util.Log.w("SipBridge","RTP send failed",e);}
    }
    static long elapsedRtpTimestamp(long originNanos,long nowNanos) {
        return (((nowNanos-originNanos)/1000000L)*8)&0xffffffffL;
    }
    private void sendReport() {
        if(target==null||sent==0||trial.endsWith("no-rtcp"))return;
        ByteBuffer report=ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN);
        long now=System.currentTimeMillis();
        report.put((byte)0x80).put((byte)200).putShort((short)6).put(outgoing,8,4);
        report.putInt((int)(now/1000+2208988800L)).putInt((int)(((now%1000)<<32)/1000));
        report.putInt((int)((trial.equals("production")||trial.contains("sample"))?sampleTimestamp-160+(android.os.SystemClock.elapsedRealtimeNanos()-lastPacketNanos)*8000/1000000000L:elapsedRtpTimestamp(timestampOriginNanos,android.os.SystemClock.elapsedRealtimeNanos())));
        report.putInt((int)sent).putInt((int)(sent*160));
        report.put((byte)0x81).put((byte)202).putShort((short)4).put(outgoing,8,4);
        report.put((byte)1).put((byte)6).put(new byte[]{'b','r','i','d','g','e'});
        try{rtcp.send(new DatagramPacket(report.array(),48,new InetSocketAddress(target.getAddress(),target.getPort()+1)));}
        catch(Exception e){if(!closed)android.util.Log.w("SipBridge","RTCP send failed",e);}
    }
    private void receiveRtcp() {
        while(!closed)try {
            DatagramPacket packet=new DatagramPacket(new byte[1500],1500);rtcp.receive(packet);
            synchronized(this) {
                if(target==null||!packet.getAddress().equals(target.getAddress()))continue;
                byte[] b=packet.getData();int length=packet.getLength();
                for(int offset=0;offset+4<=length;) {
                    int size=((((b[offset+2]&255)<<8)|(b[offset+3]&255))+1)*4;
                    if(size<4||offset+size>length)break;
                    int type=b[offset+1]&255, reports=b[offset]&31;
                    int block=offset+(type==200?28:8);
                    if(type==200||type==201)for(int n=0;n<reports&&block+24<=offset+size;n++,block+=24) {
                        boolean ours=true;for(int i=0;i<4;i++)ours &= b[block+i]==outgoing[8+i];
                        if(ours) {
                            int lost=((b[block+5]&255)<<16)|((b[block+6]&255)<<8)|(b[block+7]&255);
                            if((lost&0x800000)!=0)lost|=0xff000000;
                            this.reports++;reportedLost=lost;lastFraction=b[block+4]&255;
                            maxFraction=Math.max(maxFraction,lastFraction);
                            android.util.Log.i("SipBridge","Native RTCP fractionLost="+(b[block+4]&255)+" cumulativeLost="+lost
                                    +" highestSequence="+(ByteBuffer.wrap(b,block+8,4).getInt()&0xffffffffL)
                                    +" jitterSamples="+(ByteBuffer.wrap(b,block+12,4).getInt()&0xffffffffL)
                                    +" sent="+sent+" lastSequence="+((sequence-1)&65535));
                        }
                    }
                    offset+=size;
                }
            }
        }catch(SocketTimeoutException ignored){}catch(Exception e){if(!closed)android.util.Log.w("SipBridge","RTCP receive failed",e);}
    }
    static int decode(int x,int codec) {
        if(codec==0){x=~x&255;int t=((x&15)<<3)+132;t<<=(x>>4)&7;return (x&128)!=0?132-t:t-132;}
        x^=0x55;int t=(x&15)<<4,seg=(x&112)>>4;if(seg==0)t+=8;else{t+=264;if(seg>1)t<<=seg-1;}return (x&128)!=0?t:-t;
    }
    @Override public void close(){closed=true;BridgeAudio.detach(this);sender.shutdownNow();socket.close();rtcp.close();if(nativeSession!=null)nativeSession.close();}
}
