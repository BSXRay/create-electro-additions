package com.createelectroadditions.client;

import com.createelectroadditions.network.CableHoldPacket;

import com.createelectroadditions.cable.NozzleCables;
import com.createelectroadditions.grab.GrabTarget;
import com.createelectroadditions.grab.GrabbableActor;
import com.createelectroadditions.network.CableLinkPacket;
import com.createelectroadditions.network.GrabDragPacket;
import com.createelectroadditions.network.GrabStopPacket;
import com.createelectroadditions.network.GrabUndockPacket;
import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.mojang.blaze3d.platform.InputConstants;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.AxisAngle4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;

// right click with an empty hand grabs the nozzle, scroll changes the distance, tab + mouse rotates it
public final class GrabClientHandler {

    public static final KeyMapping ROTATE_MODE = new KeyMapping(
            "key.create_electro_additions.grab_rotate", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_TAB, "key.categories.create_electro_additions");

    private static final double ROTATE_SENSITIVITY = 0.35;
    private static final double SENSITIVITY_THAT_ZEROES_THE_TURN = -1.0 / 3.0;

    // the wire held in hand, if any, and how far in front of the eye the hand holds it
    @Nullable private static UUID heldCable;
    private static float holdRange;
    @Nullable private static UUID grabSub;
    @Nullable private static BlockPos grabLocalPos;
    private static float range;
    private static boolean rotating;
    private static boolean sawFree;
    private static final Quaterniond grabOrientation = new Quaterniond();
    private static float orientationYaw;

    private GrabClientHandler() {
    }

    public static boolean grabbing() {
        return grabSub != null;
    }

