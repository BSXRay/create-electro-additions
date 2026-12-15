package com.createelectroadditions.nozzle;

import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.dock.IDockable;
import com.createelectroadditions.grab.GrabConstraint;
import com.createelectroadditions.grab.GrabbableActor;
import com.createelectroadditions.socket.NozzleDockService;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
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
        super.tick();
        if (level instanceof ServerLevel server) {
            tickGrabSync();
            spray.tick(server, this);
        } else if (level != null && level.isClientSide) {
            tickHandlebars();
        }
    }

    private void tickHandlebars() {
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
        return dockedTarget != null;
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
        return isDocked() && undockSafety <= 0;
    }

    public boolean canRedock(long gameTime) {
        return gameTime >= redockReadyTick;
    }

    public void dock(IDockable hatch, @Nullable SubLevel hatchSub, Vec3 anchor, Quaterniondc orientation) {
        if (isDocked()) {
            return;
        }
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
        setChanged();
    }

    public void forceUndock() {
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
        hatchSubLevelId = null;
        if (level != null) {
            NozzleDockSounds.undocked(level, worldPosition, isFluid());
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
        if (dockedTarget != null && !dockedTarget.isDockPresent()) {
            forceUndock();
        }
        // a plug another plug is coupled onto is locked as much as the one on it: both put their handlebars down
        setPowered(subLevel, isDocked() || com.createelectroadditions.dock.PlugCoupling.isPartner(this));
        if (isDocked()) {
            if (undockSafety > 0) {
                undockSafety--;
            }
            maintainDockConstraint(subLevel);
            return;
        }
        spray.push(subLevel, handle, timeStep);
        driveGrabs(subLevel, level);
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

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (clientPacket) {
            tag.putBoolean("Grabbed", lastSyncedGrabbed);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (clientPacket) {
            clientGrabbed = tag.getBoolean("Grabbed");
        }
    }
}
