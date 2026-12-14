package local.castify;

import android.net.nsd.*;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.*;



final class Nearby {
    private final android.app.Activity activity;
    interface Listener { void found(String ip, String name, String route); }
    private final Listener listener;
    private final NsdManager manager;
    private final List<NsdManager.DiscoveryListener> listeners = new ArrayList<>();
    private volatile boolean closed;

    Nearby(android.app.Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        manager = activity.getSystemService(NsdManager.class);
        watch("_castify-tv._tcp.",true);
        watch("_airplay._tcp.",false);

    }

    private void show(String ip,String name,String route) {
        activity.runOnUiThread(() -> {
            if (!closed) listener.found(ip,name,route);
        });
    }

    private void watch(String type,boolean nativeTv) {
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String service) {}
            public void onDiscoveryStopped(String service) {}
            public void onStartDiscoveryFailed(String service,int code) {}
            public void onStopDiscoveryFailed(String service,int code) {}
            public void onServiceLost(NsdServiceInfo info) {}
            public void onServiceFound(NsdServiceInfo info) {
                if (closed) return;
                manager.resolveService(info,new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo service,int code) {}
                    public void onServiceResolved(NsdServiceInfo service) {
                        for (InetAddress host : service.getHostAddresses()) {
                            if (host instanceof Inet4Address && host.isSiteLocalAddress())
                                show(host.getHostAddress(),service.getServiceName(),nativeTv ? "app" : "airplay");
                        }
                    }
                });
            }
        };
        try {
            manager.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener);
            listeners.add(listener);
        } catch (RuntimeException unavailable) {}
    }

    void close() {
        if (closed) return;
        closed = true;
        for (NsdManager.DiscoveryListener listener : listeners) {
            try { manager.stopServiceDiscovery(listener); } catch (IllegalArgumentException ignored) {}
        }
    }
}
