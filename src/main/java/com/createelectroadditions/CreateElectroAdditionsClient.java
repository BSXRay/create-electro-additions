package com.createelectroadditions;

import com.createelectroadditions.client.CableRenderer;
import com.createelectroadditions.client.CableTooltip;
import com.createelectroadditions.client.ClientCables;
import com.createelectroadditions.client.GrabClientHandler;
import com.createelectroadditions.client.GrabCrosshair;
import com.createelectroadditions.client.GrabHandRenderer;
import com.createelectroadditions.client.ModPartialModels;
import com.createelectroadditions.nozzle.HoseNozzleRenderer;
import com.createelectroadditions.nozzle.HoseNozzleVisual;
import com.createelectroadditions.socket.NozzleSocketRenderer;
import dev.engine_room.flywheel.lib.visualization.SimpleBlockEntityVisualizer;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = CreateElectroAdditions.MODID, dist = Dist.CLIENT)
public class CreateElectroAdditionsClient {

    public CreateElectroAdditionsClient(IEventBus modBus) {
        ModPartialModels.init();
        modBus.addListener(CreateElectroAdditionsClient::onClientSetup);
        modBus.addListener(CreateElectroAdditionsClient::onRegisterRenderers);
        modBus.addListener(CreateElectroAdditionsClient::onRegisterKeyMappings);
        modBus.addListener(CreateElectroAdditionsClient::onRegisterGuiLayers);
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.Block event) -> event.register(
                // a dyed plug's accent parts take the dye colour
                (state, level, pos, tint) -> {
                    int color = state.hasProperty(com.createelectroadditions.nozzle.HoseNozzleBlock.COLOR)
                            ? state.getValue(com.createelectroadditions.nozzle.HoseNozzleBlock.COLOR) : 0;
                    return color == 0 ? -1 : 0xFF000000 | net.minecraft.world.item.DyeColor.byId(color - 1).getTextureDiffuseColor();
                }, ModRegistry.HOSE_NOZZLE.get(), ModRegistry.FLUID_NOZZLE.get()));

        NeoForge.EVENT_BUS.addListener(CreateElectroAdditionsClient::onClientTick);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> ClientCables.tick());
        NeoForge.EVENT_BUS.addListener(GrabClientHandler::onInteract);
        NeoForge.EVENT_BUS.addListener(CableTooltip::onTooltip);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, GrabClientHandler::onCalculateTurn);
        NeoForge.EVENT_BUS.addListener(CreateElectroAdditionsClient::onMouseScroll);
        NeoForge.EVENT_BUS.addListener(CreateElectroAdditionsClient::onRenderGuiLayer);
        NeoForge.EVENT_BUS.addListener(CableRenderer::onRenderLevel);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(CableTooltip::register);
        event.enqueueWork(() -> SimpleBlockEntityVisualizer
                .builder(ModRegistry.HOSE_NOZZLE_BE.get())
                .factory(HoseNozzleVisual::new)
                .apply());
        event.enqueueWork(() -> SimpleBlockEntityVisualizer
                .builder(ModRegistry.FLUID_NOZZLE_BE.get())
                .factory(HoseNozzleVisual::new)
                .apply());
        event.enqueueWork(CreateElectroAdditionsClient::registerSocketVisual);
    }

    // sockets as flywheel instances, see NozzleSocketVisual
    private static void registerSocketVisual() {
        SimpleBlockEntityVisualizer.builder(ModRegistry.NOZZLE_SOCKET_BE.get())
                .factory(com.createelectroadditions.socket.NozzleSocketVisual::new)
                .apply();
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModRegistry.HOSE_NOZZLE_BE.get(), HoseNozzleRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.POWER_STRIP_BE.get(), com.createelectroadditions.socket.PowerStripRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.GROW_BULB_BE.get(), com.createelectroadditions.grow.GrowBulbRenderer::new);
        if (com.createelectroadditions.compat.coldsweat.ColdSweat.LOADED) {
            event.registerBlockEntityRenderer(ModRegistry.HEATER_BE.get(), com.createelectroadditions.heat.HeaterRenderer::new);
            event.registerBlockEntityRenderer(ModRegistry.THERMOSTAT_BE.get(), com.createelectroadditions.heat.ThermostatRenderer::new);
        }
        event.registerBlockEntityRenderer(ModRegistry.TESLA_COIL_BE.get(), com.createelectroadditions.tesla.TeslaCoilRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.FLUID_NOZZLE_BE.get(), HoseNozzleRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.NOZZLE_SOCKET_BE.get(), NozzleSocketRenderer::new);
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(GrabClientHandler.ROTATE_MODE);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, CreateElectroAdditions.id("grab_crosshair"),
                GrabCrosshair.OVERLAY);
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, CreateElectroAdditions.id("cable_tags"),
                com.createelectroadditions.client.CableTags.OVERLAY);
    }

    private static void onClientTick(ClientTickEvent.Pre event) {
        GrabClientHandler.tick();
        GrabHandRenderer.tick();
    }

    private static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        if (Minecraft.getInstance().screen == null && GrabClientHandler.onScroll(event.getScrollDeltaY())) {
            event.setCanceled(true);
        }
    }

    private static void onRenderGuiLayer(RenderGuiLayerEvent.Pre event) {
        if (event.getName().equals(VanillaGuiLayers.CROSSHAIR) && GrabCrosshair.replacesCrosshair()) {
            event.setCanceled(true);
        }
    }
}
