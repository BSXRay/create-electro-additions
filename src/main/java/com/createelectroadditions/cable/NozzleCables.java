package com.createelectroadditions.cable;

import com.createelectroadditions.ModConfig;
import com.createelectroadditions.network.CablePointsPacket;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import dev.ryanhcode.sable.api.physics.callback.BlockSubLevelCollisionCallback;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.api.sublevel.SubLevelTrackingPlugin;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

// server side of the wires between hose nozzles: linking, the self adjusting length, breaking and client sync
public final class NozzleCables {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    public static final ResourceLocation WIRE_ITEM = ResourceLocation.fromNamespaceAndPath("electroenergetics", "heavily_insulated_wire");

    // rest length = straight distance * SLACK + EXTRA, so the wire always hangs a little but never piles up
    private static final double SLACK = 1.15;
    private static final double EXTRA = 0.6;
    private static final double MIN_LENGTH = 1.5;
    // longest a wire or hose pays out, from the config
    public static double maxLength(boolean fluid) {
        return fluid ? ModConfig.hoseMaxLength() : ModConfig.cableMaxLength();
    }
    // per tick, the wire pays out fast when the nozzles part and reels back in slowly when they come together
    private static final double GROW_PER_TICK = 0.5;
    private static final double SHRINK_PER_TICK = 0.08;
    // stretched past this share of its rest length the wire pays out, past HOLD_STRETCH it stops reeling in
    private static final double PAY_OUT_STRETCH = 1.04;
    private static final double PAY_OUT_EXTRA = 0.3;
    private static final double HOLD_STRETCH = 1.02;
    // a plug moved this much closer or farther ends the hand laid length
    private static final double LAID_TOLERANCE = 1.0;
    // past this share of its longest length the wire is stretched too far and tears
    private static final double TEAR_RATIO = 2.0;
    private static final int TEAR_TICKS = 40;
    // over its longest length by this much, a plug that isn't locked is pulled out of its socket
    private static final double SLIP_EXCESS = 0.25;
    // a full resend now and then catches players who joined while a wire lay still
    private static final int RESYNC_TICKS = 40;
    private static final double SYNC_THRESHOLD_SQR = 0.00625 * 0.00625;
    private static final int SHOCK_TICKS = 10;
    private static final int CONTACT_TICKS = 5;
    private static final int ROUTE_TICKS = 5;
    // stuck for this many checks in a row before the wire is laid again, then not again for a while
    private static final int STUCK_CHECKS = 4;
    private static final long UNSTICK_COOLDOWN = 100;
    // a nozzle that moved less than this since the last check counts as resting
    private static final double REST_MOVE = 0.05;
    // electro energetics breaks a wire once it passes its max temperature, so only then is a lost wire burned
    private static final float BURN_HEAT = 0.95f;
    private static final double PASS_REACH = 0.6;

    private record Pending(ResourceKey<Level> dimension, UUID sub, BlockPos pos) {}

    private static final Map<ServerLevel, Map<UUID, NozzleCableRope>> ROPES = new WeakHashMap<>();
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    private static final Map<UUID, Integer> TEAR_COUNTERS = new HashMap<>();
    private static final Map<UUID, List<Vector3d>> LAST_SENT = new HashMap<>();
    // the point list the last packet was made from, or last found close enough to it
    private static final Map<UUID, List<Vector3d>> LAST_SOURCE = new HashMap<>();
    private static final Map<UUID, Float> LAST_HEAT = new HashMap<>();
    private static final Map<UUID, Boolean> LAST_LIT = new HashMap<>();

    private NozzleCables() {
    }

    public static boolean isWire(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(WIRE_ITEM);
    }

    public static boolean isHose(ItemStack stack) {
        return stack.is(com.createelectroadditions.ModRegistry.FLUID_HOSE.get());
    }

    // either a wire or a fluid hose, what links two plugs
    public static boolean isLights(ItemStack stack) {
        return stack.is(com.createelectroadditions.ModRegistry.STRING_LIGHTS.get());
    }

    // what an electric wire goes on plugs with: the wire, or string lights
    public static boolean isCableItem(ItemStack stack) {
        return isWire(stack) || isLights(stack);
    }

    public static boolean isLink(ItemStack stack) {
        return isCableItem(stack) || isHose(stack);
    }

    private static ItemStack linkItem(NozzleCable cable) {
        if (cable.lights) {
            return new ItemStack(com.createelectroadditions.ModRegistry.STRING_LIGHTS.get());
        }
        return linkItem(cable.fluid);
    }

    private static ItemStack linkItem(boolean fluid) {
        return fluid ? new ItemStack(com.createelectroadditions.ModRegistry.FLUID_HOSE.get())
                : new ItemStack(BuiltInRegistries.ITEM.get(WIRE_ITEM));
    }

    private static boolean isFluidNozzle(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof com.createelectroadditions.nozzle.HoseNozzleBlockEntity nozzle && nozzle.isFluid();
    }

    private static Map<UUID, NozzleCableRope> ropes(ServerLevel level) {
        return ROPES.computeIfAbsent(level, l -> new HashMap<>());
    }

