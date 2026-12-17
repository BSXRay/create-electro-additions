package com.createelectroadditions.nozzle;

import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.dock.IDockable;
import com.createelectroadditions.grab.GrabConstraint;
import com.createelectroadditions.grab.GrabbableActor;
import com.createelectroadditions.socket.NozzleDockService;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// the nozzle lives in its own sable sub level: players drag it around and it snaps into an open socket
public class HoseNozzleBlockEntity extends SmartBlockEntity implements BlockEntitySubLevelActor, GrabbableActor {

    private static final int UNDOCK_SAFETY_TICKS = 50;
    private static final int REDOCK_COOLDOWN_TICKS = 10;
    private static final double DOCK_LERP_STEP = 0.04;
    private static final int RELINK_WAIT_TICKS = 200;
    // a loose plug moving further than this in one physics step is checked against the ground ahead, see stopTunneling
    private static final double SAFE_STEP = 0.25;
    private static final double PLUG_RADIUS = 0.45;
    public static final float LOCK_DEGREES = 90.0f;
    private static final float RING_STEP = 6.0f;
    // how far the ring screws forward when locked, in pixels: onto the socket's collar, or to the front of a coupled pair
    private static final float REACH_SOCKET = 2.5f;
    private static final float REACH_COUPLED = 3.5f;

    private static final float HANDLEBAR_FOLD_STEP = 0.125f;
    private static final float HANDLEBAR_GRAB_FOLD = 0.4f;

    private final Map<UUID, GrabConstraint> grabbers = new HashMap<>();

    @Nullable private IDockable dockedTarget;
    @Nullable private UUID hatchSubLevelId;
    private final Vector3d dockPoint = new Vector3d();
    private final Quaterniond dockOrientation = new Quaterniond();
    private final Vector3d dockInitialRelPos = new Vector3d();
    private final Quaterniond dockInitialRelOrient = new Quaterniond();
    private final Quaterniond dockTargetOrient = new Quaterniond();
    private boolean dockCaptured;
    private double dockLerp;
    @Nullable private PhysicsConstraintHandle dockConstraint;
    private int undockSafety;
    // the socket this plug sat in when it was saved or when the socket unloaded under it. a reload brings both back as
    // new block entities, so the plug finds the socket again by position, see resumeDock
    @Nullable private BlockPos pendingSocket;
    // which seat on the block at pendingSocket, see PlugSeatHost
    private int pendingPort;
    private long pendingUntil = -1;
    // a few ticks after it is plugged in or wired up, the first current through it arcs, see watchForArc
    private long arcWatchUntil = -1;
    // the locking plug's ring: turned to locked it holds the plug in its socket, see isLocking
    private boolean locked;
    // client only: the ring's turn in degrees, chasing locked or unlocked
    private float ringAngle;
    private float lastRingAngle;
    // while a player has the ring open the plug can't slip out, see LockRingPacket.HOLD
    private long ringHeldUntil = -1;
    private volatile Vector3d pullDir;
    private volatile double pullExcess;
    private volatile long pullTick = -1;
    private static final double PULL_RATE = 10.0;
    private static final double MAX_PULL_SPEED = 12.0;
    // client only: how far the ring screws forward, see REACH_SOCKET
    private float ringReach = REACH_SOCKET;
    // the last pose a loose plug had with no block between it and the pose before, see undoTunneling
    @Nullable private Vec3 safeCenter;
    private final Vector3d safePos = new Vector3d();
    private final Quaterniond safeOrient = new Quaterniond();
    private long redockReadyTick;

    private boolean lastSyncedGrabbed;
    private boolean clientGrabbed;
    private float handlebarFold;
    private float lastHandlebarFold;

    // a loose fluid plug that fluid is pumped out of
    public final com.createelectroadditions.fluid.PlugSpray spray = new com.createelectroadditions.fluid.PlugSpray();
    // client only: a flywheel visual is drawing this right now. flywheel drops every visual when a shader pack
    // turns instancing off and rebuilds them only for blocks in ordinary chunks, so a block in a sable sub-level
    // can be left without one; the plain renderer draws it whenever this is false
    public volatile boolean visualized;

