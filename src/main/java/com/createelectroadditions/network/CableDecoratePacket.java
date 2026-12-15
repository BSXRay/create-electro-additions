package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.cable.NozzleCables;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

// a player uses a dye or a name tag on a wire or hose at the point along it they aim at, or takes a tag off there
public record CableDecoratePacket(UUID cable, int index, boolean remove) implements CustomPacketPayload {

    public static final Type<CableDecoratePacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_decorate"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CableDecoratePacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.cable());
                buf.writeVarInt(p.index());
                buf.writeBoolean(p.remove());
            },
            buf -> new CableDecoratePacket(buf.readUUID(), buf.readVarInt(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CableDecoratePacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                NozzleCables.decorate(player, packet.cable(), packet.index(), packet.remove());
            }
        });
    }
}
