package com.duelhub.client;

import com.duelhub.DuelHub;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The website's duel sounds, synthesized the same way (tones and filtered noise; no sound files). They play
 * through the game's sound engine, so the master volume and output device apply.
 */
public final class Sfx {
    private Sfx() {}

    private static final int RATE = 44100;
    private static final Map<String, byte[]> made = new ConcurrentHashMap<>();
    private static final Map<String, Long> last = new HashMap<>();

    public static void play(String name) {
        float v = ClientSettings.get().volume;
        long now = System.currentTimeMillis();
        if (v <= 0 || now - last.getOrDefault(name, 0L) < 60) return; // the same sound piling up
        last.put(name, now);
        Minecraft.getInstance().getSoundManager().play(new Synth(name, v));
    }

    private static final class Synth extends AbstractSoundInstance {
        private final String name;
        Synth(String name, float volume) {
            super(ResourceLocation.fromNamespaceAndPath(DuelHub.MODID, "synth/" + name), SoundSource.MASTER, SoundInstance.createUnseededRandom());
            this.name = name; this.volume = volume; this.relative = true; this.attenuation = Attenuation.NONE;
        }
        @Override public WeighedSoundEvents resolve(SoundManager m) {
            sound = new Sound(location, ConstantFloat.of(1), ConstantFloat.of(1), 1, Sound.Type.FILE, true, false, 16);
            return new WeighedSoundEvents(location, null);
        }
        @Override public CompletableFuture<AudioStream> getStream(SoundBufferLibrary lib, Sound s, boolean looping) {
            return CompletableFuture.supplyAsync(() -> new Pcm(made.computeIfAbsent(name, Sfx::make)));
        }
    }

