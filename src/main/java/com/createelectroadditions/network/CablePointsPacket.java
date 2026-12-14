package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.client.ClientCables;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// the physics points of one nozzle wire, an empty point list removes the wire on the client
public record CablePointsPacket(UUID id, int interpolationTick, UUID subA, BlockPos posA, UUID subB, BlockPos posB,
                                float heat, List<Vector3d> points) implements CustomPacketPayload {

    // the most points a wire is sent with, writing and reading agree on it
    public static final int MAX_POINTS = 256;

    public static final Type<CablePointsPacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_points"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CablePointsPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.id());
                buf.writeInt(p.interpolationTick());
                buf.writeUUID(p.subA());
                buf.writeBlockPos(p.posA());
                buf.writeUUID(p.subB());
                buf.writeBlockPos(p.posB());
                buf.writeFloat(p.heat());
                // a wire with more points than the client takes is thinned out evenly, both ends kept
                List<Vector3d> all = p.points();
                int count = Math.min(all.size(), MAX_POINTS);
                buf.writeVarInt(count);
                for (int i = 0; i < count; i++) {
                    Vector3d v = count == all.size() ? all.get(i)
                            : all.get((int) Math.round(i * (all.size() - 1) / (double) Math.max(1, count - 1)));
                    buf.writeDouble(v.x);
                    buf.writeDouble(v.y);
                    buf.writeDouble(v.z);
                }
            },
            buf -> {
                UUID id = buf.readUUID();
                int tick = buf.readInt();
                UUID subA = buf.readUUID();
                BlockPos posA = buf.readBlockPos();
                UUID subB = buf.readUUID();
                BlockPos posB = buf.readBlockPos();
                float heat = buf.readFloat();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_POINTS) {
                    throw new io.netty.handler.codec.DecoderException("cable with " + n + " points");
                }
                List<Vector3d> points = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    points.add(new Vector3d(buf.readDouble(), buf.readDouble(), buf.readDouble()));
                }
                return new CablePointsPacket(id, tick, subA, posA, subB, posB, heat, points);
            });

    public static CablePointsPacket removal(UUID id) {
        return new CablePointsPacket(id, 0, id, BlockPos.ZERO, id, BlockPos.ZERO, 0f, List.of());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CablePointsPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> ClientCables.accept(packet));
    }
}
