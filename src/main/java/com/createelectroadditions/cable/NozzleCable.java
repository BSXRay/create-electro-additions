package com.createelectroadditions.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

import java.util.UUID;

// one heavily insulated wire hanging between two hose nozzles, each nozzle is its own sub level
public final class NozzleCable {

    public final UUID id;
    public final UUID subA;
    public final BlockPos posA;
    public final UUID subB;
    public final BlockPos posB;
    // rope length the cable is easing toward, survives reloads so a reloaded cable keeps its sag
    public double length;
    // set once both conductors exist in electro energetics, losing them afterwards means the wire burned through
    public boolean electrified;
    // a fluid hose between two fluid plugs, no conductors
    public boolean fluid;
    // string lights: bulbs along it that light up on any voltage between a phase and N, see StringLights
    public boolean lights;
    // string lights only: whether they shine now, and the light blocks placed along them, so they come off again
    public boolean lit;
    public final List<BlockPos> lightBlocks = new ArrayList<>();
    // a dye colour id, -1 while undyed, and the name tags clipped onto it
    public int color = -1;
    public final List<CableTag> tags = new ArrayList<>();
    // laid out by hand: the length it was left with, kept as long as the plugs stay about this far apart
    public double laidLength = -1.0;
    public double laidDistance;
    // conductor temperature as a share of the burn through point, not saved, electro energetics keeps the real value
    public float heat;
    // the length pulled tight along the way it is laid, measured now and then, below 0 until the first measure
    public double taut = -1.0;
    // checks in a row that found the rope caught in a block, and when it may be freed again
    public int stuckChecks;
    public long unstickAfter;
    // where the nozzles were at the last check
    // where the plugs were last tick, to notice one being moved
    public Vector3d prevA;
    public Vector3d prevB;
    public Vector3d lastA;
    public Vector3d lastB;
    // where the rope's points last lay in the world, saved so a reloaded wire hangs the way it was laid
    @Nullable
    public List<Vector3d> shape;
    // rope connectors the wire hangs on, by block position (a sable plot position for one on a sub level)
    public final List<BlockPos> mounts = new ArrayList<>();

    public NozzleCable(UUID id, UUID subA, BlockPos posA, UUID subB, BlockPos posB, double length) {
        this.id = id;
        this.subA = subA;
        this.posA = posA.immutable();
        this.subB = subB;
        this.posB = posB.immutable();
        this.length = length;
    }

    public boolean touches(UUID sub, BlockPos pos) {
        return (subA.equals(sub) && posA.equals(pos)) || (subB.equals(sub) && posB.equals(pos));
    }

    public boolean touches(UUID sub) {
        return subA.equals(sub) || subB.equals(sub);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.putUUID("SubA", subA);
        tag.putLong("PosA", posA.asLong());
        tag.putUUID("SubB", subB);
        tag.putLong("PosB", posB.asLong());
        tag.putDouble("Length", length);
        tag.putBoolean("Electrified", electrified);
        tag.putBoolean("Fluid", fluid);
        if (lights) {
            tag.putBoolean("Lights", true);
        }
        if (!lightBlocks.isEmpty()) {
            tag.putLongArray("LightBlocks", lightBlocks.stream().mapToLong(BlockPos::asLong).toArray());
        }
        if (color >= 0) {
            tag.putInt("Color", color);
        }
        if (!tags.isEmpty()) {
            ListTag named = new ListTag();
            for (CableTag t : tags) {
                CompoundTag entry = new CompoundTag();
                entry.putFloat("At", t.at());
                entry.putString("Name", t.name());
                named.add(entry);
            }
            tag.put("Tags", named);
        }
        if (laidLength > 0) {
            tag.putDouble("LaidLength", laidLength);
            tag.putDouble("LaidDistance", laidDistance);
        }
        if (!mounts.isEmpty()) {
            tag.putLongArray("Mounts", mounts.stream().mapToLong(BlockPos::asLong).toArray());
        }
        if (shape != null) {
            ListTag list = new ListTag();
            for (Vector3d p : shape) {
                list.add(DoubleTag.valueOf(p.x));
                list.add(DoubleTag.valueOf(p.y));
                list.add(DoubleTag.valueOf(p.z));
            }
            tag.put("Shape", list);
        }
        return tag;
    }

    public static NozzleCable load(CompoundTag tag) {
        NozzleCable cable = new NozzleCable(tag.getUUID("Id"), tag.getUUID("SubA"), BlockPos.of(tag.getLong("PosA")),
                tag.getUUID("SubB"), BlockPos.of(tag.getLong("PosB")), tag.getDouble("Length"));
        cable.electrified = tag.getBoolean("Electrified");
        cable.fluid = tag.getBoolean("Fluid");
        cable.lights = tag.getBoolean("Lights");
        for (long l : tag.getLongArray("LightBlocks")) {
            cable.lightBlocks.add(BlockPos.of(l));
        }
        cable.color = tag.contains("Color") ? tag.getInt("Color") : -1;
        for (Tag t : tag.getList("Tags", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) t;
            cable.tags.add(new CableTag(entry.getFloat("At"), entry.getString("Name")));
        }
        cable.laidLength = tag.contains("LaidLength") ? tag.getDouble("LaidLength") : -1.0;
        cable.laidDistance = tag.getDouble("LaidDistance");
        for (long m : tag.getLongArray("Mounts")) {
            cable.mounts.add(BlockPos.of(m));
        }
        ListTag list = tag.getList("Shape", Tag.TAG_DOUBLE);
        if (!list.isEmpty() && list.size() % 3 == 0) {
            List<Vector3d> shape = new ArrayList<>(list.size() / 3);
            for (int i = 0; i < list.size(); i += 3) {
                shape.add(new Vector3d(list.getDouble(i), list.getDouble(i + 1), list.getDouble(i + 2)));
            }
            cable.shape = shape;
        }
        return cable;
    }
}
