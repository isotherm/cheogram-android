package eu.siacs.conversations.sip;

import static org.junit.Assert.*;
import android.content.*;
import android.media.AudioManager;
import androidx.test.InstrumentationRegistry;
import org.junit.Test;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in, local SIP offer/answer research. Does not change the working bridge. */
public class KeypadTcpMediaProbeTest {
    private static Object get(Object object,String name)throws Exception{return object.getClass().getMethod(name).invoke(object);}
    private static void set(Object object,String name,Class<?> type,Object value)throws Exception{object.getClass().getMethod(name,type).invoke(object,value);}
    private static Object field(Object object,String name)throws Exception {java.lang.reflect.Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);}
    private static Object bridge()throws Exception {java.lang.reflect.Field f=SipBridge.class.getDeclaredField("instance");f.setAccessible(true);return f.get(null);}
    private static void report(String text){android.util.Log.i("SipBridge","TCP_PROBE "+text);android.os.Bundle b=new android.os.Bundle();b.putString("stream","\nTCP_PROBE "+text+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(0,b);}
    private static String header(String message,String name){return SipBridge.header(message,name);}
    private static final class Tap implements RtpSocket {
        final RtpSocket original;final InetSocketAddress peer;final BlockingQueue<String> responses=new LinkedBlockingQueue<>();
        Tap(RtpSocket original,InetSocketAddress peer){this.original=original;this.peer=peer;}
        public void send(DatagramPacket p)throws java.io.IOException{original.send(p);}
        public void receive(DatagramPacket p)throws java.io.IOException{original.receive(p);String text=new String(p.getData(),p.getOffset(),p.getLength(),StandardCharsets.UTF_8);if(p.getSocketAddress().equals(peer)&&text.startsWith("SIP/2.0 ")&&header(text,"Call-ID").startsWith("tcp-media-probe-"))responses.offer(text);}
        public int getLocalPort(){return original.getLocalPort();}
        public void setSoTimeout(int timeout)throws java.io.IOException{original.setSoTimeout(timeout);}
        public void close(){original.close();}
        void send(String message)throws Exception{byte[] bytes=message.getBytes(StandardCharsets.UTF_8);send(new DatagramPacket(bytes,bytes.length,peer));}
    }
    private static String request(String method,String target,String branch,String from,String to,String id,String body){
        int sequence=method.equals("BYE")?2:1;
        return method+" "+target+" SIP/2.0\r\nVia: SIP/2.0/UDP 127.0.0.2:25060;branch="+branch+";rport\r\nMax-Forwards: 70\r\nFrom: "+from+"\r\nTo: "+to+"\r\nCall-ID: "+id+"\r\nCSeq: "+sequence+" "+method+"\r\nContact: <sip:probe@127.0.0.2:25060>\r\n"+(!body.isEmpty()?"Content-Type: application/sdp\r\n":"")+"Content-Length: "+body.getBytes(StandardCharsets.UTF_8).length+"\r\n\r\n"+body;
    }
    private static final class TcpPair implements AutoCloseable {
        final ServerSocket rtp,rtcp;
        TcpPair(InetAddress address)throws Exception {
            ServerSocket media=null,control=null;
            for(int attempt=0;attempt<64;attempt++){
                ServerSocket candidate=new ServerSocket();candidate.bind(new InetSocketAddress(address,0));
                if((candidate.getLocalPort()&1)!=0){candidate.close();continue;}
                try{control=new ServerSocket();control.bind(new InetSocketAddress(address,candidate.getLocalPort()+1));media=candidate;break;}
                catch(java.io.IOException occupied){candidate.close();if(control!=null)control.close();control=null;}
            }
            if(media==null)throw new java.io.IOException("No TCP RTP/RTCP pair");rtp=media;rtcp=control;
        }
        public void close()throws Exception {try{rtp.close();}finally{rtcp.close();}}
    }
    private int ownedAccountId,lastFrames;
    private static final String LINE="com.gs.phone.api.line.BaseLineApi",CALL="com.gs.phone.api.call.BaseCallApi";
    private void answerKnownProbe(String caller)throws Exception {
        long deadline=System.currentTimeMillis()+4000;
        while(System.currentTimeMillis()<deadline){
            for(Object line:(List<?>)Class.forName(LINE).getMethod("getAllLines").invoke(null)) {
                String number=(String)get(line,"getRemoteNumber");
                if(((Integer)get(line,"getAccountId"))==ownedAccountId && Boolean.TRUE.equals(get(line,"isRinging"))
                    && (caller.equals(number)||number.startsWith("sip:"+caller+"@")) && "TCP media probe".equals(get(line,"getRemoteName"))) {
                    int id=(Integer)get(line,"getLineId");
                    Object accepted=Class.forName(CALL).getMethod("acceptCall",int.class,boolean.class,boolean.class).invoke(null,id,false,true);
                    report("autoAnswerOwnedProbe="+accepted);return;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Cannot identify owned ringing probe; no other call answered");
    }
    private int offer(Tap tap,InetAddress address,int port,String protocol,String setup,ServerSocket tcp,DatagramSocket udp)throws Exception {
        String id="tcp-media-probe-"+UUID.randomUUID()+"@local",branch="z9hG4bK"+UUID.randomUUID();
        String caller="88"+String.format(java.util.Locale.ROOT,"%06d",new Random().nextInt(1000000));
        String from="\"TCP media probe\" <sip:"+caller+"@127.0.0.2>;tag="+UUID.randomUUID(),to="<sip:xmpp-bridge@127.0.0.2>";
        String target="sip:xmpp-bridge@"+tap.peer.getAddress().getHostAddress()+":"+tap.peer.getPort();
        String sdp="v=0\r\no=probe 1 1 IN IP4 "+address.getHostAddress()+"\r\ns=TCP audio research\r\nc=IN IP4 "+address.getHostAddress()+"\r\nt=0 0\r\nm=audio "+port+" "+protocol+" 0 8\r\na=rtpmap:0 PCMU/8000\r\na=rtpmap:8 PCMA/8000\r\na=ptime:20\r\na=sendrecv\r\n"+(setup==null?"":"a=setup:"+setup+"\r\na=connection:new\r\na=rtcp:"+(port+1)+" IN IP4 "+address.getHostAddress()+"\r\n");
        tap.responses.clear();String invite=request("INVITE",target,branch,from,to,id,sdp);tap.send(invite);
        int result=0,connections=0,udpFallbackFrames=0;DatagramSocket udpFallback=tcp==null?null:new DatagramSocket(new InetSocketAddress(address,port));String finalResponse=null,answerProfile="none",answerRole="none";boolean canceled=false,acked=false;lastFrames=0;
        try {
            long deadline=System.currentTimeMillis()+12000,nextRetry=System.currentTimeMillis()+700;boolean answered=false;
            while(System.currentTimeMillis()<deadline){
                String response=tap.responses.poll(100,TimeUnit.MILLISECONDS);
                if(response!=null&&header(response,"Call-ID").equals(id)&&header(response,"CSeq").endsWith("INVITE")){
                    int code=Integer.parseInt(response.split(" ")[1]);report("proto="+protocol+" setup="+setup+" response="+code);
                    if(code>=200){result=code;finalResponse=response;break;}
                    if(code==180&&!answered){answerKnownProbe(caller);answered=true;}
                }
                if(System.currentTimeMillis()>nextRetry&&!answered){tap.send(invite);nextRetry=System.currentTimeMillis()+1000;}
            }
            if(result==200){
                String remote=header(finalResponse,"Contact");if(!remote.isEmpty())target=remote.replaceAll(".*<([^>]+)>.*","$1");
                tap.send(request("ACK",target,"z9hG4bK"+UUID.randomUUID(),from,header(finalResponse,"To"),id,""));acked=true;
                int answerPort=0;String answerHost=address.getHostAddress();
                for(String line:finalResponse.split("\\r?\\n")){
                    if(line.startsWith("m=audio ")){String[] parts=line.split(" +");answerPort=Integer.parseInt(parts[1]);answerProfile=parts[2];}
                    if(line.startsWith("a=setup:"))answerRole=line.substring(8).trim();
                    if(line.startsWith("c=IN IP4 "))answerHost=line.substring(9).trim();
                }
                if(tcp==null){
                    udp.setSoTimeout(1000);deadline=System.currentTimeMillis()+8000;
                    while(System.currentTimeMillis()<deadline&&lastFrames<10)try{DatagramPacket packet=new DatagramPacket(new byte[2048],2048);udp.receive(packet);if(packet.getLength()>=12&&(packet.getData()[0]&0xc0)==0x80)lastFrames++;}catch(SocketTimeoutException ignored){}
                }else{
                    Socket connection=null;
                    try {
                        if(answerRole.equals("passive")&&answerPort>=1024){InetAddress peer=InetAddress.getByName(answerHost);assertTrue(peer.isLoopbackAddress()||peer.equals(address));connection=new Socket();connection.connect(new InetSocketAddress(peer,answerPort),3000);}
                        else {tcp.setSoTimeout(5000);connection=tcp.accept();}
                        connections++;connection.setSoTimeout(2000);java.io.DataInputStream input=new java.io.DataInputStream(connection.getInputStream());
                        deadline=System.currentTimeMillis()+5000;
                        while(System.currentTimeMillis()<deadline&&lastFrames<10){int length=input.readUnsignedShort();if(length==0)continue;if(length>2048){report("unexpectedFramingLength="+length);break;}byte[] packet=new byte[length];input.readFully(packet);if(length>=12&&(packet[0]&0xc0)==0x80)lastFrames++;}
                    }catch(java.io.IOException noMedia){report("tcpObservation="+noMedia.getClass().getSimpleName());}finally{if(connection!=null)connection.close();}
                }
            }
            if(udpFallback!=null){udpFallback.setSoTimeout(300);long stop=System.currentTimeMillis()+1500;
                while(System.currentTimeMillis()<stop&&udpFallbackFrames<10)try{DatagramPacket packet=new DatagramPacket(new byte[2048],2048);udpFallback.receive(packet);if(packet.getLength()>=12&&(packet.getData()[0]&0xc0)==0x80)udpFallbackFrames++;}catch(SocketTimeoutException ignored){}
            }
            return result;
        }finally{
            if(result>=300&&finalResponse!=null)tap.send(request("ACK",target,branch,from,header(finalResponse,"To"),id,""));
            else if(result>=200&&finalResponse!=null){
                if(!acked)tap.send(request("ACK",target,"z9hG4bK"+UUID.randomUUID(),from,header(finalResponse,"To"),id,""));
                tap.send(request("BYE",target,"z9hG4bK"+UUID.randomUUID(),from,header(finalResponse,"To"),id,""));
            }else{tap.send(request("CANCEL",target,branch,from,to,id,""));canceled=true;}
            long deadline=System.currentTimeMillis()+2500;
            while(System.currentTimeMillis()<deadline){String response=tap.responses.poll(100,TimeUnit.MILLISECONDS);if(response==null||!header(response,"Call-ID").equals(id))continue;
                if(header(response,"CSeq").endsWith("INVITE")&&response.startsWith("SIP/2.0 487")){tap.send(request("ACK",target,branch,from,header(response,"To"),id,""));break;}
                if(header(response,"CSeq").endsWith("INVITE")&&response.startsWith("SIP/2.0 200")){
                    String remote=header(response,"Contact");if(!remote.isEmpty())target=remote.replaceAll(".*<([^>]+)>.*","$1");
                    tap.send(request("ACK",target,"z9hG4bK"+UUID.randomUUID(),from,header(response,"To"),id,""));tap.send(request("BYE",target,"z9hG4bK"+UUID.randomUUID(),from,header(response,"To"),id,""));canceled=false;
                }
                if(!canceled&&header(response,"CSeq").endsWith("BYE")&&response.startsWith("SIP/2.0 200"))break;
            }
            if(udpFallback!=null)udpFallback.close();
            report("RESULT proto="+protocol+" setup="+setup+" status="+result+" answerProfile="+answerProfile+" answerRole="+answerRole+" tcpConnections="+connections+" rtpFrames="+lastFrames+" udpFallbackFrames="+udpFallbackFrames);
        }
    }
    @Test public void probeNativeTcpAudioOffers()throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("tcpMediaProbe")));
        Context context=InstrumentationRegistry.getTargetContext();
        assertEquals(AudioManager.MODE_NORMAL,((AudioManager)context.getSystemService(Context.AUDIO_SERVICE)).getMode());
        context.startService(new Intent(context,eu.siacs.conversations.services.XmppConnectionService.class));
        String account="com.gs.account.api.BaseAccountApi",line="com.gs.phone.api.line.BaseLineApi";
        Object builder=Class.forName("com.gs.common.client.ApiClient").getField("builder").get(null);set(builder,"setContext",Context.class,context.getApplicationContext());
        for(String api:Arrays.asList(account,line,CALL))set(builder,"addApi",String.class,Class.forName(api).getField("API").get(null));get(builder,"build");Thread.sleep(2000);
        assertEquals(0,((Number)Class.forName(line).getMethod("getLineNumInSingle").invoke(null)).intValue());
        boolean owned=false;
        for(Object a:(List<?>)Class.forName(account).getMethod("getAllSipAccounts").invoke(null))if(((Integer)get(a,"getAccountId"))!=0&&"xmpp-bridge".equals(get(a,"getSipUserId"))&&"127.0.0.2:25060".equals(get(a,"getSipServer"))){
            owned=true;ownedAccountId=(Integer)get(a,"getAccountId");Object original=get(a,"clone"),disabled=get(a,"clone");assertEquals(Boolean.TRUE,get(a,"isActivated"));set(disabled,"setActivated",boolean.class,false);
            try{Class.forName(account).getMethod("updateSipAccount",a.getClass()).invoke(null,disabled);Thread.sleep(1000);}finally{assertEquals(Boolean.TRUE,Class.forName(account).getMethod("updateSipAccount",a.getClass()).invoke(null,original));}
        }
        assertTrue("Owned spare account required",owned);long deadline=System.currentTimeMillis()+75000;
        while(!"Native dialer registered".equals(SipBridge.status())&&System.currentTimeMillis()<deadline)Thread.sleep(500);
        assertEquals("Native dialer registered",SipBridge.status());Object bridge=bridge();assertNull(field(bridge,"dialog"));
        InetSocketAddress peer=(InetSocketAddress)field(bridge,"registered");RtpSocket original=(RtpSocket)field(bridge,"sip");Tap tap=new Tap(original,peer);
        java.lang.reflect.Field listener=SipBridge.class.getDeclaredField("sip");listener.setAccessible(true);listener.set(bridge,tap);Thread.sleep(600);
        InetAddress mediaAddress=null;for(NetworkInterface net:Collections.list(NetworkInterface.getNetworkInterfaces()))if(net.isUp()&&!net.isLoopback())for(InetAddress a:Collections.list(net.getInetAddresses()))if(a instanceof Inet4Address&&!a.isLinkLocalAddress())mediaAddress=a;
        assertNotNull(mediaAddress);
        try(DatagramSocket udp=new DatagramSocket(new InetSocketAddress(mediaAddress,0));TcpPair pair=new TcpPair(mediaAddress)){
            ServerSocket tcp=pair.rtp;tcp.setSoTimeout(1000);
            report("pairedTcpRtpRtcpListeners=true");
            int control=offer(tap,mediaAddress,udp.getLocalPort(),"RTP/AVP",null,null,udp);
            assertTrue("UDP control must reach normal ringing/answer",control==200&&lastFrames>0);Thread.sleep(2000);
            offer(tap,mediaAddress,tcp.getLocalPort(),"TCP/RTP/AVP","passive",tcp,null);Thread.sleep(2000);
            offer(tap,mediaAddress,tcp.getLocalPort(),"TCP/RTP/AVP","actpass",tcp,null);
        }finally{listener.set(bridge,original);}
        deadline=System.currentTimeMillis()+5000;while(((Number)Class.forName(line).getMethod("getLineNumInSingle").invoke(null)).intValue()!=0&&System.currentTimeMillis()<deadline)Thread.sleep(100);
        assertEquals("All probe dialogs ended",0,((Number)Class.forName(line).getMethod("getLineNumInSingle").invoke(null)).intValue());
    }
}
