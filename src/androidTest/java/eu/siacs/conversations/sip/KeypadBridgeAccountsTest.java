package eu.siacs.conversations.sip;

import static org.junit.Assert.*;
import androidx.test.InstrumentationRegistry;
import eu.siacs.conversations.entities.Account;
import eu.siacs.conversations.xmpp.Jid;
import eu.siacs.conversations.services.XmppConnectionService;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

public class KeypadBridgeAccountsTest {
    @Test public void portsRemainStableAndReservedWhenDisabled() {
        Account a=new Account(Jid.of("a@example.invalid"),""),b=new Account(Jid.of("b@example.invalid"),"");
        List<Account> accounts=Arrays.asList(a,b);
        int first=SipBridge.allocatePort(a,accounts);a.setKey("sip_bridge_port",String.valueOf(first));
        a.setKey("sip_bridge_enabled","false");
        int second=SipBridge.allocatePort(b,accounts);b.setKey("sip_bridge_port",String.valueOf(second));
        assertNotEquals(first,second);assertEquals(first,SipBridge.allocatePort(a,accounts));
        b.setKey("sip_bridge_port",String.valueOf(first));
        assertNotEquals(first,SipBridge.allocatePort(b,accounts));
    }
    private String exchange(DatagramSocket client,int port,String method,String number,String id,String body)throws Exception {
        String host=SipBridge.HOST;
        String request=method+" sip:"+number+"@"+host+":"+port+" SIP/2.0\r\nVia: SIP/2.0/UDP 127.0.0.1:"+client.getLocalPort()+";branch=z9hG4bK"+UUID.randomUUID()+"\r\nFrom: <sip:test@127.0.0.1>;tag=test\r\nTo: <sip:"+number+"@"+host+">\r\nContact: <sip:test@127.0.0.1:"+client.getLocalPort()+">\r\nCall-ID: "+id+"\r\nCSeq: "+(method.equals("BYE")?2:1)+" "+method+"\r\nExpires: 120\r\nContent-Length: "+body.length()+"\r\n\r\n"+body;
        byte[] bytes=request.getBytes(StandardCharsets.UTF_8);client.send(new DatagramPacket(bytes,bytes.length,InetAddress.getByName(host),port));
        if(method.equals("ACK"))return "";
        for(;;){DatagramPacket response=new DatagramPacket(new byte[4096],4096);client.receive(response);String result=new String(response.getData(),0,response.getLength(),StandardCharsets.UTF_8);if(result.startsWith("SIP/2.0 1"))continue;return result;}
    }
    @Test public void loopbackAccountsRegisterWithoutAuthAndShareOneCallLimit()throws Exception {
        var context=InstrumentationRegistry.getTargetContext();
        context.startService(new android.content.Intent(context,XmppConnectionService.class));
        java.lang.reflect.Field first=SipBridge.class.getDeclaredField("instance");first.setAccessible(true);
        long deadline=System.currentTimeMillis()+15000;while(first.get(null)==null&&System.currentTimeMillis()<deadline)Thread.sleep(100);
        assertNotNull("Existing enabled account listener",first.get(null));
        java.lang.reflect.Field sf=SipBridge.class.getDeclaredField("service");sf.setAccessible(true);
        XmppConnectionService service=(XmppConnectionService)sf.get(first.get(null));
        assertFalse("Do not interrupt another call",SipBridge.busy());
        var constructor=SipBridge.class.getDeclaredConstructor(XmppConnectionService.class,Account.class);constructor.setAccessible(true);
        Account a=new Account(Jid.of("probe-a@example.invalid"),""),b=new Account(Jid.of("probe-b@example.invalid"),"");
        a.setKey("sip_bridge_port","29090");b.setKey("sip_bridge_port","29091");
        SipBridge ba=constructor.newInstance(service,a),bb=constructor.newInstance(service,b);
        try(DatagramSocket ca=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));DatagramSocket cb=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));DatagramSocket audio=new DatagramSocket(new InetSocketAddress("127.0.0.1",0))) {
            ca.setSoTimeout(3000);cb.setSoTimeout(3000);
            assertTrue(exchange(ca,29090,"REGISTER","bridge","reg-a","").startsWith("SIP/2.0 200"));
            assertTrue(exchange(cb,29091,"REGISTER","different-user","reg-b","").startsWith("SIP/2.0 200"));
            String sdp="v=0\r\nc=IN IP4 127.0.0.1\r\nm=audio "+audio.getLocalPort()+" RTP/AVP 0\r\na=rtpmap:0 PCMU/8000\r\n";
            assertTrue("Offline account cannot borrow the online account gateway",exchange(cb,29091,"INVITE","19093900003","offline",sdp).startsWith("SIP/2.0 480"));
            assertTrue(exchange(ca,29090,"INVITE","*8378","echo-a",sdp).startsWith("SIP/2.0 200"));
            exchange(ca,29090,"ACK","*8378","echo-a","");
            assertTrue("One global call",exchange(cb,29091,"INVITE","*8378","busy-b",sdp).startsWith("SIP/2.0 486"));
            assertTrue(exchange(ca,29090,"BYE","*8378","echo-a","").startsWith("SIP/2.0 200"));
            Thread.sleep(100);assertFalse(SipBridge.busy());
            assertTrue("Other account can call after release",exchange(cb,29091,"INVITE","*8378","echo-b",sdp).startsWith("SIP/2.0 200"));
            exchange(cb,29091,"ACK","*8378","echo-b","");
            exchange(cb,29091,"BYE","*8378","echo-b","");
        }finally{ba.close();bb.close();}
    }
}
