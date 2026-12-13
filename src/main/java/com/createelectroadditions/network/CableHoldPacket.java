package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.cable.NozzleCables;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

// a player takes hold of a wire at one of its points, moves the hand closer or farther, or lets go
public record CableHoldPacket(UUID cable, byte action, int index, float range) implements CustomPacketPayload {

    public static final byte GRAB = 0;
    public static final byte MOVE = 1;
    public static final byte RELEASE = 2;

    public static final Type<CableHoldPacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_hold"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CableHoldPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.cable());
                buf.writeByte(p.action());
                buf.writeVarInt(p.index());
                buf.writeFloat(p.range());
            },
            buf -> new CableHoldPacket(buf.readUUID(), buf.readByte(), buf.readVarInt(), buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CableHoldPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !Float.isFinite(packet.range())) {
                return;
            }
            switch (packet.action()) {
                case GRAB -> NozzleCables.grab(player, packet.cable(), packet.index(), packet.range());
                case MOVE -> NozzleCables.moveHold(player, packet.cable(), packet.range());
                case RELEASE -> NozzleCables.release(player, packet.cable());
                default -> {
                }
            }
        });
    }
}
