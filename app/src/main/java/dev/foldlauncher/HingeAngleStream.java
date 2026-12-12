package dev.foldlauncher;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Reads the true hinge angle that {@link HingeAngleServer} streams from the shell-side PopupScaler daemon.
 * Callbacks arrive on the main thread. When the daemon is not running, {@link #live()} stays false and the
 * launcher keeps its timed fold effect.
 */
final class HingeAngleStream {
    interface Listener {void angle(float degrees);}

    private final Handler main=new Handler(Looper.getMainLooper());
    private final Listener listener;
    private volatile boolean running;
    private volatile long lastAt;
    private volatile Socket socket;
    private Thread thread;

    HingeAngleStream(Listener listener) {this.listener=listener;}

    /** True while values are arriving (the server repeats the current value every half second). */
    boolean live() {return running && SystemClock.uptimeMillis()-lastAt<1500;}

    void start() {
        if(running) return;
        running=true;
        Thread next=new Thread(this::loop,"hinge-stream");next.setDaemon(true);thread=next;next.start();
    }

    void stop() {
        running=false;lastAt=0;
        Socket open=socket;
        if(open!=null) try {open.close();} catch(Exception ignored) {}
        Thread old=thread;thread=null;
        if(old!=null) old.interrupt();
    }

    private void loop() {
        long backoff=500;
        while(running) {
            try(Socket open=new Socket()) {
                socket=open;
                open.connect(new InetSocketAddress("127.0.0.1",HingeAngleServer.PORT),400);
                open.setTcpNoDelay(true);
                backoff=500;
                BufferedReader in=new BufferedReader(new InputStreamReader(open.getInputStream(),StandardCharsets.US_ASCII));
                String line;
                while(running && (line=in.readLine())!=null) {
                    int space=line.indexOf(' ');
                    float degrees;
                    try {degrees=Float.parseFloat(space<0 ? line : line.substring(0,space));}
                    catch(NumberFormatException bad) {continue;}
                    lastAt=SystemClock.uptimeMillis();
                    main.post(()->{if(running) listener.angle(degrees);});
                }
            } catch(Exception ignored) {
                // Daemon absent or restarting; retry quietly.
            } finally {socket=null;}
            if(!running) break;
            try {Thread.sleep(backoff);} catch(InterruptedException interrupted) {break;}
            backoff=Math.min(5000,backoff*2);
        }
    }
}
