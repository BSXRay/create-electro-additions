package com.createelectroadditions.compat.powergrid;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleDockService;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.patryk3211.powergrid.electricity.GlobalElectricNetworks;
import org.patryk3211.powergrid.electricity.base.ElectricBehaviour;
import org.patryk3211.powergrid.electricity.base.IElectric;
import org.patryk3211.powergrid.electricity.base.IElectricEntity;
import org.patryk3211.powergrid.electricity.base.ITerminalPlacement;
import org.patryk3211.powergrid.electricity.base.TerminalBoundingBox;
import org.patryk3211.powergrid.electricity.deviceconnector.IAcceptConnector;
import org.patryk3211.powergrid.electricity.sim.ElectricWire;
import org.patryk3211.powergrid.electricity.sim.node.ProvidedVoltageSourceCoupling;
import org.patryk3211.powergrid.electricity.wire.BlockWireEndpoint;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

// everything that touches power grid. only loaded when power grid is installed, see PowerGridCompat.
final class PowerGridBridge {

    // the plug's two contacts are near ideal
    private static final float CONTACT_RESISTANCE = 0.01f;
    private static final int CONDUCTORS = 2;

    private static final TerminalBoundingBox[] TERMINALS = {
            new TerminalBoundingBox(Component.literal("+"), 7.0, 7.0, 7.0, 8.0, 8.0, 8.0),
            new TerminalBoundingBox(Component.literal("-"), 8.0, 7.0, 8.0, 9.0, 8.0, 9.0),
    };

    // the contacts each plug has made in power grid
    private static final Map<Nozzle, Contacts> CONTACTS = new WeakHashMap<>();
    private static boolean warned;

    private record Contacts(BlockPos pos, int[] terminals, ElectricWire[] wires) {
        boolean matches(DockContacts dock) {
            return pos.equals(dock.pos()) && Arrays.equals(terminals, dock.nodes());
        }

        boolean intact() {
            for (ElectricWire wire : wires) {
                if (wire == null || wire.getNetwork() == null) {
                    return false;
                }
            }
            return true;
        }

        void remove() {
            for (ElectricWire wire : wires) {
                if (wire != null) {
                    wire.remove();
                }
            }
        }
    }

    private PowerGridBridge() {
    }

    static HoseNozzleBlock nozzleBlock(BlockBehaviour.Properties properties) {
        return new NozzleBlock(properties);
    }

