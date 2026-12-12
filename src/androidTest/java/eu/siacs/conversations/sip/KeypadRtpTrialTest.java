package eu.siacs.conversations.sip;

import static org.junit.Assert.*;
import android.content.*;
import android.media.AudioManager;
import androidx.test.InstrumentationRegistry;
import org.junit.Test;
import java.util.*;

/** Explicit hardware diagnostic. Never included in unattended ordinary test runs. */
public class KeypadRtpTrialTest {
    private static RtpSocket acceptLocalSource(RtpSocket delegate,java.net.InetAddress expected) {
        return new RtpSocket(){
            public void send(java.net.DatagramPacket packet)throws java.io.IOException{delegate.send(packet);}
            public void receive(java.net.DatagramPacket packet)throws java.io.IOException{delegate.receive(packet);if(packet.getAddress().isLoopbackAddress())packet.setAddress(expected);}
            public int getLocalPort(){return delegate.getLocalPort();}
            public void setSoTimeout(int millis)throws java.io.IOException{delegate.setSoTimeout(millis);}
            public void close(){delegate.close();}
        };
    }
    private static native void retryUdpErrors(java.io.FileDescriptor descriptor,boolean reset,String host,int port);
    private static native String retryStats();
    private static native String socketInfo(String host,int port);
    private static native int sendWithInterface(java.io.FileDescriptor descriptor,byte[] packet,int offset,int length,String host,int port,int index);
    private static native String udpErrors(java.io.FileDescriptor descriptor,boolean enable);
    private static Object activeDialog() throws Exception {
        java.lang.reflect.Field instance=SipBridge.class.getDeclaredField("instance");instance.setAccessible(true);Object bridge=instance.get(null);if(bridge==null)return null;
        java.lang.reflect.Field dialog=SipBridge.class.getDeclaredField("dialog");dialog.setAccessible(true);return dialog.get(bridge);
    }
    private static boolean knownEcho(Object dialog)throws Exception {
        if(dialog==null)return false;
        java.lang.reflect.Field with=dialog.getClass().getDeclaredField("with");with.setAccessible(true);
        eu.siacs.conversations.xmpp.Jid peer=(eu.siacs.conversations.xmpp.Jid)with.get(dialog);
        return peer!=null&&"+19093900003".equals(peer.getLocal());
    }
    private static long[] trialResult(boolean xmpp)throws Exception {
        if(!xmpp)return SipBridge.debugLocalResult();
        Object dialog=activeDialog();if(!knownEcho(dialog))return null;
        for(String name:Arrays.asList("connected","acked")){java.lang.reflect.Field field=dialog.getClass().getDeclaredField(name);field.setAccessible(true);if(!field.getBoolean(dialog))return null;}
        return ((SipMedia)activeMedia()).receiverResult();
    }
    private static void endOwnedEcho(Object owned)throws Exception {
        if(owned==null||!knownEcho(owned))return;
        java.lang.reflect.Field field=SipBridge.class.getDeclaredField("instance");field.setAccessible(true);Object bridge=field.get(null);if(bridge==null)return;
        field=SipBridge.class.getDeclaredField("serial");field.setAccessible(true);java.util.concurrent.ScheduledExecutorService serial=(java.util.concurrent.ScheduledExecutorService)field.get(bridge);
        java.util.concurrent.CountDownLatch ended=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Exception> failed=new java.util.concurrent.atomic.AtomicReference<>();
        serial.execute(()->{try{
            if(activeDialog()!=owned)return;
            java.lang.reflect.Field peerField=owned.getClass().getDeclaredField("peer");peerField.setAccessible(true);Object peer=peerField.get(owned);
            java.lang.reflect.Field connected=owned.getClass().getDeclaredField("connected");connected.setAccessible(true);
            if(connected.getBoolean(owned)){
                java.lang.reflect.Method request=SipBridge.class.getDeclaredMethod("request",owned.getClass(),String.class,String.class);request.setAccessible(true);Object bye=request.invoke(bridge,owned,"BYE","");
                java.lang.reflect.Method send=SipBridge.class.getDeclaredMethod("send",String.class,java.net.InetSocketAddress.class);send.setAccessible(true);send.invoke(bridge,bye,peer);
            }else{
                java.lang.reflect.Field invite=owned.getClass().getDeclaredField("invite");invite.setAccessible(true);
                java.lang.reflect.Method reply=SipBridge.class.getDeclaredMethod("reply",String.class,java.net.InetSocketAddress.class,int.class,String.class,String.class);reply.setAccessible(true);reply.invoke(bridge,invite.get(owned),peer,480,"Temporarily Unavailable","");
            }
            java.lang.reflect.Method finish=SipBridge.class.getDeclaredMethod("finish",owned.getClass(),boolean.class);finish.setAccessible(true);finish.invoke(bridge,owned,true);
        }catch(Exception error){failed.set(error);}finally{ended.countDown();}});
        assertTrue("Owned echo cleanup timed out",ended.await(5,java.util.concurrent.TimeUnit.SECONDS));if(failed.get()!=null)throw failed.get();
    }
    private static Object activeMedia() throws Exception {
        java.lang.reflect.Field instance=SipBridge.class.getDeclaredField("instance");instance.setAccessible(true);
        java.lang.reflect.Field dialog=SipBridge.class.getDeclaredField("dialog");dialog.setAccessible(true);Object call=dialog.get(instance.get(null));
        java.lang.reflect.Field media=call.getClass().getDeclaredField("media");media.setAccessible(true);return media.get(call);
    }
    private static void loadUdpDiagnostic(Context context)throws Exception {
        java.io.File file=new java.io.File(context.getCacheDir(),"rtpdiag.so");
        try(java.io.InputStream input=InstrumentationRegistry.getContext().getAssets().open("rtpdiag.so");java.io.FileOutputStream output=new java.io.FileOutputStream(file)){
            byte[] bytes=new byte[8192];int count;while((count=input.read(bytes))>=0)output.write(bytes,0,count);
        }
        System.load(file.getAbsolutePath());
    }
    private static long[] udpCounters() throws Exception {
        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.FileReader("/proc/net/snmp"))) {
            String text;boolean header=false;
            while((text=reader.readLine())!=null)if(text.startsWith("Udp:")) {
                if(!header){header=true;continue;}
                String[] parts=text.trim().split(" +");return new long[]{Long.parseLong(parts[2]),Long.parseLong(parts[3]),Long.parseLong(parts[5])};
            }
        }
        throw new IllegalStateException("UDP counters unavailable");
    }
    private static java.net.InetSocketAddress nativeTarget() throws Exception {
        java.lang.reflect.Field instance=SipBridge.class.getDeclaredField("instance");instance.setAccessible(true);
        Object bridge=instance.get(null);
        java.lang.reflect.Field dialog=SipBridge.class.getDeclaredField("dialog");dialog.setAccessible(true);Object call=dialog.get(bridge);
        java.lang.reflect.Field media=call.getClass().getDeclaredField("media");media.setAccessible(true);
        java.lang.reflect.Field target=SipMedia.class.getDeclaredField("target");target.setAccessible(true);
        return (java.net.InetSocketAddress)target.get(media.get(call));
    }
    private static int nativeBindings(int port) throws Exception {
        int count=0;String suffix=String.format(":%04X",port);
        for(String path:Arrays.asList("/proc/net/udp","/proc/net/udp6"))
            try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.FileReader(path))) {
                String text;while((text=reader.readLine())!=null) {
                    String[] fields=text.trim().split(" +");
                    if(fields.length>2&&fields[1].endsWith(suffix)){count++;android.util.Log.i("SipBridge","NATIVE_BIND "+fields[1]+" peer="+fields[2]+" state="+fields[3]+" queue="+fields[4]+" uid="+fields[7]+" inode="+fields[9]+" drops="+fields[fields.length-1]);}
                }
            }
        return count;
    }
    private static Object get(Object object,String name)throws Exception{return object.getClass().getMethod(name).invoke(object);}
    private static void set(Object object,String name,Class<?> type,Object value)throws Exception{object.getClass().getMethod(name,type).invoke(object,value);}
    @Test public void measureLocalReceiverLoss() throws Exception {
        String trial=InstrumentationRegistry.getArguments().getString("rtpTrial");
        org.junit.Assume.assumeTrue(trial!=null);
        assertTrue(eu.siacs.conversations.BuildConfig.DEBUG);
        assertTrue(Arrays.asList("production-xmpp","production","production-repeat","retry-repeat","retry-sample","alias-accept-sample-errors","wild-source-sample-errors","source-sample-errors","ifaces","if1-sample-errors","if7-sample-errors","sample-errors","diagnose","sample-sink","elapsed-sink","all","routes","alias-sample","alias-elapsed","elapsed","elapsed-no-rtcp","sample","sample-no-rtcp").contains(trial));
        Context context=InstrumentationRegistry.getTargetContext();
        assertEquals("Handset must be idle",AudioManager.MODE_NORMAL,((AudioManager)context.getSystemService(Context.AUDIO_SERVICE)).getMode());
        if(trial.endsWith("errors")||trial.equals("ifaces")||trial.startsWith("retry"))loadUdpDiagnostic(context);
        SipMedia.debugTrial=trial;
        context.startService(new Intent(context,eu.siacs.conversations.services.XmppConnectionService.class));
        String call="com.gs.phone.api.call.BaseCallApi",account="com.gs.account.api.BaseAccountApi",line="com.gs.phone.api.line.BaseLineApi";
        Object builder=Class.forName("com.gs.common.client.ApiClient").getField("builder").get(null);
        set(builder,"setContext",Context.class,context.getApplicationContext());
        for(String api:Arrays.asList(account,call,line))set(builder,"addApi",String.class,Class.forName(api).getField("API").get(null));
        get(builder,"build");Thread.sleep(2000);
        assertEquals("An existing call must not be interrupted",0,((Number)Class.forName(line).getMethod("getLineNumInSingle").invoke(null)).intValue());
        // Restart only our spare registration after instrumentation replaced the listener.
        // Restore the identical active account even if the disable request fails.
        for(Object a:(List<?>)Class.forName(account).getMethod("getAllSipAccounts").invoke(null))
            if(((Integer)get(a,"getAccountId"))!=0 && "xmpp-bridge".equals(get(a,"getSipUserId"))
                    && ("127.0.0.2:25060".equals(get(a,"getSipServer"))||"127.0.0.3:25060".equals(get(a,"getSipServer")))) {
                Object original=get(a,"clone"),disabled=get(a,"clone");
                if("127.0.0.3:25060".equals(get(a,"getSipServer"))) {
                    assertTrue("Retain original account backup",new java.io.File(context.getFilesDir(),"sip-bridge-account.parcel").exists());
                    set(original,"setSipServer",String.class,"127.0.0.2:25060");set(original,"setAccountServerName",String.class,"127.0.0.2");
                }
                assertTrue("Owned bridge account must be active",Boolean.TRUE.equals(get(a,"isActivated")));
                set(disabled,"setActivated",boolean.class,false);
                try {Class.forName(account).getMethod("updateSipAccount",a.getClass()).invoke(null,disabled);Thread.sleep(1000);}
                finally {assertEquals(Boolean.TRUE,Class.forName(account).getMethod("updateSipAccount",a.getClass()).invoke(null,original));}
            }
        Object owned=null;
        long deadline=System.currentTimeMillis()+75000;
        do {
            for(Object a:(List<?>)Class.forName(account).getMethod("getAllSipAccounts").invoke(null))
                if(((Integer)get(a,"getAccountId"))!=0 && "xmpp-bridge".equals(get(a,"getSipUserId"))
                        && "127.0.0.2:25060".equals(get(a,"getSipServer")) && Boolean.TRUE.equals(get(a,"isRegistered")))owned=a;
            if(owned!=null&&"Native dialer registered".equals(SipBridge.status()))break;
            Thread.sleep(5000);
        }while(System.currentTimeMillis()<deadline);
        assertNotNull("Owned local test account must be registered",owned);
        assertEquals("Bridge must have a fresh registration","Native dialer registered",SipBridge.status());
        if(trial.equals("production-xmpp")) {
            Intent foreground=new Intent(context,eu.siacs.conversations.ui.ConversationsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            InstrumentationRegistry.getInstrumentation().startActivitySync(foreground);
            java.lang.reflect.Field instance=SipBridge.class.getDeclaredField("instance");instance.setAccessible(true);
            java.lang.reflect.Field serviceField=SipBridge.class.getDeclaredField("service");serviceField.setAccessible(true);
            eu.siacs.conversations.services.XmppConnectionService service=(eu.siacs.conversations.services.XmppConnectionService)serviceField.get(instance.get(null));
            boolean ready=false;deadline=System.currentTimeMillis()+90000;long lastStatus=0;
            do {
                for(eu.siacs.conversations.entities.Account a:service.getAccounts())if(a.isOnlineAndConnected()&&!a.getGateways("pstn").isEmpty())ready=true;
                if(ready)break;
                if(System.currentTimeMillis()-lastStatus>10000){lastStatus=System.currentTimeMillis();StringBuilder states=new StringBuilder("XMPP_PREFLIGHT accounts=").append(service.getAccounts().size());for(eu.siacs.conversations.entities.Account a:service.getAccounts())states.append(" state=").append(a.getStatus()).append(" gateways=").append(a.getGateways("pstn").size());android.util.Log.i("SipBridge",states.toString());}
                Thread.sleep(1000);
            }while(System.currentTimeMillis()<deadline);
            assertTrue("Wait for the signed-in XMPP calling gateway before placing any echo call",ready);
        }
        for(String mode:trial.equals("all")?Arrays.asList("elapsed","elapsed-no-rtcp","sample","sample-no-rtcp"):trial.equals("routes")?Arrays.asList("sample","alias-sample","alias-elapsed","elapsed"):trial.equals("diagnose")?Arrays.asList("sample","sample-sink","elapsed-sink"):trial.equals("ifaces")?Arrays.asList("sample-errors","if1-sample-errors","if7-sample-errors"):trial.equals("retry-repeat")?Arrays.asList("retry-sample","retry-sample","retry-sample"):trial.equals("production-repeat")?Arrays.asList("production","production","production"):Collections.singletonList(trial)) {
        boolean xmpp=mode.equals("production-xmpp");
        SipMedia.debugTrial=xmpp?"production":mode;
        Class<?> type=Class.forName("com.gs.phone.entity.DialingInfo");Object dial=type.getConstructor().newInstance();
        set(dial,"setAccountId",int.class,get(owned,"getAccountId"));
        set(dial,"setOriginNumber",String.class,xmpp?"+19093900003":"*8378");set(dial,"setNeedDialPlan",boolean.class,false);
        set(dial,"setIsVideo",boolean.class,false);set(dial,"setNeedSetupParams",boolean.class,true);
        set(dial,"setNeedPlayTone",boolean.class,true);set(dial,"setMuteRemote",boolean.class,false);set(dial,"setAudioRoute",int.class,0);
        long[] before=udpCounters();
        boolean started=false;Object ownedEcho=null;
        RtpSocket sink=null;final java.util.concurrent.atomic.AtomicLong sinkPackets=new java.util.concurrent.atomic.AtomicLong();
        int bindings=-1;
        try {
            Class.forName(call).getMethod("makeCalls",List.class).invoke(null,Collections.singletonList(dial));
            deadline=System.currentTimeMillis()+(xmpp?80000:10000);
            while(trialResult(xmpp)==null && System.currentTimeMillis()<deadline){if(xmpp&&knownEcho(activeDialog()))ownedEcho=activeDialog();Thread.sleep(100);}
            assertNotNull("Test call must connect through our bridge",trialResult(xmpp));started=true;
            if(xmpp)ownedEcho=activeDialog();
            java.net.InetSocketAddress nativePeer=nativeTarget();
            bindings=nativeBindings(nativePeer.getPort());
            SipMedia media=(SipMedia)activeMedia();
            Ipv4RtpSocket originalTransport=(Ipv4RtpSocket)media.socket;
            if(mode.startsWith("wild-source")) {
                int port=originalTransport.getLocalPort();originalTransport.close();
                Ipv4RtpSocket wildcard=new Ipv4RtpSocket(java.net.InetAddress.getByName("0.0.0.0"),port);wildcard.setSoTimeout(250);
                java.lang.reflect.Field field=SipMedia.class.getDeclaredField("socket");field.setAccessible(true);field.set(media,wildcard);
            }
            final Ipv4RtpSocket transport=(Ipv4RtpSocket)media.socket;
            if(mode.startsWith("retry")) {
                RtpSocket wrapper=new RtpSocket(){
                    public void send(java.net.DatagramPacket packet)throws java.io.IOException {
                        for(int attempt=0;;attempt++)try{transport.send(packet);return;}
                        catch(java.io.IOException failure){
                            if(attempt>=8||!(failure.getCause() instanceof android.system.ErrnoException)||((android.system.ErrnoException)failure.getCause()).errno!=android.system.OsConstants.ECONNREFUSED)throw failure;
                            try{Thread.sleep(1);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new java.io.IOException(interrupted);}
                        }
                    }
                    public void receive(java.net.DatagramPacket packet)throws java.io.IOException{transport.receive(packet);}
                    public int getLocalPort(){return transport.getLocalPort();}
                    public void setSoTimeout(int millis)throws java.io.IOException{transport.setSoTimeout(millis);}
                    public void close(){transport.close();}
                };
                java.lang.reflect.Field field=SipMedia.class.getDeclaredField("socket");field.setAccessible(true);field.set(media,wrapper);
            }
            if(mode.startsWith("alias-accept")) {
                java.lang.reflect.Field field=SipMedia.class.getDeclaredField("socket");field.setAccessible(true);field.set(media,acceptLocalSource(transport,nativePeer.getAddress()));
                field=SipMedia.class.getDeclaredField("rtcp");field.setAccessible(true);RtpSocket original=(RtpSocket)field.get(media);field.set(media,acceptLocalSource(original,nativePeer.getAddress()));
            }
            if(mode.startsWith("if")||mode.contains("source")) {
                final int index=mode.contains("source")?-1:Integer.parseInt(mode.substring(2,mode.indexOf('-')));
                RtpSocket wrapper=new RtpSocket(){
                    public void send(java.net.DatagramPacket packet)throws java.io.IOException {
                        int error=sendWithInterface(transport.fd,packet.getData(),packet.getOffset(),packet.getLength(),packet.getAddress().getHostAddress(),packet.getPort(),index);
                        if(error!=0)throw new java.io.IOException("Interface send errno="+error);
                    }
                    public void receive(java.net.DatagramPacket packet)throws java.io.IOException{
                        transport.receive(packet);
                        if(mode.startsWith("wild-source")&&packet.getAddress().isLoopbackAddress()&&packet.getPort()==nativePeer.getPort())packet.setAddress(nativePeer.getAddress());
                    }
                    public int getLocalPort(){return transport.getLocalPort();}
                    public void setSoTimeout(int millis)throws java.io.IOException{transport.setSoTimeout(millis);}
                    public void close(){transport.close();}
                };
                java.lang.reflect.Field socket=SipMedia.class.getDeclaredField("socket");socket.setAccessible(true);socket.set(activeMedia(),wrapper);
            }
            if(mode.endsWith("-sink")) {
                sink=new Ipv4RtpSocket(nativePeer.getAddress(),nativePeer.getPort());sink.setSoTimeout(100);
                final RtpSocket receiver=sink;
                Thread drain=new Thread(()->{byte[] discard=new byte[2048];while(true)try{receiver.receive(new java.net.DatagramPacket(discard,discard.length));sinkPackets.incrementAndGet();}catch(java.net.SocketTimeoutException ignored){}catch(Exception done){return;}},"RTP-kernel-sink");
                drain.setDaemon(true);drain.start();
            }
            if(mode.startsWith("retry")) {
                java.io.FileDescriptor fd=transport.fd;String host=nativePeer.getAddress().getHostAddress();int port=nativePeer.getPort();
                retryUdpErrors(fd,true,host,port);
                long stop=System.currentTimeMillis()+22000;
                while(System.currentTimeMillis()<stop){retryUdpErrors(fd,false,host,port);Thread.sleep(1);}
                android.util.Log.i("SipBridge","UDP_RETRY "+retryStats());
            }else if(mode.endsWith("errors")) {
                java.io.FileDescriptor fd=transport.fd;
                udpErrors(fd,true);
                android.util.Log.i("SipBridge","UDP_DIAG "+socketInfo(nativePeer.getAddress().getHostAddress(),nativePeer.getPort()));
                long lastObserve=0;
                long stop=System.currentTimeMillis()+22000;
                while(System.currentTimeMillis()<stop){String errors=udpErrors(fd,false);if(!errors.isEmpty()){
                    android.util.Log.i("SipBridge","UDP_ICMP "+errors);
                    if(System.currentTimeMillis()-lastObserve>1000){lastObserve=System.currentTimeMillis();int count=nativeBindings(nativePeer.getPort());android.util.Log.i("SipBridge","UDP_DIAG_ON_ERROR bindings="+count+" "+socketInfo(nativePeer.getAddress().getHostAddress(),nativePeer.getPort()));}
                }Thread.sleep(5);}
            }else Thread.sleep(22000);
            long[] result=trialResult(xmpp);assertNotNull("Test call ended unexpectedly",result);
            assertTrue("Need receiver reports, silence is not a pass",result[2]>=3);
            android.util.Log.i("SipBridge","PRODUCTION_REPAIR "+transport.repairStats());
            long[] after=udpCounters();
            String output="trial="+mode+" sent="+result[0]+" received="+result[1]+" reports="+result[2]+" lost="+result[3]+" maxFraction="+result[4]+" finalFraction="+result[5]+" nativeBindings="+bindings+" sinkPackets="+sinkPackets.get()+" udpNoPorts="+(after[0]-before[0])+" udpErrors="+(after[1]-before[1])+" udpBufferErrors="+(after[2]-before[2]);
            android.util.Log.i("SipBridge","AUTO_RESULT "+output);
            android.os.Bundle status=new android.os.Bundle();status.putString("stream","\nAUTO_RESULT "+output+"\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0,status);
            if("true".equals(InstrumentationRegistry.getArguments().getString("requireZero"))){assertEquals("Native cumulative loss",0,result[3]);assertEquals("Maximum receiver-report fraction",0,result[4]);}
        } finally {
            if(sink!=null)sink.close();
            if(xmpp)endOwnedEcho(ownedEcho);else SipBridge.debugEndLocal();
            if(started){deadline=System.currentTimeMillis()+5000;while(trialResult(xmpp)!=null&&System.currentTimeMillis()<deadline)Thread.sleep(100);}
            SipMedia.debugTrial="production";
        }
        deadline=System.currentTimeMillis()+5000;
        while(((AudioManager)context.getSystemService(Context.AUDIO_SERVICE)).getMode()!=AudioManager.MODE_NORMAL && System.currentTimeMillis()<deadline)Thread.sleep(100);
        assertEquals("Previous local trial must be fully idle",AudioManager.MODE_NORMAL,((AudioManager)context.getSystemService(Context.AUDIO_SERVICE)).getMode());
        Thread.sleep(5000);
        }
    }
}
