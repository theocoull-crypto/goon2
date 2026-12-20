package com.theo.crackprank;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.Random;

/** A glass-crack sound, synthesized at startup (no audio files needed). */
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

    private static short[] synth() {
        Random r = new Random(7);
        int n = (int) (RATE * 0.7);
        float[] out = new float[n];
        float prev = 0;
        // Sparse, decaying "tinkles" for the spreading cracks.
        int[] clickAt = new int[60];
        for (int i = 0; i < clickAt.length; i++) {
            double t = Math.pow(r.nextDouble(), 2.2) * 0.45;
            clickAt[i] = (int) (t * RATE);
        }
        for (int i = 0; i < n; i++) {
            float t = (float) i / RATE;
            float noise = r.nextFloat() * 2 - 1;
            float hp = noise - prev; // crude high-pass for a brittle sound
            prev = noise;
            float snap = hp * (float) Math.exp(-t * 55) * 0.9f;
            float thump = (float) (Math.sin(2 * Math.PI * 85 * t) * Math.exp(-t * 30)) * 0.55f;
            float hiss = hp * (float) Math.exp(-t * 9) * 0.12f;
            out[i] = snap + thump + hiss;
        }
        for (int c : clickAt) {
            float amp = 0.25f + r.nextFloat() * 0.45f;
            float freq = 2500 + r.nextFloat() * 5000;
            int len = 300 + r.nextInt(900);
            for (int k = 0; k < len && c + k < n; k++) {
                float tt = (float) k / RATE;
                out[c + k] += amp * (float) (Math.sin(2 * Math.PI * freq * tt) * Math.exp(-k / (len * 0.25)))
                        * (float) Math.exp(-(float) c / RATE * 4);
            }
        }
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) {
            float v = Math.max(-1f, Math.min(1f, out[i] * 0.8f));
            pcm[i] = (short) (v * 32767);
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
