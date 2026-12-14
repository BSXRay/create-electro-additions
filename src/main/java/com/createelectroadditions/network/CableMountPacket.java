package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.cable.NozzleCables;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

// a player hangs the wire held in hand on a rope connector
public record CableMountPacket(UUID cable, BlockPos pos) implements CustomPacketPayload {

    public static final Type<CableMountPacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_mount"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CableMountPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.cable());
                buf.writeBlockPos(p.pos());
            },
            buf -> new CableMountPacket(buf.readUUID(), buf.readBlockPos()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CableMountPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                NozzleCables.mount(player, packet.cable(), packet.pos());
            }
        });
    }
}
