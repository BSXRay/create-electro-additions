package com.createelectroadditions.mixin;

import com.createelectroadditions.client.GrabHandRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// the empty hand reaches toward the grabbed nozzle
@Mixin(ItemInHandRenderer.class)
public abstract class GrabHandPoseMixin {

    @Inject(method = "renderPlayerArm", at = @At("HEAD"))
    private void create_electro_additions$reachForGrab(PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                                                       float equippedProgress, float swingProgress, HumanoidArm side,
                                                       CallbackInfo ci) {
        GrabHandRenderer.apply(poseStack, side, equippedProgress);
    }
}
