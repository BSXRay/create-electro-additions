package com.createelectroadditions.fluid;

import com.createelectroadditions.cable.NozzleCable;
import com.createelectroadditions.cable.NozzleCableSavedData;
import com.createelectroadditions.dock.PlugCoupling;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleSocketBlock;
import com.createelectroadditions.socket.NozzleSocketBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

// what a fluid hose end (inlet or outlet) offers the pipe network around it. fluid pumped in goes through the hose to
// the end at the other side: straight into the block behind it when that block holds fluid, otherwise into that end's
// small buffer, where a pump on its side draws it off. drawing from an end takes what waits in its own buffer first,
// then from behind the other end. a loose plug at the far side squirts what is pumped in out of its face, see
// PlugSpray. the way runs plug, hose, plug and on through any plugs coupled face to face
public final class HoseFluidPassage implements IFluidHandler {

    // plugs the way may pass through, so a ring of coupled hoses can't go on forever
    private static final int MAX_PLUGS = 16;
    // hose ends passing to each other through the blocks behind them: stop asking after a few rounds
    private static final int MAX_DEPTH = 4;
    private static int depth;

    private final NozzleSocketBlockEntity socket;

    public HoseFluidPassage(NozzleSocketBlockEntity socket) {
        this.socket = socket;
    }

    // where the way ends: the connector at the other side, or the plug hanging loose there
    private record Far(@Nullable NozzleSocketBlockEntity socket, @Nullable HoseNozzleBlockEntity loose) {
    }

    // null while the way is broken somewhere
    @Nullable
    private Far farEnd() {
        if (!(socket.getLevel() instanceof ServerLevel level)) {
            return null;
        }
        HoseNozzleBlockEntity plug = socket.dockedNozzle();
        Set<BlockPos> seen = new HashSet<>();
        while (plug != null && seen.size() < MAX_PLUGS && seen.add(plug.getBlockPos())) {
            HoseNozzleBlockEntity other = otherEnd(level, plug);
            if (other == null) {
                return null;
            }
            seen.add(other.getBlockPos());
            if (other.dockedTarget() instanceof NozzleSocketBlockEntity end) {
                return end != socket && end.isFluid() ? new Far(end, null) : null;
            }
            plug = coupledTo(level, other);
            if (plug == null && !other.isDocked()) {
                return new Far(null, other);
            }
        }
        return null;
    }

    // the plug at the other end of the hose on this plug
    @Nullable
    private static HoseNozzleBlockEntity otherEnd(ServerLevel level, HoseNozzleBlockEntity plug) {
        SubLevel sub = Sable.HELPER.getContaining(plug);
        if (sub == null) {
            return null;
        }
        for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
            if (!cable.fluid || !cable.touches(sub.getUniqueId(), plug.getBlockPos())) {
                continue;
            }
            boolean atA = cable.subA.equals(sub.getUniqueId()) && cable.posA.equals(plug.getBlockPos());
            BlockPos far = atA ? cable.posB : cable.posA;
            return level.getBlockEntity(far) instanceof HoseNozzleBlockEntity other ? other : null;
        }
        return null;
    }

    // the plug this one is coupled to face to face, either way round
    @Nullable
    private static HoseNozzleBlockEntity coupledTo(ServerLevel level, HoseNozzleBlockEntity plug) {
        if (plug.dockedTarget() instanceof PlugCoupling coupling) {
            return coupling.partner();
        }
        BlockPos from = PlugCoupling.coupledFrom(plug);
        return from != null && level.getBlockEntity(from) instanceof HoseNozzleBlockEntity other ? other : null;
    }

    // what the block a hose end is fixed to holds fluid in, null when it holds none (a pipe, a pump, air)
    @Nullable
    private static IFluidHandler behind(NozzleSocketBlockEntity end) {
        if (end.getLevel() == null) {
            return null;
        }
        Direction facing = end.getBlockState().getValue(NozzleSocketBlock.FACING);
        return end.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, end.getBlockPos().relative(facing),
                facing.getOpposite());
    }

    // a hose end's buffer runs into the block behind it whenever that block takes fluid
    public static void emptyBuffer(NozzleSocketBlockEntity end) {
        IFluidHandler target = behind(end);
        if (target == null || target instanceof HoseFluidPassage) {
            return;
        }
        int moved = target.fill(end.buffer.getFluid().copy(), FluidAction.EXECUTE);
        if (moved > 0) {
            end.buffer.drain(moved, FluidAction.EXECUTE);
        }
    }

    @Override
    public int getTanks() {
        return 1;
    }

    @Override
    public FluidStack getFluidInTank(int tank) {
        return socket.buffer.getFluid();
    }

    @Override
    public int getTankCapacity(int tank) {
        return NozzleSocketBlockEntity.BUFFER_CAPACITY;
    }

    @Override
    public boolean isFluidValid(int tank, FluidStack stack) {
        return true;
    }

    @Override
    public int fill(FluidStack resource, FluidAction action) {
        if (resource.isEmpty() || ++depth > MAX_DEPTH) {
            depth--;
            return 0;
        }
        try {
            Far way = farEnd();
            if (way == null) {
                return 0;
            }
            if (way.loose() != null) {
                return way.loose().spray.accept((ServerLevel) socket.getLevel(), resource, action.execute());
            }
            NozzleSocketBlockEntity far = way.socket();
            int filled = 0;
            IFluidHandler target = behind(far);
            if (target != null) {
                filled = target.fill(resource.copy(), action);
            }
            if (filled < resource.getAmount()) {
                filled += far.buffer.fill(resource.copyWithAmount(resource.getAmount() - filled), action);
            }
            return filled;
        } finally {
            depth--;
        }
    }

    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        if (resource.isEmpty()) {
            return FluidStack.EMPTY;
        }
        FluidStack own = socket.buffer.drain(resource, action);
        if (own.getAmount() >= resource.getAmount()) {
            return own;
        }
        FluidStack more = drainFar(resource.copyWithAmount(resource.getAmount() - own.getAmount()), action);
        return merge(own, more);
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        if (maxDrain <= 0) {
            return FluidStack.EMPTY;
        }
        FluidStack own = socket.buffer.drain(maxDrain, action);
        if (own.getAmount() >= maxDrain) {
            return own;
        }
        // only more of the same fluid
        FluidStack more = own.isEmpty() ? drainFar(maxDrain, action)
                : drainFar(own.copyWithAmount(maxDrain - own.getAmount()), action);
        return merge(own, more);
    }

    private FluidStack drainFar(FluidStack resource, FluidAction action) {
        IFluidHandler source = farSource();
        try {
            return source == null ? FluidStack.EMPTY : source.drain(resource, action);
        } finally {
            depth--;
        }
    }

    private FluidStack drainFar(int maxDrain, FluidAction action) {
        IFluidHandler source = farSource();
        try {
            return source == null ? FluidStack.EMPTY : source.drain(maxDrain, action);
        } finally {
            depth--;
        }
    }

    // what is behind the other end, to draw from; enters one level deeper, the caller leaves it again
    @Nullable
    private IFluidHandler farSource() {
        if (++depth > MAX_DEPTH) {
            return null;
        }
        Far way = farEnd();
        return way == null || way.socket() == null ? null : behind(way.socket());
    }

    private static FluidStack merge(FluidStack a, FluidStack b) {
        if (a.isEmpty()) {
            return b;
        }
        if (b.isEmpty() || !FluidStack.isSameFluidSameComponents(a, b)) {
            return a;
        }
        return a.copyWithAmount(a.getAmount() + b.getAmount());
    }
}
