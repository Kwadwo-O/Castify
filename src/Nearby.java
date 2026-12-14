package local.castify;

import android.net.nsd.*;
import android.widget.*;
import java.net.*;
import java.util.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.US_ASCII;

final class Nearby {
    private final Main activity;
    private final LinearLayout list;
    private final Consumer<String> select;
    private final NsdManager manager;
    private final List<NsdManager.DiscoveryListener> listeners = new ArrayList<>();
    private final Set<String> pairedTargets = new HashSet<>();
    private final TextView hint;
    private volatile boolean closed;

    Nearby(Main activity, LinearLayout list, Consumer<String> select) {
        this.activity = activity;
        this.list = list;
        this.select = select;
        manager = activity.getSystemService(NsdManager.class);
        hint = new TextView(activity);
        hint.setTextColor(((TextView)list.getChildAt(0)).getCurrentTextColor());
        hint.setText("Looking on Wi-Fi… On VIDAA, enable Content Sharing if available.");
        list.addView(hint);
        watch("_castify-tv._tcp.",true);
        watch("_airplay._tcp.",false);
        new Thread(this::media).start();
        list.postDelayed(() -> {
            if (!closed && list.getChildCount() == 2) hint.setText("No TVs found. Check Wi-Fi and Content Sharing. Web Cast works without discovery.");
        },6000);
    }

    private void show(String ip,String name,boolean nativeTv) {
        activity.runOnUiThread(() -> {
            if (closed || pairedTargets.contains(ip)) return;
            Button row = list.findViewWithTag(ip);
            if (row == null) {
                row = new Button(activity);
                row.setTag(ip);
                row.setAllCaps(false);
                list.addView(row);
            } else if (!nativeTv && name.startsWith("Media TV")) return;
            hint.setText("Choose a device to see casting options.");
            if (nativeTv) pairedTargets.add(ip);
            row.setText(name + "  ·  " + ip + (nativeTv ? "  ·  Pair" : "  ·  Web Cast"));
            row.setOnClickListener(view -> {
                if (nativeTv) select.accept(ip);
                else new android.app.AlertDialog.Builder(activity).setTitle(name)
                    .setMessage("This device advertises a media service. To mirror with Castify, open the TV browser and enter the address shown after you start Web Cast.")
                    .setPositiveButton("Web Cast",(dialog,which) -> select.accept(null)).setNegativeButton("Cancel",null).show();
            });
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
                                show(host.getHostAddress(),service.getServiceName(),nativeTv);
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

    private void media() {
        InetAddress wifi = Mirror.wifi(activity);
        if (wifi == null) return;
        try (DatagramSocket socket = new DatagramSocket(0,wifi)) {
            socket.setSoTimeout(500);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            for (String target : new String[]{"urn:schemas-upnp-org:device:MediaRenderer:1","urn:dial-multiscreen-org:service:dial:1"}) {
                byte[] query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: "+target+"\r\n\r\n").getBytes(US_ASCII);
                socket.send(new DatagramPacket(query,query.length,group,1900));
            }
            long until = System.nanoTime()+4000000000L;
            while (!closed && System.nanoTime()<until) {
                DatagramPacket reply = new DatagramPacket(new byte[4096],4096);
                try { socket.receive(reply); } catch (SocketTimeoutException timeout) { continue; }
                String headers = new String(reply.getData(),0,reply.getLength(),US_ASCII).toLowerCase(Locale.ROOT);
                if (!reply.getAddress().isSiteLocalAddress() || !headers.startsWith("http/1.1 200") ||
                        !(headers.contains(":mediarenderer:") || headers.contains(":dial:"))) continue;
                String name = headers.contains("hisense") || headers.contains("vidaa") ? "Hisense VIDAA" : "Media TV";
                show(reply.getAddress().getHostAddress(),name,false);
            }
        } catch (java.io.IOException ignored) {}
    }

    void close() {
        if (closed) return;
        closed = true;
        for (NsdManager.DiscoveryListener listener : listeners) {
            try { manager.stopServiceDiscovery(listener); } catch (IllegalArgumentException ignored) {}
        }
    }
}
