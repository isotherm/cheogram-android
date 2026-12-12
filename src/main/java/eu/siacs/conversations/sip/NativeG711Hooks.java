package eu.siacs.conversations.sip;
/** JNI entry points for the separately compiled, pinned native codec adapter. */
public final class NativeG711Hooks {
    static { System.loadLibrary("cheogram_g711"); }
    private NativeG711Hooks() {}
    public static native long newRtpRepair(java.io.FileDescriptor descriptor,String host,int port);
    public static native int sendRtpRepair(long repair,byte[] data,int offset,int length);
    public static native String rtpRepairStats(long repair);
    public static native void releaseRtpRepair(long repair);
    public static native long wrapEncoder(long builtin, long session);
    public static native long wrapDecoder(long builtin, long session);
    public static native long newSession(int law);
    public static native long newClock(long session);
    public static native void releaseClock(long clock);
    public static native void enqueue(long session, byte[] data);
    public static native byte[] poll(long session);
    public static native String sessionStats(long session);
    public static native String counters();
    public static native void setLaw(long session, int law);
    public static native void setMuted(long session, boolean muted);
    public static native void releaseSession(long session);
    public static native void redirectErrors(String path);
}