    public HoseNozzleBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    @Override
    public void tick() {
        com.createelectroadditions.perf.Perf perf = com.createelectroadditions.perf.Perf.of(level);
        long started = perf.start();
        try {
            tickTimed();
        } finally {
            perf.end("tick plug", started);
        }
    }

    private void tickTimed() {
        super.tick();
        if (level instanceof ServerLevel server) {
            tickGrabSync();
            spray.tick(server, this);
            tickArcWatch(server);
        } else if (level != null && level.isClientSide) {
            tickHandlebars();
        }
    }

    // closing the circuit under load arcs too. the current only shows up after the next solve, so it is watched for a moment
    // the industrial plug with a lock ring instead of handlebars, it fits only the locking socket
    public boolean isLocking() {
        return getBlockState().getBlock() instanceof HoseNozzleBlock block && block.locking();
    }

    // the ring's slide toward the plug's front as it turns, in blocks
    public float getRingSlide(float partialTicks) {
        return getRingAngle(partialTicks) / LOCK_DEGREES * ringReach / 16.0f;
    }

    // the plug coupled onto this one, or the one this one is coupled onto
    @Nullable
    public HoseNozzleBlockEntity coupledPeer() {
        if (dockedTarget instanceof com.createelectroadditions.dock.PlugCoupling coupling) {
            return coupling.partner();
        }
        BlockPos from = com.createelectroadditions.dock.PlugCoupling.coupledFrom(this);
        return from != null && level != null && level.getBlockEntity(from) instanceof HoseNozzleBlockEntity peer ? peer : null;
    }

    // pulled out of its socket by its cable, only with the slipUnderLoad config on: never while locked, or while a
    // player has the ring open. with it off no plug ever comes out on its own
    public boolean canSlip(long now) {
        return com.createelectroadditions.ModConfig.plugsSlip() && !locked && undockSafety <= 0 && now >= ringHeldUntil;
    }

    // the pull of a cable pulled out to its full length, set each server tick, see NozzleCables.tension
    public void setPull(@Nullable Vector3d dir, double excess, long tick) {
        pullDir = dir;
        pullExcess = excess;
        pullTick = tick;
    }

    private void applyPull(ServerLevel level, RigidBodyHandle handle) {
        Vector3d dir = pullDir;
        if (dir == null || level.getGameTime() - pullTick > 1) {
            return;
        }
        // no further away along the cable, and drawn back in by how far it is over
        Vector3d v = handle.getLinearVelocity(new Vector3d());
        double along = v.dot(dir);
        double want = Math.min(pullExcess * PULL_RATE, MAX_PULL_SPEED);
        if (along < want) {
            handle.addLinearAndAngularVelocity(new Vector3d(dir).mul(want - along), new Vector3d());
        }
    }

    public void holdRing(long until) {
        ringHeldUntil = until;
    }

    public boolean isLocked() {
        return locked;
    }

    public float getRingAngle(float partialTicks) {
        return Mth.lerp(partialTicks, lastRingAngle, ringAngle);
    }

    // turned by a player in LockRingScreen, only while it sits in its socket
    public void setLocked(boolean locked) {
        if (this.locked == locked || !isLocking() || !(isDocked() || com.createelectroadditions.dock.PlugCoupling.isPartner(this)) || level == null) {
            return;
        }
        this.locked = locked;
        // a coupled pair locks as one: both rings turn
        HoseNozzleBlockEntity peer = coupledPeer();
        if (peer != null && peer.isLocking() && peer.locked != locked) {
            peer.locked = locked;
            peer.setChanged();
            peer.sendData();
        }
        level.playSound(null, worldPosition, locked ? com.george_vi.electroenergetics.CEESoundEvents.CONTACT_CLOSE.get() : com.george_vi.electroenergetics.CEESoundEvents.CONTACT_OPEN.get(),
                net.minecraft.sounds.SoundSource.BLOCKS, 0.7f, locked ? 1.3f : 1.15f);
        level.playSound(null, worldPosition, net.minecraft.sounds.SoundEvents.IRON_TRAPDOOR_CLOSE,
                net.minecraft.sounds.SoundSource.BLOCKS, 0.2f, locked ? 1.9f : 1.6f);
        setChanged();
        sendData();
    }

