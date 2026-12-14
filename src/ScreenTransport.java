package local.castify;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

final class ScreenTransport {
    private static final byte[] PAT = {0,-80,13,0,1,-63,0,0,0,1,-31,0};
    private static final byte[] PMT = {2,-80,18,0,1,-63,0,0,-31,1,-16,0,27,-31,1,-16,0};
    private static final byte[] ACCESS_DELIMITER = {0,0,0,1,9,-16};
    private long previousUs = -1;

    byte[] pace(byte[] frame, long timestampUs) {
        long elapsed = Math.min(100000, timestampUs - previousUs);
        boolean first = previousUs < 0;
        previousUs = timestampUs;
        if (first || elapsed <= 0) return frame;
        int size = (int)(elapsed * 6 / 8 / 188) * 188;
        if (size <= frame.length) return frame;
        byte[] output = Arrays.copyOf(frame,size);
        Arrays.fill(output,frame.length,size,(byte)0xff);
        for (int offset = frame.length; offset < size; offset += 188) {
            output[offset] = 0x47;
            output[offset+1] = 0x1f;
            output[offset+3] = 0x10;
        }
        return output;
    }

    private int tables, sequence;
    private long lastTable = -9000;

    private void table(ByteArrayOutputStream output, int pid, byte[] section) {
        byte[] packet = new byte[188];
        Arrays.fill(packet,(byte)0xff);
        packet[0] = 0x47;
        packet[1] = (byte)(0x40 | pid >> 8);
        packet[2] = (byte)pid;
        packet[3] = (byte)(0x10 | (tables & 15));
        packet[4] = 0;
        int crc = -1;
        int offset = 5;
        for (byte value : section) {
            packet[offset++] = value;
            crc ^= value << 24;
            for (int bit = 0; bit < 8; bit++) crc = (crc << 1) ^ (crc < 0 ? 0x04c11db7 : 0);
        }
        for (int shift = 24; shift >= 0; shift -= 8) packet[offset++] = (byte)(crc >>> shift);
        output.writeBytes(packet);
    }

    byte[] frame(long elapsedUs, boolean key, byte[] config, byte[] video) {
        long clock = elapsedUs * 90 / 1000;
        long pts = clock + 9000;
        ByteArrayOutputStream output = new ByteArrayOutputStream(video.length + video.length/16 + 940);
        if (key || clock - lastTable >= 9000) {
            table(output,0,PAT);
            table(output,256,PMT);
            tables++;
            lastTable = clock;
        }
        ByteArrayOutputStream pes = new ByteArrayOutputStream(video.length + config.length + 20);
        pes.writeBytes(new byte[]{0,0,1,-32,0,0,-128,-128,5,
                (byte)(0x21 | (pts >> 29 & 14)),(byte)(pts >> 22),(byte)(pts >> 14 | 1),
                (byte)(pts >> 7),(byte)(pts << 1 | 1)});
        pes.writeBytes(ACCESS_DELIMITER);
        if (key) pes.writeBytes(config);
        pes.writeBytes(video);
        byte[] payload = pes.toByteArray();
        byte[] packet = new byte[188];
        for (int offset = 0; offset < payload.length;) {
            boolean first = offset == 0;
            int count = Math.min(first ? 176 : 184,payload.length - offset);
            packet[0] = 0x47;
            packet[1] = (byte)(first ? 0x41 : 1);
            packet[2] = 1;
            packet[3] = (byte)((count < 184 ? 0x30 : 0x10) | (sequence++ & 15));
            if (count < 184) {
                packet[4] = (byte)(183-count);
                packet[5] = 0;
                if (count < 182) Arrays.fill(packet,6,188-count,(byte)0xff);
                if (first) {
                    packet[5] = (byte)(key ? 0x50 : 0x10);
                    packet[6] = (byte)(clock >> 25);
                    packet[7] = (byte)(clock >> 17);
                    packet[8] = (byte)(clock >> 9);
                    packet[9] = (byte)(clock >> 1);
                    packet[10] = (byte)(clock << 7 | 0x7e);
                    packet[11] = 0;
                }
            }
            System.arraycopy(payload,offset,packet,188-count,count);
            output.writeBytes(packet);
            offset += count;
        }
        return output.toByteArray();
    }
}
