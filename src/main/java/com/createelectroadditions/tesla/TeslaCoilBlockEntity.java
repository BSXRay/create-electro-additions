package com.createelectroadditions.tesla;

import com.createelectroadditions.ModConfig;
import com.george_vi.electroenergetics.content.bulb.BulbBlock;
import com.george_vi.electroenergetics.content.bulb.BulbBlockEntity;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// one block of a tesla coil. on the base: what the primary gets and draws, and how strong the coil runs. the server
// picks living things in reach to strike now and then, the clients draw the sparks
public class TeslaCoilBlockEntity extends SmartBlockEntity implements IHaveGoggleInformation {


    private float volts;
    private float watts;
    // 0 off, 1 at full voltage, up to maxStrength() at the most voltage it takes
    private float power;

    // a tip a spark likes to jump to, and the bulb there if it is one
    private record Tip(Vec3 at, @org.jetbrains.annotations.Nullable BlockPos bulb, double score) {
    }

    // client: the sparks drawn now
    public final List<TeslaArc> arcs = new ArrayList<>();
    // client: tips the sparks like to jump to, best first, looked for every two seconds
    private final List<Tip> targets = new ArrayList<>();
    // client: bulbs a spark lit up, and when they go back to how they were
    private final java.util.Map<BlockPos, Flash> flashes = new java.util.HashMap<>();
    private int scanIn;
    // client: the buzz while it runs, a TeslaSounds hum, kept as an Object so the server never loads that class
    private Object hum;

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
        // at three times the full voltage, half as far again
        return range * (0.3 + 0.7 * up) * (1.0 + 0.25 * over);
    }

    // the strength at the most voltage the coil takes, the most it ever runs at
    public static float maxStrength() {
        return (float) Math.max(1.0, ModConfig.teslaMaxVolts() / ModConfig.teslaFullVolts());
    }

    void readings(float volts, float watts, boolean running) {
        double full = ModConfig.teslaFullVolts();
        float power = running ? (float) Mth.clamp(volts / full, 0.05, maxStrength()) : 0.0f;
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

    // strikes at living things in reach, shown to every client through the block event. the stronger the coil, the
    // more often and the harder; the nearer and taller a thing, the likelier it is struck
    private void serverTick() {
        RandomSource random = level.random;
        strikeRods(random);
        if (random.nextFloat() >= 0.1f + 0.1f * power) {
            return;
        }
        LivingEntity target = pickLiving(random);
        if (target == null) {
            return;
        }
        // the top of its head, the highest point it has
        sendStrike(new Vec3(target.getX(), target.getBoundingBox().maxY - 0.1, target.getZ()));
        double damage = ModConfig.teslaStrikeDamage();
        // iron or chainmail armour is a faraday cage: every piece takes a quarter off, a full set keeps you safe
        double through = 1.0 - (ModConfig.teslaFaradayArmor() ? faradayPieces(target) / 4.0 : 0.0);
        if (ModConfig.teslaHurts() && damage > 0.0 && through > 0.0) {
            target.hurt(level.damageSources().lightningBolt(), (float) (damage * power * through));
            // well past full voltage it sets them alight
            if (power >= 2.5f) {
                target.igniteForSeconds(power - 1.5f);
            }
        }
    }

    // server: lightning rods in reach, looked for every two seconds
    private final List<BlockPos> rods = new ArrayList<>();
    private int rodScanIn;

    // lightning rods draw the sparks: now and then one is struck for real, and it gives a redstone pulse as it
    // would from lightning
    private void strikeRods(RandomSource random) {
        if (--rodScanIn <= 0) {
            rodScanIn = 40;
            rods.clear();
            double reach = reach(power);
            Vec3 center = toroid();
            int r = (int) Math.ceil(reach);
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            BlockPos middle = BlockPos.containing(center);
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        at.set(middle.getX() + dx, middle.getY() + dy, middle.getZ() + dz);
                        if (Math.abs(at.getY() - worldPosition.getY()) < 31 && level.isLoaded(at)
                                && level.getBlockState(at).getBlock() instanceof LightningRodBlock
                                && rodTip(at, level.getBlockState(at)).distanceTo(center) <= reach) {
                            rods.add(at.immutable());
                        }
                    }
                }
            }
        }
        if (rods.isEmpty() || random.nextFloat() >= 0.08f + 0.06f * power) {
            return;
        }
        // the nearest most often
        Vec3 center = toroid();
        rods.sort((a, b) -> Double.compare(a.distToCenterSqr(center), b.distToCenterSqr(center)));
        float roll = random.nextFloat();
        BlockPos rod = rods.get((int) (roll * roll * rods.size()));
        BlockState state = level.getBlockState(rod);
        if (!(state.getBlock() instanceof LightningRodBlock lightningRod)) {
            return;
        }
        lightningRod.onLightningStrike(state, level, rod);
        sendStrike(rodTip(rod, state));
    }

    // tells the clients near the coil to draw a strike to this point
    private void sendStrike(Vec3 target) {
        if (level instanceof net.minecraft.server.level.ServerLevel server) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayersTrackingChunk(server,
                    new net.minecraft.world.level.ChunkPos(worldPosition), new com.createelectroadditions.network.TeslaStrikePacket(worldPosition, target));
        }
    }

    // client: a strike the server made
    public void struck(Vec3 target) {
        if (level != null && level.isClientSide && isBase()) {
            strikeAt(target, true, level.random);
        }
    }

    // the end of a lightning rod it points with
    private static Vec3 rodTip(BlockPos pos, BlockState state) {
        Direction facing = state.hasProperty(LightningRodBlock.FACING) ? state.getValue(LightningRodBlock.FACING) : Direction.UP;
        return Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(facing.getNormal()).scale(0.5));
    }

    // how many pieces of iron or chainmail armour it wears
    public static int faradayPieces(LivingEntity entity) {
        int pieces = 0;
        for (net.minecraft.world.entity.EquipmentSlot slot : new net.minecraft.world.entity.EquipmentSlot[] {
                net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET}) {
            if (entity.getItemBySlot(slot).getItem() instanceof net.minecraft.world.item.ArmorItem armor
                    && (armor.getMaterial().is(net.minecraft.world.item.ArmorMaterials.IRON)
                    || armor.getMaterial().is(net.minecraft.world.item.ArmorMaterials.CHAIN))) {
                pieces++;
            }
        }
        return pieces;
    }

    // a living thing in reach, weighted to the near and tall ones
    private @org.jetbrains.annotations.Nullable LivingEntity pickLiving(RandomSource random) {
        double reach = reach(power);
        Vec3 center = toroid();
        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(reach),
                e -> e.isAlive() && !e.isSpectator() && e.getBoundingBox().getCenter().distanceTo(center) <= reach);
        if (near.isEmpty()) {
            return null;
        }
        double[] weights = new double[near.size()];
        double total = 0.0;
        for (int i = 0; i < weights.length; i++) {
            LivingEntity e = near.get(i);
            double gap = reach - e.getBoundingBox().getCenter().distanceTo(center);
            weights[i] = (gap + 1.0) * (gap + 1.0) * (0.5 + e.getBbHeight());
            total += weights[i];
        }
        double roll = random.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            roll -= weights[i];
            if (roll <= 0.0) {
                return near.get(i);
            }
        }
        return near.get(near.size() - 1);
    }

    @Override
    public boolean triggerEvent(int id, int param) {
        return super.triggerEvent(id, param);
    }

    private void clientTick() {
        RandomSource random = level.random;
        arcs.removeIf(arc -> ++arc.age > arc.life);
        for (TeslaArc arc : arcs) {
            // a strong coil's channels hold their shape longer, they only flicker
            if (random.nextFloat() < 0.45f / Math.max(1.0f, power)) {
                arc.reshape(random);
            }
        }
        hum = TeslaSounds.hum(this, hum);
        tickFlashes(false);
        if (power <= 0.0f) {
            targets.clear();
            return;
        }
        if (--scanIn <= 0) {
            scanIn = 40;
            scanTargets();
        }
        // only a few at once, each one bundled channel with its branches: up to three at full voltage, past it fewer
        // but ever bigger ones, down to one or two fat channels
        int wanted = power <= 1.0f ? Math.round(1 + 2 * power) : (power < 2.0f ? 2 : 1 + (random.nextFloat() < 0.4f ? 1 : 0));
        for (int i = arcs.size(); i < wanted; i++) {
            if (random.nextFloat() < 0.3f) {
                spark(random);
            }
        }
    }

    // what a spark likes to jump to: bulbs, and the tips of tall, thin or free standing things in reach, where the
    // field is strongest, like a lightning rod, a fence post or the top of a pillar. the higher and nearer, the
    // better. best first
    private void scanTargets() {
        targets.clear();
        double reach = reach(power);
        Vec3 center = toroid();
        int r = (int) Math.ceil(reach);
        List<Tip> found = new ArrayList<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos near = new BlockPos.MutableBlockPos();
        BlockPos middle = BlockPos.containing(center);
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    at.set(middle.getX() + dx, middle.getY() + dy, middle.getZ() + dz);
                    if (!level.isLoaded(at)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(at);
                    if (state.isAir() || state.getBlock() instanceof TeslaCoilBlock) {
                        continue;
                    }
                    VoxelShape shape = state.getShape(level, at);
                    if (shape.isEmpty()) {
                        continue;
                    }
                    AABB box = shape.bounds();
                    if (state.getBlock() instanceof LightningRodBlock) {
                        Vec3 rodTip = rodTip(at, state);
                        double rodDistance = rodTip.distanceTo(center);
                        if (rodDistance <= reach) {
                            // above everything else
                            found.add(new Tip(rodTip, null, 30.0 + (rodTip.y - worldPosition.getY()) * 0.5 - rodDistance * 0.4));
                        }
                        continue;
                    }
                    boolean bulb = state.getBlock() instanceof BulbBlock;
                    Vec3 tip = bulb ? Vec3.atLowerCornerOf(at).add(box.getCenter())
                            : new Vec3(at.getX() + (box.minX + box.maxX) / 2, at.getY() + box.maxY, at.getZ() + (box.minZ + box.maxZ) / 2);
                    double distance = tip.distanceTo(center);
                    if (distance > reach || distance < 1.0) {
                        continue;
                    }
                    double height = tip.y - worldPosition.getY();
                    if (bulb) {
                        found.add(new Tip(tip, at.immutable(), 12.0 + height * 0.5 - distance * 0.5));
                        continue;
                    }
                    near.setWithOffset(at, Direction.UP);
                    if (!level.getBlockState(near).getShape(level, near).isEmpty()) {
                        continue;
                    }
                    boolean thin = Math.max(box.getXsize(), box.getZsize()) <= 0.6 && box.getYsize() >= 0.4;
                    int open = 0;
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        near.setWithOffset(at, side);
                        if (level.getBlockState(near).getCollisionShape(level, near).isEmpty()) {
                            open++;
                        }
                    }
                    if (!thin && open < 3) {
                        continue;
                    }
                    double score = height * 1.0 + (thin ? 4.0 : 0.0) + (open == 4 ? 2.0 : 0.0) - distance * 0.7;
                    found.add(new Tip(tip, null, score));
                }
            }
        }
        found.sort((a, b) -> Double.compare(b.score(), a.score()));
        for (int i = 0; i < Math.min(10, found.size()); i++) {
            targets.add(found.get(i));
        }
    }

    // a spark from the toroid's rim: to something living near, to a tip in reach, or out into the air
    private void spark(RandomSource random) {
        float pick = random.nextFloat();
        Vec3 aim = null;
        BlockPos bulb = null;
        if (pick < 0.35f) {
            LivingEntity target = pickLiving(random);
            if (target != null) {
                // the top of its head, the highest point it has
                aim = new Vec3(target.getX(), target.getBoundingBox().maxY - 0.1, target.getZ());
            }
        }
        if (aim == null && !targets.isEmpty() && pick < 0.85f) {
            // the best tips most often
            float roll = random.nextFloat();
            Tip tip = targets.get((int) (roll * roll * roll * targets.size()));
            aim = tip.at().add((random.nextDouble() - 0.5) * 0.1, 0.0, (random.nextDouble() - 0.5) * 0.1);
            bulb = tip.bulb();
        }
        if (aim != null) {
            Vec3 start = rimToward(aim);
            Vec3 end = aim;
            BlockHitResult hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                    CollisionContext.empty()));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(aim) > 0.25
                    && !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof TeslaCoilBlock)
                    && !hit.getBlockPos().equals(bulb)) {
                end = hit.getLocation();
                bulb = level.getBlockState(hit.getBlockPos()).getBlock() instanceof BulbBlock ? hit.getBlockPos() : null;
            }
            addArc(start, end, true, random);
            if (bulb != null) {
                flash(bulb);
            }
            if (random.nextFloat() < 0.6f) {
                TeslaSounds.zap(end.x, end.y, end.z, power, power >= 1.8f);
            }
            return;
        }
        double azimuth = random.nextDouble() * Math.PI * 2.0;
        // some go up and out, some down to the ground around the coil
        double elevation = random.nextFloat() < 0.3f
                ? Math.toRadians(-70 + random.nextDouble() * 50)
                : Math.toRadians(-30 + random.nextDouble() * 85);
        Vec3 way = new Vec3(Math.cos(elevation) * Math.cos(azimuth), Math.sin(elevation), Math.cos(elevation) * Math.sin(azimuth));
        Vec3 rim = new Vec3(Math.cos(azimuth), 0.0, Math.sin(azimuth)).scale(TeslaCoilBlock.TOROID_RADIUS * 0.95);
        Vec3 start = toroid().add(rim);
        double length = reach(power) * (0.45 + random.nextDouble() * 0.55);
        Vec3 end = start.add(way.scale(length));
        BlockHitResult hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
        boolean strike = false;
        if (hit.getType() == HitResult.Type.BLOCK) {
            end = hit.getLocation();
            BlockState struck = level.getBlockState(hit.getBlockPos());
            strike = !(struck.getBlock() instanceof TeslaCoilBlock);
            if (struck.getBlock() instanceof BulbBlock) {
                flash(hit.getBlockPos());
            }
        }
        addArc(start, end, strike, random);
        if (random.nextFloat() < (strike ? 0.5f : 0.25f)) {
            TeslaSounds.zap(end.x, end.y, end.z, power, power >= 1.8f);
        }
    }

    // client: a bulb a spark struck, how it was, and until when it stays lit
    private static final class Flash {
        final float light;
        final BlockState before;
        final BlockState lit;
        long until;

        Flash(float light, BlockState before, BlockState lit) {
            this.light = light;
            this.before = before;
            this.lit = lit;
        }
    }

    private static java.lang.reflect.Field bulbLight;

    // the brightness electro energetics' bulb entity was last told, a field of its own with no getter
    private static float bulbLight(BulbBlockEntity bulb) {
        try {
            if (bulbLight == null) {
                bulbLight = BulbBlockEntity.class.getDeclaredField("light");
                bulbLight.setAccessible(true);
            }
            return bulbLight.getFloat(bulb);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0.0f;
        }
    }

    // a struck bulb lights up fully for a moment, here on the client only: its glow and the light it gives
    private void flash(BlockPos pos) {
        long until = level.getGameTime() + 6 + (long) (4 * power);
        Flash had = flashes.get(pos);
        if (had != null) {
            had.until = until;
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BulbBlock) || !(level.getBlockEntity(pos) instanceof BulbBlockEntity bulb)) {
            return;
        }
        BlockState lit = state.hasProperty(BulbBlock.LIGHT) ? state.setValue(BulbBlock.LIGHT, 15) : state;
        Flash flash = new Flash(bulbLight(bulb), state, lit);
        flash.until = until;
        flashes.put(pos.immutable(), flash);
        bulb.setLight(1.0f);
        if (lit != state) {
            level.setBlock(pos, lit, Block.UPDATE_CLIENTS);
        }
    }

    // puts bulbs whose flash is over, or all of them, back as they were
    private void tickFlashes(boolean all) {
        if (flashes.isEmpty() || level == null) {
            return;
        }
        long now = level.getGameTime();
        var it = flashes.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Flash flash = entry.getValue();
            if (!all && now < flash.until) {
                continue;
            }
            it.remove();
            BlockPos pos = entry.getKey();
            if (level.getBlockEntity(pos) instanceof BulbBlockEntity bulb) {
                bulb.setLight(flash.light);
            }
            // only if the server did not change it meanwhile
            if (flash.lit != flash.before && level.getBlockState(pos) == flash.lit) {
                level.setBlock(pos, flash.before, Block.UPDATE_CLIENTS);
            }
        }
    }

    @Override
    public void invalidate() {
        if (level != null && level.isClientSide) {
            tickFlashes(true);
        }
        super.invalidate();
    }

    // the point on the toroid's rim facing a target
    private Vec3 rimToward(Vec3 target) {
        Vec3 center = toroid();
        Vec3 flat = new Vec3(target.x - center.x, 0.0, target.z - center.z);
        return center.add(flat.lengthSqr() < 1e-4 ? Vec3.ZERO : flat.normalize().scale(TeslaCoilBlock.TOROID_RADIUS * 0.95));
    }

    // a strike at something living the server picked: thick, bright and loud
    private void strikeAt(Vec3 target, boolean loud, RandomSource random) {
        TeslaArc arc = addArc(rimToward(target), target, true, random);
        arc.age = -4;
        // a second channel beside it, as a big strike often has
        addArc(rimToward(target), target, true, random);
        if (loud) {
            TeslaSounds.zap(target.x, target.y, target.z, power, true);
        }
    }

    private TeslaArc addArc(Vec3 start, Vec3 end, boolean strike, RandomSource random) {
        Vec3 origin = Vec3.atLowerCornerOf(worldPosition);
        float strength = Math.min(power, maxStrength());
        // thin and quick at low voltage, thick and lasting near the most it takes
        float width = (0.035f + 0.025f * strength + 0.035f * Math.max(0.0f, strength - 1.0f)) * (strike ? 1.4f : 1.0f);
        int life = 2 + random.nextInt(strike ? 6 : 5) + (int) (2.5f * Math.max(0.0f, strength - 1.0f));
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
                Component.literal(volts(base.volts) + " / " + volts((float) ModConfig.teslaMaxVolts()))
                        .withStyle(base.volts < min ? ChatFormatting.RED : ChatFormatting.AQUA)));
        tooltip.add(line("create_electro_additions.tesla_coil.power",
                Component.literal(watts(base.watts) + " / " + watts((float) (ModConfig.teslaMaxWatts() * maxStrength()))).withStyle(ChatFormatting.GOLD)));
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