    public void watchForArc() {
        if (level != null && !isFluid()) {
            arcWatchUntil = level.getGameTime() + 10;
        }
    }

    private void tickArcWatch(ServerLevel server) {
        if (arcWatchUntil < 0) {
            return;
        }
        if (NozzleDockSounds.arcIfLive(server, worldPosition, 0.6f)) {
            arcWatchUntil = -1;
            sparks();
        } else if (server.getGameTime() > arcWatchUntil) {
            arcWatchUntil = -1;
        }
    }

    private void sparks() {
        if (level instanceof ServerLevel server) {
            // at the contact pins on the plug's face, the bottom of its block
            net.minecraft.world.phys.Vec3 pins = net.minecraft.world.phys.Vec3.atBottomCenterOf(worldPosition);
            SubLevel sub = Sable.HELPER.getContaining(this);
            NozzleDockSounds.sparks(server, sub != null ? sub.logicalPose().transformPosition(pins) : pins);
        }
    }

    private void tickHandlebars() {
        lastRingAngle = ringAngle;
        float ringTarget = locked ? LOCK_DEGREES : 0.0f;
        ringAngle += Mth.clamp(ringTarget - ringAngle, -RING_STEP, RING_STEP);
        lastHandlebarFold = handlebarFold;
        float target = getBlockState().getValue(HoseNozzleBlock.POWERED) ? 1.0f
                : clientGrabbed ? HANDLEBAR_GRAB_FOLD : 0.0f;
        handlebarFold = Mth.clamp(target, handlebarFold - HANDLEBAR_FOLD_STEP, handlebarFold + HANDLEBAR_FOLD_STEP);
    }

    private void tickGrabSync() {
        boolean grabbed = !grabbers.isEmpty();
        if (grabbed != lastSyncedGrabbed) {
            lastSyncedGrabbed = grabbed;
            sendData();
        }
    }

    public float getHandlebarFold(float partialTicks) {
        float fold = Mth.lerp(partialTicks, lastHandlebarFold, handlebarFold);
        return fold * fold * (3.0f - 2.0f * fold);
    }

    @Override
    public void updateGrab(UUID player, float range, boolean rotating, Quaterniondc orientation) {
        // two coupled plugs are lifted as one: the hand always takes the plug underneath, see getGrabAnchor
        if (dockedTarget instanceof com.createelectroadditions.dock.PlugCoupling coupling) {
            // the hand turns the pair the way the clicked plug faces: the plug underneath sits upside down to it
            Quaterniond partnerOrientation = new Quaterniond(orientation).mul(new Quaterniond(coupling.getDockOrientation()).conjugate());
            coupling.partner().updateGrab(player, range, rotating, partnerOrientation);
            return;
        }
        if (isDocked()) {
            return;
        }
        GrabConstraint c = grabbers.get(player);
        if (c == null) {
            c = new GrabConstraint(player, range);
            grabbers.put(player, c);
        } else {
            c.setScrollDistance(range);
        }
        c.setRotation(rotating, orientation);
    }

    @Override
    public boolean canGrab() {
        return !isDocked() || dockedTarget instanceof com.createelectroadditions.dock.PlugCoupling;
    }

    @Override
    public void stopGrab(UUID player) {
        if (dockedTarget instanceof com.createelectroadditions.dock.PlugCoupling coupling) {
            coupling.partner().stopGrab(player);
            return;
        }
        GrabbableActor.super.stopGrab(player);
    }

