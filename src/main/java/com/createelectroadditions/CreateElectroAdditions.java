package com.createelectroadditions;

import com.createelectroadditions.cable.NozzleCables;
import com.createelectroadditions.network.CableLinkPacket;
import com.createelectroadditions.network.CablePointsPacket;
import com.createelectroadditions.network.GrabDragPacket;
import com.createelectroadditions.network.GrabStopPacket;
import com.createelectroadditions.network.GrabUndockPacket;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.Logger;

@Mod(CreateElectroAdditions.MODID)
public class CreateElectroAdditions {
    public static final String MODID = "create_electro_additions";
    public static final Logger LOGGER = LogUtils.getLogger();

    public CreateElectroAdditions(IEventBus modBus, ModContainer modContainer) {
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.SERVER, ModConfig.SPEC);
        ModRegistry.register(modBus);
        if (com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED) {
            com.createelectroadditions.compat.coldsweat.ColdSweatHeat.register();
        }
        modBus.addListener(CreateElectroAdditions::registerPackets);
        modBus.addListener(com.createelectroadditions.fluid.FluidHoses::registerCapabilities);
        NeoForge.EVENT_BUS.addListener(NozzleCables::onServerTick);
        SableEventPlatform.INSTANCE.onPhysicsTick(NozzleCables::onPhysicsTick);
        SableEventPlatform.INSTANCE.onSubLevelContainerReady((level, container) -> {
            if (level instanceof ServerLevel serverLevel && container instanceof ServerSubLevelContainer serverContainer) {
                container.addObserver(NozzleCables.observer(serverLevel));
                serverContainer.trackingSystem().addTrackingPlugin(NozzleCables.trackingPlugin(serverLevel));
            }
        });
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    private static void registerPackets(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(GrabDragPacket.TYPE, GrabDragPacket.STREAM_CODEC, GrabDragPacket::handle);
        r.playToServer(GrabStopPacket.TYPE, GrabStopPacket.STREAM_CODEC, GrabStopPacket::handle);
        r.playToServer(GrabUndockPacket.TYPE, GrabUndockPacket.STREAM_CODEC, GrabUndockPacket::handle);
        r.playToServer(com.createelectroadditions.network.PlugUncouplePacket.TYPE, com.createelectroadditions.network.PlugUncouplePacket.STREAM_CODEC, com.createelectroadditions.network.PlugUncouplePacket::handle);
        r.playToServer(com.createelectroadditions.heat.ThermostatSettingsPacket.TYPE, com.createelectroadditions.heat.ThermostatSettingsPacket.STREAM_CODEC, com.createelectroadditions.heat.ThermostatSettingsPacket::handle);
        r.playToServer(CableLinkPacket.TYPE, CableLinkPacket.STREAM_CODEC, CableLinkPacket::handle);
        r.playToServer(com.createelectroadditions.network.CableHoldPacket.TYPE, com.createelectroadditions.network.CableHoldPacket.STREAM_CODEC, com.createelectroadditions.network.CableHoldPacket::handle);
        r.playToServer(com.createelectroadditions.network.CableDecoratePacket.TYPE, com.createelectroadditions.network.CableDecoratePacket.STREAM_CODEC, com.createelectroadditions.network.CableDecoratePacket::handle);
        r.playToServer(com.createelectroadditions.network.CableMountPacket.TYPE, com.createelectroadditions.network.CableMountPacket.STREAM_CODEC, com.createelectroadditions.network.CableMountPacket::handle);
        r.playToServer(com.createelectroadditions.network.LockRingPacket.TYPE, com.createelectroadditions.network.LockRingPacket.STREAM_CODEC, com.createelectroadditions.network.LockRingPacket::handle);
        r.playToClient(com.createelectroadditions.network.OpenLockRingPacket.TYPE, com.createelectroadditions.network.OpenLockRingPacket.STREAM_CODEC, com.createelectroadditions.network.OpenLockRingPacket::handle);
        r.playToClient(CablePointsPacket.TYPE, CablePointsPacket.STREAM_CODEC, CablePointsPacket::handle);
        r.playToClient(com.createelectroadditions.network.TeslaStrikePacket.TYPE, com.createelectroadditions.network.TeslaStrikePacket.STREAM_CODEC, com.createelectroadditions.network.TeslaStrikePacket::handle);
        r.playToClient(com.createelectroadditions.network.CableDebugPacket.TYPE, com.createelectroadditions.network.CableDebugPacket.STREAM_CODEC, com.createelectroadditions.network.CableDebugPacket::handle);
    }
}
