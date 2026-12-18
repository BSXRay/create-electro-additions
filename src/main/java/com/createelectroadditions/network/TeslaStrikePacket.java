package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.tesla.TeslaCoilBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

// a strike the server made, at a living thing or a lightning rod: the clients draw it from the coil to the point.
// a block event can't carry it, its parameter only gets a byte across
public record TeslaStrikePacket(BlockPos coil, Vec3 target) implements CustomPacketPayload {

    public static final Type<TeslaStrikePacket> TYPE = new Type<>(CreateElectroAdditions.id("tesla_strike"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TeslaStrikePacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.coil());
                buf.writeDouble(p.target().x);
                buf.writeDouble(p.target().y);
                buf.writeDouble(p.target().z);
            },
            buf -> new TeslaStrikePacket(buf.readBlockPos(), new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(TeslaStrikePacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().level().getBlockEntity(packet.coil()) instanceof TeslaCoilBlockEntity coil) {
                coil.struck(packet.target());
            }
        });
    }
}
