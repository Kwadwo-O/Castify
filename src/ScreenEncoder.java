package local.castify;

import android.media.*;
import android.os.Handler;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;

final class ScreenEncoder extends MediaCodec.Callback {
    static final int WIDTH = 1280, HEIGHT = 720;
    private final ScreenTransport transport = new ScreenTransport();
    private final Receiver receiver;
    private final Runnable failure;
    private final MediaCodec codec;
    private Surface surface;
    private byte[] config = new byte[0];
    private long firstTime = -1;
    private boolean closed;

    ScreenEncoder(Receiver receiver, Runnable failure) throws IOException {
        this.receiver = receiver;
        this.failure = failure;
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
    }

    Surface start(Handler handler) {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,WIDTH,HEIGHT);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE,3000000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE,30);
        format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,30f);
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER,receiver.lowDelay ? 40000L : 80000L);
        format.setFloat(MediaFormat.KEY_I_FRAME_INTERVAL,receiver.lowDelay ? 0.3f : 0.7f);
        if (receiver.lowDelay) {
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
            format.setInteger(MediaFormat.KEY_PRIORITY,0);
        }
        codec.setCallback(this,handler);
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface = codec.createInputSurface();
        codec.start();
        return surface;
    }

    public void onInputBufferAvailable(MediaCodec source,int index) {}
    public void onError(MediaCodec source,MediaCodec.CodecException error) { if (!closed) failure.run(); }
    public void onOutputFormatChanged(MediaCodec source,MediaFormat format) {
        ByteArrayOutputStream headers = new ByteArrayOutputStream();
        for (String name : new String[]{"csd-0","csd-1"}) {
            ByteBuffer buffer = format.getByteBuffer(name);
            if (buffer == null) continue;
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            headers.writeBytes(bytes);
        }
        config = headers.toByteArray();
    }
    public void onOutputBufferAvailable(MediaCodec source,int index,MediaCodec.BufferInfo info) {
        if (closed) return;
        try {
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                if (firstTime < 0) firstTime = info.presentationTimeUs;
                byte[] data = new byte[info.size];
                source.getOutputBuffer(index).get(data);
                long elapsedUs = info.presentationTimeUs-firstTime;
                receiver.sendVideo(transport.frame(elapsedUs,key,config,data),key,elapsedUs);
            }
            source.releaseOutputBuffer(index,false);
        } catch (RuntimeException error) { failure.run(); }
    }
    void close() {
        closed = true;
        codec.release();
        if (surface != null) surface.release();
    }
}
