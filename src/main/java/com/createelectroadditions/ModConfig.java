package com.createelectroadditions;

import net.neoforged.neoforge.common.ModConfigSpec;

// server config, synced to clients so the wire tooltip shows the server's limits
public final class ModConfig {

    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.DoubleValue CABLE_MAX_CURRENT;
    public static final ModConfigSpec.DoubleValue CABLE_INSULATION_VOLTAGE;
    public static final ModConfigSpec.DoubleValue CABLE_SHOCK_DAMAGE_PER_KV;
    public static final ModConfigSpec.DoubleValue CABLE_MAX_LENGTH;
    public static final ModConfigSpec.DoubleValue HOSE_MAX_LENGTH;
    public static final ModConfigSpec.BooleanValue CABLE_DEBUG;
    public static final ModConfigSpec.BooleanValue PERF_LOG;
    public static final ModConfigSpec.BooleanValue PLUGS_SLIP;
    public static final ModConfigSpec.DoubleValue PLUG_HOLD_HEIGHT;
    public static final ModConfigSpec.IntValue GROW_RADIUS;
    public static final ModConfigSpec.DoubleValue GROW_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue HEATER_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue HEATER_MIN_VOLTS;
    public static final ModConfigSpec.DoubleValue HEATER_FULL_VOLTS;
    public static final ModConfigSpec.DoubleValue HEATER_MAX_KW;
    public static final ModConfigSpec.IntValue ROOM_MAX_BLOCKS;
    public static final ModConfigSpec.DoubleValue TESLA_MIN_VOLTS;
    public static final ModConfigSpec.DoubleValue TESLA_FULL_VOLTS;
    public static final ModConfigSpec.DoubleValue TESLA_MAX_VOLTS;
    public static final ModConfigSpec.DoubleValue TESLA_MAX_KW;
    public static final ModConfigSpec.DoubleValue TESLA_RANGE;
    public static final ModConfigSpec.BooleanValue TESLA_HURTS;
    public static final ModConfigSpec.DoubleValue TESLA_DAMAGE;
    public static final ModConfigSpec.BooleanValue TESLA_FARADAY;
    public static final ModConfigSpec.DoubleValue PLUG_JERK_SPEED;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("Heavily insulated wire hanging between two plugs").push("cable");
        CABLE_MAX_LENGTH = b
                .comment("Longest the wire pays out, in blocks. Pulled 30% past this, it tears.")
                .defineInRange("maxLength", 50.0, 4.0, 256.0);
        CABLE_MAX_CURRENT = b
                .comment("Current in amperes the wire carries for good. Above it the wire heats up and eventually burns through.")
                .defineInRange("maxCurrent", 230.0, 34.0, 100000.0);
        CABLE_INSULATION_VOLTAGE = b
                .comment("Voltage to ground in volts the insulation holds. Above it, touching the wire shocks you.")
                .defineInRange("insulationVoltage", 25000.0, 0.0, 10000000.0);
        CABLE_SHOCK_DAMAGE_PER_KV = b
                .comment("Damage (half hearts) per kilovolt above the insulation voltage when touching an overvolted wire.")
                .defineInRange("shockDamagePerKilovolt", 1.0, 0.0, 100.0);
        b.pop();

        b.comment("Fluid hose hanging between two fluid plugs").push("hose");
        HOSE_MAX_LENGTH = b
                .comment("Longest the hose pays out, in blocks. Pulled 30% past this, it tears.")
                .defineInRange("maxLength", 32.0, 4.0, 256.0);
        b.pop();

        b.comment("Plugs without a lock ring in their sockets").push("plugs");
        PLUGS_SLIP = b
                .comment("Plugs fall out of their socket under load: pulled past the wire's full length, yanked hard, or with too",
                        "much wire hanging from them. A locking plug with its ring closed always holds. Off: no plug ever comes out",
                        "on its own.")
                .define("slipUnderLoad", false);
        PLUG_HOLD_HEIGHT = b
                .comment("Height in blocks of wire a plain plug holds hanging below it, for a couple of seconds at most.")
                .defineInRange("holdHeight", 10.0, 1.0, 256.0);
        PLUG_JERK_SPEED = b
                .comment("How fast, in blocks per tick, a nearly full length wire may be yanked before a plain plug pops out.")
                .defineInRange("jerkSpeed", 0.6, 0.05, 10.0);
        b.pop();

