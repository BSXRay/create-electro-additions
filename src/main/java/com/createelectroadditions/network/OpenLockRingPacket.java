package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

// a locking plug was just pushed into its socket by this player: the ring comes up to be turned
public record OpenLockRingPacket(BlockPos plug) implements CustomPacketPayload {

    public static final Type<OpenLockRingPacket> TYPE = new Type<>(CreateElectroAdditions.id("open_lock_ring"));
    public static final StreamCodec<RegistryFriendlyByteBuf, OpenLockRingPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> buf.writeBlockPos(p.plug()),
            buf -> new OpenLockRingPacket(buf.readBlockPos()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(OpenLockRingPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> com.createelectroadditions.client.LockRingScreen.open(packet.plug(), false));
    }
}
