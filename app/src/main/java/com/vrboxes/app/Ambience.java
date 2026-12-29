package com.vrboxes.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.Random;

/** The sound of each environment, made on the phone while it plays. */
final class Ambience {

    private static final int RATE = 44100, BLOCK = 2048;

    volatile String scene = "campfire";
    volatile float volume = 0.5f;
    volatile boolean duck;  // quieter while an app is open
    private volatile Thread player;

    synchronized void start() {
        if (player != null) return;
        player = new Thread(this::play);
        player.start();
    }

    synchronized void stop() {
        player = null;
    }

    /** How much of each sound a place has. */
    private static float[] mix(String scene) {
        // rain, wind, waves, fire, thunder, crickets, birds, voices
        switch (scene) {
            case "campfire": return new float[]{0.45f, 0, 0, 1f, 0, 0, 0, 0};
            case "rainforest": return new float[]{1f, 0.2f, 0, 0, 0, 0, 0.3f, 0};
            case "storm": return new float[]{1f, 0.7f, 0, 0, 1f, 0, 0, 0};
            case "desertnight": return new float[]{0, 0.35f, 0, 0, 0, 0.6f, 0, 0};
            case "snownight": return new float[]{0, 0.6f, 0, 0, 0, 0, 0, 0};
            case "sandstorm": return new float[]{0, 1.3f, 0, 0, 0, 0, 0, 0};
            case "forest": return new float[]{0, 0.3f, 0, 0, 0, 0.1f, 1f, 0};
            case "beach": return new float[]{0, 0.2f, 1f, 0, 0, 0, 0.25f, 0};
            case "sunrise": return new float[]{0, 0.15f, 0.8f, 0, 0, 0, 0.4f, 0};
            case "lake": return new float[]{0, 0.15f, 0.35f, 0, 0, 0.15f, 0.6f, 0};
            case "stars": return new float[]{0, 0.2f, 0, 0, 0, 1f, 0, 0};
            case "lounge": return new float[]{0, 0, 0, 0, 0, 0, 0, 1f};
            default: return new float[8];
        }
    }

    /** One ear; two of them with their own noise make the sound feel wide. */
    private static final class Ear {
        final Random random;
        float low, brown, windLow, voiceLow, voiceBand, drop, crackle;
        double swell, gust;

        Ear(int seed) {
            random = new Random(seed);
            swell = seed * 0.4;
            gust = seed * 1.7;
        }

        float next(float[] m, double time) {
            float white = random.nextFloat() * 2 - 1;
            low += (white - low) * 0.25f;
            brown += (white - brown) * 0.02f;

            // rain: soft hiss with separate drops
            if (random.nextInt(900) == 0) drop = 0.5f * random.nextFloat();
            drop *= 0.985f;
            float out = m[0] * ((white - low) * 0.09f + low * 0.07f + white * drop * 0.35f);

            // wind: deep noise that rises and falls
            gust += 1.0 / RATE;
            float force = 0.6f + 0.4f * (float) (Math.sin(gust * 0.7) * Math.sin(gust * 0.23));
            windLow += (white - windLow) * (0.008f + 0.02f * force);
            out += m[1] * windLow * force * 1.1f;

            // waves: a slow swell that breaks and pulls back
            swell += 1.0 / RATE;
            float wave = (float) Math.pow(0.5 + 0.5 * Math.sin(swell * 2 * Math.PI / 9), 3);
            out += m[2] * (brown * (0.35f + 1.4f * wave) + (white - low) * 0.12f * wave * wave);

            // fire: low rumble and sharp crackles
            if (random.nextInt(2600) == 0) crackle = random.nextFloat();
            crackle *= 0.99f;
            out += m[3] * (brown * 0.5f + white * crackle * crackle * 0.55f);

            // voices far away, without words
            voiceLow += (white - voiceLow) * 0.06f;
            voiceBand += (voiceLow - voiceBand) * 0.012f;
            float talk = 0.55f + 0.45f * (float) (Math.sin(time * 2.9 + gust * 0.1)
                    * Math.sin(time * 1.3));
            out += m[7] * (voiceLow - voiceBand) * talk * 0.35f + m[7] * brown * 0.12f;
            return out;
        }
    }

    private void play() {
        Thread me = Thread.currentThread();
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(BLOCK * 16)
                .build();
        track.play();
        Ear left = new Ear(1), right = new Ear(2);
        Random events = new Random();
        short[] block = new short[BLOCK * 2];
        float[] now = new float[8];
        double time = 0, thunderAt = 4, chirpAt = 1, chirpEnd = 0, pitch = 3000;
        float level = 0, rumble = 0, rumbleLow = 0, side = 0.5f;
        while (player == me) {
            String place = scene;
            float[] target = mix(place);
            float wanted = volume * (duck ? 0.35f : 1f);
            for (int i = 0; i < BLOCK; i++) {
                time += 1.0 / RATE;
                for (int k = 0; k < 8; k++) now[k] += (target[k] - now[k]) * 0.00005f;
                level += (wanted - level) * 0.0002f;
                float l = left.next(now, time), r = right.next(now, time);

                if (time > thunderAt) {
                    thunderAt = time + 9 + events.nextInt(16);
                    rumble = 1f;
                }
                rumble *= 0.999975f;
                rumbleLow += (events.nextFloat() * 2 - 1 - rumbleLow) * 0.006f;
                float thunder = now[4] * rumbleLow * rumble * 5f;

                // crickets: three short pulses, again and again
                double beat = time % 0.9;
                float cricket = beat < 0.24 && (beat % 0.08) < 0.045
                        ? (float) Math.sin(time * 2 * Math.PI * 4400) * 0.05f * now[5] : 0;

                if (time > chirpAt) {
                    chirpEnd = time + 0.08 + events.nextFloat() * 0.12;
                    chirpAt = chirpEnd + (events.nextInt(3) == 0 ? 1.5 + events.nextInt(5) : 0.05);
                    pitch = 2200 + events.nextInt(2400);
                    side = events.nextFloat();
                }
                float bird = 0;
                if (time < chirpEnd) {
                    double rest = chirpEnd - time;
                    bird = (float) (Math.sin(2 * Math.PI * (pitch * time + 40 * Math.sin(time * 90)))
                            * Math.min(1, rest * 40)) * 0.06f * now[6];
                }

                l += thunder + cricket + bird * side;
                r += thunder + cricket * 0.6f + bird * (1 - side);
                block[i * 2] = (short) (Math.max(-1, Math.min(1, l * level)) * 32000);
                block[i * 2 + 1] = (short) (Math.max(-1, Math.min(1, r * level)) * 32000);
            }
            track.write(block, 0, block.length);
        }
        track.stop();
        track.release();
    }
}
