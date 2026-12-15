package com.createelectroadditions.fluid;

import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.simibubi.create.AllParticleTypes;
import com.simibubi.create.content.fluids.particle.FluidParticleData;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.fluids.FluidStack;
import org.joml.Vector3d;

// fluid pumped into a hose whose far plug hangs loose shoots out of that plug's face in a light jet, and the jet
// kicks the plug about a little. the fluid is spilled, a loose plug only lets a trickle through
public final class PlugSpray {

    // millibuckets a loose plug lets out per tick
    public static final int RATE = 20;
    // ticks the jet keeps going after the last fluid came through
    private static final int LINGER = 4;
    // the plug's face is half a block under its middle
    private static final double FACE = 0.5;
    // how fast the jet leaves the face, blocks per tick, and how much it scatters
    private static final double JET_SPEED = 0.35;
    private static final double JET_SCATTER = 0.08;
    private static final int DROPS_PER_TICK = 3;
    // the jet pushes the plug back, blocks per second squared, and shakes it about
    private static final double RECOIL = 4.0;
    private static final double SHAKE = 6.0;
    private static final double TWIST = 10.0;

    private FluidStack fluid = FluidStack.EMPTY;
    private volatile int ticksLeft;
    private long lastTick = -1;
    private int thisTick;

    // how much of the fluid the loose plug takes this tick
    public int accept(ServerLevel level, FluidStack resource, boolean execute) {
        long now = level.getGameTime();
        if (now != lastTick) {
            lastTick = now;
            thisTick = 0;
        }
        int amount = Math.min(resource.getAmount(), RATE - thisTick);
        if (amount <= 0) {
            return 0;
        }
        if (execute) {
            thisTick += amount;
            fluid = resource.copyWithAmount(1);
            ticksLeft = LINGER;
        }
        return amount;
    }

    public boolean active() {
        return ticksLeft > 0;
    }

    public void stop() {
        ticksLeft = 0;
    }

    // server tick: the drops flying off the face
    public void tick(ServerLevel level, HoseNozzleBlockEntity plug) {
        if (ticksLeft <= 0) {
            return;
        }
        ticksLeft--;
        SubLevel sub = Sable.HELPER.getContaining(plug);
        if (sub == null || fluid.isEmpty()) {
            return;
        }
        Vector3d center = plug.getGrabCenter();
        Vector3d mouth = sub.logicalPose().transformPosition(new Vector3d(center.x, center.y - FACE, center.z),
                new Vector3d());
        Vector3d out = sub.logicalPose().orientation().transform(new Vector3d(0.0, -1.0, 0.0));
        FluidParticleData drop = new FluidParticleData(AllParticleTypes.FLUID_PARTICLE.get(), fluid);
        RandomSource random = level.random;
        for (int i = 0; i < DROPS_PER_TICK; i++) {
            double vx = out.x * JET_SPEED + random.nextGaussian() * JET_SCATTER;
            double vy = out.y * JET_SPEED + random.nextGaussian() * JET_SCATTER;
            double vz = out.z * JET_SPEED + random.nextGaussian() * JET_SCATTER;
            level.sendParticles(drop, mouth.x, mouth.y, mouth.z, 0, vx, vy, vz, 1.0);
        }
    }

    // physics tick: the jet pushes back on the plug and wiggles it
    public void push(ServerSubLevel sub, RigidBodyHandle handle, double timeStep) {
        if (ticksLeft <= 0) {
            return;
        }
        // the physics may run off the server thread, the level's random must not be touched there
        java.util.Random random = java.util.concurrent.ThreadLocalRandom.current();
        Vector3d back = sub.logicalPose().orientation().transform(new Vector3d(0.0, 1.0, 0.0)).mul(RECOIL * timeStep);
        back.add(random.nextGaussian() * SHAKE * timeStep, random.nextGaussian() * SHAKE * timeStep,
                random.nextGaussian() * SHAKE * timeStep);
        Vector3d spin = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian())
                .mul(TWIST * timeStep);
        handle.addLinearAndAngularVelocity(back, spin);
    }
}
