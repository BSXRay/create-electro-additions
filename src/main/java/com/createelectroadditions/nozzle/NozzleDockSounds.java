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

    public static void undocked(Level level, BlockPos pos, boolean fluid) {
        if (fluid) {
            // the valve lets go with a short release
            play(level, pos, SoundEvents.IRON_TRAPDOOR_OPEN, 0.45f, 0.85f);
            play(level, pos, SoundEvents.COPPER_BREAK, 0.4f, 0.8f);
            play(level, pos, SoundEvents.PISTON_EXTEND, 0.2f, 1.7f);
            return;
        }
        play(level, pos, CEESoundEvents.CONTACT_OPEN.get(), 0.7f, 1.05f);
        play(level, pos, SoundEvents.COPPER_BREAK, 0.45f, 0.9f);
        // pulled under load, the arc is the loud part
        arcIfLive(level, pos, 0.6f);
    }

    private static void arcIfLive(Level level, BlockPos pos, float volume) {
        if (CableElectrics.current(level, pos) < ARC_CURRENT) {
            return;
        }
        play(level, pos, CEESoundEvents.SHORT_ARC.get(), volume, 1.1f + level.random.nextFloat() * 0.2f);
    }

    private static void play(Level level, BlockPos pos, SoundEvent event, float volume, float pitch) {
        level.playSound(null, pos, event, SoundSource.BLOCKS, volume, pitch);
    }
}
