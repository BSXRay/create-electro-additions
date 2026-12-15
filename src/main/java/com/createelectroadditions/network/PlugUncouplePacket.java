package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.dock.PlugCoupling;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

// shift right click on either of two coupled plugs pulls them apart
public record PlugUncouplePacket(UUID subLevelUUID, BlockPos nozzleLocalPos) implements CustomPacketPayload {

    private static final double REACH = 12.0;

    public static final Type<PlugUncouplePacket> TYPE = new Type<>(CreateElectroAdditions.id("plug_uncouple"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PlugUncouplePacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.subLevelUUID());
                buf.writeBlockPos(p.nozzleLocalPos());
            },
            buf -> new PlugUncouplePacket(buf.readUUID(), buf.readBlockPos()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(PlugUncouplePacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.level() instanceof ServerLevel level) || player.isSpectator()) {
                return;
            }
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null
                    || !(container.getSubLevel(packet.subLevelUUID()) instanceof ServerSubLevel sub)
                    || !(sub.getLevel().getBlockEntity(packet.nozzleLocalPos()) instanceof HoseNozzleBlockEntity nozzle)) {
                return;
            }
            Vec3 world = Sable.HELPER.projectOutOfSubLevel(level, Vec3.atCenterOf(nozzle.getBlockPos()));
            if (!player.position().closerThan(world, REACH)) {
                return;
            }
            PlugCoupling.uncouple(level, nozzle);
        });
    }
}