    @Nullable
    public static ServerSubLevel subLevel(ServerLevel level, UUID id) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return null;
        }
        return container.getSubLevel(id) instanceof ServerSubLevel sub && !sub.isRemoved() ? sub : null;
    }

    @Nullable
    public static Vector3d anchorWorld(ServerLevel level, UUID subId, BlockPos pos) {
        ServerSubLevel sub = subLevel(level, subId);
        if (sub == null) {
            return null;
        }
        return sub.logicalPose().transformPosition(NozzleCableRope.localAnchor(pos), new Vector3d());
    }

    // where the wire leaves a plug: straight out of its top, the plug's underside is what goes into a socket
    private static boolean docked(ServerLevel level, net.minecraft.core.BlockPos pos) {
        return pos != null && level.getBlockEntity(pos) instanceof com.createelectroadditions.nozzle.HoseNozzleBlockEntity nozzle
                && nozzle.isDocked();
    }

    // a plug in a socket keeps its stiff stretch, but it follows the plug's lean and curls further down the same way,
    // so the wire leaves the socket in a bend instead of sticking straight out or off to the side. no lift there, the
    // socket holds the plug off the ground anyway
    static Vector3d outlet(ServerLevel level, UUID subId, Vector3d anchor, Vector3d toward, boolean docked) {
        ServerSubLevel sub = subLevel(level, subId);
        if (sub == null) {
            return new Vector3d(anchor);
        }
        Vector3d dir = sub.logicalPose().orientation().transform(new Vector3d(0.0, 1.0, 0.0));
        // a plug lying on its side lets its wire out straight behind it, no rise. only a plug with its outlet pointing
        // down into the ground sends the wire out level instead, the way the plug leans, or toward the other end
        if (!docked && dir.y < OUTLET_DOWN) {
            Vector3d flat = new Vector3d(dir.x, 0.0, dir.z);
            if (flat.length() < 0.3) {
                flat.set(toward.x - anchor.x, 0.0, toward.z - anchor.z);
            }
            if (flat.length() < 1.0e-6) {
                flat.set(1.0, 0.0, 0.0);
            }
            flat.normalize();
            dir.set(flat.x, 0.0, flat.z);
        }
        Vector3d tip;
        if (docked) {
            Vector3d bent = new Vector3d(dir).add(0.0, -DOCKED_OUTLET_CURL, 0.0);
            bent = bent.lengthSquared() < 1.0e-9 ? new Vector3d(dir) : bent.normalize();
            tip = new Vector3d(dir).mul(DOCKED_OUTLET_LENGTH).add(anchor).add(bent.mul(DOCKED_OUTLET_LENGTH));
        } else {
            tip = dir.mul(OUTLET_LENGTH).add(anchor);
        }
        CableUnstick.pushOut(level, tip);
        return tip;
    }

    private static boolean isNozzle(ServerLevel level, UUID subId, BlockPos pos) {
        return subLevel(level, subId) != null && level.getBlockEntity(pos) instanceof HoseNozzleBlockEntity;
    }

    static double polylineLength(List<Vector3d> points) {
        double length = 0.0;
        for (int i = 0; i < points.size() - 1; i++) {
            length += points.get(i).distance(points.get(i + 1));
        }
        return length;
    }

    private static double targetLength(double distance, boolean fluid) {
        return Math.max(MIN_LENGTH, Math.min(maxLength(fluid), distance * SLACK + EXTRA));
    }

    // --- linking ---

    public static void click(ServerPlayer player, UUID subId, BlockPos pos) {
        if (!(player.level() instanceof ServerLevel level) || !isNozzle(level, subId, pos)) {
            return;
        }
        NozzleCableSavedData data = NozzleCableSavedData.get(level);
        // sneaking on a nozzle that already carries a wire takes the wire off again
        if (player.isShiftKeyDown()) {
            for (NozzleCable cable : List.copyOf(data.all())) {
                if (cable.touches(subId, pos)) {
                    remove(level, cable, null);
                    giveWire(player, cable);
                    player.displayClientMessage(Component.translatable("create_electro_additions.cable.removed"), true);
                    return;
                }
            }
            PENDING.remove(player.getUUID());
            return;
        }
        // a wire only goes on plugs, a fluid hose only on fluid plugs
        boolean fluid = isFluidNozzle(level, pos);
        if (fluid ? !isHose(player.getMainHandItem()) : !isCableItem(player.getMainHandItem())) {
            player.displayClientMessage(Component.translatable(fluid
                    ? "create_electro_additions.hose.needs_hose" : "create_electro_additions.hose.needs_wire"), true);
            return;
        }
        for (NozzleCable cable : data.all()) {
            if (cable.touches(subId, pos)) {
                player.displayClientMessage(Component.translatable("create_electro_additions.cable.occupied"), true);
                return;
            }
        }
        ResourceKey<Level> dim = level.dimension();
        Pending first = PENDING.get(player.getUUID());
        if (first == null || !first.dimension().equals(dim) || !isNozzle(level, first.sub(), first.pos())) {
            PENDING.put(player.getUUID(), new Pending(dim, subId, pos.immutable()));
            player.displayClientMessage(Component.translatable("create_electro_additions.cable.first"), true);
            return;
        }
        if (isFluidNozzle(level, first.pos()) != fluid) {
            player.displayClientMessage(Component.translatable("create_electro_additions.hose.mismatch"), true);
            return;
        }
        if (first.sub().equals(subId) && first.pos().equals(pos)) {
            PENDING.remove(player.getUUID());
            player.displayClientMessage(Component.translatable("create_electro_additions.cable.cancelled"), true);
            return;
        }
        Vector3d a = anchorWorld(level, first.sub(), first.pos());
        Vector3d b = anchorWorld(level, subId, pos);
        if (a == null || b == null) {
            PENDING.remove(player.getUUID());
            return;
        }
        if (a.distance(b) > maxLength(fluid)) {
            player.displayClientMessage(Component.translatable("create_electro_additions.cable.too_far"), true);
            return;
        }
        PENDING.remove(player.getUUID());
        ItemStack held = player.getMainHandItem();
        boolean lights = !fluid && isLights(held);
        if (!player.getAbilities().instabuild) {
            if (fluid ? !isHose(held) : !isCableItem(held)) {
                return;
            }
            held.shrink(1);
        }
        NozzleCable cable = new NozzleCable(UUID.randomUUID(), first.sub(), first.pos(), subId, pos,
                targetLength(a.distance(b), fluid));
        cable.fluid = fluid;
        cable.lights = lights;
        data.add(cable);
        // wired onto a plug that is already live: the first current arcs at both ends
        for (BlockPos end : new BlockPos[]{first.pos(), pos}) {
            if (!fluid && level.getBlockEntity(end) instanceof com.createelectroadditions.nozzle.HoseNozzleBlockEntity plug) {
                plug.watchForArc();
            }
        }
        level.playSound(null, b.x, b.y, b.z, SoundEvents.LEASH_KNOT_PLACE, SoundSource.BLOCKS, 1.0f, 1.0f);
        player.displayClientMessage(Component.translatable("create_electro_additions.cable.linked"), true);
    }

    private static void giveWire(ServerPlayer player, NozzleCable cable) {
        if (player.getAbilities().instabuild) {
            return;
        }
        ItemStack stack = linkItem(cable);
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    // --- removal ---

    // drop: where the wire item falls, null when it goes back to a player instead
    private static void remove(ServerLevel level, NozzleCable cable, @Nullable Vector3d drop) {
        NozzleCableSavedData.get(level).remove(cable.id);
        holds(level).remove(cable.id);
        drags(level).remove(cable.id);
        NozzleCableRope rope = ropes(level).remove(cable.id);
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.get(level);
        if (rope != null && rope.isActive() && system != null) {
            system.removeObject(rope);
        }
        TEAR_COUNTERS.remove(cable.id);
        LAST_SENT.remove(cable.id);
        LAST_SOURCE.remove(cable.id);
        LAST_HEAT.remove(cable.id);
        LAST_LIT.remove(cable.id);
        StringLights.removed(level, cable);
        CableElectrics.disconnect(level, cable);
        PlugLoad.forget(cable);
        LAST_HAND.remove(cable.id);
        PacketDistributor.sendToPlayersInDimension(level, CablePointsPacket.removal(cable.id));
        if (drop != null) {
            ItemEntity item = new ItemEntity(level, drop.x, drop.y, drop.z, linkItem(cable));
            item.setDefaultPickUpDelay();
            level.addFreshEntity(item);
        }
    }

    @Nullable
    private static Vector3d middle(ServerLevel level, NozzleCable cable) {
        CableDrag drag = drags(level).get(cable.id);
        if (drag != null && !drag.current.isEmpty()) {
            return new Vector3d(drag.current.get(drag.current.size() / 2));
        }
        NozzleCableRope rope = ropes(level).get(cable.id);
        if (rope != null && !rope.getPoints().isEmpty()) {
            return new Vector3d(rope.getPoints().get(rope.getPoints().size() / 2));
        }
        Vector3d a = anchorWorld(level, cable.subA, cable.posA);
        return a != null ? a : anchorWorld(level, cable.subB, cable.posB);
    }

    // a nozzle block went away in its plot, the wire on it falls off
    public static void onNozzleRemoved(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        for (NozzleCable cable : List.copyOf(NozzleCableSavedData.get(serverLevel).all())) {
            if (cable.posA.equals(pos) || cable.posB.equals(pos)) {
                remove(serverLevel, cable, middle(serverLevel, cable));
            }
        }
    }

    // a nozzle body deleted for good (not just unloaded) also drops its wire
    public static SubLevelObserver observer(ServerLevel level) {
        return new SubLevelObserver() {
            @Override
            public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
                if (reason != SubLevelRemovalReason.REMOVED) {
                    return;
                }
                UUID id = subLevel.getUniqueId();
                for (NozzleCable cable : List.copyOf(NozzleCableSavedData.get(level).all())) {
                    if (cable.touches(id)) {
                        remove(level, cable, middle(level, cable));
                    }
                }
            }
        };
    }

    // --- ticking ---

    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        for (ServerLevel level : server.getAllLevels()) {
            long t = com.createelectroadditions.perf.Perf.SERVER.start();
            com.createelectroadditions.dock.DeviceDock.tick(level);
            com.createelectroadditions.perf.Perf.SERVER.end("device dock", t);
            t = com.createelectroadditions.perf.Perf.SERVER.start();
            com.createelectroadditions.dock.PlugCoupling.tick(level);
            com.createelectroadditions.perf.Perf.SERVER.end("plug coupling", t);
            t = com.createelectroadditions.perf.Perf.SERVER.start();
            com.createelectroadditions.compat.powergrid.PowerGridCompat.tick(level);
            com.createelectroadditions.perf.Perf.SERVER.end("power grid compat", t);
            long start = System.nanoTime();
            tickLevel(level);
            com.createelectroadditions.perf.Perf.SERVER.end("cables", start);
        }
        com.createelectroadditions.perf.Perf.SERVER.period();
    }

    // temporary: how long the wires take each tick, logged now and then
    private static long perfNanos;
    private static long perfMax;
    private static int perfTicks;

    private static void perf(ServerLevel level, long nanos) {
        if (NozzleCableSavedData.get(level).all().isEmpty()) {
            return;
        }
        perfNanos += nanos;
        perfMax = Math.max(perfMax, nanos);
        if (++perfTicks >= 200) {
            LOGGER.info("[cable perf] {} wires: {} us a tick on average, {} us at most", NozzleCableSavedData.get(level).all().size(),
                    perfNanos / perfTicks / 1000, perfMax / 1000);
            perfNanos = 0;
            perfMax = 0;
            perfTicks = 0;
        }
    }

    private static void tickLevel(ServerLevel level) {
        NozzleCableSavedData data = NozzleCableSavedData.get(level);
        long lightsStart = com.createelectroadditions.perf.Perf.SERVER.start();
        StringLights.tick(level, data);
        com.createelectroadditions.perf.Perf.SERVER.end("string lights", lightsStart);
        Map<UUID, NozzleCableRope> ropes = ropes(level);
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.get(level);
        if (system == null) {
            return;
        }
        boolean shockTick = level.getGameTime() % SHOCK_TICKS == 0;
        if (level.getGameTime() % CONTACT_TICKS == 0) {
            CableElectrics.updateContacts(level);
        }
        for (NozzleCable cable : List.copyOf(data.all())) {
            // the sable bodies around a wire are looked up for that wire only, see CableUnstick.near
            CableUnstick.near(level, null, null, null);
            Vector3d a = anchorWorld(level, cable.subA, cable.posA);
            Vector3d b = anchorWorld(level, cable.subB, cable.posB);
            NozzleCableRope rope = ropes.get(cable.id);
            if (a == null || b == null) {
                // a nozzle is unloaded, the wire waits for it
                releaseHold(level, cable.id);
                CableDrag waiting = drags(level).remove(cable.id);
                if (waiting != null) {
                    cable.shape = new ArrayList<>(waiting.current);
                    data.setDirty();
                }
                cable.prevA = null;
                cable.prevB = null;
                rope = ropes.get(cable.id);
                if (rope != null && rope.isActive()) {
                    system.removeObject(rope);
                }
                continue;
            }
            if (!(level.getBlockEntity(cable.posA) instanceof HoseNozzleBlockEntity)
                    || !(level.getBlockEntity(cable.posB) instanceof HoseNozzleBlockEntity)) {
                remove(level, cable, middle(level, cable));
                continue;
            }
            // measured against where a plug was when it last counted as moved, so a plug trembling in place never
            // keeps its wire awake, while a slow push still adds up
            boolean movedA = cable.prevA == null || cable.prevA.distance(a) > DRAG_MOVE;
            boolean movedB = cable.prevB == null || cable.prevB.distance(b) > DRAG_MOVE;
            if (movedA) {
                cable.prevA = new Vector3d(a);
            }
            if (movedB) {
                cable.prevB = new Vector3d(b);
            }
            // the wire runs on its own node physics, see CableDrag
            CableDrag drag = drags(level).get(cable.id);
            if (drag == null) {
                List<Vector3d> start = new ArrayList<>();
                List<Vector3d> from = rope != null && rope.isActive() ? rope.getPoints() : NozzleCableRope.build(level, cable, a, b).getPoints();
                for (Vector3d p : from) {
                    start.add(new Vector3d(p));
                }
                if (rope != null) {
                    if (rope.isActive()) {
                        system.removeObject(rope);
                    }
                    ropes.remove(cable.id);
                }
                start.get(0).set(a);
                start.get(start.size() - 1).set(b);
                drag = new CableDrag(start, cable.length);
                drags(level).put(cable.id, drag);
            }
            tickDrag(level, data, cable, drag, a, b, movedA, movedB, shockTick);
        }
        sendDebug(level, data);
        CableUnstick.near(level, null, null, null);
        // ropes of cables that no longer exist
        ropes.keySet().removeIf(id -> {
            for (NozzleCable cable : data.all()) {
                if (cable.id.equals(id)) {
                    return false;
                }
            }
            releaseHold(level, id);
            drags(level).remove(id);
            NozzleCableRope stale = ropes.get(id);
            if (stale.isActive()) {
                system.removeObject(stale);
            }
            return true;
        });
    }

    // the two conductors live in electro energetics. the stored length must never trail the real span,
    // or electro energetics tears the wire for being overstretched
    private static void electrics(ServerLevel level, NozzleCableSavedData data, NozzleCable cable,
                                  List<Vector3d> points, double wireLength, boolean shockTick) {
        // a fluid hose has no conductors
        if (cable.fluid) {
            cable.heat = 0f;
            return;
        }
        if (!CableElectrics.isConnected(level, cable)) {
            // gone while it was about to burn through: electro energetics burned it, the wire is lost
            if (cable.electrified && cable.heat >= BURN_HEAT) {
                CableElectrics.burnEffects(level, points);
                remove(level, cable, null);
                return;
            }
            // never connected yet, or dropped for another reason: (re)connect quietly
            CableElectrics.connect(level, cable, wireLength);
            if (!cable.electrified && CableElectrics.isConnected(level, cable)) {
                cable.electrified = true;
                data.setDirty();
            }
        } else {
            CableElectrics.updateLength(level, cable, wireLength);
        }
        cable.heat = CableElectrics.heat(level, cable);
        if (shockTick) {
            CableElectrics.shock(level, cable, points);
        }
    }

    // --- holding the wire ---

    // a player holding the wire takes one node of it in hand: that node goes where the hand is, the physics keeps
    // running on the rest, so the wire hangs off the hand and drags over the ground like a real one
    private static final class Hold {
        final UUID player;
        final Vector3d hand;
        float range;

        Hold(UUID player, Vector3d hand, float range) {
            this.player = player;
            this.hand = hand;
            this.range = range;
        }
    }

    private static final Map<ServerLevel, Map<UUID, Hold>> HOLDS = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, CableDrag>> DRAGS = new WeakHashMap<>();
    // a plug moving more than this in a tick wakes the wire
    private static final double DRAG_MOVE = 0.05;
    // the wire goes to sleep once nothing moved more than this for SETTLE_TICKS
    private static final double SETTLED_MOVE = 0.01;
    private static final int SETTLE_TICKS = 10;
    private static final int SUPPORT_CHECK_TICKS = 20;
    private static final int FORCE_SLEEP_TICKS = 200;
    private static final int BODY_CHECK_TICKS = 5;
    // how far around a wire sable bodies are looked for
    private static final double BODY_REACH = 1.5;

    private static AABB around(List<Vector3d> points, Vector3d a, Vector3d b) {
        double minX = Math.min(a.x, b.x), minY = Math.min(a.y, b.y), minZ = Math.min(a.z, b.z);
        double maxX = Math.max(a.x, b.x), maxY = Math.max(a.y, b.y), maxZ = Math.max(a.z, b.z);
        for (Vector3d p : points) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            minZ = Math.min(minZ, p.z);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
            maxZ = Math.max(maxZ, p.z);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(BODY_REACH);
    }
    public static final float MIN_HOLD_RANGE = 1.0f;
    public static final float MAX_HOLD_RANGE = 6.0f;
    // share of the way to the aim the hand moves each tick, and at most this far
    private static final double HAND_FOLLOW = 0.35;
    private static final double HAND_MAX_STEP = 0.6;
    // the wire can't be taken in hand this close to a plug, there the plug itself is grabbed
    public static final double NO_GRAB_NEAR_PLUG = 1.5;
    // the wire runs this far straight out of a plug before it bends
    private static final double OUTLET_LENGTH = 0.2;
    // a loose plug whose outlet points further down than this lets its wire out level
    private static final double OUTLET_DOWN = -0.5;
    // straight out of the plug, then as far again bent down by this much
    private static final double DOCKED_OUTLET_LENGTH = 0.2;
    private static final double DOCKED_OUTLET_CURL = 0.7;

    private static Map<UUID, CableDrag> drags(ServerLevel level) {
        return DRAGS.computeIfAbsent(level, l -> new HashMap<>());
    }

    private static Map<UUID, Hold> holds(ServerLevel level) {
        return HOLDS.computeIfAbsent(level, l -> new HashMap<>());
    }

    // the wire's physics, for the debug view
    @Nullable
    static CableDrag drag(ServerLevel level, UUID id) {
        return drags(level).get(id);
    }

    @Nullable
    private static NozzleCable cable(ServerLevel level, UUID id) {
        for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
            if (cable.id.equals(id)) {
                return cable;
            }
        }
        return null;
    }

    // simulated's rope connector, the wire can be hung on one
    private static final ResourceLocation ROPE_CONNECTOR = ResourceLocation.fromNamespaceAndPath("simulated", "rope_connector");

    public static boolean isRopeConnector(net.minecraft.world.level.block.state.BlockState state) {
        return ROPE_CONNECTOR.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    // where a wire hung on a rope connector sits: the middle of the block, carried along on a sub level
    @Nullable
    static Vector3d connectorWorld(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos) || !isRopeConnector(level.getBlockState(pos))) {
            return null;
        }
        Vector3d at = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        SubLevel sub = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos);
        return sub != null ? sub.logicalPose().transformPosition(at, new Vector3d()) : at;
    }

    // hangs the wire held in hand on a rope connector: the held node stays there and the hand lets go
    public static void mount(ServerPlayer player, UUID cableId, BlockPos pos) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        Hold hold = holds(level).get(cableId);
        NozzleCable cable = cable(level, cableId);
        CableDrag drag = drags(level).get(cableId);
        if (hold == null || !hold.player.equals(player.getUUID()) || cable == null || drag == null
                || drag.pin <= 0 || drag.pin >= drag.controls.size() - 1 || cable.mounts.contains(pos)) {
            return;
        }
        Vector3d at = connectorWorld(level, pos);
        double reach = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE) + 2.0;
        if (at == null || player.getEyePosition().distanceToSqr(at.x, at.y, at.z) > reach * reach) {
            return;
        }
        int node = drag.pin;
        releaseHold(level, cableId);
        drag.hooks.add(new CableDrag.Hook(pos.immutable(), node, at));
        cable.mounts.add(pos.immutable());
        cable.laidLength = -1.0;
        NozzleCableSavedData.get(level).setDirty();
        level.playSound(null, at.x, at.y, at.z, SoundEvents.LEASH_KNOT_PLACE, SoundSource.BLOCKS, 1.0f, 1.0f);
    }

    // keeps the hung nodes on their connectors: a connector that moved wakes the wire, one that is gone lets go.
    // connectors the wire knows from its save, but the fresh wire doesn't hang on yet, take the node nearest them
    private static boolean followMounts(ServerLevel level, NozzleCableSavedData data, NozzleCable cable, CableDrag drag) {
        boolean moved = false;
        for (int k = cable.mounts.size() - 1; k >= 0; k--) {
            BlockPos pos = cable.mounts.get(k);
            CableDrag.Hook hook = null;
            for (CableDrag.Hook h : drag.hooks) {
                if (h.pos.equals(pos)) {
                    hook = h;
                }
            }
            if (!level.isLoaded(pos)) {
                continue;
            }
            Vector3d at = connectorWorld(level, pos);
            if (at == null) {
                cable.mounts.remove(k);
                if (hook != null) {
                    drag.hooks.remove(hook);
                }
                data.setDirty();
                moved = true;
                continue;
            }
            if (hook == null) {
                int best = -1;
                for (int i = 1; i < drag.controls.size() - 1; i++) {
                    if (!drag.fixed(i) && (best < 0 || drag.controls.get(i).distanceSquared(at) < drag.controls.get(best).distanceSquared(at))) {
                        best = i;
                    }
                }
                if (best < 0) {
                    continue;
                }
                drag.hooks.add(new CableDrag.Hook(pos, best, at));
                moved = true;
            } else if (hook.at.distanceSquared(at) > 1.0e-8) {
                hook.at.set(at);
                moved = true;
            }
        }
        return moved;
    }

    // the way the wire has to go: from plug to plug, over each connector it hangs on and through the hand, in order
    private static double way(CableDrag drag, Vector3d a, Vector3d b, @Nullable Vector3d hand) {
        List<int[]> order = new ArrayList<>();
        for (int k = 0; k < drag.hooks.size(); k++) {
            order.add(new int[] {drag.hooks.get(k).node, k});
        }
        if (hand != null) {
            order.add(new int[] {drag.pin, -1});
        }
        order.sort((x, y) -> Integer.compare(x[0], y[0]));
        double sum = 0.0;
        Vector3d from = a;
        for (int[] o : order) {
            Vector3d to = o[1] < 0 ? hand : drag.hooks.get(o[1]).at;
            sum += from.distance(to);
            from = to;
        }
        return sum + from.distance(b);
    }

    // takes a hung node off its connector again, for the hand that grabs it
    private static void unmount(ServerLevel level, NozzleCable cable, CableDrag drag, int node) {
        CableDrag.Hook hook = drag.hookAt(node);
        if (hook != null) {
            drag.hooks.remove(hook);
            cable.mounts.remove(hook.pos);
            NozzleCableSavedData.get(level).setDirty();
        }
    }

    // a dye in hand colours the wire or hose the player aims at. a named name tag clips a tag with that name onto it
    // there, or renames the tag already there. remove: an empty hand takes the tag there off again
    public static void decorate(ServerPlayer player, UUID cableId, int index, boolean remove) {
        if (!(player.level() instanceof ServerLevel level) || player.isSpectator()) {
            return;
        }
        NozzleCable cable = cable(level, cableId);
        CableDrag drag = drags(level).get(cableId);
        if (cable == null || drag == null || drag.current.isEmpty()) {
            return;
        }
        Vector3d at = drag.current.get(Mth.clamp(index, 0, drag.current.size() - 1));
        double reach = player.blockInteractionRange() + 2.0;
        if (player.getEyePosition().distanceToSqr(at.x, at.y, at.z) > reach * reach) {
            return;
        }
        int n = drag.current.size();
        float along = n < 2 ? 0.5f : Mth.clamp(index, 0, n - 1) / (float) (n - 1);
        int near = nearestTag(cable, drag.current, at);
        if (remove) {
            if (near < 0) {
                return;
            }
            CableTag off = cable.tags.remove(near);
            if (!player.getAbilities().instabuild) {
                net.minecraft.world.item.ItemStack back = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NAME_TAG);
                back.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal(off.name()));
                player.getInventory().placeItemBackInInventory(back);
            }
            com.simibubi.create.AllSoundEvents.CLIPBOARD_ERASE.playOnServer(level, BlockPos.containing(at.x, at.y, at.z));
            NozzleCableSavedData.get(level).setDirty();
            LAST_SENT.remove(cable.id);
            LAST_SOURCE.remove(cable.id);
            return;
        }
        net.minecraft.world.item.ItemStack stack = player.getMainHandItem();
        if (stack.getItem() instanceof net.minecraft.world.item.DyeItem dye) {
            int color = dye.getDyeColor().getId();
            if (cable.color == color) {
                return;
            }
            cable.color = color;
            level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.DYE_USE,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        } else if (stack.is(net.minecraft.world.item.Items.NAME_TAG)
                && stack.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) {
            String name = stack.getHoverName().getString();
            if (name.length() > CablePointsPacket.MAX_NAME) {
                name = name.substring(0, CablePointsPacket.MAX_NAME);
            }
            if (near >= 0) {
                if (cable.tags.get(near).name().equals(name)) {
                    return;
                }
                cable.tags.set(near, new CableTag(cable.tags.get(near).at(), name));
            } else if (cable.tags.size() < CableTag.MAX) {
                cable.tags.add(new CableTag(along, name));
            } else {
                return;
            }
            com.simibubi.create.AllSoundEvents.CLIPBOARD_CHECKMARK.playOnServer(level, BlockPos.containing(at.x, at.y, at.z));
        } else {
            return;
        }
        stack.consume(1, player);
        NozzleCableSavedData.get(level).setDirty();
        // sent again with the new look, even if it lies still
        LAST_SENT.remove(cable.id);
        LAST_SOURCE.remove(cable.id);
    }

    // the tag on the wire closest to a spot, within reach of a hand there, -1 when none
    private static int nearestTag(NozzleCable cable, List<Vector3d> points, Vector3d spot) {
        int best = -1;
        double bestDist = TAG_REACH * TAG_REACH;
        for (int i = 0; i < cable.tags.size(); i++) {
            Vector3d p = points.get(Mth.clamp(Math.round(cable.tags.get(i).at() * (points.size() - 1)), 0, points.size() - 1));
            double d = p.distanceSquared(spot);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    // how close to a tag a click must land to rename or take it off
    public static final double TAG_REACH = 0.6;

    public static void grab(ServerPlayer player, UUID cableId, int index, float range) {
        if (!(player.level() instanceof ServerLevel level) || player.isSpectator()) {
            return;
        }
        NozzleCable cable = cable(level, cableId);
        CableDrag drag = drags(level).get(cableId);
        if (cable == null || drag == null || holds(level).containsKey(cableId)) {
            return;
        }
        // one wire per player at a time
        for (Map.Entry<UUID, Hold> entry : List.copyOf(holds(level).entrySet())) {
            if (entry.getValue().player.equals(player.getUUID())) {
                releaseHold(level, entry.getKey());
            }
        }
        List<Vector3d> points = drag.current;
        int n = points.size();
        if (n < 4 || drag.controls.size() < 3) {
            return;
        }
        Vector3d at = points.get(Mth.clamp(index, 1, n - 2));
        if (at.distance(points.get(0)) < NO_GRAB_NEAR_PLUG || at.distance(points.get(n - 1)) < NO_GRAB_NEAR_PLUG) {
            return;
        }
        double reach = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE) + 2.0;
        if (player.getEyePosition().distanceToSqr(at.x, at.y, at.z) > reach * reach) {
            return;
        }
        // the hand takes the node nearest to where it grabbed
        int slot = 1;
        for (int i = 1; i < drag.controls.size() - 1; i++) {
            if (drag.controls.get(i).distanceSquared(at) < drag.controls.get(slot).distanceSquared(at)) {
                slot = i;
            }
        }
        unmount(level, cable, drag, slot);
        drag.pin = slot;
        drag.pinAt.set(drag.controls.get(slot));
        drag.lastPinAt.set(drag.pinAt);
        drag.quiet = 0;
        drag.idle = 0;
        holds(level).put(cableId, new Hold(player.getUUID(), new Vector3d(drag.controls.get(slot)),
                Mth.clamp(range, MIN_HOLD_RANGE, MAX_HOLD_RANGE)));
    }

    public static void moveHold(ServerPlayer player, UUID cableId, float range) {
        if (player.level() instanceof ServerLevel level) {
            Hold hold = holds(level).get(cableId);
            if (hold != null && hold.player.equals(player.getUUID()) && Float.isFinite(range)) {
                hold.range = Mth.clamp(range, MIN_HOLD_RANGE, MAX_HOLD_RANGE);
            }
        }
    }

    public static void release(ServerPlayer player, UUID cableId) {
        if (player.level() instanceof ServerLevel level) {
            Hold hold = holds(level).get(cableId);
            if (hold != null && hold.player.equals(player.getUUID())) {
                releaseHold(level, cableId);
            }
        }
    }

    // lets go: the node is free again and falls with the rest, the wire keeps the length it has now
    private static void releaseHold(ServerLevel level, UUID cableId) {
        if (holds(level).remove(cableId) == null) {
            return;
        }
        CableDrag drag = drags(level).get(cableId);
        if (drag != null) {
            drag.pin = -1;
            drag.quiet = 0;
            drag.idle = 0;
        }
        NozzleCable cable = cable(level, cableId);
        if (cable != null && drag != null) {
            cable.length = Math.max(MIN_LENGTH, Math.min(maxLength(cable.fluid), drag.restLength()));
            Vector3d a = anchorWorld(level, cable.subA, cable.posA);
            Vector3d b = anchorWorld(level, cable.subB, cable.posB);
            if (a != null && b != null) {
                cable.laidLength = cable.length;
                cable.laidDistance = a.distance(b);
            }
            NozzleCableSavedData.get(level).setDirty();
        }
    }

    // the whole wire as it lies
    static List<Vector3d> wirePoints(ServerLevel level, NozzleCable cable, @Nullable NozzleCableRope rope) {
        CableDrag drag = drags(level).get(cable.id);
        if (drag != null) {
            return drag.current;
        }
        return rope != null && rope.isActive() ? rope.getPoints() : List.of();
    }

    // moves the hand toward where the player aims, never into a block. false when the hold ended
    private static boolean moveHand(ServerLevel level, NozzleCable cable, Hold hold, CableDrag drag) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(hold.player);
        if (player == null || player.level() != level || player.isSpectator() || !player.isAlive()
                || drag.pin <= 0 || drag.pin >= drag.controls.size() - 1) {
            releaseHold(level, cable.id);
            return false;
        }
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 look = player.getLookAngle();
        Vector3d target = new Vector3d(eye.x + look.x * hold.range, eye.y + look.y * hold.range, eye.z + look.z * hold.range);
        Vector3d step = target.sub(hold.hand, new Vector3d()).mul(HAND_FOLLOW);
        if (step.length() > HAND_MAX_STEP) {
            step.normalize(HAND_MAX_STEP);
        }
        Vector3d from = new Vector3d(hold.hand);
        hold.hand.add(step);
        // the hand can aim into the ground, the wire stays on top of it
        new CableCollision(level).resolveAll(hold.hand, from, new Vector3d());
        drag.pinAt.set(hold.hand);
        return true;
    }

    private static void tickDrag(ServerLevel level, NozzleCableSavedData data, NozzleCable cable, CableDrag drag,
                                 Vector3d a, Vector3d b, boolean movedA, boolean movedB,
                                 boolean shockTick) {
        double distance = a.distance(b);
        if (tears(cable, distance)) {
            Vector3d at = middle(level, cable);
            if (at != null) {
                level.playSound(null, at.x, at.y, at.z, SoundEvents.LEASH_KNOT_BREAK, SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            remove(level, cable, at);
            return;
        }
        tension(level, cable, a, b, distance, drag, holds(level).get(cable.id));
        if (com.createelectroadditions.ModConfig.plugsSlip()) {
            PlugLoad.check(level, cable, a, b, distance, drag.current);
        } else {
            PlugLoad.forget(cable);
        }
        Hold hold = holds(level).get(cable.id);
        if (hold != null) {
            CableUnstick.near(level, around(drag.current, a, b), cable.subA, cable.subB);
        }
        boolean held = hold != null && moveHand(level, cable, hold, drag);
        boolean hookMoved = followMounts(level, data, cable, drag);
        if (hookMoved) {
            drag.quiet = 0;
            drag.idle = 0;
        }
        // a plug moved well away from where the wire was laid by hand: the laid length no longer counts
        if (cable.laidLength > 0.0 && Math.abs(distance - cable.laidDistance) > LAID_TOLERANCE) {
            cable.laidLength = -1.0;
            data.setDirty();
        }
        // a wire at rest sleeps, so it lies perfectly still until a plug moves again. now and then it checks whether
        // what it lies on went away, or a sable body moved near it, and wakes up
        if (!held && drag.quiet >= SETTLE_TICKS && Math.floorMod(level.getGameTime() + cable.id.hashCode(), (long) BODY_CHECK_TICKS) == 0) {
            CableUnstick.near(level, around(drag.current, a, b), cable.subA, cable.subB);
            if (CableUnstick.anyBodyMoving()) {
                drag.quiet = 0;
                drag.idle = 0;
            }
        }
        if (!held && drag.quiet >= SETTLE_TICKS && Math.floorMod(level.getGameTime() + cable.id.hashCode(), (long) SUPPORT_CHECK_TICKS) == 0
                && drag.supportChanged(level)) {
            drag.quiet = 0;
            drag.idle = 0;
        }
        if (held || movedA || movedB || drag.quiet < SETTLE_TICKS) {
            CableUnstick.near(level, around(drag.current, a, b), cable.subA, cable.subB);
            if (CableUnstick.anyBodyMoving()) {
                drag.idle = 0;
            }
            // how much wire the way needs: the plugs, through the hand while it is held
            double way = way(drag, a, b, held ? hold.hand : null);
            double target = targetLength(way, cable.fluid);
            // a wire laid by hand keeps the length it was laid with while the plugs stay put
            if (!held && cable.laidLength > 0.0) {
                target = Math.max(target, cable.laidLength);
            }
            Vector3d tipA = outlet(level, cable.subA, a, b, docked(level, cable.posA));
            Vector3d tipB = outlet(level, cable.subB, b, a, docked(level, cable.posB));
            double moved = drag.tick(level, tipA, tipB, a, b, maxLength(cable.fluid), movedA, movedB, target);
            // the wire near each plug in the plug's own space, taken with the very poses the wire was just worked out
            // with: taken later, when it is sent, the plug may have moved on and the drawn wire would hang off it
            drag.localA = local(level, cable.subA, drag.current, true);
            drag.localB = local(level, cable.subB, drag.current, false);
            if (held && drag.overstretched && drag.pin > 0 && drag.pin < drag.controls.size() - 1) {
                // out to its full length: the hand can't pull it any further
                hold.hand.set(drag.controls.get(drag.pin));
            }
            drag.quiet = !held && !hookMoved && !movedA && !movedB && !drag.reeling && moved < SETTLED_MOVE ? drag.quiet + 1 : 0;
            if (!held && drag.idle >= FORCE_SLEEP_TICKS && drag.quiet < SETTLE_TICKS) {
                drag.quiet = SETTLE_TICKS;
            }
            double length = Math.max(MIN_LENGTH, Math.min(maxLength(cable.fluid), drag.restLength()));
            if (Math.abs(length - cable.length) > 1.0e-4) {
                cable.length = length;
                data.setDirty();
            }
            if (drag.quiet == SETTLE_TICKS) {
                drag.sleep(level);
                // remember how it lies, a reloaded world lays it the same way
                cable.shape = new ArrayList<>(drag.current);
                data.setDirty();
            }
        }
        electrics(level, data, cable, drag.current, Math.max(polylineLength(drag.current), distance), shockTick);
    }

    // a wire out to its full length pulls on its plugs instead of tearing: a loose plug is dragged along, one in a
    // socket is pulled out, a locked one holds and the other end goes no further
    // out at its full length the wire pulls its plugs: along the wire, toward where it leaves each plug, so a plug
    // slides after its wire around corners instead of flying straight at the other plug. a wire held in a hand and
    // pulled past its length pulls the plugs the same way, out of their sockets too
    private static void tension(ServerLevel level, NozzleCable cable, Vector3d a, Vector3d b, double distance,
                                CableDrag drag, @Nullable Hold hold) {
        if (!(level.getBlockEntity(cable.posA) instanceof HoseNozzleBlockEntity pa)
                || !(level.getBlockEntity(cable.posB) instanceof HoseNozzleBlockEntity pb)) {
            return;
        }
        long now = level.getGameTime();
        double max = maxLength(cable.fluid);
        if (hold != null) {
            handPull(cable, drag, hold, pa, pb, a, b, max, now);
            return;
        }
        LAST_HAND.remove(cable.id);
        double excess = distance - max;
        if (excess <= 0.0 || distance < 1.0e-6) {
            return;
        }
        boolean anchoredA = anchored(pa, excess, now);
        boolean anchoredB = anchored(pb, excess, now);
        if (anchoredA && anchoredB) {
            return;
        }
        // a plug coupled onto another is moved through the one it sits on
        HoseNozzleBlockEntity moverA = mover(pa);
        HoseNozzleBlockEntity moverB = mover(pb);
        double shareA;
        if (anchoredB) {
            shareA = 1.0;
        } else if (anchoredA) {
            shareA = 0.0;
        } else {
            // the end in a hand leads, the other follows
            boolean heldA = !moverA.grabbers().isEmpty();
            boolean heldB = !moverB.grabbers().isEmpty();
            shareA = heldA == heldB ? 0.5 : heldA ? 0.0 : 1.0;
        }
        if (shareA > 0.0) {
            moverA.setPull(alongWire(drag.controls, a, b, true), excess * shareA, now);
        }
        if (shareA < 1.0) {
            moverB.setPull(alongWire(drag.controls, b, a, false), excess * (1.0 - shareA), now);
        }
    }

    // where each held wire's hand was last tick
    private static final Map<UUID, Vector3d> LAST_HAND = new HashMap<>();

    // a hand pulling a wire with no more wire to give pulls a plug after it: only the plug the hand moves away from,
    // and only once the wire between them runs tight. a hand moving toward a plug never pulls it
    private static void handPull(NozzleCable cable, CableDrag drag, Hold hold, HoseNozzleBlockEntity pa,
                                 HoseNozzleBlockEntity pb, Vector3d a, Vector3d b, double max, long now) {
        Vector3d last = LAST_HAND.put(cable.id, new Vector3d(hold.hand));
        if (last == null || drag.pin <= 0 || drag.pin >= drag.controls.size() - 1) {
            return;
        }
        double restA = 0.0;
        for (int i = 0; i < drag.pin && i < drag.rest.size(); i++) {
            restA += drag.rest.get(i);
        }
        double restB = drag.restLength() - restA;
        // wire still left to pay out: the plugs give it, nothing is pulled
        if (drag.restLength() < max - 0.05) {
            return;
        }
        handSide(pa, a, hold.hand, last, restA, drag.controls, b, true, now);
        handSide(pb, b, hold.hand, last, restB, drag.controls, a, false, now);
    }

    // how tight the wire between hand and plug must run, as a share of the wire between them
    private static final double HAND_TIGHT = 0.97;
    // a hand jerking away faster than this, in blocks a tick, pulls a plain plug out of its socket
    private static final double HAND_YANK = 0.08;

    private static void handSide(HoseNozzleBlockEntity plug, Vector3d at, Vector3d hand, Vector3d lastHand, double sideRest,
                                 List<Vector3d> points, Vector3d other, boolean fromA, long now) {
        double straight = at.distance(hand);
        double away = straight - at.distance(lastHand);
        if (away <= 0.01 || straight < sideRest * HAND_TIGHT) {
            return;
        }
        if (plug.isDocked() && !(plug.dockedTarget() instanceof com.createelectroadditions.dock.PlugCoupling)) {
            if (away < HAND_YANK || !plug.canSlip(now)) {
                return;
            }
            plug.forceUndock();
        }
        mover(plug).setPull(alongWire(points, at, other, fromA), Math.max(straight - sideRest, 0.0) + away * 4.0, now);
    }

    // how far along the wire the plug is pulled toward
    private static final double LEAD = 0.75;

    // the way the wire runs from a plug: toward its first point a little way out, else straight at the other plug
    private static Vector3d alongWire(List<Vector3d> points, Vector3d plug, Vector3d other, boolean fromA) {
        if (points != null) {
            for (int k = 1; k < points.size(); k++) {
                Vector3d p = points.get(fromA ? k : points.size() - 1 - k);
                double d = p.distance(plug);
                if (d >= LEAD) {
                    return new Vector3d(p).sub(plug).div(d);
                }
            }
        }
        double d = other.distance(plug);
        return d < 1.0e-6 ? new Vector3d(0, 1, 0) : new Vector3d(other).sub(plug).div(d);
    }

    // held in a socket: a plug that may slip is pulled out once the wire is over by enough, then it is loose
    private static boolean anchored(HoseNozzleBlockEntity plug, double excess, long now) {
        if (!plug.isDocked() || plug.dockedTarget() instanceof com.createelectroadditions.dock.PlugCoupling) {
            return false;
        }
        if (excess > SLIP_EXCESS && plug.canSlip(now)) {
            plug.forceUndock();
            return false;
        }
        return true;
    }

    private static HoseNozzleBlockEntity mover(HoseNozzleBlockEntity plug) {
        if (plug.dockedTarget() instanceof com.createelectroadditions.dock.PlugCoupling coupling) {
            return coupling.partner();
        }
        return plug;
    }

    private static boolean tears(NozzleCable cable, double distance) {
        if (distance <= maxLength(cable.fluid) * TEAR_RATIO) {
            TEAR_COUNTERS.remove(cable.id);
            return false;
        }
        int ticks = TEAR_COUNTERS.merge(cable.id, 1, Integer::sum);
        return ticks >= TEAR_TICKS;
    }

    public static void onPhysicsTick(SubLevelPhysicsSystem system, double timeStep) {
        Map<UUID, NozzleCableRope> ropes = ROPES.get(system.getLevel());
        if (ropes == null) {
            return;
        }
        for (NozzleCableRope rope : ropes.values()) {
            if (rope.isActive()) {
                rope.prePhysicsTick(system);
            }
        }
    }

    // --- debug view ---

    private static void sendDebug(ServerLevel level, NozzleCableSavedData data) {
        // on while the debugView config value is set
        List<ServerPlayer> viewers = level.players();
        if (!ModConfig.cableDebug() || viewers.isEmpty()) {
            return;
        }
        for (NozzleCable cable : data.all()) {
            CableDrag drag = drags(level).get(cable.id);
            if (drag == null) {
                continue;
            }
            int n = drag.controls.size();
            byte[] flags = new byte[n];
            for (int i = 0; i < n; i++) {
                if (i < drag.touching.length && drag.touching[i]) {
                    flags[i] |= com.createelectroadditions.network.CableDebugPacket.TOUCHING;
                }
                if (i == drag.pin) {
                    flags[i] |= com.createelectroadditions.network.CableDebugPacket.HELD;
                }
            }
            List<Vector3d> nodes = new ArrayList<>(n);
            for (Vector3d c : drag.controls) {
                nodes.add(new Vector3d(c));
            }
            com.createelectroadditions.network.CableDebugPacket packet = new com.createelectroadditions.network.CableDebugPacket(cable.id, nodes, flags);
            for (ServerPlayer player : viewers) {
                PacketDistributor.sendToPlayer(player, packet);
            }
        }
    }

    // --- client sync ---

    // rides on sable's own tracking so every packet carries the interpolation tick the nozzle poses use,
    // the client then moves the wire on exactly the same clock as the nozzles and nothing jitters against them
    public static SubLevelTrackingPlugin trackingPlugin(ServerLevel level) {
        return new SubLevelTrackingPlugin() {
            // sable asks who needs data and then has it sent in the same tick: the wires due are worked out once
            private long checked = Long.MIN_VALUE;
            private List<NozzleCable> due = List.of();

            private List<NozzleCable> due() {
                long now = level.getGameTime();
                if (now != checked) {
                    checked = now;
                    boolean force = now % RESYNC_TICKS == 0;
                    List<NozzleCable> list = new ArrayList<>();
                    for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
                        List<Vector3d> points = wirePoints(level, cable, null);
                        if (!points.isEmpty() && (force || needsSync(cable, points))) {
                            list.add(cable);
                        }
                    }
                    due = list;
                }
                return due;
            }

            @Override
            public Iterable<UUID> neededPlayers() {
                return due().isEmpty() ? List.of() : level.players().stream().map(p -> p.getUUID()).toList();
            }

            @Override
            public void sendTrackingData(int interpolationTick) {
                for (NozzleCable cable : due()) {
                    List<Vector3d> points = wirePoints(level, cable, null);
                    if (!points.isEmpty()) {
                        send(level, cable, points, interpolationTick);
                    }
                }
                // sent, nothing more is due this tick
                due = List.of();
            }
        };
    }

    private static boolean needsSync(NozzleCable cable, List<Vector3d> points) {
        if (cable.lit != LAST_LIT.getOrDefault(cable.id, false)) {
            return true;
        }
        if (Math.abs(cable.heat - LAST_HEAT.getOrDefault(cable.id, 0f)) > 0.02f) {
            return true;
        }
        // the wire's point lists are replaced, never changed in place: the very list sent last time is unchanged
        if (LAST_SOURCE.get(cable.id) == points) {
            return false;
        }
        List<Vector3d> last = LAST_SENT.get(cable.id);
        if (last == null || last.size() != points.size()) {
            return true;
        }
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).distanceSquared(last.get(i)) > SYNC_THRESHOLD_SQR) {
                return true;
            }
        }
        // close enough to what was sent, so later ticks can skip the comparison while the wire keeps this list
        LAST_SOURCE.put(cable.id, points);
        return false;
    }

    // how far along the wire from a plug its points are also sent in the plug's own space
    private static final double END_LOCK = 1.2;

    // the points within END_LOCK of one plug, in that plug's own space, nearest the plug first
    private static List<Vector3d> local(ServerLevel level, UUID subId, List<Vector3d> points, boolean fromA) {
        ServerSubLevel sub = subLevel(level, subId);
        if (sub == null || points.size() < 2) {
            return List.of();
        }
        List<Vector3d> out = new ArrayList<>();
        double along = 0.0;
        for (int k = 0; k < points.size() && out.size() < CablePointsPacket.MAX_LOCAL; k++) {
            int i = fromA ? k : points.size() - 1 - k;
            if (k > 0) {
                along += points.get(i).distance(points.get(fromA ? i - 1 : i + 1));
            }
            if (along > END_LOCK) {
                break;
            }
            out.add(sub.logicalPose().transformPositionInverse(points.get(i), new Vector3d()));
        }
        return out;
    }

    private static void send(ServerLevel level, NozzleCable cable, List<Vector3d> points, int interpolationTick) {
        CableDrag drag = drags(level).get(cable.id);
        boolean fresh = drag != null && drag.current == points;
        int firstId = drag != null && drag.current == points ? drag.firstId : Integer.MIN_VALUE;
        List<Vector3d> copy = new ArrayList<>(points.size());
        for (Vector3d p : points) {
            copy.add(new Vector3d(p));
        }
        LAST_SENT.put(cable.id, copy);
        LAST_SOURCE.put(cable.id, points);
        LAST_HEAT.put(cable.id, cable.heat);
        LAST_LIT.put(cable.id, cable.lit);
        PacketDistributor.sendToPlayersInDimension(level, new CablePointsPacket(cable.id, interpolationTick,
                cable.subA, cable.posA, cable.subB, cable.posB, cable.heat, cable.color,
                (cable.lights ? CablePointsPacket.LIGHTS : 0) | (cable.lit ? CablePointsPacket.LIT : 0), List.copyOf(cable.tags), firstId, copy,
                fresh ? drag.localA : local(level, cable.subA, copy, true),
                fresh ? drag.localB : local(level, cable.subB, copy, false)));
    }

    // --- collisions ---

    private static final BlockSubLevelCollisionCallback.CollisionResult PASS =
            new BlockSubLevelCollisionCallback.CollisionResult(JOMLConversion.ZERO, true);

    // the wire starts inside its nozzle, so contacts between a nozzle and the first stretch of its own wire are dropped
    public static final BlockSubLevelCollisionCallback NOZZLE_CONTACTS = (pos, otherPos, hit, impactVelocity) -> {
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.getCurrentlySteppingSystem();
        if (otherPos != null || system == null) {
            return BlockSubLevelCollisionCallback.CollisionResult.NONE;
        }
        Map<UUID, NozzleCableRope> ropes = ROPES.get(system.getLevel());
        if (ropes == null) {
            return BlockSubLevelCollisionCallback.CollisionResult.NONE;
        }
        for (NozzleCableRope rope : ropes.values()) {
            NozzleCable cable = rope.cable();
            if (rope.isActive() && (cable.posA.equals(pos) || cable.posB.equals(pos))
                    && hit.distance(NozzleCableRope.localAnchor(pos)) <= PASS_REACH + NozzleCableRope.RADIUS) {
                return PASS;
            }
        }
        return BlockSubLevelCollisionCallback.CollisionResult.NONE;
    };
}