        b.comment("Grow bulb: a long bulb whose light makes plants grow faster").push("growBulb");
        GROW_RADIUS = b
                .comment("How far, in blocks, the light of a fully lit grow bulb reaches plants.")
                .defineInRange("radius", 4, 1, 16);
        GROW_MULTIPLIER = b
                .comment("How many times as often plants in reach get a random tick under a fully lit grow bulb. 1 does nothing.")
                .defineInRange("multiplier", 4.0, 1.0, 64.0);
        b.pop();

        b.comment("Electric heater (with Cold Sweat installed)").push("electricHeater");
        HEATER_MIN_VOLTS = b
                .comment("The voltage a heater needs before it heats at all.")
                .defineInRange("minVoltage", 500.0, 1.0, 1000000.0);
        HEATER_FULL_VOLTS = b
                .comment("The voltage at which a heater gives its full power. Above it the heater draws no more.")
                .defineInRange("fullVoltage", 2000.0, 1.0, 1000000.0);
        HEATER_MAX_KW = b
                .comment("The most power one heater block draws, in kW, reached at fullVoltage.")
                .defineInRange("maxPowerKW", 5.0, 0.1, 1000.0);
        HEATER_MULTIPLIER = b
                .comment("Heat capacity multiplier: how much heat a heater gives a room for every watt it draws. Above 1 it\n"
                        + "warms rooms faster and holds them warm on less power, below 1 it takes more.")
                .defineInRange("heatCapacityMultiplier", 1.0, 0.1, 100.0);
        ROOM_MAX_BLOCKS = b
                .comment("The most blocks of air a thermostat's room may have. A bigger building counts as no room and its\n"
                        + "heaters stay off. Large values cost more time each time a thermostat scans its room (every 5 seconds).")
                .defineInRange("maxRoomSize", 65536, 64, 1000000);
        b.pop();

        b.comment("Tesla coil: a four block high coil that throws sparks when fed with high voltage").push("teslaCoil");
        TESLA_MIN_VOLTS = b
                .comment("The voltage a tesla coil needs before it sparks at all.")
                .defineInRange("minVoltage", 2000.0, 1.0, 10000000.0);
        TESLA_FULL_VOLTS = b
                .comment("The voltage at which a tesla coil runs at full strength and draws maxPowerKW. Above it the sparks\n"
                        + "grow on, longer, more and harder, up to maxVoltage, and it draws more power with them.")
                .defineInRange("fullVoltage", 10000.0, 1.0, 10000000.0);
        TESLA_MAX_VOLTS = b
                .comment("The most voltage a tesla coil makes use of. Its sparks are strongest here, at three times\n"
                        + "fullVoltage they reach half as far again as at fullVoltage. More voltage than this changes nothing.")
                .defineInRange("maxVoltage", 30000.0, 1.0, 10000000.0);
        TESLA_MAX_KW = b
                .comment("The power a tesla coil draws at fullVoltage, in kW. Above it the draw grows with the voltage.")
                .defineInRange("maxPowerKW", 20.0, 0.1, 100000.0);
        TESLA_RANGE = b
                .comment("How far, in blocks from the toroid, the sparks of a tesla coil at full strength reach.")
                .defineInRange("sparkRange", 10.0, 1.0, 32.0);
        TESLA_HURTS = b
                .comment("Whether sparks that strike living things hurt them.")
                .define("sparksHurt", true);
        TESLA_DAMAGE = b
                .comment("The damage one spark does to a living thing it strikes at fullVoltage. It grows with the voltage:\n"
                        + "three times as much at three times fullVoltage, where the sparks also set things alight.")
                .defineInRange("sparkDamage", 8.0, 0.0, 1000.0);
        TESLA_FARADAY = b
                .comment("Whether iron or chainmail armour shields from the sparks like a faraday cage: every piece takes a\n"
                        + "quarter of the damage off, a full set of four keeps the wearer safe.")
                .define("faradayArmor", true);
        b.pop();

