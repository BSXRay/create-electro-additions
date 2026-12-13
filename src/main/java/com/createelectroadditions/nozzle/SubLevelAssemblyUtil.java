package com.createelectroadditions.nozzle;

import com.createelectroadditions.CreateElectroAdditions;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;

import java.util.Set;

public final class SubLevelAssemblyUtil {

    private SubLevelAssemblyUtil() {}

    @Nullable
    public static ServerSubLevel assembleSingleBlock(ServerLevel level, BlockPos pos, String tag) {
        try {
            BoundingBox3i bounds = new BoundingBox3i(pos.getX(), pos.getY(), pos.getZ(),
                    pos.getX(), pos.getY(), pos.getZ());
            ServerSubLevel sub = SubLevelAssemblyHelper.assembleBlocks(level, pos, Set.of(pos.immutable()), bounds);
            if (sub == null) {
                CreateElectroAdditions.LOGGER.warn("{} block at {} failed to assemble into a sub-level", tag, pos);
                return null;
            }
            anchorRotationPoint(sub);
            return sub;
        } catch (Exception e) {
            CreateElectroAdditions.LOGGER.error("{} assembly at {} threw", tag, pos, e);
            return null;
        }
    }

    private static void anchorRotationPoint(ServerSubLevel sub) {
        Vector3dc rotationPoint = sub.logicalPose().rotationPoint();
        // a body sits millions of blocks out in its plot, so the origin means sable never set this
        if (rotationPoint.x() != 0.0 || rotationPoint.y() != 0.0 || rotationPoint.z() != 0.0) {
            return;
        }
        Vector3dc centerOfMass = sub.getMassTracker().getCenterOfMass();
        if (centerOfMass != null) {
            sub.logicalPose().rotationPoint().set(centerOfMass);
        }
    }
}
