package com.createelectroadditions.nozzle;

import com.createelectroadditions.cable.CableElectrics;
import com.george_vi.electroenergetics.CEESoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

// plugging the nozzle in or out: electro energetics' contactor click over a dull copper body, and pulled out
// while current flows, an arc jumps across the parting contacts. a fluid plug sounds like a hose coupling instead
public final class NozzleDockSounds {

    // below this much current the contacts don't spark
    private static final double ARC_CURRENT = 1.0;

    private NozzleDockSounds() {
    }

    public static void docked(Level level, BlockPos pos, boolean fluid) {
        if (fluid) {
            // a fluid plug: a heavy coupling thunks shut and its valve seats, nothing that sounds like one fluid
            play(level, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, 0.5f, 0.75f);
            play(level, pos, SoundEvents.COPPER_PLACE, 0.5f, 0.6f);
            play(level, pos, SoundEvents.PISTON_CONTRACT, 0.2f, 1.6f);
            return;
        }
        play(level, pos, CEESoundEvents.CONTACT_CLOSE.get(), 0.8f, 0.85f);
        play(level, pos, SoundEvents.COPPER_PLACE, 0.6f, 0.7f);
        play(level, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, 0.15f, 1.8f);
    }

    // true when it arced, so the caller can throw sparks, see sparks
    public static boolean undocked(Level level, BlockPos pos, boolean fluid) {
        if (fluid) {
            // the valve lets go with a short release
            play(level, pos, SoundEvents.IRON_TRAPDOOR_OPEN, 0.45f, 0.85f);
            play(level, pos, SoundEvents.COPPER_BREAK, 0.4f, 0.8f);
            play(level, pos, SoundEvents.PISTON_EXTEND, 0.2f, 1.7f);
            return false;
        }
        play(level, pos, CEESoundEvents.CONTACT_OPEN.get(), 0.7f, 1.05f);
        play(level, pos, SoundEvents.COPPER_BREAK, 0.45f, 0.9f);
        // pulled under load, the arc is the loud part
        return arcIfLive(level, pos, 0.6f);
    }

    public static boolean arcIfLive(Level level, BlockPos pos, float volume) {
        if (CableElectrics.current(level, pos) < ARC_CURRENT) {
            return false;
        }
        play(level, pos, CEESoundEvents.SHORT_ARC.get(), volume, 1.1f + level.random.nextFloat() * 0.2f);
        return true;
    }

    // a burst of sparks off the plug's contacts, where the arc jumped. the same particles electro energetics' own switches
    // throw when they arc: electric sparks and the white pops
    public static void sparks(net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.Vec3 at) {
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK, at.x, at.y, at.z, 18, 0.12, 0.12, 0.12, 0.35);
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.BUBBLE_POP, at.x, at.y, at.z, 8, 0.1, 0.1, 0.1, 0.05);
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE, at.x, at.y, at.z, 3, 0.05, 0.05, 0.05, 0.01);
    }

    private static void play(Level level, BlockPos pos, SoundEvent event, float volume, float pitch) {
        level.playSound(null, pos, event, SoundSource.BLOCKS, volume, pitch);
    }
}
