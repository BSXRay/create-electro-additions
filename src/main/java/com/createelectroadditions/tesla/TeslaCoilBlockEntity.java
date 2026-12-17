package com.createelectroadditions.tesla;

import com.createelectroadditions.ModConfig;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// one block of a tesla coil. on the base: what the primary gets and draws, and how strong the coil runs. the server
// picks living things in reach to strike now and then, the clients draw the sparks
public class TeslaCoilBlockEntity extends SmartBlockEntity implements IHaveGoggleInformation {

    public static final int EVENT_STRIKE = 1;

    private float volts;
    private float watts;
    // 0 off, 1 at full voltage, up to 2 at twice that
    private float power;

    // client: the sparks drawn now
    public final List<TeslaArc> arcs = new ArrayList<>();

    public TeslaCoilBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    public float power() {
        return power;
    }

    private boolean isBase() {
        BlockState state = getBlockState();
        return state.hasProperty(TeslaCoilBlock.PART) && state.getValue(TeslaCoilBlock.PART) == TeslaPart.BASE;
    }

    // how far the sparks reach at this strength, in blocks from the toroid
    public static double reach(float power) {
        if (power <= 0.0f) {
            return 0.0;
        }
        double range = ModConfig.teslaStrikeRange();
        double up = Math.min(power, 1.0f);
        double over = Math.max(0.0f, power - 1.0f);
        return range * (0.3 + 0.7 * up) * (1.0 + 0.5 * over);
    }

    void readings(float volts, float watts, boolean running) {
        double full = ModConfig.teslaFullVolts();
        float power = running ? (float) Mth.clamp(volts / full, 0.05, 2.0) : 0.0f;
        boolean changed = Math.abs(volts - this.volts) > Math.max(20.0f, this.volts * 0.02f)
                || Math.abs(watts - this.watts) > Math.max(20.0f, this.watts * 0.02f)
                || (power == 0.0f) != (this.power == 0.0f);
        this.volts = volts;
        this.watts = watts;
        this.power = power;
        if (changed) {
            sendData();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null || !isBase()) {
            return;
        }
        if (level.isClientSide) {
            clientTick();
        } else if (power > 0.0f) {
            serverTick();
        }
    }

    private Vec3 toroid() {
        return Vec3.atLowerCornerOf(worldPosition).add(TeslaCoilBlock.TOROID);
    }

