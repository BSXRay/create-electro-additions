package com.createelectroadditions.dock;

import com.createelectroadditions.nozzle.HoseNozzleBlockEntity;
import com.createelectroadditions.socket.NozzleDockService;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// two plugs pressed together face to face couple like an extension lead: the one brought up docks onto the other's
// contact face and each conductor meets the same conductor of the other plug, so the two wires run on as one
public final class PlugCoupling implements IDockable {

    // the contact face is half a block below a plug's center, so coupled centers are a block apart
    private static final double FACE_TO_FACE = 1.0;
    // how close the plug must come to the seat, and how squarely the two contact faces must face each other
    private static final double CATCH_RADIUS = 0.45;
    private static final double MIN_ALIGNMENT = 0.75;
    // the plug's conductors: +/L1, -/N, L2, L3, data, each meets its own kind on the other plug
    private static final int[] SAME_CONDUCTORS = {0, 1, 2, 3, 4};

    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    // by the plug that is docked onto
    private static final Map<Key, PlugCoupling> OCCUPIED = new ConcurrentHashMap<>();

    private final ServerLevel level;
    private final HoseNozzleBlockEntity partner;
    // the plug coupled onto the partner
    private HoseNozzleBlockEntity docked;
    // read on the physics side, refreshed on the server thread
    private volatile boolean present = true;

    private PlugCoupling(ServerLevel level, HoseNozzleBlockEntity partner) {
        this.level = level;
        this.partner = partner;
    }

    private Key key() {
        return new Key(level.dimension(), partner.getBlockPos());
    }

    // in the partner plug's own frame: right under its contact face
    @Override
    public Vec3 getDockPoint() {
        Vector3d c = partner.getGrabCenter();
        return new Vec3(c.x, c.y - FACE_TO_FACE, c.z);
    }

    // upside down to the partner, contact face against contact face
    @Override
    public Quaterniond getDockOrientation() {
        // turned over about z, not x: both plugs keep +z on the same side, so locked rings point the same way
        return new Quaterniond().rotationZ(Math.PI);
    }

    @Override
    public double dockRadius() {
        return CATCH_RADIUS;
    }

    @Override
    public boolean canDock() {
        return present && live(key()) == null;
    }

    @Override
    public boolean isDockPresent() {
        return present;
    }

    @Override
    public void onDocked() {
        OCCUPIED.put(key(), this);
    }

    @Override
    public void onUndocked() {
        OCCUPIED.remove(key(), this);
    }

    @Override
    public DockContacts contacts() {
        return new DockContacts(partner.getBlockPos(), SAME_CONDUCTORS);
    }

    // pulls two coupled plugs apart, whichever of the two was clicked: the one on top lets go and both fly a little
    // way apart along the line through them
    public static void uncouple(ServerLevel level, HoseNozzleBlockEntity clicked) {
        // a locked pair doesn't come apart, its rings have to be turned open first
        if (clicked.isLocked()) {
            return;
        }
        HoseNozzleBlockEntity docked = null;
        HoseNozzleBlockEntity partner = null;
        if (clicked.dockedTarget() instanceof PlugCoupling coupling) {
            docked = clicked;
            partner = coupling.partner;
        } else {
            PlugCoupling coupling = live(new Key(level.dimension(), clicked.getBlockPos()));
            if (coupling != null) {
                docked = coupling.docked;
                partner = clicked;
            }
        }
        if (docked == null || partner == null) {
            return;
        }
        docked.forceUndock();
        SubLevel dockedSub = Sable.HELPER.getContaining(docked);
        SubLevel partnerSub = Sable.HELPER.getContaining(partner);
        if (!(dockedSub instanceof ServerSubLevel a) || !(partnerSub instanceof ServerSubLevel b)) {
            return;
        }
        Vec3 apart = docked.worldCenter(a).subtract(partner.worldCenter(b));
        if (apart.lengthSqr() < 1.0e-6) {
            apart = new Vec3(0.0, 1.0, 0.0);
        }
        apart = apart.normalize().scale(SPLIT_SPEED);
        RigidBodyHandle.of(a).addLinearAndAngularVelocity(new Vector3d(apart.x, apart.y, apart.z), new Vector3d());
        RigidBodyHandle.of(b).addLinearAndAngularVelocity(new Vector3d(-apart.x, -apart.y, -apart.z), new Vector3d());
    }

