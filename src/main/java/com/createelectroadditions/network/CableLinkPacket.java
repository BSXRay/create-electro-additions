package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.cable.NozzleCables;
import dev.ryanhcode.sable.Sable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

// a player clicked a hose nozzle while holding heavily insulated wire
public record CableLinkPacket(UUID subLevelUUID, BlockPos nozzleLocalPos) implements CustomPacketPayload {

    private static final double REACH = 12.0;

    public static final Type<CableLinkPacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_link"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CableLinkPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.subLevelUUID());
                buf.writeBlockPos(p.nozzleLocalPos());
            },
            buf -> new CableLinkPacket(buf.readUUID(), buf.readBlockPos()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CableLinkPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || player.isSpectator()
                    || !NozzleCables.isWire(player.getMainHandItem())) {
                return;
            }
            Vec3 world = Sable.HELPER.projectOutOfSubLevel(player.level(), Vec3.atCenterOf(packet.nozzleLocalPos()));
            if (!player.position().closerThan(world, REACH)) {
                return;
            }
            NozzleCables.click(player, packet.subLevelUUID(), packet.nozzleLocalPos());
        });
    }
}
