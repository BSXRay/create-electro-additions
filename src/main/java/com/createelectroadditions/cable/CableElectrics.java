package com.createelectroadditions.cable;

import com.createelectroadditions.ModConfig;
import com.createelectroadditions.ModRegistry;
import com.createelectroadditions.dock.DockContacts;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleDockService;
import com.createelectroadditions.socket.NozzleSocketBlock;
import com.george_vi.electroenergetics.CEEDamageTypes;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import com.george_vi.electroenergetics.simulation.WireType;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.george_vi.electroenergetics.simulation.infrastructure.WireData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// the electrical side of the nozzle wire: two conductors through electro energetics, the plug contacts of docked
// nozzles, heat for the renderer and the shock when the insulation is overvolted
public final class CableElectrics {

    // node 0 to 4 of a nozzle, each runs to the same node of the other nozzle and to the socket pin it is docked on:
    // L1 or +, N or -, L2, L3 and the data line. a plain socket or a device only uses the first two
    private static final int CONDUCTORS = 5;
    // the conductor that only a socket with a data pin uses, see DataCables
    private static final int DATA_CONDUCTOR = 4;
    // how close a body must come to the wire to touch it
    private static final double TOUCH_DISTANCE = 0.35;
    private static final double LENGTH_SYNC_STEP = 0.25;

    private record NodeKey(ResourceKey<Level> dimension, BlockPos pos) {}

    private static final Map<NodeKey, Double> VOLTAGES = new ConcurrentHashMap<>();
    private static final Map<NodeKey, Double> CURRENTS = new ConcurrentHashMap<>();
    // the same, for each conductor on its own: L1, N, L2, L3, data
    private static final Map<NodeKey, double[]> CONDUCTOR_CURRENTS = new ConcurrentHashMap<>();

    private CableElectrics() {
    }

    // --- voltages the nozzle devices report after each solve ---

    public static void recordVoltage(Level level, BlockPos pos, double voltage) {
        VOLTAGES.put(new NodeKey(level.dimension(), pos.immutable()), voltage);
    }

    public static void forget(Level level, BlockPos pos) {
        VOLTAGES.remove(new NodeKey(level.dimension(), pos));
        CURRENTS.remove(new NodeKey(level.dimension(), pos));
        CONDUCTOR_CURRENTS.remove(new NodeKey(level.dimension(), pos));
    }

    public static double voltage(Level level, BlockPos pos) {
        return VOLTAGES.getOrDefault(new NodeKey(level.dimension(), pos), 0.0);
    }

    // the most current any conductor of this nozzle carried in the last solve: through the wire or through the plug
    public static void recordCurrent(ServerLevel level, BlockPos pos, SimulationResults results) {
        double amps = 0.0;
        double[] each = new double[CONDUCTORS];
        for (NozzleCable cable : cablesAt(level, pos)) {
            for (int i = 0; i < CONDUCTORS; i++) {
                InWorldNodeConnection c = conductor(cable, i);
                double a = currentThrough(results, c.node1(), c.node2());
                amps = Math.max(amps, a);
                each[i] = Math.max(each[i], a);
            }
        }
        if (level.getBlockEntity(pos) instanceof HoseNozzleBlockEntity nozzle) {
            DockContacts contacts = nozzle.dockedContacts();
            if (contacts != null && contacts.powerGrid()) {
                amps = Math.max(amps, com.createelectroadditions.compat.powergrid.PowerGridCompat.current(level, pos));
            } else if (contacts != null) {
                for (int i = 0; i < Math.min(CONDUCTORS, contacts.nodes().length); i++) {
                    if (contacts.nodes()[i] < 0) {
                        continue;
                    }
                    double a = currentThrough(results, new InWorldNode(i, pos),
                            new InWorldNode(contacts.nodes()[i], contacts.pos()));
                    amps = Math.max(amps, a);
                    each[i] = Math.max(each[i], a);
                }
            }
        }
        CONDUCTOR_CURRENTS.put(new NodeKey(level.dimension(), pos.immutable()), each);
        CURRENTS.put(new NodeKey(level.dimension(), pos.immutable()), amps);
    }

    // the wires on each plug, gathered once a tick: every plug asks after each solve
    private static final Map<ResourceKey<Level>, Map<BlockPos, List<NozzleCable>>> BY_PLUG = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Long> BY_PLUG_TICK = new ConcurrentHashMap<>();

    private static List<NozzleCable> cablesAt(ServerLevel level, BlockPos pos) {
        long now = level.getGameTime();
        if (BY_PLUG_TICK.getOrDefault(level.dimension(), Long.MIN_VALUE) != now) {
            Map<BlockPos, List<NozzleCable>> map = new java.util.HashMap<>();
            for (NozzleCable cable : NozzleCableSavedData.get(level).all()) {
                map.computeIfAbsent(cable.posA, k -> new java.util.ArrayList<>(2)).add(cable);
                if (!cable.posB.equals(cable.posA)) {
                    map.computeIfAbsent(cable.posB, k -> new java.util.ArrayList<>(2)).add(cable);
                }
            }
            BY_PLUG.put(level.dimension(), map);
            BY_PLUG_TICK.put(level.dimension(), now);
        }
        return BY_PLUG.get(level.dimension()).getOrDefault(pos, List.of());
    }

