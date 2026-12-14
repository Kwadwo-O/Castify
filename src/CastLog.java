package local.castify;

import java.util.ArrayDeque;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

final class CastLog {
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static boolean enabled;

    static synchronized void enable(boolean value) {
        enabled = value;
        if (!enabled) lines.clear();
    }

    static synchronized void add(String message) {
        if (!enabled) return;
        if (lines.size() >= 100) lines.removeFirst();
        lines.addLast(LocalTime.now().format(time) + "  " + message);
    }

    static synchronized String output() { return String.join("\n",lines); }
    static synchronized void clear() { lines.clear(); }
}
