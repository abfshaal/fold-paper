package dev.foldlauncher;

import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Runs inside the shell-uid {@link PopupScaler} process. Samsung exposes the true hinge angle (1° steps) in
 * {@link #NODE}, which the shell user may read but apps may not; the public TYPE_HINGE_ANGLE sensor only
 * reports 0/90/180 on a 200 ms poll. Streams each change as {@code "<degrees> <uptimeMs>\n"} to clients on
 * 127.0.0.1:{@link #PORT}. The node is only polled while a client is connected, so an idle phone costs nothing.
 */
final class HingeAngleServer {
    static final int PORT=47632;
    static final String NODE="/sys/devices/virtual/sensors/sub_accelerometer_sensor/read_angle_data";
    private static final int POLL_MS=8;
    private final List<Socket> clients=new CopyOnWriteArrayList<>();
    private final Object wake=new Object();

    static void startInBackground() {
        HingeAngleServer server=new HingeAngleServer();
        Thread accept=new Thread(server::acceptLoop,"hinge-accept");accept.setDaemon(true);accept.start();
        Thread poll=new Thread(server::pollLoop,"hinge-poll");poll.setDaemon(true);poll.start();
    }

    private void acceptLoop() {
        try(ServerSocket server=new ServerSocket(PORT,4,InetAddress.getByName("127.0.0.1"))) {
            server.setReuseAddress(true);
            System.out.println("HingeAngleServer listening on "+PORT);
            while(true) {
                Socket client=server.accept();
                client.setTcpNoDelay(true);
                clients.add(client);
                synchronized(wake) {wake.notifyAll();}
            }
        } catch(IOException error) {
            System.out.println("HingeAngleServer: "+error);
        }
    }

    private void pollLoop() {
        byte[] buffer=new byte[64];
        int last=Integer.MIN_VALUE;
        RandomAccessFile node=null;
        while(true) {
            try {
                if(clients.isEmpty()) {
                    last=Integer.MIN_VALUE;
                    if(node!=null) {node.close();node=null;}
                    synchronized(wake) {wake.wait(60_000);}
                    continue;
                }
                if(node==null) node=new RandomAccessFile(NODE,"r");
                node.seek(0);
                int length=node.read(buffer);
                int angle=parseFirst(buffer,length);
                // Every 0.5 s resend even if unchanged, so a new client gets a value and dead sockets are found.
                long now=android.os.SystemClock.uptimeMillis();
                if(angle!=Integer.MIN_VALUE && (angle!=last || now%500<POLL_MS)) {
                    last=angle;
                    byte[] line=(angle+" "+now+"\n").getBytes(StandardCharsets.US_ASCII);
                    for(Socket client:clients) {
                        try {OutputStream out=client.getOutputStream();out.write(line);out.flush();}
                        catch(IOException gone) {clients.remove(client);try {client.close();} catch(IOException ignored) {}}
                    }
                }
                Thread.sleep(POLL_MS);
            } catch(Exception error) {
                System.out.println("HingeAngleServer poll: "+error);
                if(node!=null) {try {node.close();} catch(IOException ignored) {} node=null;}
                try {Thread.sleep(1000);} catch(InterruptedException ignored) {}
            }
        }
    }

    private static int parseFirst(byte[] text,int length) {
        int value=0,digits=0;boolean negative=false;
        for(int i=0;i<length;i++) {
            byte c=text[i];
            if(c=='-' && digits==0) negative=true;
            else if(c>='0' && c<='9') {value=value*10+(c-'0');digits++;}
            else break;
        }
        return digits==0 ? Integer.MIN_VALUE : negative ? -value : value;
    }
}
