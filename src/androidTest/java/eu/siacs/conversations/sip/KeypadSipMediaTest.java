package eu.siacs.conversations.sip;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.net.*;
import java.nio.*;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class KeypadSipMediaTest {
    @Test public void rtpClockTracksPausesAndWrapsAt32Bits() {
        long origin=1000000000L;
        assertEquals(0,SipMedia.elapsedRtpTimestamp(origin,origin));
        assertEquals(160,SipMedia.elapsedRtpTimestamp(origin,origin+20000000L));
        assertEquals(512,SipMedia.elapsedRtpTimestamp(origin,origin+64000000L));
        assertEquals(160,SipMedia.elapsedRtpTimestamp(origin,origin+(0x100000000L/8+20)*1000000L));
    }
    @Test public void encodedRtpDoesNotCatchUpInBurstsAfterSenderStalls() throws Exception {
        org.junit.Assume.assumeTrue(eu.siacs.conversations.BuildConfig.NATIVE_G711);
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket phone=new DatagramSocket(new InetSocketAddress(loop,0));
            SipMedia bridge=new SipMedia(loop,tone->{})) {
            phone.setSoTimeout(2000);
            bridge.remote("c=IN IP4 127.0.0.1\r\nm=audio "+phone.getLocalPort()+" RTP/AVP 0\r\n");
            byte[] mic=new byte[172];mic[0]=(byte)0x80;
            phone.send(new DatagramPacket(mic,mic.length,loop,bridge.socket.getLocalPort()));
            java.lang.reflect.Field field=SipMedia.class.getDeclaredField("encodedPlayback");
            field.setAccessible(true);
            synchronized(bridge) {
                @SuppressWarnings("unchecked") java.util.ArrayDeque<Byte> queue=(java.util.ArrayDeque<Byte>)field.get(bridge);
                for(int i=0;i<1280;i++)queue.add((byte)(i&255));
                java.lang.reflect.Field sequence=SipMedia.class.getDeclaredField("sequence");
                sequence.setAccessible(true);sequence.setInt(bridge,65534);
                bridge.start();
            }
            long previous=-1,previousArrival=0;
            for(int frame=0;frame<4;frame++) {
                DatagramPacket result=new DatagramPacket(new byte[512],512);phone.receive(result);
                byte[] bytes=result.getData();assertEquals(172,result.getLength());
                assertEquals((65534+frame)&65535,((bytes[2]&255)<<8)|(bytes[3]&255));
                for(int i=0;i<160;i++)assertEquals((byte)((frame*160+i)&255),bytes[12+i]);
                long timestamp=ByteBuffer.wrap(bytes,4,4).getInt()&0xffffffffL;
                long arrival=android.os.SystemClock.elapsedRealtimeNanos();
                if(frame>=1)assertEquals("Encoded sample clock stays continuous",160,(timestamp-previous)&0xffffffffL);
                if(frame==1)assertTrue("Sender was deliberately stalled",arrival-previousArrival>=80000000L);
                if(frame>=2)assertTrue("No catch-up burst",arrival-previousArrival>=10000000L);
                previousArrival=arrival;
                previous=timestamp;
                if(frame==0)synchronized(bridge){Thread.sleep(100);}
            }
        }
    }
    @Test public void localTransportEchoReturnsEncodedAudioWithoutWebRtc() throws Exception {
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket phone=new DatagramSocket(new InetSocketAddress(loop,0));
            SipMedia bridge=new SipMedia(loop,tone->{})) {
            phone.setSoTimeout(2000);
            bridge.remote("c=IN IP4 127.0.0.1\r\nm=audio "+phone.getLocalPort()+" RTP/AVP 0\r\n");
            bridge.enableLocalEcho();bridge.start();
            byte[] mic=new byte[172];mic[0]=(byte)0x80;
            for(int frame=0;frame<3;frame++) {
                mic[3]=(byte)frame;
                for(int i=0;i<160;i++)mic[12+i]=(byte)(frame*160+i);
                phone.send(new DatagramPacket(mic,mic.length,loop,bridge.socket.getLocalPort()));
            }
            for(int frame=0;frame<3;frame++) {
                DatagramPacket result=new DatagramPacket(new byte[512],512);phone.receive(result);
                assertEquals(172,result.getLength());
                for(int i=0;i<160;i++)assertEquals((byte)(frame*160+i),result.getData()[12+i]);
            }
        }
    }
    @Test public void receiverReportUpdatesAutomaticLossMetrics() throws Exception {
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket phone=new DatagramSocket(new InetSocketAddress(loop,0));
            SipMedia bridge=new SipMedia(loop,tone->{})) {
            bridge.remote("c=IN IP4 127.0.0.1\r\nm=audio "+phone.getLocalPort()+" RTP/AVP 0\r\n");
            java.lang.reflect.Field field=SipMedia.class.getDeclaredField("outgoing");field.setAccessible(true);
            byte[] header=(byte[])field.get(bridge);
            ByteBuffer report=ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN);
            report.put((byte)0x81).put((byte)201).putShort((short)7).putInt(1).put(header,8,4);
            report.put((byte)64).put((byte)0).put((byte)0).put((byte)5).putInt(100).putInt(20).putInt(0).putInt(0);
            phone.send(new DatagramPacket(report.array(),32,loop,bridge.socket.getLocalPort()+1));
            long deadline=System.currentTimeMillis()+2000;
            while(bridge.receiverResult()[2]==0&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            long[] result=bridge.receiverResult();
            assertEquals(1,result[2]);assertEquals(5,result[3]);assertEquals(64,result[4]);assertEquals(64,result[5]);
        }
    }
    @Test public void localIcmpRepairPreservesPacketAndReleasesSocket() throws Exception {
        org.junit.Assume.assumeTrue(eu.siacs.conversations.BuildConfig.NATIVE_G711);
        InetAddress loop=InetAddress.getByName("127.0.0.1");int port;
        try(DatagramSocket reservation=new DatagramSocket(new InetSocketAddress(loop,0))){port=reservation.getLocalPort();}
        Ipv4RtpSocket sender=new Ipv4RtpSocket(loop,0);int senderPort=sender.getLocalPort();
        try {
            sender.enableLocalRepair(loop,port);
            byte[] original=new byte[172];original[0]=(byte)0x80;original[2]=(byte)0xff;original[3]=(byte)0xfe;
            for(int i=4;i<172;i++)original[i]=(byte)i;
            sender.send(new DatagramPacket(original,original.length,loop,port));
            Thread.sleep(5);
            try(DatagramSocket receiver=new DatagramSocket(new InetSocketAddress(loop,port))) {
                receiver.setSoTimeout(1000);DatagramPacket packet=new DatagramPacket(new byte[172],172);receiver.receive(packet);
                assertArrayEquals("RTP header and G.711 payload must be unchanged",original,packet.getData());
                assertEquals(senderPort,packet.getPort());
                assertFalse(sender.repairStats().contains("rejected=0 "));
            }
            try{sender.send(new DatagramPacket(original,original.length,loop,port==65535?port-1:port+1));fail("Changed repair target accepted");}catch(java.io.IOException expected){}
        }finally{sender.close();}
        try(DatagramSocket rebound=new DatagramSocket(new InetSocketAddress(loop,senderPort))){assertEquals(senderPort,rebound.getLocalPort());}
    }
    @Test public void repairRefusesNonLocalEndpoints() throws Exception {
        org.junit.Assume.assumeTrue(eu.siacs.conversations.BuildConfig.NATIVE_G711);
        Ipv4RtpSocket sender=new Ipv4RtpSocket(InetAddress.getByName("127.0.0.1"),0);
        try {
            try{sender.enableLocalRepair(InetAddress.getByName("192.0.2.1"),4000);fail("Remote repair accepted");}catch(java.io.IOException expected){}
        }finally{sender.close();}
    }
    @Test public void sipDialedNumberPreservesLiteralAndEscapedPlus() throws Exception {
        assertEquals("+19093900003",SipBridge.decodeUser("+19093900003"));
        assertEquals("+19093900003",SipBridge.decodeUser("%2B19093900003"));
        assertEquals("9093900003",SipBridge.decodeUser("9093900003"));
    }
    @Test public void ipv4PcmInterconnectCarriesBothDirections() throws Exception {
        org.junit.Assume.assumeFalse(eu.siacs.conversations.BuildConfig.NATIVE_G711);
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket nativePhone=new DatagramSocket(new InetSocketAddress(loop,0));
            SipMedia bridge=new SipMedia(loop,tone->{})) {
            nativePhone.setSoTimeout(2000);
            bridge.remote("v=0\r\nc=IN IP4 127.0.0.1\r\nm=audio "+nativePhone.getLocalPort()+" RTP/AVP 0 101\r\na=rtpmap:101 telephone-event/8000\r\n");
            byte[] rtp=new byte[172];rtp[0]=(byte)0x80;rtp[1]=0;java.util.Arrays.fill(rtp,12,172,(byte)0x80);
            for(int sequence=0;sequence<3;sequence++){rtp[3]=(byte)sequence;nativePhone.send(new DatagramPacket(rtp,rtp.length,loop,bridge.socket.getLocalPort()));}
            ByteBuffer capture=ByteBuffer.allocateDirect(160).order(ByteOrder.LITTLE_ENDIAN);
            long deadline=System.currentTimeMillis()+2000;short sample=0;
            do{Thread.sleep(20);capture.clear();bridge.capture(capture,8000,1);capture.flip();sample=capture.getShort();}while(sample==0&&System.currentTimeMillis()<deadline);
            assertEquals(32124,sample);
            java.lang.reflect.Field sequenceField=SipMedia.class.getDeclaredField("sequence");sequenceField.setAccessible(true);sequenceField.setInt(bridge,65534);
            ByteBuffer pcm=ByteBuffer.allocateDirect(960).order(ByteOrder.LITTLE_ENDIAN);
            for(int i=0;i<480;i++)pcm.putShort((short)-12000);pcm.flip();bridge.playout(pcm,8000,1);bridge.start();
            long previousTimestamp=-1;
            for(int frame=0;frame<3;frame++) {
                DatagramPacket result=new DatagramPacket(new byte[512],512);nativePhone.receive(result);
                assertEquals(172,result.getLength());assertEquals(0,result.getData()[1]);
                assertTrue(Math.abs(SipMedia.decode(result.getData()[12]&255,0)+12000)<600);
                byte[] bytes=result.getData();
                assertEquals((65534+frame)&65535,((bytes[2]&255)<<8)|(bytes[3]&255));
                long timestamp=0;for(int i=4;i<8;i++)timestamp=(timestamp<<8)|(bytes[i]&255);
                if(previousTimestamp>=0)assertTrue(((timestamp-previousTimestamp)&0xffffffffL)>0);
                previousTimestamp=timestamp;
            }
        }
    }
    @Test public void networkPlaybackBufferQueriesNeverNeedAndroidAudioTrack() throws Exception {
        org.junit.Assume.assumeFalse(eu.siacs.conversations.BuildConfig.NATIVE_G711);
        android.content.Context context=androidx.test.InstrumentationRegistry.getTargetContext();
        Class<?> type=Class.forName("org.webrtc.audio.WebRtcAudioTrack");
        java.lang.reflect.Constructor<?> constructor=type.getDeclaredConstructor(android.content.Context.class,android.media.AudioManager.class);
        constructor.setAccessible(true);
        Object track=constructor.newInstance(context,context.getSystemService(android.content.Context.AUDIO_SERVICE));
        java.lang.reflect.Field endpoint=type.getDeclaredField("bridge");endpoint.setAccessible(true);
        endpoint.set(track,new org.webrtc.audio.BridgeAudio.Endpoint(){
            public void capture(ByteBuffer pcm,int rate,int channels){}
            public void playout(ByteBuffer pcm,int rate,int channels){}
        });
        java.lang.reflect.Field rate=type.getDeclaredField("bridgeRate");rate.setAccessible(true);rate.setInt(track,8000);
        for(String query:new String[]{"getBufferSizeInFrames","getInitialBufferSizeInFrames"}) {
            java.lang.reflect.Method method=type.getDeclaredMethod(query);method.setAccessible(true);
            assertEquals(80,method.invoke(track));
        }
    }
    @Test public void refusesRemoteSipMediaDestinations() throws Exception {
        try(SipMedia bridge=new SipMedia(InetAddress.getByName("127.0.0.1"),tone->{})) {
            try{bridge.remote("c=IN IP4 192.0.2.1\r\nm=audio 4000 RTP/AVP 0\r\n");fail("Non-local media accepted");}catch(IllegalArgumentException expected){}
        }
    }
}
