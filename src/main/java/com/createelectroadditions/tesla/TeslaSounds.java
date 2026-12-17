package com.createelectroadditions.tesla;

import com.createelectroadditions.ModRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import org.lwjgl.BufferUtils;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

// client: the sounds of a tesla coil, made up as they play instead of read from a file. a spark is a few sharp
// cracks over a sizzle, a strike a loud snap with a rumble after it, and a running coil buzzes the way a spark gap
// does, a rasp a hundred and twenty times a second with crackles in it. the sound events point at a vanilla file only
// so the game lets them be played, its audio is never read
public final class TeslaSounds {

    private static final int RATE = 22050;
    private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
    // the game streams few sounds at once, so only this many sparks sound together
    private static final int MAX_ZAPS = 4;
    private static int zaps;

    private TeslaSounds() {
    }

    // a spark ending at x y z: small for one in the air or on a block, big for a strike at something living
    public static void zap(double x, double y, double z, float power, boolean big) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || zaps >= MAX_ZAPS || mc.player.distanceToSqr(x, y, z) > 64 * 64) {
            return;
        }
        long seed = mc.level == null ? System.nanoTime() : mc.level.random.nextLong();
        short[] pcm = big ? strike(seed) : spark(seed, Math.min(power, 2.0f));
        float volume = big ? 2.0f : 0.8f + 0.5f * Math.min(power, 1.5f);
        float pitch = 0.9f + new Random(seed).nextFloat() * 0.25f;
        mc.getSoundManager().play(new Clip(big ? ModRegistry.TESLA_STRIKE_SOUND.get() : ModRegistry.TESLA_ZAP_SOUND.get(),
                x, y, z, volume, pitch, pcm));
    }

    // keeps the buzz of a running coil going: the one it had, or a new one once it runs and someone is near
    public static Object hum(TeslaCoilBlockEntity coil, Object had) {
        if (had instanceof Hum hum && !hum.isStopped()) {
            return hum;
        }
        Minecraft mc = Minecraft.getInstance();
        if (coil.power() <= 0.0f || mc.player == null
                || mc.player.distanceToSqr(coil.getBlockPos().getCenter()) > Hum.RANGE * Hum.RANGE) {
            return null;
        }
        Hum hum = new Hum(coil);
        mc.getSoundManager().play(hum);
        return hum;
    }

    // a small spark: a few sharp cracks over a short sizzle with a little buzz in it
    private static short[] spark(long seed, float power) {
        Random r = new Random(seed);
        double seconds = 0.22 + r.nextDouble() * 0.2 + 0.1 * power;
        float[] out = new float[(int) (seconds * RATE)];
        int cracks = 3 + r.nextInt(4) + (int) (power * 2);
        for (int i = 0; i < cracks; i++) {
            crack(out, r, (int) (r.nextDouble() * out.length * 0.6), 0.4 + r.nextDouble() * 0.6, 0.002 + r.nextDouble() * 0.006);
        }
        double prev = 0.0;
        for (int i = 0; i < out.length; i++) {
            double t = (double) i / RATE;
            double envelope = Math.exp(-t / (seconds * 0.35));
            double noise = r.nextDouble() * 2.0 - 1.0;
            out[i] += (float) ((noise - prev) * 0.18 * envelope);
            prev = noise;
            out[i] += (float) (rasp(t, r) * 0.3 * envelope);
        }
        return pcm(out);
    }

    // a strike: a loud snap, a burst of cracks and a short rumble after it
    private static short[] strike(long seed) {
        Random r = new Random(seed);
        double seconds = 0.9 + r.nextDouble() * 0.3;
        float[] out = new float[(int) (seconds * RATE)];
        crack(out, r, 0, 1.4, 0.012);
        for (int i = 0; i < 9; i++) {
            crack(out, r, (int) (r.nextDouble() * RATE * 0.25), 0.4 + r.nextDouble() * 0.6, 0.003 + r.nextDouble() * 0.01);
        }
        double low = 0.0;
        double lower = 0.0;
        for (int i = 0; i < out.length; i++) {
            double t = (double) i / RATE;
            double noise = r.nextDouble() * 2.0 - 1.0;
            low += (noise - low) * 0.06;
            lower += (low - lower) * 0.08;
            out[i] += (float) (lower * 9.0 * Math.exp(-t / 0.28) * Math.min(1.0, t / 0.01));
            out[i] += (float) (rasp(t, r) * 0.35 * Math.exp(-t / 0.12));
        }
        return pcm(out);
    }

    // one crack: white noise that dies away fast
    private static void crack(float[] out, Random r, int start, double amplitude, double tau) {
        int length = (int) (tau * 6 * RATE);
        for (int i = 0; i < length && start + i < out.length; i++) {
            double t = (double) i / RATE;
            out[start + i] += (float) ((r.nextDouble() * 2.0 - 1.0) * amplitude * Math.exp(-t / tau));
        }
    }

    // the spark gap firing twice per mains cycle: a short noisy burst every 1/240 s
    private static double rasp(double t, Random r) {
        double since = t % (1.0 / 240.0);
        return (r.nextDouble() * 2.0 - 1.0) * Math.exp(-since / 0.0007) + 0.25 * Math.sin(2.0 * Math.PI * 120.0 * t);
    }

    private static short[] pcm(float[] out) {
        float peak = 0.0f;
        for (float v : out) {
            peak = Math.max(peak, Math.abs(v));
        }
        float scale = peak > 0.0f ? 0.95f / peak : 0.0f;
        short[] pcm = new short[out.length];
        for (int i = 0; i < out.length; i++) {
            // the tail fades out so it ends without a click
            float fade = Math.min(1.0f, (out.length - i) / (RATE * 0.02f));
            pcm[i] = (short) (out[i] * scale * fade * Short.MAX_VALUE);
        }
        return pcm;
    }

    private static ByteBuffer buffer(int bytes) {
        return BufferUtils.createByteBuffer(bytes & ~1).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    }

    // a sound played once from samples made beforehand
    private static final class Clip extends AbstractSoundInstance {
        private final short[] pcm;

        Clip(SoundEvent event, double x, double y, double z, float volume, float pitch, short[] pcm) {
            super(event, SoundSource.BLOCKS, RandomSource.create());
            this.x = x;
            this.y = y;
            this.z = z;
            this.volume = volume;
            this.pitch = pitch;
            this.pcm = pcm;
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
            zaps++;
            return CompletableFuture.completedFuture(new AudioStream() {
                private int at;
                private boolean closed;

                @Override
                public AudioFormat getFormat() {
                    return FORMAT;
                }

                @Override
                public ByteBuffer read(int size) {
                    if (at >= pcm.length) {
                        return null;
                    }
                    int n = Math.min(size / 2, pcm.length - at);
                    ByteBuffer out = buffer(n * 2);
                    for (int i = 0; i < n; i++) {
                        out.putShort(pcm[at++]);
                    }
                    out.flip();
                    return out;
                }

                @Override
                public void close() {
                    if (!closed) {
                        closed = true;
                        zaps = Math.max(0, zaps - 1);
                    }
                }
            });
        }
    }

    // the buzz of a running coil, as loud as it runs strong, for as long as it runs and someone is near
    private static final class Hum extends AbstractTickableSoundInstance {
        static final double RANGE = 40.0;
        private final TeslaCoilBlockEntity coil;

        Hum(TeslaCoilBlockEntity coil) {
            super(ModRegistry.TESLA_HUM_SOUND.get(), SoundSource.BLOCKS, RandomSource.create());
            this.coil = coil;
            this.x = coil.getBlockPos().getX() + 0.5;
            this.y = coil.getBlockPos().getY() + 2.5;
            this.z = coil.getBlockPos().getZ() + 0.5;
            this.looping = false;
            this.volume = volumeNow();
        }

        private float volumeNow() {
            return 0.35f + 0.55f * Math.min(coil.power(), 1.5f);
        }

        @Override
        public void tick() {
            Minecraft mc = Minecraft.getInstance();
            if (coil.isRemoved() || coil.power() <= 0.0f || mc.player == null
                    || mc.player.distanceToSqr(x, y, z) > RANGE * RANGE) {
                stop();
                return;
            }
            volume = volumeNow();
            pitch = 0.9f + 0.15f * Math.min(coil.power(), 2.0f);
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
            return CompletableFuture.completedFuture(new AudioStream() {
                private final Random r = new Random();
                private long sample;
                private double smooth;
                private double crackle;

                @Override
                public AudioFormat getFormat() {
                    return FORMAT;
                }

                @Override
                public ByteBuffer read(int size) {
                    int n = size / 2;
                    ByteBuffer out = buffer(n * 2);
                    for (int i = 0; i < n; i++) {
                        double t = (double) sample++ / RATE;
                        // now and then a louder crackle over the buzz
                        if (r.nextDouble() < 0.0002) {
                            crackle = 0.6 + r.nextDouble() * 0.6;
                        }
                        crackle *= 0.9985;
                        double v = rasp(t, r) * 0.45 + (r.nextDouble() * 2.0 - 1.0) * crackle * 0.7;
                        smooth += (v - smooth) * 0.55;
                        out.putShort((short) (Math.max(-1.0, Math.min(1.0, smooth)) * Short.MAX_VALUE * 0.8));
                    }
                    out.flip();
                    return out;
                }

                @Override
                public void close() {
                }
            });
        }
    }
}
