// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The client end of ikernel's audio link (kernel/hostlink.h): what the phone's speaker
 * plays, played on this device. The link is up once the phone's audio server is, and sends
 * samples only while something plays there. Reconnects for as long as it runs.
 */
final class AudioLink {
    static final int PORT = PanelLink.PORT + 1;
    private static final int FORMAT = 0x55414449;  // 'IDAU'

    private volatile boolean running = true;
    private volatile Socket socket;
    private volatile boolean muted;

    void mute(boolean value) {
        muted = value;
    }
    private Thread thread;

    void start() {
        thread = new Thread(this::run, "audio-link");
        thread.start();
    }

    void stop() {
        running = false;
        Socket s = socket;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
        if (thread != null) thread.interrupt();
    }

    private int writeAll(AudioTrack track, byte[] samples) throws IOException {
        int offset = 0;
        while (running && offset < samples.length) {
            int wrote = track.write(samples, offset, samples.length - offset);
            if (wrote <= 0) throw new IOException("AudioTrack.write: " + wrote);
            offset += wrote;
        }
        return offset;
    }

    private void run() {
        byte[] header = new byte[16];
        while (running) {
            AudioTrack track = null;
            try (Socket s = new Socket()) {
                socket = s;
                if (!running) return;
                s.connect(new InetSocketAddress("127.0.0.1", PORT), 1000);
                s.setTcpNoDelay(true);
                DataInputStream in = new DataInputStream(s.getInputStream());
                in.readFully(header);
                ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int magic = h.getInt(), rate = h.getInt(), channels = h.getInt(), bits = h.getInt();
                if (magic != FORMAT || bits != 16 || channels < 1 || channels > 2 || rate < 8000 || rate > 192000)
                    throw new IOException("unexpected format");
                int frame = channels * 2;
                int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
                int tenth = rate / 10 * frame;  // bytes in 100 ms
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(rate).setChannelMask(mask)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setBufferSizeInBytes(Math.max(2 * tenth,
                                AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                if (track.getState() != AudioTrack.STATE_INITIALIZED)
                    throw new IOException("AudioTrack did not initialize");
                boolean silenced = muted;
                track.setVolume(silenced ? 0f : 1f);
                track.play();
                byte[] samples = new byte[Math.max(1, rate / 100) * frame];  // 10 ms, whole PCM frames
                final int target = rate * 8 / 100;      // frames the track should have ahead: 80 ms
                byte[] cushion = new byte[target * frame];  // that much silence
                float level = 0;                        // frames it has, averaged over half a second
                int written = 0;                        // frames given to it (wraps, as its position does)
                int playing = rate;                     // the rate it plays at
                while (running) {
                    in.readFully(samples);
                    int ahead = written - track.getPlaybackHeadPosition();
                    if (ahead <= 0) {
                        // Sound starts, or the track ran dry: samples arrive a cycle of the
                        // phone's mixer at a time and not evenly, so the track gets a head
                        // start, or it would run dry at every late cycle from here on.
                        written += writeAll(track, cushion) / frame;
                        level = target;
                    } else if (ahead * frame + in.available() > 3 * tenth && in.available() >= samples.length) {
                        // Far behind (the track was held up): what is over 100 ms is lost,
                        // rather than the sound staying late.
                        int skip = Math.max(0, in.available() - samples.length);
                        skip -= skip % frame;
                        while (skip > 0) {
                            int count = Math.min(skip, samples.length);
                            in.readFully(samples, 0, count);
                            skip -= count;
                        }
                        in.readFully(samples);
                    }
                    // The phone's clock and this device's are not one (the emulator's differ
                    // by a thousandth): the track plays up to half a percent slower or
                    // faster, as it has less or more ahead than it should.
                    level += (ahead - level) / 50;
                    float off = Math.max(-1, Math.min(1, (level - target) / target));
                    int now = rate + Math.round(off * 10) * rate / 2000;
                    if (now != playing) {
                        if (track.setPlaybackRate(now) == AudioTrack.SUCCESS) playing = now;
                    }
                    boolean shouldMute = muted;
                    if (shouldMute != silenced) {
                        track.setVolume(shouldMute ? 0f : 1f);
                        silenced = shouldMute;
                    }
                    written += writeAll(track, samples) / frame;
                }
            } catch (IOException | RuntimeException e) {
                if (running && track != null)
                    android.util.Log.w("MaliLab", "Audio output disconnected", e);
            } finally {
                socket = null;
                if (track != null) track.release();
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
