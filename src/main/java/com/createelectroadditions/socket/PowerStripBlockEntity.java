package com.createelectroadditions.socket;

import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.dock.DockPolling;
import com.createelectroadditions.dock.HorizontalDockPoint;
import com.createelectroadditions.dock.PlugSeat;
import com.createelectroadditions.dock.PlugSeatHost;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3d;
import org.joml.Quaterniond;

import java.util.List;

// the four ports of a power strip, each a seat a plug docks into like a socket's, see PowerStripBlock
public class PowerStripBlockEntity extends SmartBlockEntity implements PlugSeatHost,
        com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation {

    private static final int PORTS = 4;
    private static final int RELINK_WAIT_TICKS = 200;
    // the plug's center stands this far out from the block's center, and this far below it, see power_strip.json
    private static final double OUT = 14.0 / 16.0;
    private static final double DOWN = 3.0 / 16.0;

    private final Port[] ports = new Port[PORTS];
    // the main switch, then one for each output in port order
    private final boolean[] switches = {true, true, true, true};
    // the current through the plug at the input, synced for the ammeter
    // the current on L1, L2 and L3 at the input, and whether the plug there carries three phases
    private final float[] phases = new float[3];
    // server only: L1, L2 and L3 through the main switch in the last solve, see SocketConnectorDevice
    private final double[] measured = new double[3];
    private final float[] sentPhases = {-1, -1, -1};
    private boolean threePhase;
    // client only: the needle, 0 at rest to 1 at the config's max current, chasing the current
    private float needle;
    private float lastNeedle;

    public PowerStripBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        for (int i = 0; i < PORTS; i++) {
            ports[i] = new Port(i);
        }
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    private Direction side(int index) {
        return PowerStripBlock.ports(getBlockState())[index];
    }

    @Override
    public void tick() {
        com.createelectroadditions.perf.Perf perf = com.createelectroadditions.perf.Perf.of(level);
        long started = perf.start();
        try {
            tickTimed();
        } finally {
            perf.end("tick power strip", started);
        }
    }

    private void tickTimed() {
        super.tick();
        if (level == null) {
            return;
        }
        if (level.isClientSide) {
            lastNeedle = needle;
            float full = (float) com.createelectroadditions.ModConfig.maxCurrent();
            float target = Math.min(1.0f, average() / full);
            needle += (target - needle) * 0.125f;
            return;
        }
        if (level.getGameTime() % 5 == 0 && level instanceof net.minecraft.server.level.ServerLevel server) {
            syncSwitches(server);
            HoseNozzleBlockEntity in = ports[0].plug;
            boolean plugged = in != null && !in.isRemoved() && ports[0].docked;
            // the current the device measured through the main switch, none once nothing is plugged in
            for (int i = 0; i < 3; i++) {
                phases[i] = plugged ? (float) measured[i] : 0.0f;
            }
            boolean three = plugged && in.getBlockState().getBlock() instanceof com.createelectroadditions.nozzle.HoseNozzleBlock
                    && (phases[1] > 0.01f || phases[2] > 0.01f);
            boolean changed = three != threePhase;
            threePhase = three;
            for (int i = 0; i < 3; i++) {
                // a change of a hundredth of an amp or two percent shows, so small loads read right too
                if (Math.abs(phases[i] - sentPhases[i]) > Math.max(0.01f, sentPhases[i] * 0.02f)) {
                    changed = true;
                }
            }
            if (changed) {
                System.arraycopy(phases, 0, sentPhases, 0, 3);
                sendData();
            }
        }
        SubLevel stripSub = Sable.HELPER.getContaining(this);
        for (Port port : ports) {
            port.tick(stripSub);
        }
    }

    // on, each input node is joined to its output node by a contact; off, they part
    private void syncSwitches(net.minecraft.server.level.ServerLevel server) {
        BlockState state = getBlockState();
        var sd = com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData.load(server);
        // the power conductors run through the switches as parts of the circuit, see SocketConnectorDevice: only the
        // data line is still a contact, and the power contacts an older strip made come off
        link(server, sd, power(PowerStripBlock.INPUT), power(PowerStripBlock.BUS), false);
        link(server, sd, data(PowerStripBlock.INPUT), data(PowerStripBlock.BUS), switches[0]);
        for (int k = 0; k < 3; k++) {
            link(server, sd, power(PowerStripBlock.BUS), power(PowerStripBlock.outputNodes(k)), false);
            link(server, sd, data(PowerStripBlock.BUS), data(PowerStripBlock.outputNodes(k)), switches[k + 1]);
        }
        // the input once went straight to the first output, an older strip may still have those links
        link(server, sd, PowerStripBlock.INPUT, PowerStripBlock.outputNodes(0), false);
    }

    // L1, N, L2 and L3 of a set of five conductors, and the data line on its own
    private static int[] power(int[] nodes) {
        return java.util.Arrays.copyOf(nodes, 4);
    }

    private static int[] data(int[] nodes) {
        return new int[] {nodes[4]};
    }

    // joins each node of a to the same conductor's node of b by a contact, or parts them
    private void link(net.minecraft.server.level.ServerLevel server,
                      com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData sd, int[] a, int[] b, boolean on) {
        var contact = com.createelectroadditions.ModRegistry.NOZZLE_CONTACT_WIRE.get();
        for (int i = 0; i < a.length; i++) {
            var from = new com.george_vi.electroenergetics.foundation.nodes.InWorldNode(a[i], worldPosition);
            var to = new com.george_vi.electroenergetics.foundation.nodes.InWorldNode(b[i], worldPosition);
            boolean joined = sd.isConnected(from, to);
            if (on && !joined) {
                ((PowerStripBlock) getBlockState().getBlock()).ensureNodesExist(server, worldPosition, getBlockState());
                sd.connect(from, to, com.george_vi.electroenergetics.simulation.infrastructure.WireData.ofLength(contact, 0.25));
            } else if (!on && joined) {
                for (var c : List.copyOf(sd.getConnections(from))) {
                    if (c.node1().equals(to) || c.node2().equals(to)) {
                        sd.removeConnectionNoDrops(c);
                    }
                }
            }
        }
    }

    // what goggles show: the current through the input and the switch
    @Override
    public boolean addToGoggleTooltip(List<net.minecraft.network.chat.Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(net.minecraft.network.chat.Component.literal("    ")
                .append(net.minecraft.network.chat.Component.translatable("create_electro_additions.strip.header")));
        tooltip.add(net.minecraft.network.chat.Component.literal("     ")
                .append(net.minecraft.network.chat.Component.translatable("create_electro_additions.strip.current"))
                .withStyle(net.minecraft.ChatFormatting.GRAY));
        if (threePhase) {
            String[] names = {"L1", "L2", "L3"};
            for (int i = 0; i < 3; i++) {
                tooltip.add(ampLine(names[i] + "  ", phases[i]));
            }
            tooltip.add(net.minecraft.network.chat.Component.literal("     ")
                    .append(net.minecraft.network.chat.Component.translatable("create_electro_additions.strip.average"))
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
            tooltip.add(ampLine("", average()));
        } else {
            tooltip.add(ampLine("", phases[0]));
        }
        boolean on = switches[0];
        tooltip.add(net.minecraft.network.chat.Component.literal("     ")
                .append(net.minecraft.network.chat.Component.translatable(on ? "create_electro_additions.strip.on" : "create_electro_additions.strip.off"))
                .withStyle(on ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED));
        for (int k = 0; k < 3; k++) {
            boolean out = switches[k + 1];
            tooltip.add(net.minecraft.network.chat.Component.literal("     ")
                    .append(net.minecraft.network.chat.Component.translatable("create_electro_additions.strip.out" + (k + 1),
                            net.minecraft.network.chat.Component.translatable(out ? "create_electro_additions.strip.state_on" : "create_electro_additions.strip.state_off")))
                    .withStyle(out ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED));
        }
        return true;
    }

    // what the needle shows: the mean of the three phases, or the one current of a single phase plug
    private float average() {
        return threePhase ? (phases[0] + phases[1] + phases[2]) / 3.0f : phases[0];
    }

    private static net.minecraft.network.chat.Component ampLine(String label, float amps) {
        return net.minecraft.network.chat.Component.literal("     " + label)
                .append(net.minecraft.network.chat.Component.literal(String.format(java.util.Locale.ROOT, "%.2f ", amps)))
                .append(net.minecraft.network.chat.Component.translatable("electroenergetics.generic.amps"))
                .withStyle(net.minecraft.ChatFormatting.AQUA);
    }

    void measured(double[] amps) {
        System.arraycopy(amps, 0, measured, 0, 3);
    }

    public void toggle(int which) {
        switches[which] = !switches[which];
        level.playSound(null, worldPosition, net.minecraft.sounds.SoundEvents.LEVER_CLICK, net.minecraft.sounds.SoundSource.BLOCKS,
                0.4f, switches[which] ? 0.7f : 0.55f);
        if (level instanceof net.minecraft.server.level.ServerLevel server) {
            syncSwitches(server);
        }
        setChanged();
        sendData();
    }

    public boolean isOn(int which) {
        return switches[which];
    }

    public float getNeedle(float partialTicks) {
        return net.minecraft.util.Mth.lerp(partialTicks, lastNeedle, needle);
    }

    @Override
    @Nullable
    public PlugSeat relinkSeat(int index, HoseNozzleBlockEntity plug) {
        if (index < 0 || index >= PORTS) {
            return null;
        }
        Port port = ports[index];
        if (port.plug != null && !port.plug.isRemoved() && port.plug != plug) {
            return null;
        }
        port.docked = true;
        port.plug = plug;
        port.relinkUntil = -1;
        setChanged();
        return port;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        for (int i = 0; i < PORTS; i++) {
            tag.putBoolean("Docked" + i, ports[i].docked);
        }
        for (int i = 0; i < switches.length; i++) {
            tag.putBoolean("Switch" + i, switches[i]);
        }
        if (clientPacket) {
            for (int i = 0; i < 3; i++) {
                tag.putFloat("Amps" + i, phases[i]);
            }
            tag.putBoolean("ThreePhase", threePhase);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        for (int i = 0; i < PORTS; i++) {
            ports[i].docked = tag.getBoolean("Docked" + i);
        }
        for (int i = 0; i < switches.length; i++) {
            switches[i] = !tag.contains("Switch" + i) || tag.getBoolean("Switch" + i);
        }
        if (clientPacket) {
            for (int i = 0; i < 3; i++) {
                phases[i] = tag.getFloat("Amps" + i);
            }
            threePhase = tag.getBoolean("ThreePhase");
        }
    }

    private final class Port implements PlugSeat {

        private final int index;
        private boolean docked;
        @Nullable private HoseNozzleBlockEntity plug;
        private long relinkUntil = -1;

        Port(int index) {
            this.index = index;
        }

        void tick(@Nullable SubLevel stripSub) {
            long now = level.getGameTime();
            if (docked && (plug == null || plug.isRemoved())) {
                // after a reload the plug comes back as a new block entity and asks for this seat again, see
                // HoseNozzleBlockEntity.resumeDock. it is let go only if it never does
                if (relinkUntil < 0) {
                    relinkUntil = now + RELINK_WAIT_TICKS;
                } else if (now >= relinkUntil) {
                    relinkUntil = -1;
                    onUndocked();
                }
                return;
            }
            relinkUntil = -1;
            DockPolling.maybeUndock(docked, plug, n -> !n.isRemoved() && n.isDocked() && n.dockedTarget() == this, this::onUndocked);
            Vec3 anchor = seatAnchorLocal();
            DockPolling.poll(this, NozzleDockService.all(),
                    nozzle -> !nozzle.isRemoved() && !nozzle.isDocked() && nozzle.canRedock(now)
                            && !com.createelectroadditions.dock.PlugCoupling.isPartner(nozzle)
                            // a safety plug goes in only by hand: one pulled out by its cable must not fall back in
                            && (!nozzle.isLocking() || !nozzle.grabbers().isEmpty())
                            && !nozzle.isFluid(),
                    nozzle -> Sable.HELPER.getContaining(nozzle),
                    HoseNozzleBlockEntity::worldCenter,
                    (nozzle, sub) -> {
                        nozzle.dock(this, stripSub, anchor, getDockOrientation());
                        plug = nozzle;
                        onDocked();
                    });
        }

        @Override
        public BlockEntity seatHost() {
            return PowerStripBlockEntity.this;
        }

        @Override
        public int seatIndex() {
            return index;
        }

        @Override
        public Vec3 seatAnchorLocal() {
            Direction d = side(index);
            return Vec3.atCenterOf(worldPosition).add(d.getStepX() * OUT, -DOWN, d.getStepZ() * OUT);
        }

        @Override
        public Vec3 getDockPoint() {
            return HorizontalDockPoint.worldPoint(PowerStripBlockEntity.this, seatAnchorLocal());
        }

        // the plug points out of its port with its +z, where a safety plug shows locked, turned up
        @Override
        public Quaterniond getDockOrientation() {
            Direction d = side(index);
            double dx = d.getStepX();
            double dz = d.getStepZ();
            // x = out cross up, y = out, z = up
            Matrix3d m = new Matrix3d(-dz, 0.0, dx, dx, 0.0, dz, 0.0, 1.0, 0.0);
            return new Quaterniond().setFromUnnormalized(m).normalize();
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
            return !docked;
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
        public void onUndocked() {
            docked = false;
            plug = null;
            setChanged();
        }

        @Override
        public DockContacts contacts() {
            return new DockContacts(worldPosition, index == 0 ? PowerStripBlock.INPUT.clone() : PowerStripBlock.outputNodes(index - 1));
        }
    }
}
