package com.createelectroadditions.client;

import com.createelectroadditions.cable.NozzleCables;

import com.createelectroadditions.ModRegistry;
import com.george_vi.electroenergetics.CEEItems;
import com.george_vi.electroenergetics.content.wire.interaction.WireInteractionHandler;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.foundation.nodes.NodeConnectionPoint;
import com.george_vi.electroenergetics.simulation.infrastructure.WireData;
import net.createmod.catnip.data.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.List;

// lets electro energetics' clamp meter grab the nozzle wire. the wire's conductors are invisible wires that electro
// energetics would target along its own straight sag curve, so those are hidden from its aiming and the clamp is
// put on the physics rope that is actually drawn instead.
public final class CableClampTargeting {
    // how close the aim has to pass the rope, a bit wider than the rope itself so it's easy to hit
    private static final double PICK_RADIUS = 0.2;
    // grabbing with the hand is a little more forgiving
    private static final double GRAB_RADIUS = 0.3;

    @Nullable
    private static ClientCables.Cable targeted;

    private CableClampTargeting() {
    }

    // the invisible conductors and plug contacts never show up for electro energetics' own wire aiming
    public static List<Pair<InWorldNodeConnection, WireData>> visibleWires(List<Pair<InWorldNodeConnection, WireData>> all) {
        return all.stream().filter(w -> !isNozzleWire(w.getSecond())).toList();
    }

    public static boolean isNozzleWire(WireData data) {
        return data.wireType() == ModRegistry.NOZZLE_CABLE_WIRE.get()
                || data.wireType() == ModRegistry.NOZZLE_CONTACT_WIRE.get()
                || data.wireType() == ModRegistry.NOZZLE_DATA_CONTACT_WIRE.get();
    }

    @Nullable
    public static ClientCables.Cable targeted() {
        return targeted;
    }

    public static boolean isTargeted(NodeConnectionPoint point) {
        ClientCables.Cable cable = targeted;
        return cable != null && point != null && point.connection().equals(conductor(cable));
    }