    // the current on each conductor of this nozzle in the last solve, L1, N, L2, L3 and data
    public static double[] conductorCurrents(Level level, BlockPos pos) {
        double[] each = CONDUCTOR_CURRENTS.get(new NodeKey(level.dimension(), pos));
        return each == null ? new double[CONDUCTORS] : each.clone();
    }

    public static double current(Level level, BlockPos pos) {
        return CURRENTS.getOrDefault(new NodeKey(level.dimension(), pos), 0.0);
    }

    private static double currentThrough(SimulationResults results, InWorldNode a, InWorldNode b) {
        try {
            double amps = Math.abs(results.getCurrentThrough(a, b));
            return Double.isFinite(amps) ? amps : 0.0;
        } catch (RuntimeException e) {
            // no such conductor in this solve
            return 0.0;
        }
    }

    // --- the wire's two conductors ---

    private static InWorldNodeConnection conductor(NozzleCable cable, int i) {
        return new InWorldNodeConnection(new InWorldNode(i, cable.posA), new InWorldNode(i, cable.posB));
    }

    private static void ensureNodes(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ElectricalDeviceBlock<?> device) {
            device.ensureNodesExist(level, pos, state);
        }
    }

    public static boolean isConnected(ServerLevel level, NozzleCable cable) {
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        for (int i = 0; i < CONDUCTORS; i++) {
            if (!sd.isConnected(new InWorldNode(i, cable.posA), new InWorldNode(i, cable.posB))) {
                return false;
            }
        }
        return true;
    }

    public static void connect(ServerLevel level, NozzleCable cable, double length) {
        ensureNodes(level, cable.posA);
        ensureNodes(level, cable.posB);
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        WireType type = ModRegistry.NOZZLE_CABLE_WIRE.get();
        for (int i = 0; i < CONDUCTORS; i++) {
            InWorldNode a = new InWorldNode(i, cable.posA);
            InWorldNode b = new InWorldNode(i, cable.posB);
            if (!sd.isConnected(a, b)) {
                sd.connect(a, b, WireData.ofLength(type, Math.max(1.0, length)));
            }
        }
    }

    // electro energetics tears a moving wire once its ends drift past 1.4 times its stored length, and it also
    // derives the resistance from that length. so the stored length follows the rope's real length.
    public static void updateLength(ServerLevel level, NozzleCable cable, double length) {
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        for (int i = 0; i < CONDUCTORS; i++) {
            InWorldNodeConnection c = conductor(cable, i);
            if (!sd.isConnected(c.node1(), c.node2())) {
                continue;
            }
            WireData data = sd.getConnectionData(c);
            if (data != null && Math.abs(data.length - length) > LENGTH_SYNC_STEP) {
                data.length = length;
                sd.setConnectionData(c, data);
            }
        }
    }

    public static void disconnect(ServerLevel level, NozzleCable cable) {
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        for (int i = 0; i < CONDUCTORS; i++) {
            InWorldNodeConnection c = conductor(cable, i);
            if (sd.isConnected(c.node1(), c.node2())) {
                sd.removeConnectionNoDrops(c);
            }
        }
    }

    // 0 when cold, 1 at the temperature where electro energetics burns the wire through
    public static float heat(ServerLevel level, NozzleCable cable) {
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        float heat = 0f;
        for (int i = 0; i < CONDUCTORS; i++) {
            InWorldNodeConnection c = conductor(cable, i);
            if (!sd.isConnected(c.node1(), c.node2())) {
                continue;
            }
            WireData data = sd.getConnectionData(c);
            if (data != null) {
                heat = Math.max(heat, (float) (data.temperature() / data.wireType().getMaxTemperature()));
            }
        }
        return heat;
    }

    // --- plug contacts between docked nozzles and their sockets ---

    public static void updateContacts(ServerLevel level) {
        InfrastructureSavedData sd = InfrastructureSavedData.load(level);
        WireType plain = ModRegistry.NOZZLE_CONTACT_WIRE.get();
        WireType dataContact = ModRegistry.NOZZLE_DATA_CONTACT_WIRE.get();
        for (HoseNozzleBlockEntity nozzle : List.copyOf(NozzleDockService.all())) {
            if (nozzle.getLevel() != level || nozzle.isRemoved() || nozzle.isFluid()) {
                continue;
            }
            BlockPos nozzlePos = nozzle.getBlockPos();
            // a socket's pins or the nodes of a device the nozzle is pressed against
            DockContacts contacts = nozzle.dockedContacts();
            if (contacts != null && contacts.powerGrid()) {
                // made in power grid, see PowerGridCompat
                contacts = null;
            }
            // the data pin's contact lets the computercraft addon's data cables through, see DataCables
            // a coupled plug passes data straight on too
            boolean dataPin = contacts != null && (level.getBlockState(contacts.pos()).getBlock() instanceof NozzleSocketBlock socket
                    && socket.isData() || level.getBlockEntity(contacts.pos()) instanceof HoseNozzleBlockEntity
                    || level.getBlockState(contacts.pos()).getBlock() instanceof com.createelectroadditions.socket.PowerStripBlock);
            // a plug coupled onto this one makes its contacts with this plug's conductors itself, they stay
            BlockPos coupledFrom = com.createelectroadditions.dock.PlugCoupling.coupledFrom(nozzle);
            for (int i = 0; i < CONDUCTORS; i++) {
                InWorldNode own = new InWorldNode(i, nozzlePos);
                InWorldNode coupled = coupledFrom == null ? null : new InWorldNode(i, coupledFrom);
                WireType contact = dataPin && i == DATA_CONDUCTOR ? dataContact : plain;
                InWorldNode wanted = contacts == null || i >= contacts.nodes().length || contacts.nodes()[i] < 0 ? null
                        : new InWorldNode(contacts.nodes()[i], contacts.pos());
                for (InWorldNodeConnection c : List.copyOf(sd.getConnections(own))) {
                    WireData data = sd.getConnectionData(c);
                    if (data == null || data.wireType() != plain && data.wireType() != dataContact) {
                        continue;
                    }
                    InWorldNode other = c.node1().equals(own) ? c.node2() : c.node1();
                    if (other.equals(coupled)) {
                        continue;
                    }
                    if (!other.equals(wanted) || data.wireType() != contact) {
                        sd.removeConnectionNoDrops(c);
                    }
                }
                if (wanted != null && !sd.isConnected(own, wanted)) {
                    ensureNodes(level, nozzlePos);
                    ensureNodes(level, contacts.pos());
                    sd.connect(own, wanted, WireData.ofLength(contact, 0.25));
                }
            }
        }
    }

    // --- shock ---

    // anyone touching a wire whose voltage to ground beats the insulation takes damage from the excess voltage
    public static void shock(ServerLevel level, NozzleCable cable, List<Vector3d> points) {
        if (points.size() < 2) {
            return;
        }
        double excess = Math.max(voltage(level, cable.posA), voltage(level, cable.posB)) - ModConfig.insulationVoltage();
        if (excess <= 0) {
            return;
        }
        float damage = (float) Math.max(0.5, excess / 1000.0 * ModConfig.shockDamagePerKilovolt());
        AABB box = null;
        for (Vector3d p : points) {
            AABB pointBox = new AABB(p.x, p.y, p.z, p.x, p.y, p.z);
            box = box == null ? pointBox : box.minmax(pointBox);
        }
        DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(CEEDamageTypes.HV_ELECTROCUTION));
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, box.inflate(1.0))) {
            if (entity instanceof ServerPlayer player && (player.isCreative() || player.isSpectator())) {
                continue;
            }
            Vec3 touch = touchPoint(entity.getBoundingBox(), points);
            if (touch == null) {
                continue;
            }
            if (entity.hurt(source, damage)) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, touch.x, touch.y, touch.z, 12, 0.1, 0.1, 0.1, 0.2);
                level.playSound(null, touch.x, touch.y, touch.z, com.george_vi.electroenergetics.CEESoundEvents.SHORT_ARC.get(), SoundSource.BLOCKS,
                        0.9f, 0.9f + level.random.nextFloat() * 0.2f);
            }
        }
    }

    @Nullable
    private static Vec3 touchPoint(AABB body, List<Vector3d> points) {
        AABB reach = body.inflate(TOUCH_DISTANCE);
        for (int i = 0; i < points.size() - 1; i++) {
            Vector3d a = points.get(i);
            Vector3d b = points.get(i + 1);
            // sample the segment, points are about a block apart and the reach is a third of a block
            for (int s = 0; s <= 4; s++) {
                double t = s / 4.0;
                Vec3 p = new Vec3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
                if (reach.contains(p)) {
                    return p;
                }
            }
        }
        return null;
    }

    // --- burning through ---

    public static void burnEffects(ServerLevel level, List<Vector3d> points) {
        for (int i = 0; i < points.size(); i++) {
            Vector3d p = points.get(i);
            level.sendParticles(ParticleTypes.LARGE_SMOKE, p.x, p.y, p.z, 4, 0.15, 0.15, 0.15, 0.02);
            level.sendParticles(ParticleTypes.FLAME, p.x, p.y, p.z, 3, 0.1, 0.1, 0.1, 0.01);
        }
        if (!points.isEmpty()) {
            Vector3d mid = points.get(points.size() / 2);
            level.playSound(null, mid.x, mid.y, mid.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 1.0f, 0.8f);
        }
    }
}
