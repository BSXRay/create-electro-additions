package com.createelectroadditions.compat.coldsweat;

import com.createelectroadditions.ModRegistry;
import com.createelectroadditions.heat.ElectricHeaterBlock;
import com.createelectroadditions.heat.HeaterBlockEntity;
import com.momosoftworks.coldsweat.api.event.core.registry.BlockTempRegisterEvent;
import com.momosoftworks.coldsweat.api.temperature.block_temp.BlockTemp;
import com.momosoftworks.coldsweat.api.temperature.modifier.SimpleTempModifier;
import com.momosoftworks.coldsweat.api.util.Temperature;
import com.momosoftworks.coldsweat.api.util.placement.Matcher;
import com.momosoftworks.coldsweat.api.util.placement.Placement;
import com.momosoftworks.coldsweat.util.world.WorldHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;

// what Cold Sweat sees of the heating. a room run by a thermostat has its own temperature, which everyone inside feels
// in place of the weather outside: the thermostat hands it over here. a heater with no thermostat only warms who
// stands close to it, like a furnace. the outside temperature a thermostat reads has no heater in it, so it never
// measures its own heat
public final class ColdSweatHeat {

    // the warmth of one heater with no thermostat at full heat, in Cold Sweat's own units (a lit furnace gives 0.33)
    private static final double WARMTH = 0.3;
    private static final double RANGE = 6.0;
    private static final double MOST = 1.0;

    private ColdSweatHeat() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(BlockTempRegisterEvent.class, event -> event.register(new HeaterTemp()));
    }

    public static double celsiusAt(Level level, BlockPos pos) {
        return Temperature.convert(WorldHelper.getTemperatureAt(level, pos), Temperature.Units.MC, Temperature.Units.C, true);
    }

    // someone inside a heated room: what they feel moves from the outside to the room's temperature, for a while
    public static void feelRoom(LivingEntity entity, double roomC, double outsideC, int ticks) {
        double delta = Temperature.convert(roomC, Temperature.Units.C, Temperature.Units.MC, true)
                - Temperature.convert(outsideC, Temperature.Units.C, Temperature.Units.MC, true);
        // the one already there is kept and refreshed: taking it off and putting a new one on lets the reading jump
        var held = Temperature.getModifier(entity, Temperature.Trait.WORLD, SimpleTempModifier.class);
        if (held.isPresent() && held.get().getOperation() == SimpleTempModifier.Operation.ADD) {
            held.get().setTemperature(delta);
            held.get().setTicksExisted(0);
            held.get().markDirty();
            return;
        }
        Temperature.addModifier(entity, new SimpleTempModifier(delta, SimpleTempModifier.Operation.ADD).expires(ticks),
                Temperature.Trait.WORLD, Placement.LAST.noDuplicates(Matcher.SAME_CLASS));
    }

    private static final class HeaterTemp extends BlockTemp {
        HeaterTemp() {
            super(ModRegistry.ELECTRIC_HEATER.get());
        }

        @Override
        public double getTemperature(Level level, LivingEntity entity, BlockState state, BlockPos pos, double distance) {
            if (!(level.getBlockEntity(pos) instanceof HeaterBlockEntity heater)
                    || !(level.getBlockEntity(ElectricHeaterBlock.leader(level, pos, state)) instanceof HeaterBlockEntity lead)
                    || lead.regulated()) {
                return 0.0;
            }
            return WARMTH * heater.heat();
        }

        @Override
        public double getRange(LivingEntity entity, Level level, BlockPos pos, BlockState state) {
            return RANGE;
        }

        @Override
        public double getMaxEffect(LivingEntity entity, Level level, BlockPos pos, BlockState state) {
            return MOST;
        }

        @Override
        public double getMinEffect(LivingEntity entity, Level level, BlockPos pos, BlockState state) {
            return 0.0;
        }

        @Override
        public double getMaxTemp(LivingEntity entity, Level level, BlockPos pos, BlockState state) {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public double getMinTemp(LivingEntity entity, Level level, BlockPos pos, BlockState state) {
            return Double.NEGATIVE_INFINITY;
        }
    }
}
