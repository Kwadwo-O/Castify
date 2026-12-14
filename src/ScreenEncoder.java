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
    private volatile long originUs = -1;
    private boolean closed;

    void captureAudio(AudioRecord recording) throws IOException {
        MediaCodec audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        try {
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,48000,1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE,96000);
            audio.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            audio.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long startUs = -1, samples = 0;
            boolean logged = false;
            while (receiver.audio) {
                int input = audio.dequeueInputBuffer(10000);
                if (input >= 0) {
                    ByteBuffer buffer = audio.getInputBuffer(input);
                    int count = recording.read(buffer,Math.min(2048,buffer.capacity()));
                    if (count <= 0) throw new IOException();
                    if (startUs < 0) startUs = System.nanoTime()/1000 - count * 1000000L / 96000;
                    audio.queueInputBuffer(input,0,count,startUs + samples * 1000000L / 48000,0);
                    samples += count / 2;
                }
                int index;
                while ((index = audio.dequeueOutputBuffer(info,0)) >= 0) {
                    long origin = originUs;
                    if (origin >= 0 && info.presentationTimeUs >= origin && info.size > 0 &&
                            (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        byte[] data = new byte[info.size];
                        audio.getOutputBuffer(index).get(data);
                        transport.addAudio(info.presentationTimeUs - origin,data);
                        if (!logged) CastLog.add("App audio · AAC · 48 kHz");
                        logged = true;
                    }
                    audio.releaseOutputBuffer(index,false);
                }
            }
        } finally {
            audio.release();
        }
    }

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
                if (firstTime < 0) {
                    firstTime = info.presentationTimeUs;
                    originUs = System.nanoTime()/1000;
                }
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
