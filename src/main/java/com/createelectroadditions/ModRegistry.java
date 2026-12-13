package com.createelectroadditions;

import com.createelectroadditions.nozzle.HoseNozzleBlock;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleSocketBlock;
import com.createelectroadditions.socket.NozzleSocketBlockEntity;
import com.createelectroadditions.socket.SocketConnectorDevice;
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
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<HoseNozzleBlockEntity>> HOSE_NOZZLE_BE =
            BLOCK_ENTITIES.register("hose_nozzle", () -> BlockEntityType.Builder.of(
                    (pos, state) -> com.createelectroadditions.compat.powergrid.PowerGridCompat.nozzleEntity(ModRegistry.HOSE_NOZZLE_BE.get(), pos, state),
                    HOSE_NOZZLE.get()).build(null));

    public static final DeferredHolder<Block, NozzleSocketBlock> NOZZLE_SOCKET =
            BLOCKS.register("industrial_nozzle_socket", () -> new NozzleSocketBlock(metallic()));
    public static final DeferredHolder<Item, BlockItem> NOZZLE_SOCKET_ITEM =
            ITEMS.registerSimpleBlockItem(NOZZLE_SOCKET);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NozzleSocketBlockEntity>> NOZZLE_SOCKET_BE =
            BLOCK_ENTITIES.register("nozzle_socket", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new NozzleSocketBlockEntity(ModRegistry.NOZZLE_SOCKET_BE.get(), pos, state),
                    NOZZLE_SOCKET.get()).build(null));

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
                        output.accept(HOSE_NOZZLE_ITEM.get());
                    })
                    .build());

    static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        TABS.register(modBus);
        DEVICES.register(modBus);
        WIRE_TYPES.register(modBus);
    }
}
