package local.castify;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.*;

final class Receiver implements Closeable {
    final String pin = String.valueOf(100000 + new SecureRandom().nextInt(900000));
    final String address;
    private final String path = "/view/" + UUID.randomUUID();
    private final ServerSocket listener;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final byte[] page;
    final boolean web;
    volatile boolean audio, liveTv, lowDelay;
    private final ScreenTransport pacing = new ScreenTransport();
    volatile String videoMime = "video/mpeg", playlistMime = "application/vnd.apple.mpegurl";
    private volatile boolean connected;
    private volatile boolean inspected, requested;
    private final CountDownLatch videoRequest = new CountDownLatch(1);
    final LivePlaylist playlist = new LivePlaylist();
    private volatile boolean playlistRead;

    boolean awaitRequest(long milliseconds) throws InterruptedException {
        return videoRequest.await(milliseconds,TimeUnit.MILLISECONDS);
    }

    String playlistUrl() { return address + path + "/live.m3u8"; }

    String timeoutMessage() {
        if (paired) return "Video started sending, then stalled. Check the TV and Wi-Fi connection.";
        if (playlistRead) return "The TV opened the playlist but didn’t start video.";
        if (requested) return "The TV requested video, but no frames were sent. Stop and retry sharing.";
        if (inspected) return "The TV checked the stream but didn’t request video. It may require a different format.";
        if (connected) return "The TV connected but didn’t send a valid video request.";
        return "No connection from the TV. Check whether Wi-Fi isolation or a VPN blocks connections to this phone.";
    }
    private final Set<Viewer> viewers = ConcurrentHashMap.newKeySet();

    private volatile int paddingMbps = 16;
    void configurePadding(boolean boost) {
        paddingMbps = boost ? 32 : 16;
        if (lowDelay) CastLog.add("Direct stream target · " + paddingMbps + " Mbps");
    }

    private record VideoFrame(byte[] data, long queuedAt) {}

    private final class Viewer {
        final BlockingQueue<VideoFrame> frames = new ArrayBlockingQueue<>(lowDelay ? 2 : 32);
        boolean waiting = true;
    }

    String streamUrl() { return address + path + ".ts"; }

    void sendVideo(byte[] frame, boolean key, long timestampUs) {
        if (!paired || playlistRead) playlist.append(frame,key,timestampUs);
        if (viewers.isEmpty()) return;
        long queuedAt = System.nanoTime();
        if (lowDelay) frame = pacing.pace(frame,timestampUs,paddingMbps);
        VideoFrame pending = new VideoFrame(frame,queuedAt);
        for (Viewer viewer : viewers) {
            if (viewer.waiting && !key) continue;
            viewer.waiting = false;
            if (!viewer.frames.offer(pending)) {
                viewer.frames.clear();
                viewer.waiting = !key;
                if (key) viewer.frames.offer(pending);
            }
        }
    }