    // runs right after electro energetics picked its wire for this tick
    public static void afterCeeTargeting() {
        targeted = null;
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.level == null || !holdsClampMeter(player)) {
            return;
        }
        double range = player.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE) + 1;
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1f);
        // a block in front of the rope wins
        double best = range;
        HitResult hit = mc.hitResult;
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            // a wire that sank a little into the ground can still be taken out of it
            best = Math.min(best, hit.getLocation().distanceTo(eye) + BURIED_REACH);
        }

        ClientCables.Cable bestCable = null;
        Vector3d bestPoint = null;
        float bestProgress = 0;
        Vector3d origin = new Vector3d(eye.x, eye.y, eye.z);
        Vector3d dir = new Vector3d(look.x, look.y, look.z);
        for (ClientCables.Cable cable : ClientCables.all()) {
            List<ClientCables.Point> points = cable.points;
            // a hose carries no current, the meter has nothing to read on it
            if (CableRenderer.isHose(mc.level, cable)) {
                continue;
            }
            int n = points.size();
            for (int i = 0; i < n - 1; i++) {
                Vector3d a = points.get(i).position;
                Vector3d b = points.get(i + 1).position;
                double[] st = closest(origin, dir, a, b);
                double along = st[0];
                if (along < 0 || along >= best) {
                    continue;
                }
                Vector3d onRay = new Vector3d(dir).mul(along).add(origin);
                Vector3d onWire = new Vector3d(a).lerp(b, st[1]);
                if (onRay.distanceSquared(onWire) > PICK_RADIUS * PICK_RADIUS) {
                    continue;
                }
                best = along;
                bestPoint = onWire;
                bestCable = cable;
                bestProgress = (float) ((i + st[1]) / (n - 1));
            }
        }
        if (bestCable == null) {
            return;
        }
        // the eased reading starts over on another wire
        if (lastTargeted != bestCable) {
            shownAmps = Float.NaN;
            lastTargeted = bestCable;
        }
        targeted = bestCable;
        InWorldNodeConnection connection = conductor(bestCable);
        WireInteractionHandler.targetedPoint = new NodeConnectionPoint(connection.node1(), connection.node2(), bestProgress);
        // the lineman's stick reaches for this spot
        setTargetedPos(new Vec3(bestPoint.x, bestPoint.y, bestPoint.z));
    }

    // electro energetics 1.1 keeps the spot the lineman's stick and clamp meter reach for as a Vec3, 1.2 as a
    // PosOnWire built from one. found by reflection so the mod runs on both
    @Nullable
    private static java.lang.reflect.Field targetedPosField;
    private static boolean targetedPosLooked;

    private static void setTargetedPos(Vec3 pos) {
        if (!targetedPosLooked) {
            targetedPosLooked = true;
            try {
                targetedPosField = WireInteractionHandler.class.getField("targetedPos");
            } catch (ReflectiveOperationException | RuntimeException e) {
                targetedPosField = null;
            }
        }
        java.lang.reflect.Field field = targetedPosField;
        if (field == null) {
            return;
        }
        try {
            Class<?> type = field.getType();
            if (type == Vec3.class) {
                field.set(null, pos);
                return;
            }
            Object current = field.get(null);
            if (current != null) {
                // 1.2 draws the clamp meter reaching out to this spot, gliding from where it was last tick: tick()
                // moves the spot along to "last tick" first, otherwise it glides from a long stale spot every frame
                type.getMethod("tick").invoke(current);
                type.getMethod("setPos", Vec3.class).invoke(current, pos);
            } else {
                field.set(null, type.getConstructor(Vec3.class).newInstance(pos));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // an electro energetics version that keeps it some other way: the stick just doesn't snap to our wire
            targetedPosField = null;
        }
    }

    // the current through the rope wobbles a little from tick to tick; shown raw the reading jumps up and down,
    // so it eases toward the new value instead
    private static float shownAmps = Float.NaN;
    @Nullable
    private static ClientCables.Cable lastTargeted;
    private static final float AMPS_EASE = 0.15f;

    public static float smoothAmps(float amps) {
        shownAmps = Float.isNaN(shownAmps) ? amps : shownAmps + (amps - shownAmps) * AMPS_EASE;
        return shownAmps;
    }

    // both conductors carry the same current around the loop, the meter reads the first one
    private static InWorldNodeConnection conductor(ClientCables.Cable cable) {
        return new InWorldNodeConnection(new InWorldNode(0, cable.posA), new InWorldNode(0, cable.posB));
    }

    private static boolean holdsClampMeter(Player player) {
        return CEEItems.CLAMP_METER.isIn(player.getMainHandItem())
                || (CEEItems.LINEMANS_STICK.isIn(player.getMainHandItem()) && CEEItems.CLAMP_METER.isIn(player.getOffhandItem()));
    }

    // the wire point the player looks at within reach: the cable, the index of the nearest rope point and the
    // distance from the eye. null when the aim passes no wire or a block is in front
    @Nullable
    private static final double BURIED_REACH = 0.5;

    public static Pick pick(Minecraft mc, Player player) {
        double range = player.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE) + 1;
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1f);
        double best = range;
        HitResult hit = mc.hitResult;
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            best = Math.min(best, hit.getLocation().distanceTo(eye));
        }
        Pick pick = null;
        Vector3d origin = new Vector3d(eye.x, eye.y, eye.z);
        Vector3d dir = new Vector3d(look.x, look.y, look.z);
        for (ClientCables.Cable cable : ClientCables.all()) {
            List<ClientCables.Point> points = cable.points;
            for (int i = 0; i < points.size() - 1; i++) {
                Vector3d a = points.get(i).position;
                Vector3d b = points.get(i + 1).position;
                double[] st = closest(origin, dir, a, b);
                if (st[0] < 0 || st[0] >= best) {
                    continue;
                }
                Vector3d onRay = new Vector3d(dir).mul(st[0]).add(origin);
                Vector3d onWire = new Vector3d(a).lerp(b, st[1]);
                if (onRay.distanceSquared(onWire) > GRAB_RADIUS * GRAB_RADIUS) {
                    continue;
                }
                // near a plug the plug is grabbed, not the wire
                if (onWire.distance(points.get(0).position) < NozzleCables.NO_GRAB_NEAR_PLUG
                        || onWire.distance(points.get(points.size() - 1).position) < NozzleCables.NO_GRAB_NEAR_PLUG) {
                    continue;
                }
                best = st[0];
                pick = new Pick(cable, st[1] < 0.5 ? i : i + 1, (float) st[0]);
            }
        }
        return pick;
    }

    public record Pick(ClientCables.Cable cable, int index, float distance) {}

    // closest approach of the ray origin + s * dir (dir normalized) and the segment a..b: returns {s, t in 0..1}
    private static double[] closest(Vector3d origin, Vector3d dir, Vector3d a, Vector3d b) {
        Vector3d u = new Vector3d(b).sub(a);
        Vector3d w = new Vector3d(origin).sub(a);
        double uu = u.dot(u);
        double du = dir.dot(u);
        double dw = dir.dot(w);
        double uw = u.dot(w);
        double denom = uu - du * du;
        double t = denom < 1.0e-9 ? 0.0 : (uw - du * dw) / denom;
        if (uu < 1.0e-9) {
            t = 0.0;
        }
        t = Math.max(0.0, Math.min(1.0, t));
        Vector3d onWire = new Vector3d(u).mul(t).add(a);
        double s = new Vector3d(onWire).sub(origin).dot(dir);
        return new double[]{s, t};
    }
}
