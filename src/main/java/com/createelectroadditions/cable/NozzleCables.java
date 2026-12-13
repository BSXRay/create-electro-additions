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

    private static double polylineLength(List<Vector3d> points) {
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
        Hold hold = holds(level).remove(cable.id);
        if (hold != null && hold.second.isActive() && SubLevelPhysicsSystem.get(level) != null) {
            SubLevelPhysicsSystem.get(level).removeObject(hold.second);
        }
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
            if (rope == null) {
                rope = NozzleCableRope.build(level, cable, a, b);
                ropes.put(cable.id, rope);
            }
            if (!rope.isActive()) {
                if (!system.getTicketManager().wouldBeLoaded(level, rope)) {
                    continue;
                }
                system.addObject(rope);
                if (!rope.isActive()) {
                    continue;
                }
            }
            rope.updatePose();

            double distance = a.distance(b);
            Hold hold = holds(level).get(cable.id);
            if (hold != null) {
                tickHold(level, data, system, cable, rope, hold, a, b, distance, shockTick);
                continue;
            }
            // measure the laid out length now and then, spread over the ticks so many wires don't pile up
            if (cable.taut < 0 || (level.getGameTime() + cable.id.hashCode()) % ROUTE_TICKS == 0) {
                // a wire that got pushed into a block stays caught there, so it is laid again lifted out of it
                // only while the nozzles rest: a wire being dragged dips into the ground for a moment, laying it again
                // then would stop it dead and make it snap back
                boolean resting = cable.lastA != null && cable.lastA.distance(a) < REST_MOVE
                        && cable.lastB != null && cable.lastB.distance(b) < REST_MOVE;
                cable.lastA = new Vector3d(a);
                cable.lastB = new Vector3d(b);
                if (resting && CableUnstick.anyStuck(level, rope.getPoints(), a, b)) {
                    cable.stuckChecks++;
                } else {
                    cable.stuckChecks = 0;
                }
                if (cable.stuckChecks >= STUCK_CHECKS && level.getGameTime() >= cable.unstickAfter) {
                    cable.shape = CableUnstick.freed(level, rope.getPoints(), a, b);
                    cable.stuckChecks = 0;
                    cable.unstickAfter = level.getGameTime() + UNSTICK_COOLDOWN;
                    data.setDirty();
                    system.removeObject(rope);
                    ropes.remove(cable.id);
                    continue;
                }
                cable.taut = Math.max(distance, CableRouting.tautLength(level, a, rope.getPoints(), b));
                // remember how it lies, a reloaded world hangs it the same way
                List<Vector3d> shape = new ArrayList<>(rope.getPoints().size());
                for (Vector3d p : rope.getPoints()) {
                    shape.add(new Vector3d(p));
                }
                cable.shape = shape;
                data.setDirty();
            }
            double span = Math.max(distance, cable.taut);
            if (tears(cable, span)) {
                Vector3d at = middle(level, cable);
                if (at != null) {
                    level.playSound(null, at.x, at.y, at.z, SoundEvents.LEASH_KNOT_BREAK, SoundSource.BLOCKS, 1.0f, 1.0f);
                }
                remove(level, cable, at);
                continue;
            }
            double target = targetLength(span);
            double current = rope.restLength();
            // a wire laid out by hand keeps its length until a plug is moved noticeably
            if (cable.laidLength > 0) {
                if (Math.abs(distance - cable.laidDistance) > LAID_TOLERANCE) {
                    cable.laidLength = -1.0;
                    data.setDirty();
                } else {
                    target = Math.max(target, Math.min(maxLength(), cable.laidLength));
                }
            }
            // pulled tight, by a nozzle being carried off or the wire caught on the ground: it pays out at once, like
            // a wire running off its reel, instead of dragging the whole length along and whipping round after it.
            // a little tight it just holds its length, and only a slack wire reels in
            double actual = polylineLength(rope.getPoints());
            if (actual > current * PAY_OUT_STRETCH) {
                target = Math.max(target, Math.min(maxLength(), actual + PAY_OUT_EXTRA));
            } else if (actual > current * HOLD_STRETCH) {
                target = Math.max(target, current);
            }
            double next = current + Math.max(-SHRINK_PER_TICK, Math.min(GROW_PER_TICK, target - current));
            if (Math.abs(next - current) > 1.0e-4) {
                rope.setRestLength(next, a);
                cable.length = rope.restLength();
                data.setDirty();
            }

            electrics(level, data, cable, rope.getPoints(), Math.max(rope.restLength(), distance), shockTick);
        }
        // ropes of cables that no longer exist
        ropes.keySet().removeIf(id -> {
            for (NozzleCable cable : data.all()) {
                if (cable.id.equals(id)) {
                    return false;
                }
            }
            releaseHold(level, id);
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

    // a player holding the wire: the wire is split at the hand into the rope from nozzle a (in the ropes map) and
    // this second rope on to nozzle b
    private static final class Hold {
        final UUID player;
        final NozzleCableRope second;
        final Vector3d hand;
        float range;

        Hold(UUID player, NozzleCableRope second, Vector3d hand, float range) {
            this.player = player;
            this.second = second;
            this.hand = new Vector3d(hand);
            this.range = range;
        }
    }

    private static final Map<ServerLevel, Map<UUID, Hold>> HOLDS = new WeakHashMap<>();
    public static final float MIN_HOLD_RANGE = 1.0f;
    public static final float MAX_HOLD_RANGE = 6.0f;
    // the held pieces keep a little more than the straight way from nozzle to hand
    private static final double HELD_SLACK = 1.12;
    // share of the way to the aim the hand moves each tick, and at most this far
    private static final double HAND_FOLLOW = 0.3;
    private static final double HAND_MAX_STEP = 0.4;
    // held pieces pay out gently, a burst of new links at once jolts the wire
    private static final double HELD_GROW_PER_TICK = 0.2;
    // the wire can't be taken in hand this close to a plug, there the plug itself is grabbed
    public static final double NO_GRAB_NEAR_PLUG = 1.5;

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
        if (system == null || cable == null || rope == null || !rope.isActive() || holds(level).containsKey(cableId)) {
            return;
        }
        // one wire per player at a time
        for (Map.Entry<UUID, Hold> entry : List.copyOf(holds(level).entrySet())) {
            if (entry.getValue().player.equals(player.getUUID())) {
                releaseHold(level, entry.getKey());
            }
        }
        rope.updatePose();
        List<Vector3d> points = rope.getPoints();
        int n = points.size();
        if (n < 4) {
            return;
        }
        int k = Mth.clamp(index, 1, n - 2);
        Vector3d at = new Vector3d(points.get(k));
        if (at.distance(points.get(0)) < NO_GRAB_NEAR_PLUG || at.distance(points.get(n - 1)) < NO_GRAB_NEAR_PLUG) {
            return;
        }
        double reach = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE) + 2.0;
        if (player.getEyePosition().distanceToSqr(at.x, at.y, at.z) > reach * reach) {
            return;
        }
        NozzleCableRope first = NozzleCableRope.fromPoints(cable, points.subList(0, k + 1), rope.firstSegment());
        NozzleCableRope second = NozzleCableRope.fromPoints(cable, points.subList(k, n), NozzleCableRope.SEGMENT);
        first.holdEnd(at);
        second.holdStart(at);
        system.removeObject(rope);
        ropes(level).put(cableId, first);
        system.addObject(first);
        system.addObject(second);
        holds(level).put(cableId, new Hold(player.getUUID(), second, at, Mth.clamp(range, MIN_HOLD_RANGE, MAX_HOLD_RANGE)));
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

    // lets go: the two pieces become one rope again, lying exactly where they are
    private static void releaseHold(ServerLevel level, UUID cableId) {
        Hold hold = holds(level).remove(cableId);
        if (hold == null) {
            return;
        }
        SubLevelPhysicsSystem system = SubLevelPhysicsSystem.get(level);
        NozzleCableRope first = ropes(level).get(cableId);
        if (first != null) {
            if (first.isActive()) {
                first.updatePose();
            }
            if (hold.second.isActive()) {
                hold.second.updatePose();
            }
            NozzleCableRope merged = NozzleCableRope.fromPoints(first.cable(), joined(first, hold.second), first.firstSegment());
            if (first.isActive() && system != null) {
                system.removeObject(first);
            }
            ropes(level).put(cableId, merged);
            first.cable().length = merged.restLength();
            // laid out by hand, so it keeps this length instead of being reeled back in
            NozzleCable laid = first.cable();
            Vector3d la = anchorWorld(level, laid.subA, laid.posA);
            Vector3d lb = anchorWorld(level, laid.subB, laid.posB);
            if (la != null && lb != null) {
                laid.laidLength = merged.restLength();
                laid.laidDistance = la.distance(lb);
                NozzleCableSavedData.get(level).setDirty();
            }
        }
        if (hold.second.isActive() && system != null) {
            system.removeObject(hold.second);
        }
    }

    private static List<Vector3d> joined(NozzleCableRope first, NozzleCableRope second) {
        List<Vector3d> all = new ArrayList<>(first.getPoints().size() + second.getPoints().size());
        all.addAll(first.getPoints());
        List<Vector3d> rest = second.getPoints();
        for (int i = 1; i < rest.size(); i++) {
            all.add(rest.get(i));
        }
        return all;
    }

    // the whole wire as it lies, both pieces while it is held
    private static List<Vector3d> wirePoints(ServerLevel level, NozzleCableRope rope) {
        Hold hold = holds(level).get(rope.cable().id);
        return hold == null ? rope.getPoints() : joined(rope, hold.second);
    }

    private static void tickHold(ServerLevel level, NozzleCableSavedData data, SubLevelPhysicsSystem system,
                                 NozzleCable cable, NozzleCableRope first, Hold hold,
                                 Vector3d a, Vector3d b, double distance, boolean shockTick) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(hold.player);
        if (player == null || player.level() != level || player.isSpectator() || !player.isAlive()) {
            releaseHold(level, cable.id);
            return;
        }
        NozzleCableRope second = hold.second;
        if (!second.isActive()) {
            system.addObject(second);
            if (!second.isActive()) {
                releaseHold(level, cable.id);
                return;
            }
        }
        second.updatePose();
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 look = player.getLookAngle();
        Vector3d target = new Vector3d(eye.x + look.x * hold.range, eye.y + look.y * hold.range, eye.z + look.z * hold.range);
        // the hand starts on the point that was grabbed and follows the aim smoothly, never faster than a hand
        // could move, so neither the grab nor a quick look around jerks the wire
        Vector3d step = target.sub(hold.hand, new Vector3d()).mul(HAND_FOLLOW);
        if (step.length() > HAND_MAX_STEP) {
            step.normalize(HAND_MAX_STEP);
        }
        hold.hand.add(step);
        Vector3d hand = new Vector3d(hold.hand);
        first.holdEnd(hand);
        second.holdStart(hand);
        // pays out at the nozzle side when the hand pulls away from it
        double needA = Math.max(MIN_LENGTH * 0.5, a.distance(hand) * HELD_SLACK);
        if (first.restLength() < needA) {
            first.setRestLength(Math.min(needA, first.restLength() + HELD_GROW_PER_TICK), a);
        }
        double needB = Math.max(MIN_LENGTH * 0.5, hand.distance(b) * HELD_SLACK);
        if (second.restLength() < needB) {
            second.setRestLength(Math.min(needB, second.restLength() + HELD_GROW_PER_TICK), hand);
        }
        double total = first.restLength() + second.restLength();
        if (total > maxLength()) {
            // that far it would tear, so the wire slips out of the hand instead
            releaseHold(level, cable.id);
            return;
        }
        cable.length = total;
        electrics(level, data, cable, joined(first, second), Math.max(total, distance), shockTick);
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
        Map<UUID, Hold> holds = HOLDS.get(system.getLevel());
        if (holds != null) {
            for (Hold hold : holds.values()) {
                if (hold.second.isActive()) {
                    hold.second.prePhysicsTick(system);
                }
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
                Map<UUID, NozzleCableRope> ropes = ROPES.get(level);
                if (ropes == null) {
                    return List.of();
                }
                boolean force = level.getGameTime() % RESYNC_TICKS == 0;
                boolean any = false;
                for (NozzleCableRope rope : ropes.values()) {
                    if (rope.isActive()) {
                        rope.updatePose();
                        Hold hold = holds(level).get(rope.cable().id);
                        if (hold != null && hold.second.isActive()) {
                            hold.second.updatePose();
                        }
                        any |= force || needsSync(rope.cable(), wirePoints(level, rope));
                    }
                }
                return any ? level.players().stream().map(p -> p.getUUID()).toList() : List.of();
            }

            @Override
            public void sendTrackingData(int interpolationTick) {
                Map<UUID, NozzleCableRope> ropes = ROPES.get(level);
                if (ropes == null) {
                    return;
                }
                boolean force = level.getGameTime() % RESYNC_TICKS == 0;
                for (NozzleCableRope rope : ropes.values()) {
                    List<Vector3d> points = rope.isActive() ? wirePoints(level, rope) : List.of();
                    if (rope.isActive() && (force || needsSync(rope.cable(), points))) {
                        send(level, rope.cable(), points, interpolationTick);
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
