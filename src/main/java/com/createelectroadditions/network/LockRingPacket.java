package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import dev.ryanhcode.sable.Sable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

// a player turned a locking plug's ring, or still has it open, see LockRingScreen
public record LockRingPacket(BlockPos plug, byte action) implements CustomPacketPayload {

    public static final byte UNLOCK = 0;
    public static final byte LOCK = 1;
    // the ring is open: the plug can't slip out while it is turned
    public static final byte HOLD = 2;
    public static final byte RELEASE = 3;
    private static final long HOLD_TICKS = 40;

    private static final double REACH = 12.0;

    public static final Type<LockRingPacket> TYPE = new Type<>(CreateElectroAdditions.id("lock_ring"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LockRingPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.plug());
                buf.writeByte(p.action());
            },
            buf -> new LockRingPacket(buf.readBlockPos(), buf.readByte()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(LockRingPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.level() instanceof ServerLevel level) || player.isSpectator()
                    || !level.isLoaded(packet.plug())
                    ) {
                return;
            }
            dev.ryanhcode.sable.sublevel.SubLevel sub = Sable.HELPER.getContaining(level, packet.plug());
            net.minecraft.world.level.Level holder = sub != null ? sub.getLevel() : level;
            if (!(holder.getBlockEntity(packet.plug()) instanceof HoseNozzleBlockEntity plug)) {
                return;
            }
            // the plug sits in plot space, lift it into the world before the reach check
            Vec3 world = Sable.HELPER.projectOutOfSubLevel(level, Vec3.atCenterOf(plug.getBlockPos()));
            if (player.position().closerThan(world, REACH)) {
                long now = level.getGameTime();
                switch (packet.action()) {
                    case LOCK -> {
                        plug.setLocked(true);
                        plug.holdRing(now + HOLD_TICKS);
                    }
                    case UNLOCK -> {
                        plug.setLocked(false);
                        plug.holdRing(now + HOLD_TICKS);
                    }
                    case HOLD -> plug.holdRing(now + HOLD_TICKS);
                    default -> plug.holdRing(-1);
                }
            }
        });
    }
}
