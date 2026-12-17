package com.createelectroadditions.socket;

import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.dock.DockPolling;
import com.createelectroadditions.dock.HorizontalDockPoint;
import com.createelectroadditions.dock.IDockable;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.createmod.catnip.animation.LerpedFloat;
import net.createmod.catnip.animation.LerpedFloat.Chaser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;

import java.util.List;

public class NozzleSocketBlockEntity extends SmartBlockEntity implements IDockable,
        com.createelectroadditions.dock.PlugSeat, com.createelectroadditions.dock.PlugSeatHost {

    private static final int CLOSE_AFTER_UNDOCK_TICKS = 10;
    private static final int RELINK_WAIT_TICKS = 200;

    private long closeAt = -1;
    private boolean docked;
    @Nullable private HoseNozzleBlockEntity dockedNozzle;
    private long relinkUntil = -1;

    public final LerpedFloat lid = LerpedFloat.linear().startWithValue(0);

    public NozzleSocketBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        lid.startWithValue(state.getValue(NozzleSocketBlock.OPEN) ? 1 : 0);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    public boolean isFluid() {
        return getBlockState().getBlock() instanceof NozzleSocketBlock socket && socket.kind().fluid();
    }

    private float tilt() {
        return getBlockState().getBlock() instanceof NozzleSocketBlock socket ? socket.kind().tilt() : NozzleSocketBlock.TILT_DEGREES;
    }

    // the plug sitting in this socket, null when none is
    @Nullable
    public HoseNozzleBlockEntity dockedNozzle() {
        return docked && dockedNozzle != null && !dockedNozzle.isRemoved() ? dockedNozzle : null;
    }

    // fluid that came through the hose and the block behind couldn't take: it waits here for a pump to draw it off, and goes
    // into the block behind as soon as it can
    public final net.neoforged.neoforge.fluids.capability.templates.FluidTank buffer =
            new net.neoforged.neoforge.fluids.capability.templates.FluidTank(BUFFER_CAPACITY) {
                @Override
                protected void onContentsChanged() {
                    setChanged();
                }
            };
    public static final int BUFFER_CAPACITY = 1000;

    // the dye a hose connector's accent parts are coloured in, null while they keep their own blue
    @Nullable
    public net.minecraft.world.item.DyeColor accent;
    // client only: a flywheel visual is drawing this right now. flywheel drops every visual when a shader pack
    // turns instancing off and rebuilds them only for blocks in ordinary chunks, so a block in a sable sub-level
    // can be left without one; the plain renderer draws it whenever this is false
    public volatile boolean visualized;

    public boolean isOpen() {
        return getBlockState().getValue(NozzleSocketBlock.OPEN);
    }

    public boolean isDocked() {
        return docked;
    }

    @Override
    public void tick() {
        com.createelectroadditions.perf.Perf perf = com.createelectroadditions.perf.Perf.of(level);
        long started = perf.start();
        try {
            tickTimed();
        } finally {
            perf.end("tick socket", started);
        }
    }

    private void tickTimed() {
        super.tick();
        lid.chase(isOpen() ? 1 : 0, 0.2f, Chaser.LINEAR);
        lid.tickChaser();
        if (level == null || level.isClientSide) {
            return;
        }
        if (docked && (dockedNozzle == null || dockedNozzle.isRemoved())) {
            // after a reload, or while the plug's sub-level is unloaded, the plug comes back as a new block entity and
            // finds this socket again, see HoseNozzleBlockEntity.resumeDock. it is let go only if it never does
            if (relinkUntil < 0) {
                relinkUntil = level.getGameTime() + RELINK_WAIT_TICKS;
            } else if (level.getGameTime() >= relinkUntil) {
                relinkUntil = -1;
                onUndocked();
            }
        } else {
            relinkUntil = -1;
            DockPolling.maybeUndock(docked, dockedNozzle, n -> !n.isRemoved() && n.isDocked(), this::onUndocked);
        }
        if (isFluid() && !buffer.isEmpty()) {
            com.createelectroadditions.fluid.HoseFluidPassage.emptyBuffer(this);
        }
        boolean powered = level.hasNeighborSignal(worldPosition);
        if (powered != getBlockState().getValue(NozzleSocketBlock.POWERED)) {
            level.setBlock(worldPosition, getBlockState().setValue(NozzleSocketBlock.POWERED, powered),
                    Block.UPDATE_CLIENTS);
        }
        if (powered) {
            shutOnSignal(level.getGameTime());
        }
        if (closeAt >= 0 && level.getGameTime() >= closeAt) {
            closeAt = -1;
            if (isOpen()) {
                NozzleSocketBlock.setOpen(level, worldPosition, getBlockState(), false, null);
            }
        }
        SubLevel socketSub = Sable.HELPER.getContaining(this);
        Vec3 anchor = dockAnchorLocal();
        DockPolling.poll(this, NozzleDockService.all(),
                nozzle -> !nozzle.isRemoved() && !nozzle.isDocked() && nozzle.canRedock(level.getGameTime())
                        && !com.createelectroadditions.dock.PlugCoupling.isPartner(nozzle)
                        // a locking plug goes in only by hand: one pulled out by its cable must not fall back in
                        && (!nozzle.isLocking() || !nozzle.grabbers().isEmpty())
                        && nozzle.isFluid() == isFluid(),
                nozzle -> Sable.HELPER.getContaining(nozzle),
                HoseNozzleBlockEntity::worldCenter,
                (nozzle, sub) -> {
                    nozzle.dock(this, socketSub, anchor, getDockOrientation());
                    dockedNozzle = nozzle;
                    onDocked();
                });
    }

    private void shutOnSignal(long now) {
        if (closeAt >= 0) {
            return;
        }
        if (docked && dockedNozzle != null) {
            dockedNozzle.forceUndock();
            // the lid waits for the nozzle to clear before it swings shut
            closeAt = now + CLOSE_AFTER_UNDOCK_TICKS;
        } else if (isOpen()) {
            closeAt = now;
        }
    }

    // the plug goes in at the collar's mouth, which leans down and away from the lid hinge
    public Vec3 dockAnchorLocal() {
        BlockState state = getBlockState();
        return Vec3.atCenterOf(worldPosition).add(NozzleSocketBlock.mouth(
                state.getValue(NozzleSocketBlock.FACING), state.getValue(NozzleSocketBlock.LID_HINGE), tilt()));
    }

    @Override
    public Vec3 getDockPoint() {
        return HorizontalDockPoint.worldPoint(this, dockAnchorLocal());
    }

    @Override
    public Quaterniond getDockOrientation() {
        BlockState state = getBlockState();
        // every plug sits turned the same way, so a locking plug always shows locked toward the lid hinge
        return NozzleSocketBlock.mouthFrame(state.getValue(NozzleSocketBlock.FACING), state.getValue(NozzleSocketBlock.LID_HINGE), tilt());
    }

    @Override
    public double dockRadius() {
        return 0.5;
    }

    @Override
    public double dockSeatOffset() {
        return 3.0 / 16.0;
    }

    @Override
    public boolean canDock() {
        return isOpen() && !docked && (level == null || !level.hasNeighborSignal(worldPosition));
    }

    @Override
    public boolean isDockPresent() {
        return !isRemoved();
    }

    @Override
    public void onDocked() {
        docked = true;
        setChanged();
    }

    @Override
    public DockContacts contacts() {
        return new DockContacts(worldPosition, getBlockState().getBlock() instanceof NozzleSocketBlock socket
                ? socket.plugContacts() : new int[]{0, 1});
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity seatHost() {
        return this;
    }

    @Override
    public int seatIndex() {
        return 0;
    }

    @Override
    public Vec3 seatAnchorLocal() {
        return dockAnchorLocal();
    }

    @Override
    public com.createelectroadditions.dock.PlugSeat relinkSeat(int index, HoseNozzleBlockEntity plug) {
        return relink(plug) ? this : null;
    }

    // a plug that sat here before a reload takes its seat back. false when another plug has it or the socket shut
    public boolean relink(HoseNozzleBlockEntity nozzle) {
        if (dockedNozzle != null && !dockedNozzle.isRemoved() && dockedNozzle != nozzle) {
            return false;
        }
        if (!docked && !canDock()) {
            return false;
        }
        docked = true;
        dockedNozzle = nozzle;
        relinkUntil = -1;
        setChanged();
        return true;
    }

    @Override
    public void onUndocked() {
        docked = false;
        dockedNozzle = null;
        setChanged();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putBoolean("Docked", docked);
        if (accent != null) {
            tag.putInt("Accent", accent.getId());
        }
        if (!buffer.isEmpty()) {
            tag.put("Buffer", buffer.writeToNBT(registries, new CompoundTag()));
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        docked = tag.getBoolean("Docked");
        accent = tag.contains("Accent") ? net.minecraft.world.item.DyeColor.byId(tag.getInt("Accent")) : null;
        buffer.setFluid(net.neoforged.neoforge.fluids.FluidStack.EMPTY);
        if (tag.contains("Buffer")) {
            buffer.readFromNBT(registries, tag.getCompound("Buffer"));
        }
    }
}
