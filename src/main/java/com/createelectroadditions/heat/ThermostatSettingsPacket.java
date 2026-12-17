package com.createelectroadditions.heat;

import com.createelectroadditions.CreateElectroAdditions;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

// the thermostat screen's switch and target, sent to the server
public record ThermostatSettingsPacket(BlockPos pos, boolean on, float targetC) implements CustomPacketPayload {

    public static final Type<ThermostatSettingsPacket> TYPE = new Type<>(CreateElectroAdditions.id("thermostat_settings"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ThermostatSettingsPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.pos());
                buf.writeBoolean(p.on());
                buf.writeFloat(p.targetC());
            },
            buf -> new ThermostatSettingsPacket(buf.readBlockPos(), buf.readBoolean(), buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(ThermostatSettingsPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player
                    && player.distanceToSqr(packet.pos().getCenter()) < 64.0
                    && player.level().getBlockEntity(packet.pos()) instanceof ThermostatBlockEntity thermostat) {
                thermostat.apply(packet.on(), packet.targetC());
            }
        });
    }
}
