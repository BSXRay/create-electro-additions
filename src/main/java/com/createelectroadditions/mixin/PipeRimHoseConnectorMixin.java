package com.createelectroadditions.mixin;

import com.createelectroadditions.socket.NozzleSocketBlock;
import com.simibubi.create.content.fluids.FluidTransportBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// a pipe or pump next to a hose connector gets no drain flange: the flange would stick out through the connector,
// the pipe just runs up to it
@Mixin(value = FluidTransportBehaviour.class, remap = false)
public abstract class PipeRimHoseConnectorMixin {
    @Inject(method = "getRenderedRimAttachment", at = @At("HEAD"), cancellable = true)
    private void createElectroAdditions$noFlangeIntoConnector(BlockAndTintGetter world, BlockPos pos, BlockState state,
                                                              Direction direction,
                                                              CallbackInfoReturnable<FluidTransportBehaviour.AttachmentTypes> cir) {
        BlockState next = world.getBlockState(pos.relative(direction));
        if (next.getBlock() instanceof NozzleSocketBlock socket && socket.kind().fluid()) {
            cir.setReturnValue(FluidTransportBehaviour.AttachmentTypes.NONE);
        }
    }
}
