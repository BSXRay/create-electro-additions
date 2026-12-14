package com.createelectroadditions.network;

import com.createelectroadditions.CreateElectroAdditions;
import com.createelectroadditions.client.ClientCables;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// debug view of a wire's physics: its nodes and what each one does, sent every tick while the debugView config value is on
// flags per node: TOUCHING when it lies on or presses against something, HELD for the one in a hand
public record CableDebugPacket(UUID id, List<Vector3d> nodes, byte[] flags) implements CustomPacketPayload {

    public static final byte TOUCHING = 1;
    public static final byte HELD = 2;
    private static final int MAX_NODES = 512;

    public static final Type<CableDebugPacket> TYPE = new Type<>(CreateElectroAdditions.id("cable_debug"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CableDebugPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.id());
                int n = Math.min(p.nodes().size(), MAX_NODES);
                buf.writeVarInt(n);
                for (int i = 0; i < n; i++) {
                    Vector3d v = p.nodes().get(i);
                    buf.writeDouble(v.x);
                    buf.writeDouble(v.y);
                    buf.writeDouble(v.z);
                    buf.writeByte(i < p.flags().length ? p.flags()[i] : 0);
                }
            },
            buf -> {
                UUID id = buf.readUUID();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_NODES) {
                    throw new io.netty.handler.codec.DecoderException("cable debug with " + n + " nodes");
                }
                List<Vector3d> nodes = new ArrayList<>(n);
                byte[] flags = new byte[n];
                for (int i = 0; i < n; i++) {
                    nodes.add(new Vector3d(buf.readDouble(), buf.readDouble(), buf.readDouble()));
                    flags[i] = buf.readByte();
                }
                return new CableDebugPacket(id, nodes, flags);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CableDebugPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> ClientCables.acceptDebug(packet));
    }

}