    // a plug with another coupled onto it is held by the contact face between the two, the middle of the pair, so
    // neither end hangs heavier and the pair doesn't tip over in the hand
    @Override
    public Vector3d getGrabAnchor() {
        Vector3d center = getGrabCenter();
        if (com.createelectroadditions.dock.PlugCoupling.isPartner(this)) {
            center.y -= 0.5;
        }
        return center;
    }

    @Override
    public Map<UUID, GrabConstraint> grabbers() {
        return grabbers;
    }

    // a fluid plug carries fluid instead of current, see FluidNozzleBlock
    public boolean isFluid() {
        return getBlockState().getBlock() instanceof FluidNozzleBlock;
    }

    public boolean isDocked() {
        return dockedTarget != null || pendingSocket != null;
    }

    // what this nozzle is docked on, null when loose
    @Nullable
    public IDockable dockedTarget() {
        return dockedTarget;
    }

    // what this nozzle is plugged into electrically: a socket's pins or the nodes of a device it docked on
    @Nullable
    public DockContacts dockedContacts() {
        IDockable target = dockedTarget;
        return target != null && target.isDockPresent() ? target.contacts() : null;
    }

    public boolean canUndock() {
        return isDocked() && undockSafety <= 0 && !locked;
    }

    public boolean canRedock(long gameTime) {
        return gameTime >= redockReadyTick;
    }

