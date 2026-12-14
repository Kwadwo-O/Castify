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
    volatile boolean audio, controls;
    java.util.function.Consumer<String> mediaCommand;
    private long lastCommand;

    private synchronized boolean control(String action) {
        long now = System.nanoTime();
        if (!controls || !streaming() || listener.isClosed() || now - lastCommand < 300000000L) return false;
        if (!Set.of("play", "pause", "up", "down").contains(action)) return false;
        lastCommand = now;
        mediaCommand.accept(action);
        return true;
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
            } else if (web && paired && socket.getInetAddress().equals(peer) && request.startsWith("POST " + path + "/control/")) {
                String action = request.substring(("POST " + path + "/control/").length()).split(" ",2)[0];
                if (!control(action)) status = "403 Forbidden";
                body = new byte[0];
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
        try { listener.close(); } catch (IOException ignored) {}
        for (Socket client : clients) {
            try { client.close(); } catch (IOException ignored) {}
        }
        controls = false;
        frame = null;
        audio = false;
        samples.clear();
    }
}
