package dev.foldlauncher;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;

/**
 * The app half of keeping {@link PopupScaler} alive. The scaler is a shell process, so it dies with adbd; the
 * watchdog in the Linux session ({@code scripts/popup_watchdog.py}) restarts it but cannot find the
 * wireless-debugging port on its own. Once a minute this asks the watchdog (127.0.0.1:47631) how it is doing.
 * On "need-port" it turns wireless debugging on (once per Wi-Fi connection, needs WRITE_SECURE_SETTINGS),
 * finds this phone's own port over mDNS and sends it. Does nothing when no watchdog is listening.
 */
final class ScalerKeeper {
    static final String KEY = "scalerKeeper";
    private static final int WATCHDOG_PORT = 47631;
    private static final long EVERY_MS = 60_000, FIRST_MS = 8_000;
    private static final String ADB_WIFI = "adb_wifi_enabled", SERVICE = "_adb-tls-connect._tcp";

    private final Context context;
    private final HandlerThread thread = new HandlerThread("ScalerKeeper");
    private final Handler handler;
    private NsdManager.DiscoveryListener discovery;
    private long triedNetwork = Long.MIN_VALUE;
    private volatile boolean stopped;
    private String lastState = "?";
    private static final String TAG = "ScalerKeeper";

    ScalerKeeper(Context context) {
        this.context = context.getApplicationContext();
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.postDelayed(this::tick, FIRST_MS);
    }

    void destroy() {
        stopped = true;
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> { stopDiscovery(); thread.quitSafely(); });
    }

    private void tick() {
        if (stopped) return;
        handler.postDelayed(this::tick, EVERY_MS);
        if (!HomeAppearance.prefs(context).getBoolean(KEY, false)) { stopDiscovery(); return; }
        String state = ask("hello");
        if (!java.util.Objects.equals(state, lastState)) { android.util.Log.i(TAG, "watchdog: " + state); lastState = state; }
        if (!"need-port".equals(state)) { stopDiscovery(); return; } // alive, or no watchdog to help
        Network wifi = wifi();
        if (wifi == null) { android.util.Log.i(TAG, "not on Wi-Fi"); stopDiscovery(); return; }
        if (Settings.Global.getInt(context.getContentResolver(), ADB_WIFI, 0) != 1) {
            // Once per Wi-Fi connection: on a network that is not trusted Android asks the user, and a
            // refusal must not be asked again every minute.
            if (triedNetwork == wifi.getNetworkHandle()) return;
            triedNetwork = wifi.getNetworkHandle();
            if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                    != PackageManager.PERMISSION_GRANTED) return;
            try { Settings.Global.putInt(context.getContentResolver(), ADB_WIFI, 1); }
            catch (RuntimeException refused) { return; }
        }
        startDiscovery();
    }

    private Network wifi() {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network network = manager == null ? null : manager.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : manager.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? network : null;
    }

    private void startDiscovery() {
        if (discovery != null) return;
        NsdManager nsd = context.getSystemService(NsdManager.class);
        if (nsd == null) return;
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onServiceFound(NsdServiceInfo found) {
                android.util.Log.i(TAG, "found " + found.getServiceName());
                try {
                    nsd.resolveService(found, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo info, int error) { android.util.Log.i(TAG, "resolve failed " + error); }
                        @Override public void onServiceResolved(NsdServiceInfo info) {
                            handler.post(() -> offer(info.getHost(), info.getPort()));
                        }
                    });
                } catch (RuntimeException busy) { }
            }
            @Override public void onServiceLost(NsdServiceInfo lost) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onStartDiscoveryFailed(String type, int error) { android.util.Log.i(TAG, "discovery failed " + error); handler.post(() -> { if (discovery == this) discovery = null; }); }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
        };
        try { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener); discovery = listener; }
        catch (RuntimeException failed) { android.util.Log.i(TAG, "discovery refused", failed); discovery = null; }
    }

    private void stopDiscovery() {
        if (discovery == null) return;
        try { context.getSystemService(NsdManager.class).stopServiceDiscovery(discovery); } catch (RuntimeException gone) { }
        discovery = null;
    }

    /** Other phones on the Wi-Fi advertise the same service; only this phone's own port is passed on. */
    private void offer(InetAddress host, int port) {
        android.util.Log.i(TAG, "resolved " + host + ":" + port);
        if (stopped || host == null) return;
        try { if (!host.isLoopbackAddress() && NetworkInterface.getByInetAddress(host) == null) return; }
        catch (java.io.IOException unknown) { return; }
        if ("alive".equals(ask("port " + port))) stopDiscovery();
    }

    private String ask(String line) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), WATCHDOG_PORT), 1500);
            socket.setSoTimeout(45_000);
            socket.getOutputStream().write((line + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] buffer = new byte[32];
            int read = in.read(buffer);
            return read <= 0 ? null : new String(buffer, 0, read, java.nio.charset.StandardCharsets.US_ASCII).trim();
        } catch (java.io.IOException | RuntimeException nobody) {
            return null;
        }
    }
}
