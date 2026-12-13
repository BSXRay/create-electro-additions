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
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

// server side of the wires between hose nozzles: linking, the self adjusting length, breaking and client sync
public final class NozzleCables {

    public static final ResourceLocation WIRE_ITEM = ResourceLocation.fromNamespaceAndPath("electroenergetics", "heavily_insulated_wire");

    // rest length = straight distance * SLACK + EXTRA, so the wire always hangs a little but never piles up
    private static final double SLACK = 1.15;
    private static final double EXTRA = 0.6;
    private static final double MIN_LENGTH = 1.5;
    // longest a wire pays out, from the config
    public static double maxLength() {
        return ModConfig.cableMaxLength();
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
    private static final double TEAR_RATIO = 1.3;
    private static final int TEAR_TICKS = 10;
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
    private static final Map<UUID, Float> LAST_HEAT = new HashMap<>();

    private NozzleCables() {
    }

    public static boolean isWire(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(WIRE_ITEM);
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

    private static double targetLength(double distance) {
        return Math.max(MIN_LENGTH, Math.min(maxLength(), distance * SLACK + EXTRA));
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
                    giveWire(player);
                    player.displayClientMessage(Component.translatable("create_electro_additions.cable.removed"), true);
                    return;
                }
            }
            PENDING.remove(player.getUUID());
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
        if (a.distance(b) > maxLength()) {
            player.displayClientMessage(Component.translatable("create_electro_additions.cable.too_far"), true);
            return;
        }
        PENDING.remove(player.getUUID());
        ItemStack held = player.getMainHandItem();
        if (!player.getAbilities().instabuild) {
            if (!isWire(held)) {
                return;
            }
            held.shrink(1);
        }
        NozzleCable cable = new NozzleCable(UUID.randomUUID(), first.sub(), first.pos(), subId, pos,
                targetLength(a.distance(b)));
        data.add(cable);
        level.playSound(null, b.x, b.y, b.z, SoundEvents.LEASH_KNOT_PLACE, SoundSource.BLOCKS, 1.0f, 1.0f);
        player.displayClientMessage(Component.translatable("create_electro_additions.cable.linked"), true);
    }

