package com.createelectroadditions.cable;

import com.createelectroadditions.ModConfig;
import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Vector3d;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// with slipUnderLoad on, a plain plug (no lock ring, or its ring open) falls out of its socket under load: when too
// much wire hangs from it for a while, say down a tower, or when its wire is yanked hard near its full length.
// a wire running between machines at about the same height never comes near either
public final class PlugLoad {

    // how long a plug holds a wire hanging too heavy on it
    private static final int HOLD_TICKS = 50;
    // a yank only counts with the wire at least this share of its longest
    private static final double JERK_SHARE = 0.85;
    // the wire rising this much again after its low point means something (a hook, the ground) carries it from there
    private static final double RISE = 0.5;

    private static final class State {
        double lastDistance = -1.0;
        Vector3d lastA;
        Vector3d lastB;
        int heavyA;
        int heavyB;
    }

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    private PlugLoad() {
    }

    public static void forget(NozzleCable cable) {
        STATES.remove(cable.id);
    }

    static void check(ServerLevel level, NozzleCable cable, Vector3d a, Vector3d b, double distance, List<Vector3d> points) {
        if (!(level.getBlockEntity(cable.posA) instanceof HoseNozzleBlockEntity pa)
                || !(level.getBlockEntity(cable.posB) instanceof HoseNozzleBlockEntity pb)) {
            return;
        }
        long now = level.getGameTime();
        State state = STATES.computeIfAbsent(cable.id, k -> new State());

        // weight: the wire hanging from each plug down to its low point on that side
        state.heavyA = hanging(a, points, true) > ModConfig.plugHoldHeight() ? state.heavyA + 1 : 0;
        state.heavyB = hanging(b, points, false) > ModConfig.plugHoldHeight() ? state.heavyB + 1 : 0;
        if (state.heavyA > HOLD_TICKS && slip(level, pa, now, a)) {
            state.heavyA = 0;
        }
        if (state.heavyB > HOLD_TICKS && slip(level, pb, now, b)) {
            state.heavyB = 0;
        }

        // a yank: the ends flying apart fast with the wire close to its full length. the plug that stood still takes it
        double last = state.lastDistance;
        double movedA = state.lastA == null ? 0.0 : state.lastA.distance(a);
        double movedB = state.lastB == null ? 0.0 : state.lastB.distance(b);
        state.lastDistance = distance;
        state.lastA = new Vector3d(a);
        state.lastB = new Vector3d(b);
        if (last >= 0.0 && distance - last > ModConfig.plugJerkSpeed()
                && distance > NozzleCables.maxLength(cable.fluid) * JERK_SHARE) {
            if (movedA <= movedB) {
                slip(level, pa, now, a);
            } else {
                slip(level, pb, now, b);
            }
        }
    }

    // how far the wire drops below the plug before something holds it up again
    private static double hanging(Vector3d plug, List<Vector3d> points, boolean fromA) {
        if (points == null || points.size() < 2) {
            return 0.0;
        }
        double low = plug.y;
        for (int k = 0; k < points.size(); k++) {
            Vector3d p = points.get(fromA ? k : points.size() - 1 - k);
            if (p.y < low) {
                low = p.y;
            } else if (p.y > low + RISE) {
                break;
            }
        }
        return plug.y - low;
    }

    private static boolean slip(ServerLevel level, HoseNozzleBlockEntity plug, long now, Vector3d at) {
        if (!plug.isDocked() || plug.dockedTarget() instanceof com.createelectroadditions.dock.PlugCoupling
                || !plug.canSlip(now)) {
            return false;
        }
        plug.forceUndock();
        level.playSound(null, at.x, at.y, at.z, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 1.0f, 0.7f);
        return true;
    }
}
