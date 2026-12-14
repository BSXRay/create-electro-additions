package com.createelectroadditions.client;

import com.createelectroadditions.CreateElectroAdditions;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;

public final class ModPartialModels {
    private ModPartialModels() {}

    public static final PartialModel HOSE_NOZZLE_HANDLEBAR_LEFT = of("block/hose/nozzle_handlebar_left");
    public static final PartialModel HOSE_NOZZLE_HANDLEBAR_RIGHT = of("block/hose/nozzle_handlebar_right");

    public static final PartialModel SOCKET_BASE = of("block/hatch/industrial/base");
    public static final PartialModel SOCKET_BASE_POWERED = of("block/hatch/industrial/base_powered");
    public static final PartialModel SOCKET_BASE_THREE_PHASE = of("block/hatch/industrial/base_three_phase");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_POWERED = of("block/hatch/industrial/base_three_phase_powered");
    public static final PartialModel SOCKET_BASE_DATA = of("block/hatch/industrial/base_data");
    public static final PartialModel SOCKET_BASE_DATA_POWERED = of("block/hatch/industrial/base_data_powered");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_DATA = of("block/hatch/industrial/base_three_phase_data");
    public static final PartialModel SOCKET_BASE_THREE_PHASE_DATA_POWERED = of("block/hatch/industrial/base_three_phase_data_powered");
    public static final PartialModel SOCKET_COLLAR = of("block/hatch/industrial/collar");
    public static final PartialModel SOCKET_COLLAR_POWERED = of("block/hatch/industrial/collar_powered");
    public static final PartialModel SOCKET_LID = of("block/hatch/industrial/lid");

    private static PartialModel of(String path) {
        return PartialModel.of(CreateElectroAdditions.id(path));
    }

    // partial models must exist before model baking, so the client loads this class early
    public static void init() {
    }
}
