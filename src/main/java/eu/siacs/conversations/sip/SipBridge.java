package eu.siacs.conversations.sip;

import android.util.Log;
import eu.siacs.conversations.entities.*;
import eu.siacs.conversations.services.XmppConnectionService;
import eu.siacs.conversations.xmpp.Jid;
import eu.siacs.conversations.xmpp.jingle.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.webrtc.audio.BridgeAudio;

/** Account-scoped local SIP user agent; one active call across all accounts. Stock dialer owns all physical audio and UI. */
public final class SipBridge implements AutoCloseable {
    public static final String PREF = "local_sip_bridge";
    public static final String HOST = "127.0.0.2";
    private static final Map<String,SipBridge> listeners = new LinkedHashMap<>();
    // Retained for the existing transport diagnostics; always the first listener.
    private static volatile SipBridge instance;
    private static volatile SipBridge active;
    private static final ScheduledExecutorService CONTROL=Executors.newSingleThreadScheduledExecutor();
    private final Account configuredAccount;
    private final int port;
    private final ScheduledFuture<?> ticker;
    private final XmppConnectionService service;
    private final ScheduledExecutorService serial=CONTROL;
    private RtpSocket sip;
    private volatile InetSocketAddress registered;
    private volatile long registrationExpires;
    private String registeredUser="bridge";
    private volatile boolean closed;
    private volatile Dialog dialog;
    private final Map<String,String> transactions=new LinkedHashMap<>();
    private final String tag=UUID.randomUUID().toString();
    static long[] debugLocalResult() {
        SipBridge b=active;Dialog d=b==null?null:b.dialog;
        return eu.siacs.conversations.BuildConfig.DEBUG&&d!=null&&d.account==null?d.media.receiverResult():null;
    }
    static void debugEndLocal() {
        SipBridge b=active;if(!eu.siacs.conversations.BuildConfig.DEBUG||b==null)return;
        b.serial.execute(()->{Dialog d=b.dialog;if(d!=null&&d.account==null){b.send(b.request(d,"BYE",""),d.peer);b.finish(d,false);}});
    }
    public static String status() {
        SipBridge b=instance;
        if(b==null)return "Bridge stopped";
        return b.registered!=null&&System.currentTimeMillis()<b.registrationExpires?"Native dialer registered":"Waiting for native registration";
    }
    public static boolean enabled(Account account) { return "true".equals(account.getKey("sip_bridge_enabled")); }
    public static int port(Account account) { return account.getKeyAsInt("sip_bridge_port",0); }
    public static int allocatePort(Account account,Collection<Account> accounts) {
        Set<Integer> used=new HashSet<>();
        for(Account other:accounts)if(!other.getUuid().equals(account.getUuid()))used.add(port(other));
        int saved=port(account);
        if(saved>=25060&&saved<=29999&&!used.contains(saved))return saved;
        for(int candidate=25060;candidate<=29999;candidate++)if(!used.contains(candidate))return candidate;
        throw new IllegalStateException("No free local SIP ports");
    }
    public static synchronized String status(Account account) {
        SipBridge b=listeners.get(account.getUuid());
        if(b==null)return enabled(account)?"Local SIP listener unavailable":"Bridge disabled";
        return b.registered!=null&&System.currentTimeMillis()<b.registrationExpires?"Native dialer registered":"Waiting for native registration";
    }
    public static synchronized void stop() {
        for(SipBridge b:listeners.values())b.close();listeners.clear();instance=null;
    }
    public static synchronized void ensure(XmppConnectionService service) {
        var preferences=android.preference.PreferenceManager.getDefaultSharedPreferences(service);
        if(preferences.getBoolean(PREF,false)) {
            for(Account account:service.getAccounts())if(account.isEnabled()) {
                if(service.setSipBridgeEnabled(account,true))preferences.edit().remove(PREF).apply();
                break;
            }
        }
        Set<String> wanted=new HashSet<>();
        for(Account account:service.getAccounts())if(account.isEnabled()&&enabled(account)&&port(account)>0) {
            String id=account.getUuid();wanted.add(id);
            SipBridge old=listeners.get(id);
            if(old!=null&&old.port!=port(account)){old.close();listeners.remove(id);old=null;}
            if(old==null)try{listeners.put(id,new SipBridge(service,account));}catch(Exception e){Log.e("SipBridge","Start failed",e);}
        }
        for(String id:new ArrayList<>(listeners.keySet()))if(!wanted.contains(id))listeners.remove(id).close();
        instance=listeners.isEmpty()?null:listeners.values().iterator().next();
    }
    private SipBridge(XmppConnectionService service,Account account) throws Exception {
        this.service=service;this.configuredAccount=account;this.port=port(account);
        sip=new Ipv4RtpSocket(InetAddress.getByName(HOST),port);sip.setSoTimeout(500);
        ticker=serial.scheduleAtFixedRate(this::tick,1,1,TimeUnit.SECONDS);
        new Thread(this::receive,"SIP-signaling-"+port).start();
        Log.i("SipBridge","Listening IPv4 loopback port "+port);
    }
    private static synchronized boolean claim(SipBridge b) {
        if(active!=null)return false;active=b;return true;
    }
    public static boolean busy() { return active!=null; }
    private static synchronized void release(SipBridge b) { if(active==b)active=null; }
    public static boolean owns(Account account,Jid with) {
        SipBridge b=active;Dialog d=b==null?null:b.dialog;
        return d!=null&&d.with!=null&&d.account==account&&d.with.asBareJid().equals(with.asBareJid());
    }
    public static synchronized boolean incoming(XmppConnectionService service,AbstractJingleConnection.Id id) {
        SipBridge b=listeners.get(id.account.getUuid());if(b==null||b.closed||b.dialog!=null||b.registered==null||System.currentTimeMillis()>b.registrationExpires)return false;
        if(id.account.getGateways("pstn").stream().noneMatch(g->id.with.getDomain().equals(g.getAddress().getDomain())))return false;
        if(!claim(b))return false;
        try {
            Dialog d=b.new Dialog(id.account,id.with,id.sessionId,true);b.dialog=d;
            BridgeAudio.attach(d.media);
            b.serial.execute(()->b.inviteNative(d));return true;
        }catch(Exception e){if(b.dialog!=null)b.finish(b.dialog,false);else release(b);Log.e("SipBridge","Incoming setup failed",e);return false;}
    }
    public static void update(Account account,Jid with,String sid,RtpEndUserState state) {
        SipBridge b=active;if(b==null)return;
        b.serial.execute(()->b.state(account,with,sid,state));
    }
    private void receive() {
        while(!closed)try{
            DatagramPacket p=new DatagramPacket(new byte[16384],16384);sip.receive(p);
            // Some native dialers bind their Wi-Fi address even when targeting loopback.
            if(!p.getAddress().isLoopbackAddress()&&NetworkInterface.getByInetAddress(p.getAddress())==null)continue;
            String message=new String(p.getData(),0,p.getLength(),StandardCharsets.UTF_8);
            InetSocketAddress peer=(InetSocketAddress)p.getSocketAddress();
            serial.execute(()->{try{handle(message,peer);}catch(Exception e){Log.e("SipBridge","SIP processing failed",e);if(!message.startsWith("SIP/"))reply(message,peer,500,"Server Error","");}});
        }catch(SocketTimeoutException ignored){}catch(Exception e){if(!closed)Log.e("SipBridge","Receive failed",e);}
    }
    static String decodeUser(String user) throws java.io.UnsupportedEncodingException {
        // SIP user parts use percent escapes; a literal '+' is not a form-encoded space.
        return java.net.URLDecoder.decode(user.replace("+","%2B"),"UTF-8");
    }
    static String header(String message,String name) {
        for(String line:message.split("\\r?\\n"))if(line.regionMatches(true,0,name+":",0,name.length()+1))return line.substring(name.length()+1).trim();
        return "";
    }
    private static String key(String m){return header(m,"Via")+"|"+header(m,"CSeq")+"|"+header(m,"Call-ID");}
    private void handle(String m,InetSocketAddress peer)throws Exception {
        if(closed)return;
        if(m.startsWith("SIP/2.0 ")){response(m,peer);return;}
        String method=m.split(" ",2)[0], id=header(m,"Call-ID");
        if(!Set.of("REGISTER","INVITE","ACK","BYE","CANCEL","OPTIONS","INFO").contains(method))return;
        Log.i("SipBridge","SIP request="+method);
        if(method.equals("ACK")){if(dialog!=null&&peer.equals(dialog.peer)&&dialog.callId.equals(id)){dialog.acked=true;dialog.lastFinal=null;dialog.media.start();}return;}
        if(transactions.containsKey(key(m))){send(transactions.get(key(m)),peer);return;}
        if(method.equals("REGISTER")) {
            String contact=header(m,"Contact");
            registeredUser=header(m,"From").replaceAll(".*sip:([^@;>]+)@.*","$1");
            if(!registeredUser.matches("[a-zA-Z0-9_.+-]+"))registeredUser="bridge";
            registered=peer;registrationExpires=System.currentTimeMillis()+120000;
            if(header(m,"Expires").equals("0")||contact.contains("expires=0")){registered=null;registrationExpires=0;}
            reply(m,peer,200,"OK","");Log.i("SipBridge","Native registration "+(registered!=null));return;
        }
        if(method.equals("OPTIONS")){reply(m,peer,200,"OK","");return;}
        if(method.equals("INVITE")) {
            if(active!=null){reply(m,peer,486,"Busy Here","");return;}
            if(service.getJingleConnectionManager().isBusy()){reply(m,peer,486,"Busy Here","");return;}
            String uri=m.split(" ")[1];String number=uri.replaceFirst("^sip:","").split("[@;]")[0];
            number=decodeUser(number);
            // Debug-only local test: no XMPP proposal or external call is made.
            if(eu.siacs.conversations.BuildConfig.DEBUG && number.equals("*8378")) {
                Dialog d=new Dialog(null,null,null,false);if(!claim(this)){d.close();reply(m,peer,486,"Busy Here","");return;}d.callId=id;d.invite=m;d.peer=peer;
                try{d.media.remote(m);}catch(Exception e){d.close();release(this);reply(m,peer,488,"Not Acceptable Here","");return;}
                d.media.enableLocalEcho();dialog=d;d.connected=true;
                reply(m,peer,100,"Trying","");
                d.lastFinal=reply(m,peer,200,"OK",d.media.sdp());d.nextRetry=System.currentTimeMillis()+500;
                Log.i("SipBridge","Local transport echo test; no XMPP call");return;
            }
            Contact gateway=null;
            if(configuredAccount.isOnlineAndConnected()&&!configuredAccount.getGateways("pstn").isEmpty())gateway=configuredAccount.getGateways("pstn").iterator().next();
            if(gateway==null){reply(m,peer,480,"Temporarily Unavailable","");return;}
            if(!number.matches("\\+?[0-9]{3,15}")){reply(m,peer,484,"Address Incomplete","");return;}
            if(number.matches("[0-9]{10}"))number="+1"+number;
            else if(number.matches("1[0-9]{10}"))number="+"+number;
            Account a=gateway.getAccount();Jid with=Jid.ofLocalAndDomain(number,gateway.getAddress().asBareJid().toString());
            Dialog d=new Dialog(a,with,null,false);if(!claim(this)){d.close();reply(m,peer,486,"Busy Here","");return;}d.callId=id;d.invite=m;d.peer=peer;
            try{d.media.remote(m);}catch(Exception e){d.close();release(this);reply(m,peer,488,"Not Acceptable Here","");return;}
            dialog=d;reply(m,peer,100,"Trying","");
            try {
                BridgeAudio.attach(d.media);
                var proposal=service.getJingleConnectionManager().proposeJingleRtpSession(a,with,Set.of(Media.AUDIO));
                if(proposal==null)throw new IllegalStateException("Call collision");d.sid=proposal.sessionId;
                Log.i("SipBridge","Outgoing XMPP call proposed");
            }catch(Exception e){reply(m,peer,503,"Service Unavailable","");finish(d,false);}
            return;
        }
        Dialog d=dialog;
        if(d==null||!peer.equals(d.peer)||!d.callId.equals(id)){reply(m,peer,481,"Call Does Not Exist","");return;}
        if(method.equals("BYE")||method.equals("CANCEL")) {
            reply(m,peer,200,"OK","");
            if(method.equals("CANCEL")&&!d.connected)reply(d.invite,peer,487,"Request Terminated","");
            finish(d,true);return;
        }
        if(method.equals("INFO")){String signal=m.replaceAll("(?s).*Signal=([^\\r\\n]+).*","$1");if(signal.matches("[0-9*#ABCD]"))dtmf(d,signal);reply(m,peer,200,"OK","");return;}
        reply(m,peer,405,"Method Not Allowed","");
    }
    private void state(Account account,Jid with,String sid,RtpEndUserState state) {
        Dialog d=dialog;if(d==null||d.with==null||d.account!=account||!d.with.asBareJid().equals(with.asBareJid()))return;
        if(d.sid==null)d.sid=sid;if(!sid.equals(d.sid))return;
        Log.i("SipBridge","XMPP state="+state);
        switch(state) {
            case RINGING -> {if(!d.incoming&&!d.connected)reply(d.invite,d.peer,180,"Ringing","");}
            case CONNECTED -> {
                if(!d.connected){d.connected=true;if(!d.incoming){d.lastFinal=reply(d.invite,d.peer,200,"OK",d.media.sdp());d.nextRetry=System.currentTimeMillis()+500;}}
            }
            case ENDED, DECLINED_OR_BUSY, CONTACT_OFFLINE, CONNECTIVITY_ERROR, CONNECTIVITY_LOST_ERROR, RETRACTED, APPLICATION_ERROR, SECURITY_ERROR -> {
                if(d.connected)send(request(d,"BYE",""),d.peer);
                else if(d.incoming){send(request(d,"CANCEL",""),d.peer);}
                else reply(d.invite,d.peer,state==RtpEndUserState.DECLINED_OR_BUSY?486:480,state==RtpEndUserState.DECLINED_OR_BUSY?"Busy Here":"Temporarily Unavailable","");
                finish(d,false);
            }
            default -> {}
        }
    }
    private void inviteNative(Dialog d) {
        if(dialog!=d)return;
        d.peer=registered;d.callId=UUID.randomUUID()+"@bridge";
        d.localFrom="<sip:"+d.with.getLocal()+"@"+HOST+">;tag="+tag;
        d.remoteTo="<sip:"+registeredUser+"@"+HOST+">";
        d.target="sip:"+registeredUser+"@"+d.peer.getAddress().getHostAddress()+":"+d.peer.getPort();
        d.invite=request(d,"INVITE",d.media.sdp());send(d.invite,d.peer);d.nextRetry=System.currentTimeMillis()+500;
        Log.i("SipBridge","Incoming call sent to native dialer");
    }
    private void response(String m,InetSocketAddress peer)throws Exception {
        Dialog d=dialog;if(d==null||!peer.equals(d.peer)||!header(m,"Call-ID").equals(d.callId)||!d.incoming)return;
        int code=Integer.parseInt(m.split(" ")[1]);String cseq=header(m,"CSeq");
        Log.i("SipBridge","Native SIP response="+code+" toInvite="+cseq.endsWith("INVITE"));
        if(!cseq.endsWith("INVITE"))return;
        if(code<200){d.provisional=true;return;}
        d.remoteTo=header(m,"To");String contact=header(m,"Contact");
        if(code<300){
            if(!contact.isEmpty())d.target=contact.replaceAll(".*<([^>]+)>.*","$1");
            send(request(d,"ACK",""),peer);
            if(!d.answered){d.media.remote(m);d.media.start();d.answered=true;d.lastFinal=null;var c=service.getJingleConnectionManager().findJingleRtpConnection(d.account,d.with);if(c!=null)c.acceptCall();else finish(d,true);}
        }else {send(request(d,"ACK",""),peer);finish(d,true);}
    }
    private void dtmf(Dialog d,String tone){if(dialog!=d||d.sid==null)return;var c=service.getJingleConnectionManager().findJingleRtpConnection(d.account,d.with);if(c!=null)c.getCallIntegration().onPlayDtmfTone(tone.charAt(0));}
    private void tick() {
        Dialog d=dialog;if(d==null)return;long now=System.currentTimeMillis();
        if(eu.siacs.conversations.BuildConfig.DEBUG&&d.account==null&&now-d.created>30000){send(request(d,"BYE",""),d.peer);finish(d,false);return;}
        if(now-d.created>90000&&!d.connected){if(!d.incoming)reply(d.invite,d.peer,408,"Request Timeout","");finish(d,true);return;}
        if(d.nextRetry>0&&now>=d.nextRetry){
            if(d.incoming&&!d.answered&&!d.provisional)send(d.invite,d.peer);
            else if(!d.incoming&&d.lastFinal!=null&&!d.acked)send(d.lastFinal,d.peer);
            d.nextRetry=now+Math.min(4000,500L<<Math.min(3,d.retries++));
        }
    }
    private String request(Dialog d,String method,String body) {
        int seq=method.equals("ACK")||method.equals("CANCEL")?1:method.equals("INVITE")?1:2;
        String branch=(method.equals("CANCEL")||method.equals("ACK"))?d.branch:"z9hG4bK"+UUID.randomUUID();if(method.equals("INVITE"))d.branch=branch;
        String from=d.incoming?d.localFrom:header(d.invite,"To")+(header(d.invite,"To").contains(";tag=")?"":";tag="+tag);
        String to=d.incoming?d.remoteTo:header(d.invite,"From");
        String target=d.incoming?d.target:header(d.invite,"Contact").replaceAll(".*<([^>]+)>.*","$1");
        return method+" "+target+" SIP/2.0\r\nVia: SIP/2.0/UDP "+HOST+":"+port+";branch="+branch+"\r\nMax-Forwards: 70\r\nFrom: "+from+"\r\nTo: "+to+"\r\nCall-ID: "+d.callId+"\r\nCSeq: "+seq+" "+method+"\r\nContact: <sip:bridge@"+HOST+":"+port+">\r\n"+(body.isEmpty()?"":"Content-Type: application/sdp\r\n")+"Content-Length: "+body.getBytes(StandardCharsets.UTF_8).length+"\r\n\r\n"+body;
    }
    private String reply(String m,InetSocketAddress peer,int code,String reason,String body) {
        StringBuilder r=new StringBuilder("SIP/2.0 "+code+" "+reason+"\r\n");
        for(String h:new String[]{"Via","From","To","Call-ID","CSeq"}) {
            String value=header(m,h);if(h.equals("To")&&code>100&&!value.contains(";tag="))value+=";tag="+tag;
            r.append(h).append(": ").append(value).append("\r\n");
        }
        if(header(m,"CSeq").endsWith("REGISTER"))r.append("Contact: ").append(header(m,"Contact")).append("\r\nExpires: 120\r\n");
        else r.append("Contact: <sip:bridge@"+HOST+":"+port+">\r\n");
        if(!body.isEmpty())r.append("Content-Type: application/sdp\r\n");
        r.append("Content-Length: ").append(body.getBytes(StandardCharsets.UTF_8).length).append("\r\n\r\n").append(body);
        String result=r.toString();send(result,peer);
        Log.i("SipBridge","SIP response="+code);
        if(code>=100){transactions.put(key(m),result);if(transactions.size()>64)transactions.remove(transactions.keySet().iterator().next());}
        return result;
    }
    private void send(String m,InetSocketAddress peer){if(peer==null||m==null)return;try{byte[] bytes=m.getBytes(StandardCharsets.UTF_8);sip.send(new DatagramPacket(bytes,bytes.length,peer));}catch(Exception e){if(!closed)Log.e("SipBridge","Send failed",e);}}
    private void finish(Dialog d,boolean endXmpp) {
        if(dialog!=d)return;dialog=null;d.close();release(this);
        if(endXmpp&&d.sid!=null)service.getJingleConnectionManager().endRtpSession(d.account,d.with,d.sid);
        Log.i("SipBridge","Call released");
    }
    @Override public void close(){
        closed=true;ticker.cancel(false);
        serial.execute(()->{
            Dialog d=dialog;
            if(d!=null){if(d.connected)send(request(d,"BYE",""),d.peer);else if(d.incoming)send(request(d,"CANCEL",""),d.peer);else reply(d.invite,d.peer,480,"Temporarily Unavailable","");finish(d,true);}
            sip.close();
        });
    }
    private static InetAddress localAddress()throws Exception {
        for(NetworkInterface network:Collections.list(NetworkInterface.getNetworkInterfaces()))if(network.isUp()&&!network.isLoopback())
            for(InetAddress a:Collections.list(network.getInetAddresses()))if(a instanceof Inet4Address&&!a.isLinkLocalAddress())return a;
        throw new IllegalStateException("No IPv4 network");
    }
    private final class Dialog {
        final Account account;final Jid with;String sid;final boolean incoming;final SipMedia media;
        final android.os.PowerManager.WakeLock wakeLock;private boolean disposed;
        String callId,invite,localFrom,remoteTo,target,branch,lastFinal;
        InetSocketAddress peer;boolean connected,answered,acked,provisional;int retries;
        final long created=System.currentTimeMillis();long nextRetry;
        Dialog(Account account,Jid with,String sid,boolean incoming)throws Exception {
            this.account=account;this.with=with;this.sid=sid;this.incoming=incoming;
            media=new SipMedia(localAddress(),tone->serial.execute(()->dtmf(this,tone)));
            android.os.PowerManager power=(android.os.PowerManager)service.getSystemService(android.content.Context.POWER_SERVICE);
            wakeLock=power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"cheogram:sip-media");
            wakeLock.setReferenceCounted(false);
            try{wakeLock.acquire();}catch(RuntimeException failure){media.close();throw failure;}
        }
        synchronized void close(){if(disposed)return;disposed=true;try{media.close();}finally{if(wakeLock.isHeld())wakeLock.release();}}
    }
}
