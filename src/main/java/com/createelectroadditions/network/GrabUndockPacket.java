package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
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
import org.joml.Quaterniond;

import java.util.UUID;

public record GrabUndockPacket(UUID subLevelUUID, BlockPos nozzleLocalPos, float range) implements CustomPacketPayload {

    private static final double REACH = 12.0;

    public static final Type<GrabUndockPacket> TYPE = new Type<>(CreateElectroAdditions.id("grab_undock"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GrabUndockPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.subLevelUUID());
                buf.writeBlockPos(p.nozzleLocalPos());
                buf.writeFloat(p.range());
            },
            buf -> new GrabUndockPacket(buf.readUUID(), buf.readBlockPos(), buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(GrabUndockPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.level() instanceof ServerLevel level) || player.isSpectator()) {
                return;
            }
            if (!Float.isFinite(packet.range())) {
                return;
            }
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null
                    || !(container.getSubLevel(packet.subLevelUUID()) instanceof ServerSubLevel sub)
                    || !(sub.getLevel().getBlockEntity(packet.nozzleLocalPos()) instanceof HoseNozzleBlockEntity nozzle)) {
                return;
            }
            // the nozzle sits in plot space, lift it into the world before the reach check
            Vec3 world = Sable.HELPER.projectOutOfSubLevel(level, Vec3.atCenterOf(nozzle.getBlockPos()));
            if (!player.position().closerThan(world, REACH)) {
                return;
            }
            // a plug coupled onto another isn't pulled off by grabbing it, the pair is lifted as one
            // and the plug underneath isn't docked at all, it is just taken
            if (nozzle.isDocked() && !(nozzle.dockedTarget() instanceof com.createelectroadditions.dock.PlugCoupling)) {
                if (!nozzle.canUndock()) {
                    return;
                }
                nozzle.undock(level.getGameTime());
            }
            nozzle.updateGrab(player.getUUID(), packet.range(), false, new Quaterniond());
        });
    }
}
