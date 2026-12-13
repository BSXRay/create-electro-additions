package com.createelectroadditions.grab;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.FreeConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.UUID;

public final class GrabConstraint {

    private static final float ROTATE_ANGULAR_STIFFNESS = 10000.0f;
    private static final float ROTATE_ANGULAR_DAMPING = 850.0f;
    private static final float HOLD_ANGULAR_STIFFNESS = 1500.0f;
    private static final float HOLD_ANGULAR_DAMPING = 330.0f;
    private static final float HOLD_FORCE_SHARE = 0.35f;

    private final UUID playerId;
    private float scrollDistance;
    private boolean rotating;
    private boolean holding;
    private boolean orientationYawPending;
    private float orientationYaw;
    private final Quaterniond targetOrientation = new Quaterniond();
    @Nullable private PhysicsConstraintHandle handle;

    public GrabConstraint(UUID playerId, float scrollDistance) {
        this.playerId = playerId;
        this.scrollDistance = scrollDistance;
    }

    public void setScrollDistance(float range) {
        scrollDistance = Mth.clamp(range, GrabTarget.MIN_GRAB_DISTANCE, GrabTarget.MAX_GRAB_DISTANCE);
    }

    public void setRotation(boolean rotating, Quaterniondc orientation) {
        this.rotating = rotating;
        holding |= rotating;
        if (orientation != null) {
            targetOrientation.set(orientation);
            orientationYawPending = true;
        }
    }

    public Vector3d goalFor(Player player) {
        return JOMLConversion.toJOML(player.getEyePosition()
                .add(player.getLookAngle().scale(Math.max(2.0, scrollDistance))));
    }

    public void physicsTick(PhysicsPipelineBody body, ServerLevel level, Vector3d grabCenter, Vector3d grabAnchor,
                            float rotateMaxForce) {
        removeJoint();
        Player player = level.getPlayerByUUID(playerId);
        if (player == null) {
            return;
        }
        if (!(player.onGround() || player.isInWater() || player.getAbilities().flying || player.onClimbable())) {
            return;
        }
        Vector3d goal = goalFor(player);
        double validRange = player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE).getValue() + 2.0;
        double distSq = Sable.HELPER.distanceSquaredWithSubLevels(level, goal, grabCenter);
        if (distSq > validRange * validRange) {
            return;
        }
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        SubLevelPhysicsSystem system = container.physicsSystem();
        if (orientationYawPending) {
            orientationYaw = player.getYRot();
            orientationYawPending = false;
        }
        Quaterniond frame = rotating || holding
                ? new Quaterniond().rotationY(-Math.toRadians(player.getYRot() - orientationYaw)).mul(targetOrientation)
                : new Quaterniond();
        handle = system.getPipeline().addConstraint(null, body,
                new FreeConstraintConfiguration(goal, grabAnchor, frame));
        if (handle == null) {
            return;
        }
        for (ConstraintJointAxis axis : ConstraintJointAxis.LINEAR) {
            handle.setMotor(axis, 0.0, GrabTarget.LINEAR_STIFFNESS, GrabTarget.LINEAR_DAMPING,
                    true, GrabTarget.MAX_FORCE);
        }
        for (ConstraintJointAxis axis : ConstraintJointAxis.ANGULAR) {
            if (rotating) {
                handle.setMotor(axis, 0.0, ROTATE_ANGULAR_STIFFNESS, ROTATE_ANGULAR_DAMPING, true,
                        rotateMaxForce);
            } else if (holding) {
                handle.setMotor(axis, 0.0, HOLD_ANGULAR_STIFFNESS, HOLD_ANGULAR_DAMPING, true,
                        rotateMaxForce * HOLD_FORCE_SHARE);
            } else {
                handle.setMotor(axis, 0.0, 0.0, GrabTarget.ANGULAR_DAMPING, true, GrabTarget.MAX_FORCE);
            }
        }
    }

    public void removeJoint() {
        if (handle != null) {
            handle.remove();
            handle = null;
        }
    }
}
