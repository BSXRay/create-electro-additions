package com.createelectroadditions;

import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleSocketBlock;
import com.createelectroadditions.socket.NozzleSocketBlockEntity;
import com.createelectroadditions.socket.SocketConnectorDevice;
import com.createelectroadditions.socket.SocketKind;
import com.createelectroadditions.compat.ccaddon.DataCables;
import com.createelectroadditions.nozzle.NozzleDevice;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.CEERegistries;
import com.george_vi.electroenergetics.simulation.WireType;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.minecraft.world.item.Items;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import static com.createelectroadditions.CreateElectroAdditions.MODID;

public final class ModRegistry {
    private ModRegistry() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final DeferredRegister<SimulatedDeviceType<?>> DEVICES =
            DeferredRegister.create(CEERegistries.SIMULATED_DEVICE_TYPE, MODID);
    public static final DeferredRegister<net.minecraft.sounds.SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, MODID);
    public static final DeferredRegister<WireType> WIRE_TYPES =
            DeferredRegister.create(CEERegistries.WIRE_TYPE, MODID);

    // electro energetics draws its own wires from this model, empty because the physics rope is what you see
    public static final PartialModel INVISIBLE_WIRE = PartialModel.of(CreateElectroAdditions.id("block/invisible_wire"));

    private static BlockBehaviour.Properties metallic() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5f)
                .sound(SoundType.NETHERITE_BLOCK)
                .noOcclusion()
                .requiresCorrectToolForDrops();
    }

    public static final DeferredHolder<Block, HoseNozzleBlock> HOSE_NOZZLE =
            BLOCKS.register("hose_nozzle", () -> com.createelectroadditions.compat.powergrid.PowerGridCompat.nozzleBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> HOSE_NOZZLE_ITEM =
            ITEMS.registerSimpleBlockItem(HOSE_NOZZLE);
    // the industrial plug with a lock ring: it only holds in a locking socket once the ring is turned to locked
    public static final DeferredHolder<Block, HoseNozzleBlock> LOCKING_NOZZLE =
            BLOCKS.register("locking_nozzle", () -> com.createelectroadditions.compat.powergrid.PowerGridCompat.nozzleBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> LOCKING_NOZZLE_ITEM =
            ITEMS.registerSimpleBlockItem(LOCKING_NOZZLE);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<HoseNozzleBlockEntity>> HOSE_NOZZLE_BE =
            BLOCK_ENTITIES.register("hose_nozzle", () -> BlockEntityType.Builder.of(
                    (pos, state) -> com.createelectroadditions.compat.powergrid.PowerGridCompat.nozzleEntity(ModRegistry.HOSE_NOZZLE_BE.get(), pos, state),
                    HOSE_NOZZLE.get(), ModRegistry.LOCKING_NOZZLE.get()).build(null));

    public static final DeferredHolder<Block, NozzleSocketBlock> NOZZLE_SOCKET =
            BLOCKS.register("industrial_nozzle_socket", () -> new NozzleSocketBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> NOZZLE_SOCKET_ITEM =
            ITEMS.registerSimpleBlockItem(NOZZLE_SOCKET);
    public static final DeferredHolder<Block, NozzleSocketBlock> NOZZLE_SOCKET_THREE_PHASE =
            BLOCKS.register("industrial_nozzle_socket_three_phase", () -> new NozzleSocketBlock(metallic(), SocketKind.THREE_PHASE));
    public static final DeferredHolder<Item, BlockItem> NOZZLE_SOCKET_THREE_PHASE_ITEM =
            ITEMS.registerSimpleBlockItem(NOZZLE_SOCKET_THREE_PHASE);
    // the same two with a data pin, only with the computercraft addon, whose data cables they pass through the plug,
    // see DataCables
    public static final DeferredHolder<Block, NozzleSocketBlock> NOZZLE_SOCKET_DATA = DataCables.LOADED
            ? BLOCKS.register("industrial_nozzle_socket_data", () -> new NozzleSocketBlock(metallic(), SocketKind.DC_DATA)) : null;
    public static final DeferredHolder<Item, BlockItem> NOZZLE_SOCKET_DATA_ITEM =
            NOZZLE_SOCKET_DATA == null ? null : ITEMS.registerSimpleBlockItem(NOZZLE_SOCKET_DATA);
    public static final DeferredHolder<Block, NozzleSocketBlock> NOZZLE_SOCKET_THREE_PHASE_DATA = DataCables.LOADED
            ? BLOCKS.register("industrial_nozzle_socket_three_phase_data", () -> new NozzleSocketBlock(metallic(), SocketKind.THREE_PHASE_DATA)) : null;
    public static final DeferredHolder<Item, BlockItem> NOZZLE_SOCKET_THREE_PHASE_DATA_ITEM =
            NOZZLE_SOCKET_THREE_PHASE_DATA == null ? null : ITEMS.registerSimpleBlockItem(NOZZLE_SOCKET_THREE_PHASE_DATA);
    // --- fluid hose: the same plugs and sockets, carrying fluid instead of current ---

    public static final DeferredHolder<Block, com.createelectroadditions.nozzle.FluidNozzleBlock> FLUID_NOZZLE =
            BLOCKS.register("fluid_nozzle", () -> new com.createelectroadditions.nozzle.FluidNozzleBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> FLUID_NOZZLE_ITEM =
            ITEMS.registerSimpleBlockItem(FLUID_NOZZLE);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<HoseNozzleBlockEntity>> FLUID_NOZZLE_BE =
            BLOCK_ENTITIES.register("fluid_nozzle", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new HoseNozzleBlockEntity(ModRegistry.FLUID_NOZZLE_BE.get(), pos, state),
                    FLUID_NOZZLE.get()).build(null));
    // where a fluid hose plugs in: pumped into and drawn from, and fills the block behind it
    public static final DeferredHolder<Block, NozzleSocketBlock> HOSE_CONNECTOR =
            BLOCKS.register("hose_connector", () -> new NozzleSocketBlock(metallic(), SocketKind.FLUID));
    public static final DeferredHolder<Item, BlockItem> HOSE_CONNECTOR_ITEM =
            ITEMS.registerSimpleBlockItem(HOSE_CONNECTOR);
    // hung between two fluid plugs like the wire between two plugs
    // string lights: a wire with bulbs that hangs between two plugs, see cable/StringLights
    public static final DeferredHolder<Item, Item> STRING_LIGHTS = ITEMS.register("string_lights", () -> new Item(new Item.Properties()));
    public static final DeferredHolder<Item, Item> FLUID_HOSE =
            ITEMS.registerSimpleItem("fluid_hose");

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NozzleSocketBlockEntity>> NOZZLE_SOCKET_BE =
            BLOCK_ENTITIES.register("nozzle_socket", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new NozzleSocketBlockEntity(ModRegistry.NOZZLE_SOCKET_BE.get(), pos, state),
                    socketBlocks()).build(null));

    private static Block[] socketBlocks() {
        return NOZZLE_SOCKET_DATA == null
                ? new Block[] {NOZZLE_SOCKET.get(), NOZZLE_SOCKET_THREE_PHASE.get(), HOSE_CONNECTOR.get()}
                : new Block[] {NOZZLE_SOCKET.get(), NOZZLE_SOCKET_THREE_PHASE.get(), NOZZLE_SOCKET_DATA.get(),
                        NOZZLE_SOCKET_THREE_PHASE_DATA.get(), HOSE_CONNECTOR.get()};
    }

    // four sockets in a box, one input and three outputs: the static kind stays put, the physics kind is its own body
    public static final DeferredHolder<Block, com.createelectroadditions.socket.PowerStripBlock> POWER_STRIP =
            BLOCKS.register("power_strip", () -> new com.createelectroadditions.socket.PowerStripBlock(metallic(), false));
    public static final DeferredHolder<Item, BlockItem> POWER_STRIP_ITEM = ITEMS.registerSimpleBlockItem(POWER_STRIP);
    public static final DeferredHolder<Block, com.createelectroadditions.socket.PowerStripBlock> POWER_STRIP_PHYSICS =
            BLOCKS.register("power_strip_physics", () -> new com.createelectroadditions.socket.PowerStripBlock(metallic(), true));
    public static final DeferredHolder<Item, BlockItem> POWER_STRIP_PHYSICS_ITEM = ITEMS.registerSimpleBlockItem(POWER_STRIP_PHYSICS);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.createelectroadditions.socket.PowerStripBlockEntity>> POWER_STRIP_BE =
            BLOCK_ENTITIES.register("power_strip", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new com.createelectroadditions.socket.PowerStripBlockEntity(ModRegistry.POWER_STRIP_BE.get(), pos, state),
                    POWER_STRIP.get(), POWER_STRIP_PHYSICS.get()).build(null));

    // electro energetics' bulb, long and violet: it draws more power and makes the plants around it grow
    public static final DeferredHolder<Block, com.createelectroadditions.grow.GrowBulbBlock> GROW_BULB =
            BLOCKS.register("grow_bulb", () -> new com.createelectroadditions.grow.GrowBulbBlock(BlockBehaviour.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.COLOR_PURPLE).strength(0.3f)
                    .sound(net.minecraft.world.level.block.SoundType.GLASS).noOcclusion()
                    .lightLevel(state -> state.getValue(com.george_vi.electroenergetics.content.bulb.BulbBlock.LIGHT))));
    public static final DeferredHolder<Item, BlockItem> GROW_BULB_ITEM = ITEMS.registerSimpleBlockItem(GROW_BULB);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.createelectroadditions.grow.GrowBulbBlockEntity>> GROW_BULB_BE =
            BLOCK_ENTITIES.register("grow_bulb", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new com.createelectroadditions.grow.GrowBulbBlockEntity(ModRegistry.GROW_BULB_BE.get(), pos, state),
                    GROW_BULB.get()).build(null));
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<com.george_vi.electroenergetics.content.bulb.BulbDevice>> GROW_BULB_DEVICE =
            DEVICES.register("grow_bulb", () -> new SimulatedDeviceType<>(
                    CreateElectroAdditions.id("grow_bulb"),
                    (type, level, pos, sd) -> new com.createelectroadditions.grow.GrowBulbDevice(level, pos, sd, type)));

    // with Cold Sweat installed: the electric heater, in rows of up to three, and the thermostat that runs them
    private static final boolean HEAT = com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED;
    private static BlockBehaviour.Properties heaterProperties() {
        return BlockBehaviour.Properties.of().mapColor(net.minecraft.world.level.material.MapColor.METAL).strength(2.0f)
                .sound(net.minecraft.world.level.block.SoundType.METAL).noOcclusion().requiresCorrectToolForDrops();
    }
    public static final DeferredHolder<Block, com.createelectroadditions.heat.ElectricHeaterBlock> ELECTRIC_HEATER = HEAT
            ? BLOCKS.register("electric_heater", () -> new com.createelectroadditions.heat.ElectricHeaterBlock(heaterProperties())) : null;
    public static final DeferredHolder<Item, BlockItem> ELECTRIC_HEATER_ITEM = HEAT ? ITEMS.registerSimpleBlockItem(ELECTRIC_HEATER) : null;
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.createelectroadditions.heat.HeaterBlockEntity>> HEATER_BE = HEAT
            ? BLOCK_ENTITIES.register("electric_heater", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new com.createelectroadditions.heat.HeaterBlockEntity(ModRegistry.HEATER_BE.get(), pos, state),
                    ELECTRIC_HEATER.get()).build(null)) : null;
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<com.createelectroadditions.heat.HeaterDevice>> HEATER_DEVICE = HEAT
            ? DEVICES.register("electric_heater", () -> new SimulatedDeviceType<>(
                    CreateElectroAdditions.id("electric_heater"),
                    (type, level, pos, sd) -> new com.createelectroadditions.heat.HeaterDevice(level, pos, sd, type))) : null;
    public static final DeferredHolder<Block, com.createelectroadditions.heat.ThermostatBlock> THERMOSTAT = HEAT
            ? BLOCKS.register("thermostat", () -> new com.createelectroadditions.heat.ThermostatBlock(BlockBehaviour.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.METAL).strength(0.5f)
                    .sound(net.minecraft.world.level.block.SoundType.METAL).noOcclusion().noCollission())) : null;
    public static final DeferredHolder<Item, BlockItem> THERMOSTAT_ITEM = HEAT ? ITEMS.registerSimpleBlockItem(THERMOSTAT) : null;
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.createelectroadditions.heat.ThermostatBlockEntity>> THERMOSTAT_BE = HEAT
            ? BLOCK_ENTITIES.register("thermostat", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new com.createelectroadditions.heat.ThermostatBlockEntity(ModRegistry.THERMOSTAT_BE.get(), pos, state),
                    THERMOSTAT.get()).build(null)) : null;

    // a big tesla coil, four blocks high, that throws sparks around its toroid when fed with high voltage
    public static final DeferredHolder<Block, com.createelectroadditions.tesla.TeslaCoilBlock> TESLA_COIL =
            BLOCKS.register("tesla_coil", () -> new com.createelectroadditions.tesla.TeslaCoilBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> TESLA_COIL_ITEM = ITEMS.registerSimpleBlockItem(TESLA_COIL);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.createelectroadditions.tesla.TeslaCoilBlockEntity>> TESLA_COIL_BE =
            BLOCK_ENTITIES.register("tesla_coil", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new com.createelectroadditions.tesla.TeslaCoilBlockEntity(ModRegistry.TESLA_COIL_BE.get(), pos, state),
                    TESLA_COIL.get()).build(null));
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<com.createelectroadditions.tesla.TeslaCoilDevice>> TESLA_COIL_DEVICE =
            DEVICES.register("tesla_coil", () -> new SimulatedDeviceType<>(
                    CreateElectroAdditions.id("tesla_coil"),
                    (type, level, pos, sd) -> new com.createelectroadditions.tesla.TeslaCoilDevice(level, pos, sd, type)));

    // the tesla coil's sounds, made up in code as they play, see tesla/TeslaSounds
    public static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> TESLA_ZAP_SOUND = sound("tesla_coil.zap");
    public static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> TESLA_STRIKE_SOUND = sound("tesla_coil.strike");
    public static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> TESLA_HUM_SOUND = sound("tesla_coil.hum");

    private static DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> net.minecraft.sounds.SoundEvent.createVariableRangeEvent(CreateElectroAdditions.id(name)));
    }

    // electro energetics device behind the socket's two copper wire nodes
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<SocketConnectorDevice>> SOCKET_CONNECTOR_DEVICE =
            DEVICES.register("nozzle_socket_connector", () -> new SimulatedDeviceType<>(
                    CreateElectroAdditions.id("nozzle_socket_connector"),
                    (type, level, pos, sd) -> new SocketConnectorDevice(level, pos, sd, type)));

    // one conductor of the wire between two nozzles, limits come from this mod's config
    public static final DeferredHolder<WireType, WireType> NOZZLE_CABLE_WIRE = WIRE_TYPES.register("nozzle_cable",
            () -> new WireType.Builder(INVISIBLE_WIRE)
                    .resistance(() -> CEEWireTypes.HEAVILY_INSULATED.get().getResistance())
                    .droppedItem(() -> Items.AIR)
                    .spoolItem(() -> Items.AIR)
                    .insulationResistance(660_000)
                    // the shock is handled along the real rope by NozzleCables, electro energetics' own check never fires
                    .maxInsulationVoltage(() -> Double.MAX_VALUE)
                    .maxTemperature(ModConfig::maxTemperature)
                    .maxLength(() -> (int) Math.ceil(ModConfig.cableMaxLength() * 2))
                    .thickness(3 / 16f)
                    .build());

    // the plug contact between a docked nozzle and its socket
    public static final DeferredHolder<WireType, WireType> NOZZLE_CONTACT_WIRE = WIRE_TYPES.register("nozzle_contact",
            () -> new WireType.Builder(INVISIBLE_WIRE)
                    .resistance(() -> 0.001)
                    .droppedItem(() -> Items.AIR)
                    .spoolItem(() -> Items.AIR)
                    .insulationResistance(660_000)
                    .maxInsulationVoltage(() -> Double.MAX_VALUE)
                    .maxTemperature(() -> 1.0e9)
                    .maxLength(() -> 8)
                    .invulnerable()
                    .build());

    // the same contact on a data socket, the computercraft addon's data walk goes on through it, see DataCables
    public static final DeferredHolder<WireType, WireType> NOZZLE_DATA_CONTACT_WIRE = WIRE_TYPES.register("nozzle_data_contact",
            () -> new WireType.Builder(INVISIBLE_WIRE)
                    .resistance(() -> 0.001)
                    .droppedItem(() -> Items.AIR)
                    .spoolItem(() -> Items.AIR)
                    .insulationResistance(660_000)
                    .maxInsulationVoltage(() -> Double.MAX_VALUE)
                    .maxTemperature(() -> 1.0e9)
                    .maxLength(() -> 8)
                    .invulnerable()
                    .build());

    // the two conductor ends inside a hose nozzle
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<NozzleDevice>> NOZZLE_DEVICE =
            DEVICES.register("hose_nozzle", () -> new SimulatedDeviceType<>(
                    CreateElectroAdditions.id("hose_nozzle"),
                    (type, level, pos, sd) -> new NozzleDevice(level, pos, sd, type)));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + MODID))
                    .icon(() -> HOSE_NOZZLE_ITEM.get().getDefaultInstance())
                    .displayItems((params, output) -> {
                        output.accept(NOZZLE_SOCKET_ITEM.get());
                        output.accept(NOZZLE_SOCKET_THREE_PHASE_ITEM.get());
                        if (NOZZLE_SOCKET_DATA_ITEM != null) {
                            output.accept(NOZZLE_SOCKET_DATA_ITEM.get());
                            output.accept(NOZZLE_SOCKET_THREE_PHASE_DATA_ITEM.get());
                        }
                        output.accept(HOSE_NOZZLE_ITEM.get());
                        output.accept(LOCKING_NOZZLE_ITEM.get());
                        // electro energetics' heavily insulated wire, what a cable between two plugs is made of
                        output.accept(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(com.createelectroadditions.cable.NozzleCables.WIRE_ITEM));
                        output.accept(ModRegistry.STRING_LIGHTS.get());
                        output.accept(GROW_BULB_ITEM.get());
                        if (HEAT) {
                            output.accept(ELECTRIC_HEATER_ITEM.get());
                            output.accept(THERMOSTAT_ITEM.get());
                        }
                        output.accept(TESLA_COIL_ITEM.get());
                        output.accept(POWER_STRIP_ITEM.get());
                        output.accept(POWER_STRIP_PHYSICS_ITEM.get());
                        output.accept(HOSE_CONNECTOR_ITEM.get());
                        output.accept(FLUID_NOZZLE_ITEM.get());
                        output.accept(FLUID_HOSE.get());
                    })
                    .build());

    static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        TABS.register(modBus);
        DEVICES.register(modBus);
        WIRE_TYPES.register(modBus);
        SOUNDS.register(modBus);
    }
}
