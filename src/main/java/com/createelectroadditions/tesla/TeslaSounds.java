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
        short[] pcm = big ? strike(seed) : spark(seed, Math.min(power, 3.0f));
        // above full volume a sound carries further, it does not get louder: the samples are already as loud as they go
        float volume = big ? 2.5f + 0.5f * Math.min(power, 3.0f) : 1.2f + 0.5f * Math.min(power, 3.0f);
        float pitch = 0.8f + new Random(seed).nextFloat() * 0.2f;
        mc.getSoundManager().play(new Clip(big ? ModRegistry.TESLA_STRIKE_SOUND.get() : ModRegistry.TESLA_ZAP_SOUND.get(),
                x, y, z, volume, pitch, pcm));
        // electro energetics' own arc sounds on top: its short arc for a spark, its arc for a strike, and past twice
        // the full voltage the bang of its gas breaker as well
        RandomSource random = RandomSource.create(seed);
        if (big) {
            SoundEvent arc = cee("arc");
            if (arc != null) {
                // its arc is a long steady burn: only a moment of it, fading out
                mc.getSoundManager().play(new Cut(arc, x, y, z, 1.0f + 0.3f * Math.min(power, 3.0f),
                        0.8f + random.nextFloat() * 0.3f, 8 + random.nextInt(6) + (int) (2 * power)));
                cee(mc, "short_arc", x, y, z, 1.2f, 0.7f + random.nextFloat() * 0.2f);
            }
            if (power >= 2.0f) {
                cee(mc, "sulfur_hexafluoride_breaker_trip", x, y, z, 0.6f + 0.3f * (power - 2.0f), 1.1f + random.nextFloat() * 0.3f);
            }
        } else {
            cee(mc, "short_arc", x, y, z, 0.6f + 0.25f * Math.min(power, 3.0f), 0.9f + random.nextFloat() * 0.4f);
        }
    }

    // plays one of electro energetics' sounds at a spot, if it is there
    private static void cee(Minecraft mc, String name, double x, double y, double z, float volume, float pitch) {
        SoundEvent event = cee(name);
        if (event != null) {
            mc.getSoundManager().play(new net.minecraft.client.resources.sounds.SimpleSoundInstance(event, SoundSource.BLOCKS,
                    volume, pitch, RandomSource.create(), x, y, z));
        }
    }

    private static SoundEvent cee(String name) {
        return net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT
                .get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("electroenergetics", name));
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
        hum.startUnderHum(mc);
        return hum;
    }

    // a small spark: a sharp crack and a short crackling hiss, no tone in it, louder for a stronger coil
    private static short[] spark(long seed, float power) {
        Random r = new Random(seed);
        double seconds = 0.18 + r.nextDouble() * 0.12 + 0.06 * power;
        float[] out = new float[(int) (seconds * RATE)];
        crack(out, r, 0, 1.6, 0.0025);
        body(out, r, 0.0, seconds, 0.6, 0.04);
        crackle(out, r, 0.003, seconds, 900.0, 0.8, seconds * 0.35);
        hiss(out, r, 0.0, seconds, 0.15, seconds * 0.4);
        return pcm(out, 2.5);
    }

    // a strike: a violent crack, a torn roar right after it and a crackling tail that dies away
    private static short[] strike(long seed) {
        Random r = new Random(seed);
        double seconds = 0.7 + r.nextDouble() * 0.3;
        float[] out = new float[(int) (seconds * RATE)];
        crack(out, r, 0, 3.0, 0.004);
        crack(out, r, (int) (0.006 * RATE), 1.8, 0.01);
        body(out, r, 0.0, seconds, 1.4, 0.09);
        crackle(out, r, 0.01, seconds, 1400.0, 1.3, seconds * 0.3);
        hiss(out, r, 0.0, seconds, 0.25, seconds * 0.45);
        return pcm(out, 3.0);
    }

    // one crack: white noise that dies away fast
    private static void crack(float[] out, Random r, int start, double amplitude, double tau) {
        int length = (int) (tau * 6 * RATE);
        for (int i = 0; i < length && start + i < out.length; i++) {
            double t = (double) i / RATE;
            out[start + i] += (float) ((r.nextDouble() * 2.0 - 1.0) * amplitude * Math.exp(-t / tau));
        }
    }

    // the roar of the channel: noise with its highest hiss taken off, quick to rise and quick to fade
    private static void body(float[] out, Random r, double from, double to, double amplitude, double fade) {
        double low = 0.0;
        for (int i = (int) (from * RATE); i < Math.min(out.length, (int) (to * RATE)); i++) {
            double t = (double) i / RATE - from;
            low += ((r.nextDouble() * 2.0 - 1.0) - low) * 0.35;
            out[i] += (float) (low * amplitude * Math.min(1.0, t / 0.001) * Math.exp(-t / fade));
        }
    }

    // crackling: clicks at random moments, never in step, so no pitch comes out of them. they come thickest at
    // first and thin out as the spark dies
    private static void crackle(float[] out, Random r, double from, double to, double rate, double amplitude, double fade) {
        double t = from;
        while (t < to) {
            double envelope = Math.exp(-(t - from) / fade);
            crack(out, r, (int) (t * RATE), amplitude * envelope * (0.3 + 0.7 * r.nextDouble()), 0.0003 + r.nextDouble() * 0.0012);
            // the wait to the next click is random, thinning out with the envelope
            t += -Math.log(1.0 - r.nextDouble()) / (rate * (0.15 + envelope));
        }
    }

    // a thin high sizzle under it all
    private static void hiss(float[] out, Random r, double from, double to, double amplitude, double fade) {
        double prev = 0.0;
        for (int i = (int) (from * RATE); i < Math.min(out.length, (int) (to * RATE)); i++) {
            double t = (double) i / RATE - from;
            double noise = r.nextDouble() * 2.0 - 1.0;
            out[i] += (float) ((noise - prev) * amplitude * Math.exp(-t / fade));
            prev = noise;
        }
    }

    // the spark gap firing about 240 times a second, not quite evenly: a short noisy burst each time
    private static double rasp(double t, Random r) {
        double since = t % (1.0 / 240.0);
        return (r.nextDouble() * 2.0 - 1.0) * Math.exp(-since / 0.0007) * (0.5 + r.nextDouble() * 0.5);
    }

    // to samples: the lows taken out so it cracks instead of thuds, driven into a soft clip for bite, then levelled
    private static short[] pcm(float[] out, double drive) {
        double prev = 0.0;
        double kept = 0.0;
        for (int i = 0; i < out.length; i++) {
            double x = out[i];
            kept = 0.97 * (kept + x - prev);
            prev = x;
            out[i] = (float) Math.tanh(kept * drive);
        }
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

        // electro energetics' hum under the buzz, for as long as the buzz goes on
        void startUnderHum(Minecraft mc) {
            SoundEvent event = cee("hum");
            if (event != null) {
                mc.getSoundManager().play(new UnderHum(event, this));
            }
        }

        private float volumeNow() {
            return 0.7f + 0.6f * Math.min(coil.power(), 3.0f);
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
                        if (r.nextDouble() < 0.0004) {
                            crackle = 1.0 + r.nextDouble() * 1.0;
                        }
                        crackle *= 0.9985;
                        double v = rasp(t, r) * 0.8 + (r.nextDouble() * 2.0 - 1.0) * crackle;
                        smooth += (v - smooth) * 0.7;
                        // driven hard into the clip, so it snarls
                        out.putShort((short) (Math.tanh(smooth * 2.5) * Short.MAX_VALUE * 0.95));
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

    // a sound cut off after a few ticks, fading over its last ones
    private static final class Cut extends AbstractTickableSoundInstance {
        private final float full;
        private final int ticks;
        private int age;

        Cut(SoundEvent event, double x, double y, double z, float volume, float pitch, int ticks) {
            super(event, SoundSource.BLOCKS, RandomSource.create());
            this.x = x;
            this.y = y;
            this.z = z;
            this.full = volume;
            this.volume = volume;
            this.pitch = pitch;
            this.ticks = ticks;
        }

        @Override
        public void tick() {
            age++;
            if (age >= ticks) {
                stop();
                return;
            }
            volume = full * Math.min(1.0f, (ticks - age) / 4.0f);
        }
    }

    // electro energetics' hum, looped, quiet under a running coil's buzz and going when it goes
    private static final class UnderHum extends AbstractTickableSoundInstance {
        private final Hum over;

        UnderHum(SoundEvent event, Hum over) {
            super(event, SoundSource.BLOCKS, RandomSource.create());
            this.over = over;
            this.x = over.getX();
            this.y = over.getY();
            this.z = over.getZ();
            this.looping = true;
            this.delay = 0;
            tick();
        }

        @Override
        public void tick() {
            if (over.isStopped()) {
                stop();
                return;
            }
            volume = 0.25f + over.getVolume() * 0.35f;
            pitch = 0.8f + 0.1f * over.getPitch();
        }
    }
}
