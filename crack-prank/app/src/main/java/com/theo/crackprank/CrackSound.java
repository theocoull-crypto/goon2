package com.theo.crackprank;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.Random;

/** A small snap sound, synthesized at startup (no audio files needed). */
final class CrackSound {
    private static final int RATE = 44100;
    private final AudioTrack track;

    CrackSound() {
        short[] pcm = synth();
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.length * 2)
                .build();
        track.write(pcm, 0, pcm.length);
    }

    /** A short, quiet internal "tick", like something snapping under the screen. */
    private static short[] synth() {
        Random r = new Random(7);
        int n = (int) (RATE * 0.12);
        short[] pcm = new short[n];
        float prev = 0;
        for (int i = 0; i < n; i++) {
            float t = (float) i / RATE;
            float noise = r.nextFloat() * 2 - 1;
            float hp = noise - prev;
            prev = noise;
            float v = hp * (float) Math.exp(-t * 120) * 0.35f
                    + (float) (Math.sin(2 * Math.PI * 180 * t) * Math.exp(-t * 70)) * 0.2f;
            pcm[i] = (short) (Math.max(-1f, Math.min(1f, v)) * 32767);
        }
        return pcm;
    }

    void play() {
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.stop();
            track.setPlaybackHeadPosition(0);
            track.play();
        } catch (IllegalStateException ignored) { }
    }

    void release() { track.release(); }
}
