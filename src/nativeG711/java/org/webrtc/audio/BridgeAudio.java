package org.webrtc.audio;

import java.nio.ByteBuffer;
import java.util.concurrent.locks.LockSupport;

/** App-owned bridge-session marker. Supplied separately; no upstream WebRTC classes are modified. */
public final class BridgeAudio {
    public interface Endpoint {
        void capture(ByteBuffer pcm, int sampleRate, int channels);
        void playout(ByteBuffer pcm, int sampleRate, int channels);
    }
    private static volatile Endpoint endpoint;
    public static synchronized void attach(Endpoint value) {
        if (endpoint != null && endpoint != value) throw new IllegalStateException("Network audio busy");
        endpoint = value;
    }
    public static synchronized void detach(Endpoint value) { if (endpoint == value) endpoint = null; }
    public static Endpoint current() { return endpoint; }
    static final class Pump {
        private volatile boolean running;
        private Thread thread;
        synchronized void start(Runnable tick) {
            if (running) return;
            running = true;
            thread = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                long next = System.nanoTime();
                while (running) {
                    tick.run();
                    next += 10000000L;
                    long now = System.nanoTime();
                    if (next < now - 20000000L) next = now;
                    LockSupport.parkNanos(Math.max(0, next - now));
                }
            }, "SIP-WebRTC-PCM");
            thread.start();
        }
        synchronized void stop() {
            running = false;
            if (thread != null) {
                thread.interrupt();
                boolean interrupted = false;
                while (thread.isAlive()) try { thread.join(); } catch (InterruptedException e) { interrupted = true; }
                thread = null;
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }
}