    public void dock(IDockable hatch, @Nullable SubLevel hatchSub, Vec3 anchor, Quaterniondc orientation) {
        if (isDocked()) {
            return;
        }
        java.util.List<UUID> hands = new java.util.ArrayList<>(grabbers.keySet());
        clearGrabs();
        dockedTarget = hatch;
        hatchSubLevelId = hatchSub == null ? null : hatchSub.getUniqueId();
        dockPoint.set(anchor.x, anchor.y, anchor.z);
        dockOrientation.set(orientation);
        dockCaptured = false;
        undockSafety = UNDOCK_SAFETY_TICKS;
        if (level != null) {
            NozzleDockSounds.docked(level, worldPosition, isFluid());
        }
        watchForArc();

        // coupled onto another plug: whoever holds that one pushed them together too
        HoseNozzleBlockEntity partner = hatch instanceof com.createelectroadditions.dock.PlugCoupling coupling ? coupling.partner() : null;
        if (partner != null) {
            hands.addAll(partner.grabbers().keySet());
            // coupled, the pair lies where it is: whoever held the other plug lets go too
            partner.clearGrabs();
        }
        HoseNozzleBlockEntity ringPlug = isLocking() ? this : partner != null && partner.isLocking() ? partner : null;
        if (ringPlug != null && level instanceof ServerLevel server) {
            // pushed in by hand: the ring comes up for whoever held it, see LockRingScreen
            locked = false;
            sendData();
            if (partner != null && partner.locked) {
                partner.locked = false;
                partner.sendData();
            }
            ringHeldUntil = level.getGameTime() + 60;
            for (UUID hand : new java.util.LinkedHashSet<>(hands)) {
                if (server.getPlayerByUUID(hand) instanceof net.minecraft.server.level.ServerPlayer player) {
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new com.createelectroadditions.network.OpenLockRingPacket(ringPlug.getBlockPos()));
                }
            }
        }
        setChanged();
    }

    public void forceUndock() {
        locked = false;
        undockSafety = 0;
        undock(level == null ? 0L : level.getGameTime());
    }

    public void undock(long gameTime) {
        if (!canUndock()) {
            return;
        }
        releaseDockConstraint();
        if (dockedTarget != null) {
            dockedTarget.onUndocked();
            dockedTarget = null;
        }
        pendingSocket = null;
        hatchSubLevelId = null;
        if (level != null && NozzleDockSounds.undocked(level, worldPosition, isFluid())) {
            sparks();
        }
        redockReadyTick = gameTime + REDOCK_COOLDOWN_TICKS;
        setChanged();
    }

    @Override
    public void invalidate() {
        super.invalidate();
        NozzleDockService.unregister(this);
    }

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep) {
        if (!(subLevel.getLevel() instanceof ServerLevel level)) {
            return;
        }
        NozzleDockService.register(this);
        if (dockedTarget instanceof com.createelectroadditions.dock.PlugSeat held && held.seatHost().isRemoved()) {
            BlockPos seat = held.seatHost().getBlockPos();
            int port = held.seatIndex();
            // unloaded, not broken: the socket comes back as a new block entity, wait for it instead of dropping out
            if (!level.isLoaded(seat) || level.getBlockEntity(seat) instanceof com.createelectroadditions.dock.PlugSeatHost) {
                releaseDockConstraint();
                dockedTarget = null;
                pendingSocket = seat;
                pendingPort = port;
                pendingUntil = -1;
            }
        }
        if (pendingSocket != null) {
            resumeDock(level, handle);
            if (pendingSocket != null) {
                return;
            }
        }
        if (dockedTarget != null && !dockedTarget.isDockPresent()) {
            forceUndock();
        }
        // a plug another plug is coupled onto is locked as much as the one on it: both put their handlebars down
        setPowered(subLevel, isDocked() || com.createelectroadditions.dock.PlugCoupling.isPartner(this));
        // a lock with nothing left to hold opens again
        if (locked && !isDocked() && !com.createelectroadditions.dock.PlugCoupling.isPartner(this)) {
            locked = false;
            sendData();
        }
        if (isDocked()) {
            safeCenter = null;
        } else if (undoTunneling(subLevel, handle, level)) {
            return;
        }
        if (isDocked()) {
            if (undockSafety > 0) {
                undockSafety--;
            }
            maintainDockConstraint(subLevel);
            return;
        }
        if (grabbers.isEmpty()) {
            stopTunneling(subLevel, handle, timeStep, level);
        }
        spray.push(subLevel, handle, timeStep);
        driveGrabs(subLevel, level);
        applyPull(level, handle);
    }

    private void resumeDock(ServerLevel level, RigidBodyHandle handle) {
        BlockPos seat = pendingSocket;
        if (pendingUntil < 0) {
            pendingUntil = level.getGameTime() + RELINK_WAIT_TICKS;
        }
        if (level.isLoaded(seat)) {
            pendingSocket = null;
            com.createelectroadditions.dock.PlugSeat socket = level.getBlockEntity(seat) instanceof com.createelectroadditions.dock.PlugSeatHost host
                    && !((net.minecraft.world.level.block.entity.BlockEntity) host).isRemoved() ? host.relinkSeat(pendingPort, this) : null;
            if (socket != null) {
                SubLevel hatchSub = Sable.HELPER.getContaining(socket.seatHost());
                dockedTarget = socket;
                hatchSubLevelId = hatchSub == null ? null : hatchSub.getUniqueId();
                Vec3 anchor = socket.seatAnchorLocal();
                dockPoint.set(anchor.x, anchor.y, anchor.z);
                dockOrientation.set(socket.getDockOrientation());
                dockTargetOrient.set(dockOrientation);
                // straight back into the seat it was saved in, no pull-in
                dockCaptured = true;
                dockLerp = 1.0;
                undockSafety = 0;
                setChanged();
            }
            return;
        }
        if (level.getGameTime() >= pendingUntil) {
            pendingSocket = null;
            return;
        }
        // keep still where it was saved until the socket's chunk or sub-level has loaded
        handle.addLinearAndAngularVelocity(handle.getLinearVelocity(new Vector3d()).negate(),
                handle.getAngularVelocity(new Vector3d()).negate());
    }

    // a hard push, a physics staff's say, can carry the plug through a block within one step, too fast to brake for. it then
    // goes back to where it was before that step, stopped
    private boolean undoTunneling(ServerSubLevel subLevel, RigidBodyHandle handle, ServerLevel level) {
        Vec3 now = worldCenter(subLevel);
        if (safeCenter != null) {
            Vec3 moved = now.subtract(safeCenter);
            double length = moved.length();
            Vec3 dir = length > 1.0e-6 ? moved.scale(1.0 / length) : Vec3.ZERO;
            // a plug already sitting in a block, a slab or a snow layer, is left to the physics
            if (length > SAFE_STEP && groundAhead(level, safeCenter, dir, 0.0) < 0 && groundAhead(level, safeCenter, dir, length) >= 0) {
                handle.teleport(safePos, safeOrient);
                handle.addLinearAndAngularVelocity(handle.getLinearVelocity(new Vector3d()).negate(),
                        handle.getAngularVelocity(new Vector3d()).negate());
                return true;
            }
        }
        safeCenter = now;
        safePos.set(subLevel.logicalPose().position());
        safeOrient.set(subLevel.logicalPose().orientation());
        return false;
    }

    // sable has no continuous collision: a plug falling fast enough moves through the ground in a single step. when
    // the ground is closer than its next steps would carry it, slow it to just reach the ground
    private void stopTunneling(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep, ServerLevel level) {
        Vector3d v = handle.getLinearVelocity(new Vector3d());
        double speed = v.length();
        if (speed * timeStep < SAFE_STEP) {
            return;
        }
        Vec3 from = worldCenter(subLevel);
        Vec3 dir = new Vec3(v.x / speed, v.y / speed, v.z / speed);
        double ahead = speed * timeStep * 3.0 + PLUG_RADIUS;
        double hit = groundAhead(level, from, dir, ahead);
        if (hit < 0) {
            return;
        }
        double room = Math.max(0.0, hit - PLUG_RADIUS);
        double allowed = Math.max(room / timeStep, SAFE_STEP / timeStep * 0.5);
        if (allowed < speed) {
            handle.addLinearAndAngularVelocity(new Vector3d(v).mul(allowed / speed - 1.0), new Vector3d());
        }
    }

    // how far along the ray the first solid block of the world is, -1 for none within reach. not level.clip: with sable that
    // also hits sub-levels, the falling plug itself first, and reports the hit in plot coordinates
    private static double groundAhead(ServerLevel level, Vec3 from, Vec3 dir, double reach) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (double t = 0.0; t <= reach; t += 0.125) {
            double x = from.x + dir.x * t, y = from.y + dir.y * t, z = from.z + dir.z * t;
            pos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z));
            if (!level.isLoaded(pos)) {
                return -1;
            }
            net.minecraft.world.phys.shapes.VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) {
                continue;
            }
            double lx = x - pos.getX(), ly = y - pos.getY(), lz = z - pos.getZ();
            for (net.minecraft.world.phys.AABB box : shape.toAabbs()) {
                if (box.inflate(1.0e-3).contains(lx, ly, lz)) {
                    return t;
                }
            }
        }
        return -1;
    }

    private void releaseDockConstraint() {
        if (dockConstraint != null) {
            if (dockConstraint.isValid()) {
                dockConstraint.remove();
            }
            dockConstraint = null;
        }
    }

    private void maintainDockConstraint(ServerSubLevel subLevel) {
        if (!(SubLevelContainer.getContainer(subLevel.getLevel()) instanceof ServerSubLevelContainer container)) {
            return;
        }
        PhysicsPipelineBody hatchBody = null;
        if (hatchSubLevelId != null) {
            // a removed socket still looks alive to getSubLevel for a tick
            if (container.getSubLevel(hatchSubLevelId) instanceof PhysicsPipelineBody body && !body.isRemoved()) {
                hatchBody = body;
            } else {
                releaseDockConstraint();
                return;
            }
        }
        if (!dockCaptured) {
            captureDockPose(subLevel, hatchBody);
            dockCaptured = true;
        }
        if (dockLerp >= 1.0 && dockConstraint != null && dockConstraint.isValid()) {
            return;
        }
        // pull the nozzle into the seat over a few ticks instead of snapping it
        dockLerp = Math.min(1.0, dockLerp + DOCK_LERP_STEP);
        releaseDockConstraint();
        Vector3d anchorB = getGrabCenter().fma(1.0 - dockLerp, dockInitialRelPos);
        double rotLerp = Math.min(1.0, dockLerp * 2.0);
        Quaterniond orient = new Quaterniond(dockInitialRelOrient).slerp(dockTargetOrient, rotLerp);
        dockConstraint = container.physicsSystem().getPipeline().addConstraint(
                hatchBody, subLevel,
                new FixedConstraintConfiguration(new Vector3d(dockPoint), anchorB, orient));
    }

    private void captureDockPose(ServerSubLevel nozzleSub, @Nullable PhysicsPipelineBody hatchBody) {
        Vector3d worldA = new Vector3d(dockPoint);
        Quaterniond orientA = new Quaterniond();
        if (hatchBody instanceof SubLevel hatchSub) {
            hatchSub.logicalPose().transformPosition(new Vector3d(dockPoint), worldA);
            orientA.set(hatchSub.logicalPose().orientation());
        }
        Vector3d worldB = nozzleSub.logicalPose().transformPosition(getGrabCenter(), new Vector3d());
        Quaterniond orientB = new Quaterniond(nozzleSub.logicalPose().orientation());
        orientB.transformInverse(worldA.sub(worldB, new Vector3d()), dockInitialRelPos);
        dockInitialRelOrient.set(new Quaterniond(orientA).conjugate().mul(orientB));
        dockTargetOrient.set(dockOrientation);
        dockLerp = 0.0;
    }

    private void setPowered(ServerSubLevel subLevel, boolean powered) {
        BlockState st = subLevel.getLevel().getBlockState(getBlockPos());
        if (st.hasProperty(HoseNozzleBlock.POWERED) && st.getValue(HoseNozzleBlock.POWERED) != powered) {
            subLevel.getLevel().setBlock(getBlockPos(), st.setValue(HoseNozzleBlock.POWERED, powered), 3);
        }
    }

    @Override
    public Iterable<SubLevel> sable$getConnectionDependencies() {
        return List.of();
    }

    // broken, not unloaded: let the socket go at once instead of waiting for this plug to come back
    @Override
    public void destroy() {
        super.destroy();
        forceUndock();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        com.createelectroadditions.dock.PlugSeat held = dockedTarget instanceof com.createelectroadditions.dock.PlugSeat s ? s : null;
        BlockPos seat = pendingSocket != null ? pendingSocket : held != null ? held.seatHost().getBlockPos() : null;
        if (!clientPacket && seat != null) {
            tag.putLong("DockSocket", seat.asLong());
            tag.putInt("DockPort", pendingSocket != null ? pendingPort : held.seatIndex());
        }
        if (clientPacket) {
            tag.putBoolean("Grabbed", lastSyncedGrabbed);
        }
        tag.putBoolean("Locked", locked);
        if (clientPacket) {
            tag.putFloat("RingReach", dockedTarget instanceof com.createelectroadditions.dock.PlugCoupling
                    || com.createelectroadditions.dock.PlugCoupling.isPartner(this) ? REACH_COUPLED : REACH_SOCKET);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (!clientPacket && tag.contains("DockSocket")) {
            pendingSocket = BlockPos.of(tag.getLong("DockSocket"));
            pendingPort = tag.getInt("DockPort");
            pendingUntil = -1;
        }
        if (clientPacket) {
            clientGrabbed = tag.getBoolean("Grabbed");
        }
        locked = tag.getBoolean("Locked");
        if (clientPacket && tag.contains("RingReach")) {
            ringReach = tag.getFloat("RingReach");
        }
    }
}