    // now and then a strike at a living thing in reach, shown to every client through the block event
    private void serverTick() {
        RandomSource random = level.random;
        if (random.nextFloat() >= 0.06f + 0.08f * Math.min(power, 1.5f)) {
            return;
        }
        double reach = reach(power);
        Vec3 center = toroid();
        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(reach),
                e -> e.isAlive() && !e.isSpectator() && e.getBoundingBox().getCenter().distanceTo(center) <= reach);
        if (near.isEmpty()) {
            return;
        }
        LivingEntity target = near.get(random.nextInt(near.size()));
        level.blockEvent(worldPosition, getBlockState().getBlock(), EVENT_STRIKE, target.getId());
        double damage = ModConfig.teslaStrikeDamage();
        if (ModConfig.teslaHurts() && damage > 0.0) {
            target.hurt(level.damageSources().lightningBolt(), (float) (damage * Math.min(power, 1.5f)));
        }
    }

    @Override
    public boolean triggerEvent(int id, int param) {
        if (id == EVENT_STRIKE) {
            if (level != null && level.isClientSide) {
                Entity target = level.getEntity(param);
                if (target != null) {
                    strikeAt(target.getBoundingBox().getCenter(), true, level.random);
                }
            }
            return true;
        }
        return super.triggerEvent(id, param);
    }

    private void clientTick() {
        RandomSource random = level.random;
        arcs.removeIf(arc -> ++arc.age > arc.life);
        for (TeslaArc arc : arcs) {
            if (random.nextFloat() < 0.45f) {
                arc.reshape(random);
            }
        }
        if (power <= 0.0f) {
            return;
        }
        int wanted = Math.round(2 + 5 * Math.min(power, 1.6f));
        for (int i = arcs.size(); i < wanted; i++) {
            if (random.nextFloat() < 0.35f) {
                spark(random);
            }
        }
        if (random.nextFloat() < 0.25f) {
            Vec3 c = toroid();
            level.playLocalSound(c.x, c.y, c.z, SoundEvents.FIRE_AMBIENT, SoundSource.BLOCKS,
                    0.3f + 0.3f * Math.min(power, 1.0f), 1.6f + random.nextFloat() * 0.4f, false);
        }
    }

    // a spark in a random way from the toroid's rim, out into the air or onto the first block in its way
    private void spark(RandomSource random) {
        double azimuth = random.nextDouble() * Math.PI * 2.0;
        // some go up and out, some down to the ground around the coil
        double elevation = random.nextFloat() < 0.3f
                ? Math.toRadians(-70 + random.nextDouble() * 50)
                : Math.toRadians(-30 + random.nextDouble() * 85);
        Vec3 way = new Vec3(Math.cos(elevation) * Math.cos(azimuth), Math.sin(elevation), Math.cos(elevation) * Math.sin(azimuth));
        Vec3 rim = new Vec3(Math.cos(azimuth), 0.0, Math.sin(azimuth)).scale(TeslaCoilBlock.TOROID_RADIUS * 0.95);
        Vec3 start = toroid().add(rim);
        double length = reach(power) * (0.35 + random.nextDouble() * 0.65);
        Vec3 end = start.add(way.scale(length));
        BlockHitResult hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
        boolean strike = false;
        if (hit.getType() == HitResult.Type.BLOCK) {
            end = hit.getLocation();
            strike = !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof TeslaCoilBlock);
        }
        addArc(start, end, strike, random);
        if (strike && random.nextFloat() < 0.3f) {
            level.playLocalSound(end.x, end.y, end.z, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.BLOCKS,
                    0.25f + 0.25f * Math.min(power, 1.5f), 1.7f + random.nextFloat() * 0.3f, false);
        }
    }

    // a strike at a point, from the side of the toroid facing it
    private void strikeAt(Vec3 target, boolean loud, RandomSource random) {
        Vec3 center = toroid();
        Vec3 flat = new Vec3(target.x - center.x, 0.0, target.z - center.z);
        Vec3 rim = flat.lengthSqr() < 1e-4 ? Vec3.ZERO : flat.normalize().scale(TeslaCoilBlock.TOROID_RADIUS * 0.95);
        TeslaArc arc = addArc(center.add(rim), target, true, random);
        arc.age = -4;
        if (loud) {
            level.playLocalSound(target.x, target.y, target.z, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.BLOCKS,
                    0.6f, 1.4f + random.nextFloat() * 0.3f, false);
        }
    }

    private TeslaArc addArc(Vec3 start, Vec3 end, boolean strike, RandomSource random) {
        Vec3 origin = Vec3.atLowerCornerOf(worldPosition);
        float width = (0.035f + 0.03f * Math.min(power, 2.0f)) * (strike ? 1.4f : 1.0f);
        int life = 2 + random.nextInt(strike ? 6 : 5);
        TeslaArc arc = new TeslaArc(start.subtract(origin), end.subtract(origin), strike, life, width, random);
        arcs.add(arc);
        return arc;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putFloat("Volts", volts);
        tag.putFloat("Watts", watts);
        tag.putFloat("Power", power);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        volts = tag.getFloat("Volts");
        watts = tag.getFloat("Watts");
        power = tag.getFloat("Power");
    }

    // goggles on any block of the coil show its base
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        TeslaCoilBlockEntity base = this;
        if (level != null && !isBase()
                && level.getBlockEntity(TeslaCoilBlock.base(getBlockState(), worldPosition)) instanceof TeslaCoilBlockEntity b) {
            base = b;
        }
        double min = ModConfig.teslaMinVolts();
        tooltip.add(Component.literal("    ").append(Component.translatable("create_electro_additions.tesla_coil.header")));
        tooltip.add(line("create_electro_additions.tesla_coil.voltage",
                Component.literal(volts(base.volts) + " / " + volts((float) ModConfig.teslaFullVolts()))
                        .withStyle(base.volts < min ? ChatFormatting.RED : ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.tesla_coil.power",
                Component.literal(watts(base.watts) + " / " + watts((float) ModConfig.teslaMaxWatts())).withStyle(ChatFormatting.GOLD)));
        tooltip.add(line("create_electro_additions.tesla_coil.strength",
                Component.literal(Math.round(base.power * 100) + " %").withStyle(ChatFormatting.GOLD)));
        tooltip.add(line("create_electro_additions.tesla_coil.reach",
                Component.literal(String.format(Locale.ROOT, "%.1f", reach(base.power))).withStyle(ChatFormatting.AQUA)));
        if (base.power <= 0.0f) {
            tooltip.add(line("create_electro_additions.tesla_coil.too_low", Component.literal(volts((float) min)))
                    .withStyle(ChatFormatting.RED));
        }
        return true;
    }

    public static String volts(float volts) {
        return volts >= 1000.0f ? String.format(Locale.ROOT, "%.1f kV", volts / 1000.0f) : String.format(Locale.ROOT, "%.0f V", volts);
    }

    public static String watts(float watts) {
        return watts >= 1000.0f ? String.format(Locale.ROOT, "%.1f kW", watts / 1000.0f) : String.format(Locale.ROOT, "%.0f W", watts);
    }

    private static MutableComponent line(String key, Object... args) {
        return Component.literal("     ").append(Component.translatable(key, args)).withStyle(ChatFormatting.GRAY);
    }
}
