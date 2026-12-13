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
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModRegistry.HOSE_NOZZLE_BE.get(), HoseNozzleRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.NOZZLE_SOCKET_BE.get(), NozzleSocketRenderer::new);
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(GrabClientHandler.ROTATE_MODE);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, CreateElectroAdditions.id("grab_crosshair"),
                GrabCrosshair.OVERLAY);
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