    private static void giveWire(ServerPlayer player) {
        if (player.getAbilities().instabuild) {
            return;
        }
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(WIRE_ITEM));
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
        LAST_HEAT.remove(cable.id);
        CableElectrics.disconnect(level, cable);
        PacketDistributor.sendToPlayersInDimension(level, CablePointsPacket.removal(cable.id));
        if (drop != null) {
            ItemEntity item = new ItemEntity(level, drop.x, drop.y, drop.z, new ItemStack(BuiltInRegistries.ITEM.get(WIRE_ITEM)));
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
            com.createelectroadditions.dock.DeviceDock.tick(level);
            tickLevel(level);
        }
    }

    private static void tickLevel(ServerLevel level) {
        NozzleCableSavedData data = NozzleCableSavedData.get(level);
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
            boolean movedA = cable.prevA == null || cable.prevA.distance(a) > DRAG_MOVE;
            boolean movedB = cable.prevB == null || cable.prevB.distance(b) > DRAG_MOVE;
            cable.prevA = new Vector3d(a);
            cable.prevB = new Vector3d(b);
            // held in hand: the physics pauses and the wire is bent like a spline
            Hold hold = holds(level).get(cable.id);
            if (hold != null) {
                drags(level).remove(cable.id);
                tickHold(level, data, cable, hold, a, b, shockTick);
                continue;
            }
            // the wire is a spline that trails behind its plugs, sags and rests where it was laid. no physics, so
            // nothing whips, ripples or straightens out on its own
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

    // a player holding the wire works like a spline tool: the physics pauses, the grabbed point follows the hand and
    // the wire around it bends along smoothly, fading out toward the plugs. letting go hands the shape back to the
    // physics exactly as it was laid
    private static final class Hold {
        final UUID player;
        // the spline's control points, plugs first and last, the hand at slot
        final List<Vector3d> controls;
        final int slot;
        final Vector3d hand;
        List<Vector3d> current;
        float range;
        int count;

        Hold(UUID player, List<Vector3d> controls, int slot, List<Vector3d> current, float range) {
            this.player = player;
            this.controls = controls;
            this.slot = slot;
            this.hand = new Vector3d(controls.get(slot));
            this.current = current;
            this.count = current.size();
            this.range = range;
        }
    }

    private static final Map<ServerLevel, Map<UUID, Hold>> HOLDS = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, CableDrag>> DRAGS = new WeakHashMap<>();
    // a plug moving more than this in a tick hands the wire to the spline
    private static final double DRAG_MOVE = 0.03;
    // the spline hands back to the physics once nothing moved more than this for SETTLE_TICKS
    private static final double SETTLED_MOVE = 0.01;
    private static final int SETTLE_TICKS = 10;
    public static final float MIN_HOLD_RANGE = 1.0f;
    public static final float MAX_HOLD_RANGE = 6.0f;
    // share of the way to the aim the hand moves each tick, and at most this far
    private static final double HAND_FOLLOW = 0.3;
    private static final double HAND_MAX_STEP = 0.6;
    // the wire can't be taken in hand this close to a plug, there the plug itself is grabbed
    public static final double NO_GRAB_NEAR_PLUG = 1.5;

    private static Map<UUID, CableDrag> drags(ServerLevel level) {
        return DRAGS.computeIfAbsent(level, l -> new HashMap<>());
    }

    private static Map<UUID, Hold> holds(ServerLevel level) {
        return HOLDS.computeIfAbsent(level, l -> new HashMap<>());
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

    public static void grab(ServerPlayer player, UUID cableId, int index, float range) {
        if (!(player.level() instanceof ServerLevel level) || player.isSpectator()) {
            return;
        }
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.get(level);
        NozzleCable cable = cable(level, cableId);
        NozzleCableRope rope = ropes(level).get(cableId);
        CableDrag drag = drags(level).get(cableId);
        if (system == null || cable == null || drag == null || holds(level).containsKey(cableId)) {
            return;
        }
        // one wire per player at a time
        for (Map.Entry<UUID, Hold> entry : List.copyOf(holds(level).entrySet())) {
            if (entry.getValue().player.equals(player.getUUID())) {
                releaseHold(level, entry.getKey());
            }
        }
        List<Vector3d> source = drag.current;
        List<Vector3d> points = new ArrayList<>(source.size());
        for (Vector3d p : source) {
            points.add(new Vector3d(p));
        }
        int n = points.size();
        if (n < 4) {
            return;
        }
        int k = Mth.clamp(index, 1, n - 2);
        Vector3d at = points.get(k);
        if (at.distance(points.get(0)) < NO_GRAB_NEAR_PLUG || at.distance(points.get(n - 1)) < NO_GRAB_NEAR_PLUG) {
            return;
        }
        double reach = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE) + 2.0;
        if (player.getEyePosition().distanceToSqr(at.x, at.y, at.z) > reach * reach) {
            return;
        }
        drags(level).remove(cableId);
        int[] slot = new int[1];
        List<Vector3d> controls = CableSpline.controls(points, k, slot);
        holds(level).put(cableId, new Hold(player.getUUID(), controls, slot[0], points,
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

    // lets go: the physics takes over from the shape the wire was laid in, and the wire keeps that length
    private static void releaseHold(ServerLevel level, UUID cableId) {
        Hold hold = holds(level).remove(cableId);
        if (hold == null) {
            return;
        }
        NozzleCable cable = cable(level, cableId);
        if (cable != null) {
            handOver(level, cable, hold.current);
        }
    }

    // the wire lies on from the shape it was laid in, and keeps that length
    private static void handOver(ServerLevel level, NozzleCable cable, List<Vector3d> points) {
        UUID cableId = cable.id;
        cable.shape = new ArrayList<>(points);
        cable.length = Math.max(MIN_LENGTH, Math.min(maxLength(), polylineLength(points)));
        Vector3d a = anchorWorld(level, cable.subA, cable.posA);
        Vector3d b = anchorWorld(level, cable.subB, cable.posB);
        if (a != null && b != null) {
            cable.laidLength = cable.length;
            cable.laidDistance = a.distance(b);
        }
        drags(level).put(cableId, new CableDrag(new ArrayList<>(points), cable.length));
        NozzleCableRope old = ropes(level).remove(cableId);
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.get(level);
        if (old != null && old.isActive() && system != null) {
            system.removeObject(old);
        }
        NozzleCableSavedData.get(level).setDirty();
    }

    // the whole wire as it lies, the laid shape while it is held
    private static List<Vector3d> wirePoints(ServerLevel level, NozzleCable cable, @Nullable NozzleCableRope rope) {
        Hold hold = holds(level).get(cable.id);
        if (hold != null) {
            return hold.current;
        }
        CableDrag drag = drags(level).get(cable.id);
        if (drag != null) {
            return drag.current;
        }
        return rope != null && rope.isActive() ? rope.getPoints() : List.of();
    }

    private static void tickHold(ServerLevel level, NozzleCableSavedData data, NozzleCable cable, Hold hold,
                                 Vector3d a, Vector3d b, boolean shockTick) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(hold.player);
        if (player == null || player.level() != level || player.isSpectator() || !player.isAlive()) {
            releaseHold(level, cable.id);
            return;
        }
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 look = player.getLookAngle();
        Vector3d target = new Vector3d(eye.x + look.x * hold.range, eye.y + look.y * hold.range, eye.z + look.z * hold.range);
        Vector3d step = target.sub(hold.hand, new Vector3d()).mul(HAND_FOLLOW);
        if (step.length() > HAND_MAX_STEP) {
            step.normalize(HAND_MAX_STEP);
        }
        hold.hand.add(step);

        // the hand moves its control point, the curve through all control points is the wire
        List<Vector3d> controls = hold.controls;
        controls.get(0).set(a);
        controls.get(controls.size() - 1).set(b);
        controls.get(hold.slot).set(hold.hand);
        // as many points as the wire had when it was grabbed, so each point glides instead of hopping between ticks
        List<Vector3d> curve = CableSpline.sample(controls);
        int count = Math.max(hold.count, (int) Math.ceil(polylineLength(curve) / NozzleCableRope.SEGMENT) + 1);
        hold.count = count;
        List<Vector3d> bent = CableSpline.resample(curve, count);
        // never through the ground or a wall
        bent = CableUnstick.freed(level, bent, a, b);
        double length = polylineLength(bent);
        if (length > maxLength()) {
            // that far it would tear, so the wire slips out of the hand instead
            releaseHold(level, cable.id);
            return;
        }
        hold.current = bent;
        cable.length = length;
        electrics(level, data, cable, bent, Math.max(length, a.distance(b)), shockTick);
    }

    private static void tickDrag(ServerLevel level, NozzleCableSavedData data, NozzleCable cable, CableDrag drag,
                                 Vector3d a, Vector3d b, boolean movedA, boolean movedB, boolean shockTick) {
        double distance = a.distance(b);
        if (tears(cable, distance)) {
            Vector3d at = middle(level, cable);
            if (at != null) {
                level.playSound(null, at.x, at.y, at.z, SoundEvents.LEASH_KNOT_BREAK, SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            remove(level, cable, at);
            return;
        }
        // a wire at rest sleeps, so it lies perfectly still until a plug moves again
        if (movedA || movedB || drag.quiet < SETTLE_TICKS) {
            double moved = drag.tick(level, a, b, maxLength(), movedA, movedB);
            drag.quiet = !movedA && !movedB && moved < SETTLED_MOVE ? drag.quiet + 1 : 0;
            double length = Math.max(MIN_LENGTH, Math.min(maxLength(), drag.restLength()));
            if (Math.abs(length - cable.length) > 1.0e-4) {
                cable.length = length;
                data.setDirty();
            }
            if (drag.quiet == SETTLE_TICKS) {
                // remember how it lies, a reloaded world lays it the same way
                cable.shape = new ArrayList<>(drag.current);
                data.setDirty();
            }
        }
        electrics(level, data, cable, drag.current, Math.max(polylineLength(drag.current), distance), shockTick);
    }

    private static boolean tears(NozzleCable cable, double distance) {
        if (distance <= maxLength() * TEAR_RATIO) {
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

    // --- client sync ---

    // rides on sable's own tracking so every packet carries the interpolation tick the nozzle poses use,
    // the client then moves the wire on exactly the same clock as the nozzles and nothing jitters against them
    public static SubLevelTrackingPlugin trackingPlugin(ServerLevel level) {
        return new SubLevelTrackingPlugin() {
            @Override
            public Iterable<UUID> neededPlayers() {
                boolean force = level.getGameTime() % RESYNC_TICKS == 0;
                boolean any = false;
                for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
                    List<Vector3d> points = wirePoints(level, cable, null);
                    if (!points.isEmpty()) {
                        any |= force || needsSync(cable, points);
                    }
                }
                return any ? level.players().stream().map(p -> p.getUUID()).toList() : List.of();
            }

            @Override
            public void sendTrackingData(int interpolationTick) {
                boolean force = level.getGameTime() % RESYNC_TICKS == 0;
                for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
                    List<Vector3d> points = wirePoints(level, cable, null);
                    if (!points.isEmpty() && (force || needsSync(cable, points))) {
                        send(level, cable, points, interpolationTick);
                    }
                }
            }
        };
    }

    private static boolean needsSync(NozzleCable cable, List<Vector3d> points) {
        List<Vector3d> last = LAST_SENT.get(cable.id);
        if (last == null || last.size() != points.size()
                || Math.abs(cable.heat - LAST_HEAT.getOrDefault(cable.id, 0f)) > 0.02f) {
            return true;
        }
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).distanceSquared(last.get(i)) > SYNC_THRESHOLD_SQR) {
                return true;
            }
        }
        return false;
    }

    private static void send(ServerLevel level, NozzleCable cable, List<Vector3d> points, int interpolationTick) {
        List<Vector3d> copy = new ArrayList<>(points.size());
        for (Vector3d p : points) {
            copy.add(new Vector3d(p));
        }
        LAST_SENT.put(cable.id, copy);
        LAST_HEAT.put(cable.id, cable.heat);
        PacketDistributor.sendToPlayersInDimension(level, new CablePointsPacket(cable.id, interpolationTick,
                cable.subA, cable.posA, cable.subB, cable.posB, cable.heat, copy));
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