    private void servePlaylist(Socket socket, String name, boolean head) throws IOException {
        boolean manifest = name.equals("live.m3u8");
        byte[] data = manifest ? playlist.playlist() : playlist.segment(name);
        OutputStream output = socket.getOutputStream();
        if (data == null) {
            output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(US_ASCII));
            return;
        }
        String type = manifest ? playlistMime : "video/mp2t";
        output.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + data.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(US_ASCII));
        inspected = true;
        if (head) return;
        output.write(data);
        if (manifest) {
            if (!playlistRead) CastLog.add("TV loaded HLS playlist");
            playlistRead = true;
            videoRequest.countDown();
        } else {
            if (!paired) CastLog.add("First HLS segment sent");
            paired = true;
            sent = lastRequest = System.nanoTime();
        }
    }

    private void stream(Socket socket, String request) throws IOException, InterruptedException {
        if (!socket.getInetAddress().getHostAddress().equals(selected)) {
            CastLog.add("Rejected connection from another device");
            return;
        }
        String[] parts = request.split(" ",3);
        if (parts.length != 3) return;
        boolean head = parts[0].equals("HEAD");
        String target = parts[1];
        if (target.startsWith(address + "/")) target = target.substring(address.length());
        if ((head || parts[0].equals("GET")) && target.startsWith(path + "/")) {
            servePlaylist(socket,target.substring(path.length()+1),head);
            return;
        }
        if ((!head && !parts[0].equals("GET")) || !target.equals(path + ".ts")) {
            CastLog.add("TV request rejected · unexpected method or path");
            return;
        }
        if (!head) {
            requested = true;
            videoRequest.countDown();
        }
        OutputStream output = socket.getOutputStream();
        output.write(("HTTP/1.1 200 OK\r\nContent-Type: " + videoMime + "\r\nConnection: close\r\n"
                + "Cache-Control: no-store\r\ntransferMode.dlna.org: Streaming\r\n"
                + "contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n").getBytes(US_ASCII));
        CastLog.add((head ? "TV HEAD → 200 " : "TV GET → 200 ") + videoMime);
        inspected = true;
        if (head) return;
        if (lowDelay) {
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(65536);
        }
        Viewer viewer = new Viewer();
        viewers.add(viewer);
        long windowStart = System.nanoTime(), bytesSent = 0;
        long maxQueue = 0, maxWrite = 0;
        int slowWrites = 0;
        try {
            while (!listener.isClosed()) {
                VideoFrame frame = viewer.frames.poll(5,TimeUnit.SECONDS);
                if (frame == null || frame.data.length == 0) return;
                long before = System.nanoTime();
                output.write(frame.data);
                bytesSent += frame.data.length;
                long now = System.nanoTime();
                long writeMs = TimeUnit.NANOSECONDS.toMillis(now - before);
                maxWrite = Math.max(maxWrite,writeMs);
                maxQueue = Math.max(maxQueue,TimeUnit.NANOSECONDS.toMillis(before - frame.queuedAt));
                if (lowDelay && paddingMbps > 0 && writeMs >= 60 && ++slowWrites >= 3) {
                    paddingMbps = switch (paddingMbps) {
                        case 32 -> 16;
                        case 16 -> 6;
                        default -> 0;
                    };
                    slowWrites = 0;
                    CastLog.add("Slow TV writes · padding target reduced to " + paddingMbps + " Mbps");
                }
                if (now - windowStart >= TimeUnit.SECONDS.toNanos(5)) {
                    CastLog.add("Phone peak · queue " + maxQueue + " ms · socket write " + maxWrite + " ms");
                    long rate = Math.round(bytesSent * 8000.0 / (now - windowStart));
                    CastLog.add("Direct stream · " + rate + " Mbps average");
                    windowStart = now;
                    bytesSent = 0;
                    maxQueue = maxWrite = slowWrites = 0;
                }
                if (!paired) CastLog.add("First video data sent");
                paired = true;
                sent = lastRequest = System.nanoTime();
            }
        } finally { viewers.remove(viewer); CastLog.add("TV stream closed"); }
    }

    final BlockingQueue<byte[]> samples = new ArrayBlockingQueue<>(4);
    private volatile InetAddress peer;
    volatile String selected;
    private int attempts;
    volatile boolean paired, opened;
    private volatile long sent;

    boolean streaming() {
        long last = sent;
        return last != 0 && System.nanoTime() - last < 4000000000L;
    }
    volatile byte[] frame;
    volatile long lastRequest = System.nanoTime();

    Receiver(InetAddress wifi, byte[] page) throws IOException {
        this.page = page;
        web = page != null;
        listener = new ServerSocket(8080, 6, wifi);
        address = "http://" + wifi.getHostAddress() + ":8080";
    }

    void start(Runnable failed) {
        new Thread(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    if (liveTv && !connected && client.getInetAddress().getHostAddress().equals(selected)) {
                        connected = true;
                        CastLog.add("TV connected to stream server");
                    }
                    if (clients.size() >= 6 || listener.isClosed()) {
                        client.close();
                        continue;
                    }
                    clients.add(client);
                    new Thread(() -> serve(client)).start();
                } catch (IOException error) {
                    if (!listener.isClosed()) failed.run();
                    return;
                }
            }
        }).start();
    }

    private synchronized String pair(String input, InetAddress client) {
        if (selected != null && !selected.equals(client.getHostAddress())) return "Choose this TV on your phone first.";
        if (paired) return "Already paired. Restart sharing on your phone.";
        if (attempts >= 5) return "Too many attempts. Restart sharing on your phone.";
        attempts++;
        if (!pin.equals(input)) return "Check the code on your phone.";
        lastRequest = System.nanoTime();
        peer = client;
        paired = true;
        return path;
    }

    private void serve(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(4000);
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            StringBuilder headers = new StringBuilder();
            int tail = 0;
            while (tail != 0x0d0a0d0a) {
                int next = input.read();
                if (next < 0 || headers.length() >= 8192) return;
                headers.append((char)next);
                tail = (tail << 8) | next;
            }
            String request = headers.substring(0, headers.indexOf("\r\n"));
            if (liveTv) {
                stream(socket,request);
                return;
            }
            String status = "200 OK";
            String type = "text/plain";
            byte[] body;
            if (web && request.startsWith("GET / HTTP/")) {
                type = "text/html; charset=utf-8";
                body = page;
            } else if (request.startsWith("POST /pair HTTP/")) {
                byte[] digits = new byte[6];
                new DataInputStream(input).readFully(digits);
                body = pair(new String(digits, US_ASCII), socket.getInetAddress()).getBytes(UTF_8);
            } else if (paired && socket.getInetAddress().equals(peer) && request.startsWith("GET " + path + "/audio?")) {
                type = "application/octet-stream";
                body = audio ? samples.poll(600, TimeUnit.MILLISECONDS) : null;
                if (body == null) {
                    body = new byte[0];
                    status = audio ? "204 No Content" : "410 Gone";
                }
            } else if (paired && socket.getInetAddress().equals(peer) && request.startsWith("GET " + path + "?")) {
                lastRequest = System.nanoTime();
                type = "image/jpeg";
                body = frame;
                if (body == null) {
                    status = "503 Waiting";
                    body = new byte[0];
                }
            } else {
                status = "404 Not Found";
                body = new byte[0];
            }
            OutputStream output = socket.getOutputStream();
            output.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\nCache-Control: no-store\r\n"
                    + "X-Frame-Options: DENY\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\n\r\n").getBytes(US_ASCII));
            output.write(body);
            output.flush();
            if (body == page) opened = true;
            if (type.equals("image/jpeg") && body.length > 0) sent = System.nanoTime();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
        } finally {
            clients.remove(client);
        }
    }

    public void close() {
        playlist.close();
        videoRequest.countDown();
        try { listener.close(); } catch (IOException ignored) {}
        for (Socket client : clients) {
            try { client.close(); } catch (IOException ignored) {}
        }
        for (Viewer viewer : viewers) {
            viewer.frames.clear();
            viewer.frames.offer(new VideoFrame(new byte[0],0));
        }
        frame = null;
        audio = false;
        samples.clear();
    }
}
