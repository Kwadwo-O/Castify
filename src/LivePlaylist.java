package local.castify;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import static java.nio.charset.StandardCharsets.US_ASCII;

final class LivePlaylist {
    private record Segment(long index, double seconds, byte[] data) {}
    private final ArrayDeque<Segment> segments = new ArrayDeque<>();
    private final ByteArrayOutputStream current = new ByteArrayOutputStream();
    private long startUs = -1, sequence;
    private boolean closed;

    synchronized void append(byte[] frame, boolean key, long timestampUs) {
        if (closed) return;
        if (key) {
            if (startUs >= 0 && timestampUs > startUs) {
                segments.addLast(new Segment(sequence++,(timestampUs-startUs)/1000000.0,current.toByteArray()));
                if (segments.size() > 10) segments.removeFirst();
                if (segments.size() == 3) notifyAll();
            }
            current.reset();
            startUs = timestampUs;
        }
        if (startUs < 0) return;
        if (current.size() + frame.length > 3000000 || timestampUs-startUs > 3000000) {
            startUs = -1;
            current.reset();
            return;
        }
        current.writeBytes(frame);
    }

    synchronized boolean ready() throws InterruptedException {
        long deadline = System.nanoTime() + 4000000000L;
        while (!closed && segments.size() < 3 && System.nanoTime() < deadline) wait(200);
        return !closed && segments.size() >= 3;
    }

    synchronized byte[] playlist() {
        if (segments.isEmpty()) return null;
        long first = Math.max(0,sequence-6);
        StringBuilder text = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:");
        text.append(first).append('\n');
        for (Segment segment : segments) {
            if (segment.index < first) continue;
            text.append(String.format(Locale.ROOT,"#EXTINF:%.3f,\n%d.ts\n",segment.seconds,segment.index));
        }
        return text.toString().getBytes(US_ASCII);
    }

    synchronized byte[] segment(String name) {
        for (Segment segment : segments) if (name.equals(segment.index + ".ts")) return segment.data;
        return null;
    }

    synchronized void close() {
        closed = true;
        current.reset();
        segments.clear();
        notifyAll();
    }
}
