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

        b.comment("Debugging").push("debug");
        CABLE_DEBUG = b
                .comment("Debug view of the wire physics: draws the nodes, what they touch and every curve the wire is drawn from.")
                .define("debugView", false);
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
