package com.createelectroadditions.mixin;

import com.createelectroadditions.client.ClientCables;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// nozzle wires advance on the same tick pointer as the sub level poses, right after sable moved it
@Mixin(value = ClientSubLevelContainer.class, remap = false)
public abstract class ClientSubLevelContainerCableMixin {

    @Inject(method = "tick", at = @At("TAIL"))
    private void create_electro_additions$tickCables(CallbackInfo ci) {
        ClientCables.onSableTick(((ClientSubLevelContainer) (Object) this).getInterpolation().getTickPointer());
    }
}