    @Nullable
    public static Vec3 grabAnchorWorld(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        // a held wire hangs where the hand holds it
        if (heldCable != null && mc.player != null) {
            return mc.player.getEyePosition(partialTick).add(mc.player.getViewVector(partialTick).scale(holdRange));
        }
        if (grabSub == null || grabLocalPos == null || mc.level == null) {
            return null;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (container == null || !(container.getSubLevel(grabSub) instanceof ClientSubLevel sub)) {
            return null;
        }
        Vector3d w = sub.renderPose(partialTick).transformPosition(
                new Vector3d(grabLocalPos.getX() + 0.5, grabLocalPos.getY() + 0.5, grabLocalPos.getZ() + 0.5));
        return new Vec3(w.x, w.y, w.z);
    }

    public static void onInteract(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || player.isSpectator()) {
            return;
        }
        // sneak with a wrench takes the block down, see IWrenchable.onSneakWrenched: nothing here gets in the way
        if (player.isShiftKeyDown() && player.getMainHandItem().getItem() instanceof com.simibubi.create.content.equipment.wrench.WrenchItem) {
            return;
        }
        if (grabbing()) {
            stopGrabbing();
            event.setCanceled(true);
            return;
        }
        if (heldCable != null) {
            // on a rope connector the wire is hung there, anywhere else the hand just lets go
            BlockPos connector = ropeConnector(mc);
            if (connector != null) {
                PacketDistributor.sendToServer(new com.createelectroadditions.network.CableMountPacket(heldCable, connector));
                heldCable = null;
                event.setSwingHand(true);
            } else {
                releaseCable();
            }
            event.setCanceled(true);
            return;
        }
        // sneak and click a locked plug: its ring comes up. unlocked, sneak pulls a coupled pair apart as ever
        if (mc.hitResult instanceof BlockHitResult ringHit && ringHit.getType() == HitResult.Type.BLOCK) {
            HoseNozzleBlockEntity plug = com.createelectroadditions.client.LockRingScreen.plugAt(ringHit.getBlockPos());
            if (plug != null && plug.isLocking() && plug.getBlockState().getValue(HoseNozzleBlock.POWERED)
                    && plug.isLocked() && player.isShiftKeyDown()) {
                LockRingScreen.open(ringHit.getBlockPos(), plug.isLocked());
                event.setCanceled(true);
                event.setSwingHand(true);
                return;
            }
        }
        // shift right click on a plug pulls two coupled plugs apart, the server ignores a plug that isn't coupled
        if (player.isShiftKeyDown() && mc.hitResult instanceof BlockHitResult shiftHit
                && shiftHit.getType() == HitResult.Type.BLOCK) {
            SubLevel shiftSub = Sable.HELPER.getContaining(mc.level, shiftHit.getBlockPos());
            if (shiftSub != null && shiftSub.getLevel().getBlockEntity(shiftHit.getBlockPos()) instanceof HoseNozzleBlockEntity) {
                PacketDistributor.sendToServer(new com.createelectroadditions.network.PlugUncouplePacket(
                        shiftSub.getUniqueId(), shiftHit.getBlockPos()));
                event.setCanceled(true);
                event.setSwingHand(true);
                return;
            }
        }
        if (NozzleCables.isLink(player.getMainHandItem()) && linkCable(mc, player)) {
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }
        // a dye colours the wire or hose aimed at, a named name tag names it
        if (decorates(player.getMainHandItem())) {
            CableClampTargeting.Pick aimed = CableClampTargeting.pick(mc, player);
            if (aimed != null && aimed.cable().id != null) {
                PacketDistributor.sendToServer(new com.createelectroadditions.network.CableDecoratePacket(
                        aimed.cable().id, aimed.index(), false));
                event.setCanceled(true);
                event.setSwingHand(true);
                return;
            }
        }
        if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) {
            return;
        }
        // sneaking with an empty hand takes the name tag looked at off its wire
        if (player.isShiftKeyDown()) {
            CableTags.Hovered tag = CableTags.hovered(mc);
            CableClampTargeting.Pick at = tag == null ? null : CableClampTargeting.pick(mc, player);
            if (at != null && at.cable().id != null) {
                PacketDistributor.sendToServer(new com.createelectroadditions.network.CableDecoratePacket(
                        at.cable().id, at.index(), true));
                event.setCanceled(true);
                event.setSwingHand(true);
                return;
            }
        }
        // the wire itself can be taken in hand too, to lift it or lay it somewhere else
        CableClampTargeting.Pick pick = CableClampTargeting.pick(mc, player);
        if (pick != null && pick.cable().id != null) {
            heldCable = pick.cable().id;
            holdRange = Mth.clamp(pick.distance(), NozzleCables.MIN_HOLD_RANGE, NozzleCables.MAX_HOLD_RANGE);
            PacketDistributor.sendToServer(new CableHoldPacket(heldCable, CableHoldPacket.GRAB, pick.index(), holdRange));
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }
        // a wire hung on a rope connector is taken off it into the hand
        if (takeFromConnector(mc, player)) {
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos hitPos = hit.getBlockPos();
        SubLevel sub = Sable.HELPER.getContaining(mc.level, hitPos);
        if (sub == null || !(sub.getLevel().getBlockEntity(hitPos) instanceof GrabbableActor)) {
            return;
        }
        Vector3d grabCenterWorld = sub.logicalPose().transformPosition(
                new Vector3d(hitPos.getX() + 0.5, hitPos.getY() + 0.5, hitPos.getZ() + 0.5), new Vector3d());
        double reach = player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE).getValue();
        double dist = player.getEyePosition()
                .distanceTo(new Vec3(grabCenterWorld.x, grabCenterWorld.y, grabCenterWorld.z));
        grabSub = sub.getUniqueId();
        grabLocalPos = hitPos;
        range = clampRange((float) Math.min(dist, Math.min(GrabTarget.MAX_GRAB_DISTANCE, reach)));
        rotating = false;
        sawFree = false;
        grabOrientation.set(sub.logicalPose().orientation());
        orientationYaw = player.getYRot();
        // a docked nozzle is powered, grabbing it pulls it out of the socket first
        if (isPowered(sub, hitPos)) {
            PacketDistributor.sendToServer(new GrabUndockPacket(grabSub, grabLocalPos, range));
        } else {
            sendUpdate();
        }
        event.setCanceled(true);
    }

    private static boolean decorates(net.minecraft.world.item.ItemStack stack) {
        return stack.getItem() instanceof net.minecraft.world.item.DyeItem
                || stack.is(net.minecraft.world.item.Items.NAME_TAG)
                && stack.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
    }

    // the rope connector the player looks at, if any
    @Nullable
    private static BlockPos ropeConnector(Minecraft mc) {
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        return NozzleCables.isRopeConnector(mc.level.getBlockState(hit.getBlockPos())) ? hit.getBlockPos() : null;
    }

    private static boolean takeFromConnector(Minecraft mc, LocalPlayer player) {
        BlockPos pos = ropeConnector(mc);
        if (pos == null) {
            return false;
        }
        Vector3d at = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        SubLevel sub = Sable.HELPER.getContaining(mc.level, pos);
        if (sub != null) {
            sub.logicalPose().transformPosition(at);
        }
        ClientCables.Cable best = null;
        int bestIndex = -1;
        double bestDist = HUNG_REACH * HUNG_REACH;
        for (ClientCables.Cable cable : ClientCables.all()) {
            if (cable.id == null) {
                continue;
            }
            for (int i = 1; i + 1 < cable.points.size(); i++) {
                double d = cable.points.get(i).latest().distanceSquared(at);
                if (d < bestDist) {
                    bestDist = d;
                    best = cable;
                    bestIndex = i;
                }
            }
        }
        if (best == null) {
            return false;
        }
        heldCable = best.id;
        holdRange = Mth.clamp((float) player.getEyePosition().distanceTo(new Vec3(at.x, at.y, at.z)),
                NozzleCables.MIN_HOLD_RANGE, NozzleCables.MAX_HOLD_RANGE);
        PacketDistributor.sendToServer(new CableHoldPacket(heldCable, CableHoldPacket.GRAB, bestIndex, holdRange));
        return true;
    }

    // how close to a rope connector's middle a wire counts as hung on it
    private static final double HUNG_REACH = 0.6;

    // heavily insulated wire on a nozzle starts or finishes a wire between two nozzles
    private static boolean linkCable(Minecraft mc, LocalPlayer player) {
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        BlockPos hitPos = hit.getBlockPos();
        SubLevel sub = Sable.HELPER.getContaining(mc.level, hitPos);
        if (sub == null || !(sub.getLevel().getBlockEntity(hitPos) instanceof HoseNozzleBlockEntity)) {
            return false;
        }
        PacketDistributor.sendToServer(new CableLinkPacket(sub.getUniqueId(), hitPos));
        return true;
    }

    private static boolean isPowered(SubLevel sub, BlockPos pos) {
        BlockState state = sub.getLevel().getBlockState(pos);
        return state.hasProperty(HoseNozzleBlock.POWERED) && state.getValue(HoseNozzleBlock.POWERED);
    }

    public static void tick() {
        showCableLength();
        if (heldCable != null && ClientCables.all().stream().noneMatch(c -> heldCable.equals(c.id))) {
            heldCable = null;
        }
        if (!grabbing()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            reset();
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (container == null || container.getSubLevel(grabSub) == null) {
            stopGrabbing();
            return;
        }
        // once the nozzle has been free and docks again, the grab ends
        SubLevel sub = container.getSubLevel(grabSub);
        boolean captured = grabLocalPos != null && isPowered(sub, grabLocalPos);
        if (!captured) {
            sawFree = true;
        } else if (sawFree) {
            reset();
        }
    }

    // above the hotbar while a wire or one of its plugs is in hand: how much of it is out, against the longest it gets
    private static void showCableLength() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || (heldCable == null && !grabbing())) {
            return;
        }
        ClientCables.Cable cable = null;
        for (ClientCables.Cable c : ClientCables.all()) {
            boolean match = heldCable != null ? heldCable.equals(c.id)
                    : grabLocalPos != null && ((java.util.Objects.equals(grabSub, c.subA) && grabLocalPos.equals(c.posA))
                            || (java.util.Objects.equals(grabSub, c.subB) && grabLocalPos.equals(c.posB)));
            if (match) {
                cable = c;
                break;
            }
        }
        if (cable == null || cable.points.size() < 2) {
            return;
        }
        double length = 0.0;
        for (int i = 0; i + 1 < cable.points.size(); i++) {
            length += cable.points.get(i).position.distance(cable.points.get(i + 1).position);
        }
        HoseNozzleBlockEntity end = LockRingScreen.plugAt(cable.posA);
        boolean fluid = end != null && end.isFluid();
        double max = fluid ? com.createelectroadditions.ModConfig.hoseMaxLength() : com.createelectroadditions.ModConfig.cableMaxLength();
        double share = length / max;
        net.minecraft.ChatFormatting color = share < 0.75 ? net.minecraft.ChatFormatting.GREEN
                : share < 0.95 ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.RED;
        net.minecraft.network.chat.MutableComponent text = net.minecraft.network.chat.Component.translatable(
                fluid ? "create_electro_additions.hose.length" : cable.lights() ? "create_electro_additions.lights.length" : "create_electro_additions.cable.length",
                String.format(java.util.Locale.ROOT, "%.1f", Math.min(length, max)), String.format(java.util.Locale.ROOT, "%.0f", max))
                .withStyle(color);
        // a wire also shows its resistance: the heavily insulated wire's per metre, over its length
        if (!fluid) {
            double ohms = com.george_vi.electroenergetics.CEEWireTypes.HEAVILY_INSULATED.get().getResistance() * length;
            String value = ohms < 1.0 ? String.format(java.util.Locale.ROOT, "%.0f m\u03a9", ohms * 1000.0)
                    : String.format(java.util.Locale.ROOT, "%.2f \u03a9", ohms);
            text.append(net.minecraft.network.chat.Component.literal("  |  ").withStyle(net.minecraft.ChatFormatting.DARK_GRAY))
                    .append(net.minecraft.network.chat.Component.translatable("create_electro_additions.cable.resistance", value)
                            .withStyle(net.minecraft.ChatFormatting.AQUA));
        }
        mc.player.displayClientMessage(text, true);
    }

    public static boolean onScroll(double deltaY) {
        if (heldCable != null) {
            holdRange = Mth.clamp((float) (holdRange + deltaY), NozzleCables.MIN_HOLD_RANGE, NozzleCables.MAX_HOLD_RANGE);
            PacketDistributor.sendToServer(new CableHoldPacket(heldCable, CableHoldPacket.MOVE, 0, holdRange));
            return true;
        }
        if (!grabbing()) {
            return false;
        }
        range = clampRange((float) (range + deltaY));
        sendUpdate();
        return true;
    }

    public static void onCalculateTurn(CalculatePlayerTurnEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        double sensitivity = event.getMouseSensitivity() * 0.6 + 0.2;
        double cubed = sensitivity * sensitivity * sensitivity;
        boolean scoped = !event.getCinematicCameraEnabled()
                && mc.options.getCameraType().isFirstPerson() && player.isScoping();
        double scale = scoped ? cubed : cubed * 8.0;
        int invertY = mc.options.invertYMouse().get() ? -1 : 1;
        double yaw = mc.mouseHandler.getXVelocity() * scale;
        double pitch = mc.mouseHandler.getYVelocity() * scale * invertY;
        if (!onMouseTurn(yaw, pitch)) {
            return;
        }
        event.setMouseSensitivity(SENSITIVITY_THAT_ZEROES_THE_TURN);
        event.setCinematicCameraEnabled(false);
    }

    private static boolean onMouseTurn(double yaw, double pitch) {
        if (!grabbing()) {
            return false;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return false;
        }
        if (!ROTATE_MODE.isDown()) {
            if (rotating) {
                rotating = false;
                sendUpdate();
            }
            return false;
        }
        Vec3 axis = player.calculateViewVector(0.0f, player.getYRot() - 90.0f);
        grabOrientation.rotateLocalY(Math.toRadians(yaw) * ROTATE_SENSITIVITY);
        grabOrientation.premul(new Quaterniond(
                new AxisAngle4d(Math.toRadians(-pitch) * ROTATE_SENSITIVITY, axis.x, axis.y, axis.z)));
        rotating = true;
        sendUpdate();
        return true;
    }

    private static void followCamera() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        grabOrientation.premul(new Quaterniond().rotationY(-Math.toRadians(player.getYRot() - orientationYaw)));
        orientationYaw = player.getYRot();
    }

    private static void sendUpdate() {
        followCamera();
        if (grabSub != null && grabLocalPos != null) {
            PacketDistributor.sendToServer(
                    new GrabDragPacket(grabSub, grabLocalPos, range, rotating, new Quaterniond(grabOrientation)));
        }
    }

    public static boolean holdingCable() {
        return heldCable != null;
    }

    private static void releaseCable() {
        if (heldCable != null) {
            PacketDistributor.sendToServer(new CableHoldPacket(heldCable, CableHoldPacket.RELEASE, 0, holdRange));
        }
        heldCable = null;
    }

    static void stopGrabbing() {
        if (grabSub != null && grabLocalPos != null) {
            PacketDistributor.sendToServer(new GrabStopPacket(grabSub, grabLocalPos));
        }
        reset();
    }

    public static void reset() {
        grabSub = null;
        grabLocalPos = null;
        rotating = false;
        sawFree = false;
    }

    private static float clampRange(float r) {
        return Mth.clamp(r, GrabTarget.MIN_GRAB_DISTANCE, GrabTarget.MAX_GRAB_DISTANCE);
    }
}