    // how fast each plug flies off when pulled apart, blocks a second
    private static final double SPLIT_SPEED = 6.0;

    // where the plug coupled onto this one sits, null when none is
    @org.jetbrains.annotations.Nullable
    public static BlockPos coupledFrom(HoseNozzleBlockEntity nozzle) {
        Level l = nozzle.getLevel();
        if (l == null) {
            return null;
        }
        PlugCoupling c = live(new Key(l.dimension(), nozzle.getBlockPos()));
        return c != null && c.partner == nozzle ? c.docked.getBlockPos() : null;
    }

    public HoseNozzleBlockEntity partner() {
        return partner;
    }

    // a plug another plug is coupled onto: its contact face is taken, it docks nowhere else
    public static boolean isPartner(HoseNozzleBlockEntity nozzle) {
        Level l = nozzle.getLevel();
        if (l == null) {
            return false;
        }
        PlugCoupling c = live(new Key(l.dimension(), nozzle.getBlockPos()));
        return c != null && c.partner == nozzle;
    }

    // the coupling at a partner plug's position while it really holds: one whose plugs were picked up or broken
    // without letting go is dropped, or a new plug landing at the same plot position would count as coupled
    private static PlugCoupling live(Key key) {
        PlugCoupling c = OCCUPIED.get(key);
        if (c == null) {
            return null;
        }
        if (c.partner.isRemoved() || c.docked == null || c.docked.isRemoved() || c.docked.dockedTarget() != c) {
            OCCUPIED.remove(key, c);
            return null;
        }
        return c;
    }

    // --- coupling loose plugs that meet, once per server tick ---

    public static void tick(ServerLevel level) {
        // a partner plug that went away lets go of the plug on it
        for (PlugCoupling coupling : OCCUPIED.values()) {
            if (coupling.level == level) {
                coupling.present = !coupling.partner.isRemoved() && !coupling.partner.isDocked()
                        && Sable.HELPER.getContaining(coupling.partner) != null;
            }
        }
        long now = level.getGameTime();
        List<HoseNozzleBlockEntity> all = List.copyOf(NozzleDockService.all());
        for (HoseNozzleBlockEntity nozzle : all) {
            if (!loose(level, nozzle) || !nozzle.canRedock(now)) {
                continue;
            }
            SubLevel sub = Sable.HELPER.getContaining(nozzle);
            if (sub == null) {
                continue;
            }
            Vec3 center = nozzle.worldCenter(sub);
            Vector3d down = sub.logicalPose().orientation().transform(new Vector3d(0.0, -1.0, 0.0));
            for (HoseNozzleBlockEntity other : all) {
                if (other == nozzle || !loose(level, other) || other.isFluid() != nozzle.isFluid()
                        // a plug and a safety plug don't fit together
                        || other.isLocking() != nozzle.isLocking()) {
                    continue;
                }
                SubLevel otherSub = Sable.HELPER.getContaining(other);
                if (otherSub == null || otherSub == sub) {
                    continue;
                }
                Vector3d otherDown = otherSub.logicalPose().orientation().transform(new Vector3d(0.0, -1.0, 0.0));
                if (-down.dot(otherDown) < MIN_ALIGNMENT) {
                    continue;
                }
                Vec3 otherCenter = other.worldCenter(otherSub);
                Vec3 seat = otherCenter.add(otherDown.x * FACE_TO_FACE, otherDown.y * FACE_TO_FACE, otherDown.z * FACE_TO_FACE);
                if (center.distanceToSqr(seat) > CATCH_RADIUS * CATCH_RADIUS) {
                    continue;
                }
                PlugCoupling coupling = new PlugCoupling(level, other);
                if (!coupling.canDock()) {
                    continue;
                }
                coupling.docked = nozzle;
                nozzle.dock(coupling, otherSub, coupling.getDockPoint(), coupling.getDockOrientation());
                coupling.onDocked();
                break;
            }
        }
    }

    // free to couple: not docked anywhere and no plug coupled onto it
    private static boolean loose(ServerLevel level, HoseNozzleBlockEntity nozzle) {
        return nozzle.getLevel() == level && !nozzle.isRemoved() && !nozzle.isDocked() && !isPartner(nozzle);
    }
}