    static HoseNozzleBlockEntity nozzleEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        return new Nozzle(type, pos, state);
    }

    static boolean isConsumer(BlockState state) {
        // a block with terminals of its own, or one that is otherwise only powered through a device connector
        return state.getBlock() instanceof IElectric electric && !(state.getBlock() instanceof HoseNozzleBlock)
                && (electric.terminalCount() >= CONDUCTORS || state.getBlock() instanceof IAcceptConnector);
    }

    static int[] terminalsNearest(BlockState state, Vec3 normal) {
        if (!(state.getBlock() instanceof IElectric electric)) {
            return new int[0];
        }
        int count = electric.terminalCount();
        if (count < CONDUCTORS) {
            // powered through a connector: the plug takes the connector's place on the block's two inputs
            return new int[]{0, 1};
        }
        Vec3[] origins = new Vec3[count];
        Vec3 mean = Vec3.ZERO;
        int known = 0;
        for (int i = 0; i < count; i++) {
            try {
                ITerminalPlacement terminal = electric.terminal(state, i);
                origins[i] = terminal == null ? null : terminal.getOrigin();
            } catch (RuntimeException e) {
                origins[i] = null;
            }
            if (origins[i] != null) {
                mean = mean.add(origins[i]);
                known++;
            }
        }
        Vec3 center = known == 0 ? Vec3.ZERO : mean.scale(1.0 / known);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            order.add(i);
        }
        // the terminals furthest toward the docked side, ties by index so a two terminal block keeps + and -
        order.sort(Comparator.<Integer>comparingDouble(i -> origins[i] == null ? 0.0 : -origins[i].subtract(center).dot(normal))
                .thenComparingInt(i -> i));
        return order.stream().limit(CONDUCTORS).mapToInt(Integer::intValue).sorted().toArray();
    }

    // makes and keeps up the contacts of every plug pressed against a power grid block, and passes the current
    // each one draws back to electro energetics
    static void tick(ServerLevel level) {
        for (HoseNozzleBlockEntity be : List.copyOf(NozzleDockService.all())) {
            if (be.getLevel() != level || !(be instanceof Nozzle nozzle)) {
                continue;
            }
            DockContacts dock = nozzle.isRemoved() ? null : nozzle.dockedContacts();
            if (dock != null && !dock.powerGrid()) {
                dock = null;
            }
            Contacts made = CONTACTS.get(nozzle);
            if (made != null && (dock == null || !made.matches(dock) || !made.intact())) {
                made.remove();
                CONTACTS.remove(nozzle);
                made = null;
            }
            if (dock == null) {
                PowerGridCompat.unplugged(level, nozzle.getBlockPos());
                continue;
            }
            if (made == null) {
                made = connect(level, nozzle.getBlockPos(), dock);
                if (made == null) {
                    continue;
                }
                CONTACTS.put(nozzle, made);
            }
            PowerGridCompat.Line line = PowerGridCompat.line(level, nozzle.getBlockPos());
            if (nozzle.measure(line)) {
                PowerGridCompat.exchange(line);
                int signCee = Math.abs(line.vCee) < 1.0 ? 0 : (int) Math.signum(line.vCee);
                int signPg = Math.abs(line.vPg) < 1.0 ? 0 : (int) Math.signum(line.vPg);
                boolean flipped = signCee * line.signCee < 0 || signPg * line.signPg < 0;
                if (signCee != 0) {
                    line.signCee = signCee;
                }
                if (signPg != 0) {
                    line.signPg = signPg;
                }
                if (flipped || level.getGameTime() % 40 == 0) {
                    CreateElectroAdditions.LOGGER.debug((flipped ? "[pg bridge] FLIP " : "[pg bridge] ") + "{} wire: e={} v={} i={} | block: e={} v={} i={} | z={}",
                            nozzle.getBlockPos().toShortString(), fmt(line.eCee), fmt(line.vCee), fmt(line.iCee),
                            fmt(line.ePg), fmt(line.vPg), fmt(line.iPg), fmt(line.z));
                }
            }
        }
        // plugs that were broken or unloaded let go of their contacts
        for (Map.Entry<Nozzle, Contacts> entry : List.copyOf(CONTACTS.entrySet())) {
            if (entry.getKey().isRemoved()) {
                entry.getValue().remove();
                CONTACTS.remove(entry.getKey());
            }
        }
    }

    private static String fmt(double value) {
        return String.format("%.3f", value);
    }

    @Nullable
    private static Contacts connect(ServerLevel level, BlockPos nozzlePos, DockContacts dock) {
        ElectricWire[] wires = new ElectricWire[CONDUCTORS];
        try {
            for (int i = 0; i < CONDUCTORS && i < dock.nodes().length; i++) {
                wires[i] = GlobalElectricNetworks.makeSimpleConnection(level, new BlockWireEndpoint(nozzlePos, i),
                        new BlockWireEndpoint(dock.pos(), dock.nodes()[i]), CONTACT_RESISTANCE);
            }
        } catch (RuntimeException e) {
            for (ElectricWire wire : wires) {
                if (wire != null) {
                    wire.remove();
                }
            }
            if (!warned) {
                warned = true;
                CreateElectroAdditions.LOGGER.warn("Could not plug into the power grid block at {}", dock.pos(), e);
            }
            return null;
        }
        return new Contacts(dock.pos(), dock.nodes().clone(), wires);
    }

    // the plug as a power grid block: two terminals with a voltage source between them, nothing else. nobody wires
    // to it by hand, it is only ever connected by pressing it against a block
    static final class NozzleBlock extends HoseNozzleBlock implements IElectric {

        NozzleBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        public int terminalCount() {
            return CONDUCTORS;
        }

        @Override
        public ITerminalPlacement terminal(BlockState state, int index) {
            return TERMINALS[index];
        }

        @Override
        public boolean accepts(ItemStack stack) {
            return false;
        }
    }

    static final class Nozzle extends HoseNozzleBlockEntity implements IElectricEntity {

        @Nullable private ProvidedVoltageSourceCoupling source;

        Nozzle(BlockEntityType<?> type, BlockPos pos, BlockState state) {
            super(type, pos, state);
        }

        @Override
        public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
            super.addBehaviours(behaviours);
            behaviours.add(new ElectricBehaviour(this));
        }

        @Override
        public void buildCircuit(CircuitBuilder builder) {
            builder.setTerminalCount(CONDUCTORS);
            // the line's end in power grid: a source behind the line impedance, both set from the wire's side
            source = new ProvidedVoltageSourceCoupling(builder.terminalNode(0), builder.terminalNode(1), 10.0f);
            source.setVoltageProvider(() -> {
                PowerGridCompat.Line line = plugged();
                if (line == null) {
                    return 0.0;
                }
                line.ePgUsed = line.ePg;
                return line.ePgUsed;
            });
            source.setResistanceProvider(() -> {
                PowerGridCompat.Line line = plugged();
                if (line == null) {
                    return 10.0;
                }
                line.zPgUsed = line.z;
                return line.zPgUsed;
            });
            builder.add(source);
        }

        @Nullable
        private PowerGridCompat.Line plugged() {
            DockContacts dock = level == null ? null : dockedContacts();
            return dock != null && dock.powerGrid() ? PowerGridCompat.line(level, worldPosition) : null;
        }

        // the voltage power grid solved across the plug
        boolean measure(PowerGridCompat.Line line) {
            ProvidedVoltageSourceCoupling s = source;
            if (s == null) {
                return false;
            }
            PowerGridCompat.pgSolved(line, s.getPositive().getVoltage() - s.getNegative().getVoltage());
            return true;
        }
    }
}