        b.comment("Debugging").push("debug");
        CABLE_DEBUG = b
                .comment("Debug view of the wire physics: draws the nodes, what they touch and every curve the wire is drawn from.")
                .define("debugView", false);
        PERF_LOG = b
                .comment("Logs how long the mod's parts take, per server tick and client frame, every few seconds.")
                .define("perfLog", false);
        b.pop();
        SPEC = b.build();
    }

    private ModConfig() {
    }

    // config values are only readable once the server config arrived, the main menu tooltip falls back to the defaults
    public static double maxCurrent() {
        return SPEC.isLoaded() ? CABLE_MAX_CURRENT.get() : CABLE_MAX_CURRENT.getDefault();
    }

    public static double insulationVoltage() {
        return SPEC.isLoaded() ? CABLE_INSULATION_VOLTAGE.get() : CABLE_INSULATION_VOLTAGE.getDefault();
    }

    public static double cableMaxLength() {
        return SPEC.isLoaded() ? CABLE_MAX_LENGTH.get() : CABLE_MAX_LENGTH.getDefault();
    }

    public static double hoseMaxLength() {
        return SPEC.isLoaded() ? HOSE_MAX_LENGTH.get() : HOSE_MAX_LENGTH.getDefault();
    }

    public static boolean plugsSlip() {
        return SPEC.isLoaded() && PLUGS_SLIP.get();
    }

    public static double plugHoldHeight() {
        return SPEC.isLoaded() ? PLUG_HOLD_HEIGHT.get() : PLUG_HOLD_HEIGHT.getDefault();
    }

    public static int growRadius() {
        return SPEC.isLoaded() ? GROW_RADIUS.get() : GROW_RADIUS.getDefault();
    }

    public static double growMultiplier() {
        return SPEC.isLoaded() ? GROW_MULTIPLIER.get() : GROW_MULTIPLIER.getDefault();
    }

    public static double heaterMultiplier() {
        return SPEC.isLoaded() ? HEATER_MULTIPLIER.get() : HEATER_MULTIPLIER.getDefault();
    }

    public static double heaterMinVolts() {
        return SPEC.isLoaded() ? HEATER_MIN_VOLTS.get() : HEATER_MIN_VOLTS.getDefault();
    }

    // never at or below the minimum
    public static double heaterFullVolts() {
        double full = SPEC.isLoaded() ? HEATER_FULL_VOLTS.get() : HEATER_FULL_VOLTS.getDefault();
        return Math.max(full, heaterMinVolts() * 1.01);
    }

    public static int maxRoomBlocks() {
        return SPEC.isLoaded() ? ROOM_MAX_BLOCKS.get() : ROOM_MAX_BLOCKS.getDefault();
    }

    public static double heaterMaxWatts() {
        return 1000.0 * (SPEC.isLoaded() ? HEATER_MAX_KW.get() : HEATER_MAX_KW.getDefault());
    }

    public static double teslaMinVolts() {
        return SPEC.isLoaded() ? TESLA_MIN_VOLTS.get() : TESLA_MIN_VOLTS.getDefault();
    }

    // never at or below the minimum
    public static double teslaFullVolts() {
        double full = SPEC.isLoaded() ? TESLA_FULL_VOLTS.get() : TESLA_FULL_VOLTS.getDefault();
        return Math.max(full, teslaMinVolts() * 1.01);
    }

    // never below the full voltage
    public static double teslaMaxVolts() {
        double max = SPEC.isLoaded() ? TESLA_MAX_VOLTS.get() : TESLA_MAX_VOLTS.getDefault();
        return Math.max(max, teslaFullVolts());
    }

    public static double teslaMaxWatts() {
        return 1000.0 * (SPEC.isLoaded() ? TESLA_MAX_KW.get() : TESLA_MAX_KW.getDefault());
    }

    public static double teslaStrikeRange() {
        return SPEC.isLoaded() ? TESLA_RANGE.get() : TESLA_RANGE.getDefault();
    }

    public static boolean teslaHurts() {
        return SPEC.isLoaded() ? TESLA_HURTS.get() : TESLA_HURTS.getDefault();
    }

    public static boolean teslaFaradayArmor() {
        return SPEC.isLoaded() ? TESLA_FARADAY.get() : TESLA_FARADAY.getDefault();
    }

    public static double teslaStrikeDamage() {
        return SPEC.isLoaded() ? TESLA_DAMAGE.get() : TESLA_DAMAGE.getDefault();
    }

    public static double plugJerkSpeed() {
        return SPEC.isLoaded() ? PLUG_JERK_SPEED.get() : PLUG_JERK_SPEED.getDefault();
    }

    public static boolean perfLog() {
        return SPEC.isLoaded() && PERF_LOG.get();
    }

    public static boolean cableDebug() {
        return SPEC.isLoaded() ? CABLE_DEBUG.get() : CABLE_DEBUG.getDefault();
    }

    public static double shockDamagePerKilovolt() {
        return SPEC.isLoaded() ? CABLE_SHOCK_DAMAGE_PER_KV.get() : CABLE_SHOCK_DAMAGE_PER_KV.getDefault();
    }

    // electro energetics rates a wire by temperature, its tooltip shows max current as maxTemperature / 30 + 33.33,
    // so this is the temperature that makes the wire hold exactly the configured current
    public static double maxTemperature() {
        return Math.max(1.0, (maxCurrent() - 33.33) * 30.0);
    }
}
