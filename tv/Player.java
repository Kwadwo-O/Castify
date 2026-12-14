package local.castify.tv;

import android.app.Activity;
import android.graphics.*;
import android.media.*;
import android.net.nsd.*;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import static java.nio.charset.StandardCharsets.US_ASCII;

public class Player extends Activity implements NsdManager.DiscoveryListener {
    private EditText address, pin;
    private TextView status;
    private Button connect;
    private LinearLayout phones;
    private volatile int generation;
    private boolean discovering;
    private NsdManager.RegistrationListener registration;

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        form("Choose Cast to TV on your phone, then enter its address and code.");
    }

    private void form(String message) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setGravity(Gravity.CENTER);
        fields.setBackgroundColor(0xff101c1b);
        TextView title = new TextView(this);
        title.setText("Castify TV");
        title.setTextSize(34);
        title.setTextColor(0xffacf0db);
        fields.addView(title,-2,-2);
        status = new TextView(this);
        status.setText(message);
        fields.addView(status,-2,-2);
        phones = new LinearLayout(this);
        fields.addView(phones,-2,-2);
        address = new EditText(this);
        address.setHint("Phone IP address");
        address.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789."));
        address.setEms(18);
        fields.addView(address,-2,-2);
        pin = new EditText(this);
        pin.setHint("Six-digit code");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER);
        pin.setEms(18);
        fields.addView(pin,-2,-2);
        connect = new Button(this);
        connect.setText("Connect");
        connect.setOnClickListener(view -> {
            String host = address.getText().toString();
            String code = pin.getText().toString();
            if (!host.matches("(\\d{1,3}\\.){3}\\d{1,3}") || !code.matches("\\d{6}")) {
                status.setText("Check the phone address and six-digit code.");
                return;
            }
            int session = ++generation;
            connect.setEnabled(false);
            status.setText("Connecting…");
            new Thread(() -> play(host, code, session)).start();
        });
        fields.addView(connect,-2,-2);
        setContentView(fields);
    }

    protected void onStart() {
        super.onStart();
        try {
            getSystemService(NsdManager.class).discoverServices("_castify._tcp.",NsdManager.PROTOCOL_DNS_SD,this);
            discovering = true;
            NsdServiceInfo tv = new NsdServiceInfo();
            tv.setServiceName(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            tv.setServiceType("_castify-tv._tcp.");
            tv.setPort(8080);
            registration = new NsdManager.RegistrationListener() {
                public void onServiceRegistered(NsdServiceInfo info) {}
                public void onServiceUnregistered(NsdServiceInfo info) {}
                public void onRegistrationFailed(NsdServiceInfo info,int error) {}
                public void onUnregistrationFailed(NsdServiceInfo info,int error) {}
            };
            getSystemService(NsdManager.class).registerService(tv,NsdManager.PROTOCOL_DNS_SD,registration);
        } catch (RuntimeException ignored) {}
    }

    protected void onStop() {
        generation++;
        if (registration != null) {
            try { getSystemService(NsdManager.class).unregisterService(registration); }
            catch (IllegalArgumentException ignored) {}
            registration = null;
        }
        if (discovering) {
            try { getSystemService(NsdManager.class).stopServiceDiscovery(this); }
            catch (IllegalArgumentException ignored) {}
            discovering = false;
        }
        form("Choose Cast to TV on your phone to start a new session.");
        super.onStop();
    }

    public void onDiscoveryStarted(String type) {}
    public void onDiscoveryStopped(String type) {}
    public void onStartDiscoveryFailed(String type,int error) {}
    public void onStopDiscoveryFailed(String type,int error) {}
    public void onServiceLost(NsdServiceInfo info) {
        runOnUiThread(() -> {
            View found = phones.findViewWithTag(info.getServiceName());
            if (found != null) phones.removeView(found);
        });
    }
    public void onServiceFound(NsdServiceInfo info) {
        getSystemService(NsdManager.class).resolveService(info,new NsdManager.ResolveListener() {
            public void onResolveFailed(NsdServiceInfo service,int code) {}
            public void onServiceResolved(NsdServiceInfo service) {
                if (!(service.getHost() instanceof Inet4Address) || !service.getHost().isSiteLocalAddress()) return;
                String ip = service.getHost().getHostAddress();
                runOnUiThread(() -> {
                    if (!discovering || phones.findViewWithTag(service.getServiceName()) != null) return;
                    Button phone = new Button(Player.this);
                    phone.setTag(service.getServiceName());
                    phone.setText(service.getServiceName()+"   "+ip);
                    phone.setOnClickListener(view -> { address.setText(ip); pin.requestFocus(); });
                    phones.addView(phone);
                });
            }
        });
    }

    private byte[] request(String url, String code) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (code != null) {
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) { output.write(code.getBytes(US_ASCII)); }
            }
            int result = connection.getResponseCode();
            if (result == 503 || result == 204) return new byte[0];
            int length = connection.getContentLength();
            if (result != 200 || length < 1 || length > 4194304) throw new IOException();
            byte[] bytes = new byte[length];
            try (DataInputStream input = new DataInputStream(connection.getInputStream())) { input.readFully(bytes); }
            return bytes;
        } finally { connection.disconnect(); }
    }

    private void play(String host,String code,int session) {
        String message = "Connection ended. Check Wi-Fi and restart sharing on your phone.";
        try {
            if (!InetAddress.getByName(host).isSiteLocalAddress()) throw new IOException();
            String base = "http://"+host+":8080";
            String path = new String(request(base+"/pair",code),US_ASCII);
            if (!path.matches("/view/[a-f0-9-]{36}")) {
                message = "Check the code or restart sharing for a new one.";
                return;
            }
            if (session != generation) return;
            final ImageView[] screen = new ImageView[1];
            new Thread(() -> sound(base+path,session)).start();
            while (session == generation) {
                byte[] bytes = request(base+path+"?frame",null);
                if (bytes.length > 0) {
                    BitmapFactory.Options size = new BitmapFactory.Options();
                    size.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes,0,bytes.length,size);
                    if (size.outWidth > 1440 || size.outHeight > 1440) throw new IOException();
                    Bitmap picture = BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                    if (picture == null) throw new IOException();
                    runOnUiThread(() -> {
                        if (session != generation) return;
                        if (screen[0] == null) {
                            screen[0] = new ImageView(this);
                            setContentView(screen[0]);
                        }
                        screen[0].setImageBitmap(picture);
                    });
                }
                Thread.sleep(80);
            }
        } catch (IOException | InterruptedException ignored) {
        } finally {
            String notice = message;
            runOnUiThread(() -> {
                if (session != generation) return;
                generation++;
                View fields = (View)connect.getParent();
                if (fields.getParent() == null) setContentView(fields);
                status.setText(notice);
                connect.setEnabled(true);
                pin.setText("");
            });
        }
    }

    private void sound(String base,int session) {
        AudioTrack track = null;
        try {
            while (session == generation) {
                byte[] samples = request(base+"/audio?pcm",null);
                if (session != generation || samples.length == 0) continue;
                if (samples.length != 7680) return;
                if (track == null) {
                    track = new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                            .setBufferSizeInBytes(23040).build();
                    track.play();
                }
                if (track.write(samples,0,samples.length) < 0) return;
            }
        } catch (IOException | RuntimeException ignored) {
        } finally { if (track != null) track.release(); }
    }
}
