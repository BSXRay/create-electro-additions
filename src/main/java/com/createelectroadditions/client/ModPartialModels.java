package com.createelectroadditions.client;

import com.createelectroadditions.CreateElectroAdditions;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;

public final class ModPartialModels {
    private ModPartialModels() {}

    // each socket part's red (on the hose connector blue) parts alone, drawn over the part in the dye colour once the
    // socket is dyed
    private static final java.util.Map<PartialModel, PartialModel> ACCENTS = new java.util.HashMap<>();

    public static final PartialModel HOSE_NOZZLE_HANDLEBAR_LEFT = of("block/hose/nozzle_handlebar_left");
    public static final PartialModel HOSE_NOZZLE_HANDLEBAR_RIGHT = of("block/hose/nozzle_handlebar_right");
    public static final PartialModel FLUID_NOZZLE_HANDLEBAR_LEFT = of("block/hose/fluid_nozzle_handlebar_left");
    public static final PartialModel FLUID_NOZZLE_HANDLEBAR_RIGHT = of("block/hose/fluid_nozzle_handlebar_right");
    public static final PartialModel LOCKING_NOZZLE_RING = of("block/hose/locking_nozzle_ring");
    // the power strip's four switch handles, on and off: main, then the outputs
    public static final PartialModel[] STRIP_SWITCH_ON = {of("block/hatch/industrial/power_strip_switch_main_on"),
            of("block/hatch/industrial/power_strip_switch_out1_on"), of("block/hatch/industrial/power_strip_switch_out2_on"),
            of("block/hatch/industrial/power_strip_switch_out3_on")};
    public static final PartialModel[] STRIP_SWITCH_OFF = {of("block/hatch/industrial/power_strip_switch_main_off"),
            of("block/hatch/industrial/power_strip_switch_out1_off"), of("block/hatch/industrial/power_strip_switch_out2_off"),
            of("block/hatch/industrial/power_strip_switch_out3_off")};
    // the paper name tag clipped round a wire, from the computercraft electro energetics addon
    public static final PartialModel CABLE_NAME_TAG = of("block/cable/name_tag");
    // the electric heater's glowing rods for each place in its row, and the thermostat's hands and knob
    public static final PartialModel[] HEATER_GLOW = {of("block/electric_heater/single_glow"), of("block/electric_heater/first_glow"),
            of("block/electric_heater/middle_glow"), of("block/electric_heater/last_glow")};
    public static final PartialModel THERMOSTAT_ACTUAL = of("block/thermostat/actual_gauge");
    public static final PartialModel THERMOSTAT_TARGET = of("block/thermostat/target_gauge");
    public static final PartialModel THERMOSTAT_KNOB = of("block/thermostat/knob");

    public static final PartialModel SOCKET_BASE = socket("block/hatch/industrial/base");
    public static final PartialModel SOCKET_BASE_POWERED = socket("block/hatch/industrial/base_powered");
    public static final PartialModel SOCKET_BASE_THREE_PHASE = socket("block/hatch/industrial/base_three_phase");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_POWERED = socket("block/hatch/industrial/base_three_phase_powered");
    public static final PartialModel SOCKET_BASE_DATA = socket("block/hatch/industrial/base_data");
    public static final PartialModel SOCKET_BASE_DATA_POWERED = socket("block/hatch/industrial/base_data_powered");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_DATA = socket("block/hatch/industrial/base_three_phase_data");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_DATA_POWERED = socket("block/hatch/industrial/base_three_phase_data_powered");
    public static final PartialModel SOCKET_COLLAR = socket("block/hatch/industrial/collar");
    public static final PartialModel SOCKET_COLLAR_POWERED = socket("block/hatch/industrial/collar_powered");
    public static final PartialModel SOCKET_LID = socket("block/hatch/industrial/lid");
    public static final PartialModel SOCKET_BASE_FLUID = socket("block/hatch/industrial/base_fluid");
    public static final PartialModel SOCKET_BASE_FLUID_POWERED = socket("block/hatch/industrial/base_fluid_powered");
    public static final PartialModel SOCKET_COLLAR_FLUID = socket("block/hatch/industrial/collar_fluid");
    public static final PartialModel SOCKET_COLLAR_FLUID_POWERED = socket("block/hatch/industrial/collar_fluid_powered");
    public static final PartialModel SOCKET_LID_FLUID = socket("block/hatch/industrial/lid_fluid");

    private static PartialModel socket(String path) {
        PartialModel part = of(path);
        ACCENTS.put(part, of(path + "_accent"));
        return part;
    }

    public static PartialModel accentOf(PartialModel part) {
        return ACCENTS.get(part);
    }

    private static PartialModel of(String path) {
        return PartialModel.of(CreateElectroAdditions.id(path));
    }

    // partial models must exist before model baking, so the client loads this class early
    public static void init() {
    }
}
