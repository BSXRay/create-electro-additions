package com.createelectroadditions.grow;

import com.george_vi.electroenergetics.content.bulb.BulbBlockEntity;
import net.createmod.catnip.animation.LerpedFloat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

// the bulb's own entity, with the glow the renderer eases toward kept where this mod can read it
public class GrowBulbBlockEntity extends BulbBlockEntity {

    final LerpedFloat glow = LerpedFloat.linear();

    public GrowBulbBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    public void tick() {
        super.tick();
        glow.tickChaser();
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        glow.chase(tag.getFloat("Light"), 0.5, LerpedFloat.Chaser.EXP);
    }
}
