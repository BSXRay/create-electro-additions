package com.createelectroadditions.mixin.dev;

import com.tterrag.registrate.AbstractRegistrate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// development only: registrate refuses to start in a dev environment when another mod leaves register callbacks
// unused, which power grid does. a real game never runs this check, so the test client mustn't either.
@Mixin(value = AbstractRegistrate.class, remap = false)
public class RegistrateDevCheckMixin {

    @Inject(method = "isDevEnvironment", at = @At("HEAD"), cancellable = true)
    private static void createElectroAdditions$likeProduction(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(false);
    }
}