    private static final class Pcm implements AudioStream {
        private final byte[] data; private int at;
        Pcm(byte[] data) { this.data = data; }
        @Override public AudioFormat getFormat() { return new AudioFormat(RATE, 16, 1, true, false); }
        @Override public ByteBuffer read(int size) {
            int n = Math.min(size & ~1, data.length - at);
            if (n <= 0) return null;
            ByteBuffer b = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).put(data, at, n).flip();
            at += n;
            return b;
        }
        @Override public void close() {}
    }

    // ---------------------------------------------------------------- synthesis

    private enum Wave { SINE, TRIANGLE, SQUARE, SAW }

    private static final class Mix {
        float[] out = new float[0];
        final Random rnd = new Random(7);
        private void room(int n) { if (out.length < n) out = java.util.Arrays.copyOf(out, n); }
        /** Quick attack, then an exponential fade. */
        private static double env(double t, double attack, double dur, double vol) {
            return t < attack ? 0.0001 * Math.pow(vol / 0.0001, t / attack) : vol * Math.pow(0.0001 / vol, (t - attack) / (dur - attack));
        }
        Mix tone(Wave w, double f, double f2, double dur, double vol, double delay) {
            int s0 = (int) (delay * RATE), n = (int) (dur * RATE);
            room(s0 + n);
            double ph = 0;
            for (int i = 0; i < n; i++) {
                double t = i / (double) RATE, fr = f * Math.pow(f2 / f, t / dur);
                ph += fr / RATE; ph -= Math.floor(ph);
                double v = switch (w) { case SINE -> Math.sin(ph * 2 * Math.PI); case TRIANGLE -> 1 - 4 * Math.abs(((ph + 0.25) % 1) - 0.5); case SQUARE -> ph < 0.5 ? 1 : -1; case SAW -> 2 * ph - 1; };
                out[s0 + i] += (float) (v * env(t, 0.005, dur, vol));
            }
            return this;
        }
        Mix tone(Wave w, double f, double dur, double vol, double delay) { return tone(w, f, f, dur, vol, delay); }
        /** White noise through a sweeping filter. */
        Mix noise(double from, double to, double q, double dur, double vol, boolean lowpass) {
            int n = (int) (dur * RATE);
            room(n);
            double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
            for (int i = 0; i < n; i++) {
                double t = i / (double) RATE, w0 = 2 * Math.PI * from * Math.pow(to / from, t / dur) / RATE, cos = Math.cos(w0);
                double al = Math.sin(w0) / (2 * (lowpass ? Math.pow(10, q / 20) : q));
                double b0 = lowpass ? (1 - cos) / 2 : al, b1 = lowpass ? 1 - cos : 0, b2 = lowpass ? (1 - cos) / 2 : -al;
                double x = rnd.nextDouble() * 2 - 1, y = (b0 * x + b1 * x1 + b2 * x2 + 2 * cos * y1 - (1 - al) * y2) / (1 + al);
                x2 = x1; x1 = x; y2 = y1; y1 = y;
                out[i] += (float) (y * env(t, 0.01, dur, vol));
            }
            return this;
        }
        Mix run(Wave w, double[] notes, double dur, double vol, double step) { for (int i = 0; i < notes.length; i++) tone(w, notes[i], dur, vol, i * step); return this; }
        byte[] pcm() {
            ByteBuffer b = ByteBuffer.allocate(out.length * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (float v : out) b.putShort((short) (Math.max(-1, Math.min(1, v * 1.6f)) * 32000));
            return b.array();
        }
    }

    static byte[] make(String name) {
        Mix m = new Mix();
        switch (name) {
            case "coin" -> { for (int i = 0; i < 7; i++) m.tone(Wave.TRIANGLE, 2400 + (i % 2) * 500, 0.06, 0.09 - i * 0.008, i * 0.16 + i * i * 0.012); m.tone(Wave.SINE, 1800, 1500, 0.5, 0.12, 1.45); }
            case "draw" -> m.noise(2500, 6000, 0.8, 0.12, 0.18, false);
            case "move" -> m.noise(3000, 900, 0.7, 0.22, 0.2, false);
            case "grave" -> m.noise(2200, 300, 0.7, 0.28, 0.22, false).tone(Wave.SINE, 220, 90, 0.3, 0.18, 0.08);
            case "banish" -> m.noise(600, 7000, 2, 0.45, 0.18, false).tone(Wave.SINE, 700, 1800, 0.4, 0.1, 0);
            case "activate" -> m.run(Wave.TRIANGLE, new double[]{523, 659, 784, 1047}, 0.35, 0.16, 0.055).noise(4000, 9000, 3, 0.35, 0.06, false);
            case "resolve" -> m.tone(Wave.SINE, 880, 0.12, 0.16, 0).tone(Wave.SINE, 1320, 0.18, 0.12, 0.07);
            case "negate" -> m.tone(Wave.SAW, 180, 70, 0.5, 0.22, 0).tone(Wave.SQUARE, 190, 75, 0.5, 0.08, 0).noise(5000, 400, 0.6, 0.35, 0.3, true);
            case "summon" -> m.tone(Wave.SAW, 196, 784, 0.45, 0.1, 0).tone(Wave.TRIANGLE, 392, 1568, 0.45, 0.12, 0).noise(300, 5000, 1, 0.5, 0.12, false);
            case "attack" -> m.noise(400, 4000, 1.2, 0.25, 0.28, false).tone(Wave.SINE, 120, 50, 0.25, 0.35, 0.2);
            case "damage" -> m.tone(Wave.SINE, 110, 45, 0.35, 0.45, 0).noise(1200, 200, 0.7, 0.18, 0.25, true);
            case "heal" -> m.run(Wave.SINE, new double[]{784, 988, 1175, 1568}, 0.3, 0.11, 0.07);
            case "target" -> m.tone(Wave.SQUARE, 1400, 0.07, 0.07, 0).tone(Wave.SQUARE, 1400, 0.07, 0.07, 0.1);
            case "turn" -> m.tone(Wave.TRIANGLE, 392, 0.5, 0.15, 0).tone(Wave.TRIANGLE, 587, 0.6, 0.12, 0.12);
            case "win" -> m.run(Wave.TRIANGLE, new double[]{523, 659, 784, 1047, 1319}, 0.5, 0.15, 0.12);
            case "lose" -> m.run(Wave.SINE, new double[]{392, 349, 311, 262}, 0.55, 0.15, 0.18);
            default -> m.tone(Wave.TRIANGLE, 900, 0.05, 0.12, 0); // click
        }
        return m.pcm();
    }
}
