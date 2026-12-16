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
// firstId: the step number along the wire of the first point between the plugs, the next ones count up from it, so
// the client keeps each point's own history when points are added or dropped at the ends. MIN_VALUE when unknown
// localA, localB: the first points from each plug in that plug's own space, so the client draws the wire right at a
// plug moving along with the plug as it is drawn, instead of a tick behind it
public record CablePointsPacket(UUID id, int interpolationTick, UUID subA, BlockPos posA, UUID subB, BlockPos posB,
                                float heat, int color, int flags, List<com.createelectroadditions.cable.CableTag> tags, int firstId, List<Vector3d> points, List<Vector3d> localA,
                                List<Vector3d> localB) implements CustomPacketPayload {

    // the most points a wire is sent with, writing and reading agree on it
    public static final int MAX_POINTS = 256;
    // the longest wire name sent
    public static final int MAX_NAME = 64;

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
                buf.writeVarInt(p.color() + 1);
                buf.writeVarInt(p.flags());
                int tagCount = Math.min(p.tags().size(), com.createelectroadditions.cable.CableTag.MAX);
                buf.writeVarInt(tagCount);
                for (int i = 0; i < tagCount; i++) {
                    buf.writeFloat(p.tags().get(i).at());
                    buf.writeUtf(p.tags().get(i).name(), MAX_NAME);
                }
                // a wire with more points than the client takes is thinned out evenly, both ends kept
                List<Vector3d> all = p.points();
                int count = Math.min(all.size(), MAX_POINTS);
                // thinned out, the points no longer match their step numbers
                buf.writeInt(count == all.size() ? p.firstId() : Integer.MIN_VALUE);
                buf.writeVarInt(count);
                for (int i = 0; i < count; i++) {
                    Vector3d v = count == all.size() ? all.get(i)
                            : all.get((int) Math.round(i * (all.size() - 1) / (double) Math.max(1, count - 1)));
                    buf.writeDouble(v.x);
                    buf.writeDouble(v.y);
                    buf.writeDouble(v.z);
                }
                // thinned out, the plug end points no longer line up with the points either
                writeLocal(buf, count == all.size() ? p.localA() : List.of());
                writeLocal(buf, count == all.size() ? p.localB() : List.of());
            },
            buf -> {
                UUID id = buf.readUUID();
                int tick = buf.readInt();
                UUID subA = buf.readUUID();
                BlockPos posA = buf.readBlockPos();
                UUID subB = buf.readUUID();
                BlockPos posB = buf.readBlockPos();
                float heat = buf.readFloat();
                int color = buf.readVarInt() - 1;
                int flags = buf.readVarInt();
                int tagCount = buf.readVarInt();
                if (tagCount < 0 || tagCount > com.createelectroadditions.cable.CableTag.MAX) {
                    throw new io.netty.handler.codec.DecoderException("cable with " + tagCount + " tags");
                }
                List<com.createelectroadditions.cable.CableTag> tags = new ArrayList<>(tagCount);
                for (int i = 0; i < tagCount; i++) {
                    tags.add(new com.createelectroadditions.cable.CableTag(buf.readFloat(), buf.readUtf(MAX_NAME)));
                }
                int firstId = buf.readInt();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_POINTS) {
                    throw new io.netty.handler.codec.DecoderException("cable with " + n + " points");
                }
                List<Vector3d> points = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    points.add(new Vector3d(buf.readDouble(), buf.readDouble(), buf.readDouble()));
                }
                List<Vector3d> localA = readLocal(buf);
                List<Vector3d> localB = readLocal(buf);
                return new CablePointsPacket(id, tick, subA, posA, subB, posB, heat, color, flags, tags, firstId, points, localA, localB);
            });

    public static CablePointsPacket removal(UUID id) {
        return new CablePointsPacket(id, 0, id, BlockPos.ZERO, id, BlockPos.ZERO, 0f, -1, 0, List.of(), Integer.MIN_VALUE, List.of(), List.of(), List.of());
    }

    // flags: string lights, and whether they shine
    public static final int LIGHTS = 1;
    public static final int LIT = 2;

    public static final int MAX_LOCAL = 16;

    private static void writeLocal(RegistryFriendlyByteBuf buf, List<Vector3d> local) {
        int n = Math.min(local.size(), MAX_LOCAL);
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            buf.writeDouble(local.get(i).x);
            buf.writeDouble(local.get(i).y);
            buf.writeDouble(local.get(i).z);
        }
    }

    private static List<Vector3d> readLocal(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_LOCAL) {
            throw new io.netty.handler.codec.DecoderException("cable end with " + n + " points");
        }
        List<Vector3d> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(new Vector3d(buf.readDouble(), buf.readDouble(), buf.readDouble()));
        }
        return out;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CablePointsPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> ClientCables.accept(packet));
    }
}
