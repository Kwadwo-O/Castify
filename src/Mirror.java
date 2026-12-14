package local.castify;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.net.*;
import android.net.nsd.*;
import android.os.*;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.*;
import java.net.*;

public class Mirror extends Service {
    static volatile Receiver active;
    static volatile String failure;
    private ScreenEncoder encoder;
    private Thread handoff;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread worker = new HandlerThread("Castify frames");
    private MediaProjection projection;
    private VirtualDisplay display;
    private volatile ImageReader reader;
    private Receiver receiver;
    private InetAddress address;
    private Bitmap buffer;
    private long lastFrame;
    private NsdManager.RegistrationListener registration;
    private AudioRecord recording;

    static InetAddress wifi(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            LinkProperties links = manager.getLinkProperties(network);
            if (caps == null || links == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            for (LinkAddress link : links.getLinkAddresses()) {
                InetAddress ip = link.getAddress();
                if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) return ip;
            }
        }
        return null;
    }

    public IBinder onBind(Intent intent) { return null; }

    public int onStartCommand(Intent intent, int flags, int id) {
        if ("stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (receiver != null) return START_NOT_STICKY;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("cast", "Screen sharing", NotificationManager.IMPORTANCE_LOW));
        PendingIntent end = PendingIntent.getService(this, 0, new Intent(this, Mirror.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "cast").setSmallIcon(R.drawable.relay)
                .setContentTitle("Castify screen sharing").setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "Stop sharing", end).build()).build());
        try (InputStream page = getAssets().open("tv.html")) {
            address = wifi(this);
            if (address == null) throw new IOException();
            receiver = new Receiver(address, intent.getBooleanExtra("web",false) ? page.readAllBytes() : null);
            receiver.selected = intent.getStringExtra("selected");
            failure = null;
            receiver.liveTv = intent.hasExtra("transport");
            worker.start();
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,
                    intent.getParcelableExtra("consent", Intent.class));
            projection.registerCallback(new MediaProjection.Callback() {
                public void onStop() { stopSelf(); }
                public void onCapturedContentResize(int width, int height) {
                    if (active == receiver && !receiver.liveTv && width > 0 && height > 0) resize(width, height);
                }
            }, main);
            active = receiver;
            if (receiver.liveTv) {
                receiver.lowDelay = intent.getBooleanExtra("lowDelay",false);
                receiver.configurePadding(intent.getBooleanExtra("boost",false));
                CastLog.add("Starting H.264 · 720p · MPEG-TS" + (receiver.lowDelay ? " · low delay" : ""));
                encoder = new ScreenEncoder(receiver,() -> fail("Screen encoding stopped."));
                display = projection.createVirtualDisplay("Castify",ScreenEncoder.WIDTH,ScreenEncoder.HEIGHT,
                        getResources().getDisplayMetrics().densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        encoder.start(new Handler(worker.getLooper())),null,main);
                if (display == null) throw new IOException();
                receiver.start(this::stopSelf);
                handoff = new Thread(() -> {
                    try {
                        try (DatagramSocket route = new DatagramSocket()) {
                            route.connect(InetAddress.getByName(receiver.selected),1900);
                            CastLog.add(address.equals(route.getLocalAddress()) ? "TV route matches Wi-Fi address"
                                    : "TV route differs from stream address · check VPN or multiple networks");
                        } catch (IOException unavailable) {
                            CastLog.add("TV route check unavailable");
                        }
                        TvProtocol.mirror(receiver.selected,intent.getStringExtra("transport"),
                                intent.getStringExtra("service"),receiver,intent.getStringExtra("manager"),
                                intent.getStringExtra("managerType"));
                    } catch (Exception error) {
                        if (receiver.streaming() || Thread.currentThread().isInterrupted()) return;
                        CastLog.add("Handoff failed · " + error.getClass().getSimpleName());
                        if (error instanceof TvError tv && "701".equals(tv.getFault())) {
                            fail("TV rejected the request in its current state. Return to the TV home screen and retry.");
                            return;
                        }
                        fail("The TV couldn’t start the live stream. Check Content Sharing and live MPEG-TS support.");
                    }
                },"Castify DLNA");
                handoff.start();
            } else {
                Rect bounds = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
                resize(bounds.width(),bounds.height());
                receiver.start(this::stopSelf);
                if (!receiver.web) advertise();
            }
            if (intent.getBooleanExtra("audio",false)) startAudio();
            monitor();
        } catch (IOException | RuntimeException error) {
            CastLog.add("Capture failed · " + error.getClass().getSimpleName());
            android.util.Log.e("Castify", "Sharing unavailable", error);
            Toast.makeText(this, "Couldn’t start sharing. Check Wi-Fi and try again.", Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void fail(String message) {
        main.post(() -> {
            if (active != receiver) return;
            failure = message;
            stopSelf();
        });
    }

    private void advertise() {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("Castify • " + Build.MODEL);
        info.setServiceType("_castify._tcp.");
        info.setPort(8080);
        registration = new NsdManager.RegistrationListener() {
            public void onRegistrationFailed(NsdServiceInfo info, int code) {}
            public void onUnregistrationFailed(NsdServiceInfo info, int code) {}
            public void onServiceRegistered(NsdServiceInfo info) {}
            public void onServiceUnregistered(NsdServiceInfo info) {}
        };
        try {
            getSystemService(NsdManager.class).registerService(info,NsdManager.PROTOCOL_DNS_SD,registration);
        } catch (RuntimeException unavailable) {
            registration = null;
        }
    }

    private void startAudio() {
        try {
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            AudioFormat format = new AudioFormat.Builder().setSampleRate(48000)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
            recording = new AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(38400)
                    .setAudioPlaybackCaptureConfig(config).build();
            recording.startRecording();
            if (recording.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
            receiver.audio = true;
            new Thread(() -> {
                try {
                    if (receiver.liveTv) {
                        encoder.captureAudio(recording);
                        return;
                    }
                    while (receiver.audio) {
                        byte[] block = new byte[7680];
                        int count = recording.read(block,0,block.length);
                        if (count <= 0) break;
                        if (!receiver.paired || count != block.length) continue;
                        if (!receiver.samples.offer(block)) {
                            receiver.samples.poll();
                            receiver.samples.offer(block);
                        }
                    }
                } catch (IOException | RuntimeException error) {
                    if (receiver.audio) {
                        CastLog.add("Audio stopped · " + error.getClass().getSimpleName());
                        main.post(() -> Toast.makeText(this,"Audio unavailable. Sharing screen only.",Toast.LENGTH_LONG).show());
                    }
                } finally {
                    receiver.audio = false;
                    recording.release();
                }
            },"Castify playback").start();
        } catch (RuntimeException unavailable) {
            if (recording != null) recording.release();
            recording = null;
            Toast.makeText(this,"Playback capture unavailable. Sharing screen only.",Toast.LENGTH_LONG).show();
        }
    }

    private void monitor() {
        long idle = (System.nanoTime() - receiver.lastRequest) / 1000000000L;
        boolean disconnected = !address.equals(wifi(this));
        if (disconnected || idle > (receiver.paired || receiver.liveTv ? 20 : 300)) {
            if (receiver.liveTv) failure = disconnected ? "Wi-Fi changed or disconnected. Reconnect and try again." : receiver.timeoutMessage();
            stopSelf();
            return;
        }
        main.postDelayed(this::monitor, 2000);
    }

    private void resize(int width, int height) {
        float scale = Math.min(1f, 1440f / Math.max(width, height));
        int wide = Math.max(1, Math.round(width * scale));
        int high = Math.max(1, Math.round(height * scale));
        int density = getResources().getDisplayMetrics().densityDpi;
        ImageReader previous = reader;
        if (previous != null && previous.getWidth() == wide && previous.getHeight() == high) return;
        reader = ImageReader.newInstance(wide, high, PixelFormat.RGBA_8888, 3);
        Handler frames = new Handler(worker.getLooper());
        ImageReader current = reader;
        Runnable capture = () -> {
            if (current == reader) encode(current);
        };
        reader.setOnImageAvailableListener(source -> {
            if (!frames.hasCallbacks(capture)) {
                long delay = receiver.paired ? 95 : 400;
                frames.postDelayed(capture, Math.max(0, lastFrame + delay - SystemClock.elapsedRealtime()));
            }
        }, frames);
        if (display == null) {
            display = projection.createVirtualDisplay("Castify", wide, high, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
        } else {
            display.resize(wide, high, density);
            display.setSurface(reader.getSurface());
            previous.setOnImageAvailableListener(null, null);
            frames.post(previous::close);
        }
    }

    private void encode(ImageReader source) {
        try (Image image = source.acquireLatestImage()) {
            long now = SystemClock.elapsedRealtime();
            if (image == null) return;
            lastFrame = now;
            Image.Plane plane = image.getPlanes()[0];
            int stride = plane.getRowStride() / plane.getPixelStride();
            int height = image.getHeight();
            if (buffer == null || buffer.getWidth() != stride || buffer.getHeight() != height) {
                buffer = Bitmap.createBitmap(stride, height, Bitmap.Config.ARGB_8888);
            }
            buffer.copyPixelsFromBuffer(plane.getBuffer());
            Bitmap crop = Bitmap.createBitmap(buffer, 0, 0, image.getWidth(), height);
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            if (crop.compress(Bitmap.CompressFormat.JPEG, 72, jpeg)) receiver.frame = jpeg.toByteArray();
            if (crop != buffer) crop.recycle();
        } catch (RuntimeException error) {
            android.util.Log.e("Castify", "Frame unavailable", error);
            stopSelf();
        }
    }

    public void onDestroy() {
        if (receiver != null && receiver.liveTv) CastLog.add(failure == null ? "Sharing stopped" : failure);
        active = null;
        if (handoff != null) handoff.interrupt();
        main.removeCallbacksAndMessages(null);
        if (receiver != null) receiver.close();
        if (registration != null) {
            try { getSystemService(NsdManager.class).unregisterService(registration); }
            catch (IllegalArgumentException ignored) {}
        }
        if (display != null) display.release();
        if (projection != null) projection.stop();
        if (reader != null) new Handler(worker.getLooper()).post(reader::close);
        if (encoder != null) new Handler(worker.getLooper()).post(encoder::close);
        worker.quitSafely();
        super.onDestroy();
    }
}
