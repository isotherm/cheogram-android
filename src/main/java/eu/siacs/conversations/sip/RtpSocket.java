package eu.siacs.conversations.sip;

import android.system.*;
import java.io.*;
import java.net.*;

interface RtpSocket {
    void send(DatagramPacket packet) throws IOException;
    void receive(DatagramPacket packet) throws IOException;
    int getLocalPort();
    void setSoTimeout(int millis) throws IOException;
    void close();
}
final class JavaRtpSocket implements RtpSocket {
    final DatagramSocket socket;
    JavaRtpSocket(DatagramSocket socket){this.socket=socket;}
    public void send(DatagramPacket p)throws IOException{socket.send(p);}
    public void receive(DatagramPacket p)throws IOException{socket.receive(p);}
    public int getLocalPort(){return socket.getLocalPort();}
    public void setSoTimeout(int millis)throws IOException{socket.setSoTimeout(millis);}
    public void close(){socket.close();}
}
final class Ipv4RtpSocket implements RtpSocket {
    final FileDescriptor fd;
    private final Object repairLock=new Object();
    private volatile long repair;
    private InetSocketAddress repairPeer;
    void enableLocalRepair(InetAddress address,int port)throws IOException {
        synchronized(repairLock){
            if(repair!=0)throw new IOException("RTP repair already configured");
            repair=NativeG711Hooks.newRtpRepair(fd,address.getHostAddress(),port);
            if(repair==0)throw new IOException("Local RTP repair unavailable");
            repairPeer=new InetSocketAddress(address,port);
        }
    }
    String repairStats(){synchronized(repairLock){return repair==0?"disabled":NativeG711Hooks.rtpRepairStats(repair);}}

    final int port;
    Ipv4RtpSocket(InetAddress address,int requestedPort)throws Exception {
        fd=Os.socket(OsConstants.AF_INET,OsConstants.SOCK_DGRAM,OsConstants.IPPROTO_UDP);
        try {
            Os.setsockoptInt(fd,OsConstants.SOL_SOCKET,OsConstants.SO_REUSEADDR,0);
            Os.bind(fd,address,requestedPort);
            port=((InetSocketAddress)Os.getsockname(fd)).getPort();
        }catch(Exception e){Os.close(fd);throw e;}
    }
    public void send(DatagramPacket p)throws IOException {
        try{synchronized(repairLock){
            if(repair!=0){if(!p.getAddress().equals(repairPeer.getAddress())||p.getPort()!=repairPeer.getPort())throw new IOException("RTP repair destination changed");int error=NativeG711Hooks.sendRtpRepair(repair,p.getData(),p.getOffset(),p.getLength());if(error!=0)throw new ErrnoException("sendRtpRepair",error);}
            else Os.sendto(fd,p.getData(),p.getOffset(),p.getLength(),0,p.getAddress(),p.getPort());
        }}
        catch(ErrnoException e){throw new IOException(e);}
    }
    public void receive(DatagramPacket p)throws IOException {
        while(true)try {
            InetSocketAddress peer=new InetSocketAddress(0);
            int count=Os.recvfrom(fd,p.getData(),p.getOffset(),p.getLength(),0,peer);
            p.setLength(count);p.setSocketAddress(peer);return;
        }catch(ErrnoException e){
            if(e.errno==OsConstants.ECONNREFUSED&&repair!=0)continue;
            if(e.errno==OsConstants.EAGAIN)throw new SocketTimeoutException();
            throw new IOException(e);
        }
    }
    public int getLocalPort(){return port;}
    public void setSoTimeout(int millis)throws IOException {
        try{Os.setsockoptTimeval(fd,OsConstants.SOL_SOCKET,OsConstants.SO_RCVTIMEO,StructTimeval.fromMillis(millis));}
        catch(ErrnoException e){throw new IOException(e);}
    }
    public void close(){synchronized(repairLock){
        if(repair!=0){android.util.Log.i("SipBridge","Local RTP repair "+NativeG711Hooks.rtpRepairStats(repair));NativeG711Hooks.releaseRtpRepair(repair);repair=0;}
        try{Os.close(fd);}catch(ErrnoException ignored){}
    }}
}
