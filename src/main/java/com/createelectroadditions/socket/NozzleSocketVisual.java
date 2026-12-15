package com.createelectroadditions.socket;

import com.createelectroadditions.client.ModPartialModels;
import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.visual.DynamicVisual;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.lib.instance.InstanceTypes;
import dev.engine_room.flywheel.lib.instance.TransformedInstance;
import dev.engine_room.flywheel.lib.model.Models;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import dev.engine_room.flywheel.lib.visual.AbstractBlockEntityVisual;
import dev.engine_room.flywheel.lib.visual.SimpleDynamicVisual;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

// the socket as flywheel instances: base and collar are placed once and only sent to the gpu again when the socket
// changes, the lid only while it swings
public class NozzleSocketVisual extends AbstractBlockEntityVisual<NozzleSocketBlockEntity> implements SimpleDynamicVisual {

    private final List<TransformedInstance> statics = new ArrayList<>();
    private final List<TransformedInstance> lids = new ArrayList<>();
    private BlockState builtState;
    @Nullable
    private DyeColor builtAccent;
    private float lidAngle = Float.NaN;
    private boolean leaning;

    public NozzleSocketVisual(VisualizationContext ctx, NozzleSocketBlockEntity be, float partialTick) {
        super(ctx, be, partialTick);
        be.visualized = true;
        build(partialTick);
    }

    private void build(float partialTick) {
        clear();
        builtState = blockEntity.getBlockState();
        builtAccent = blockEntity.accent;
        SocketLook.Parts parts = SocketLook.parts(builtState);
        leaning = parts.leaning();
        int tint = SocketLook.tint(blockEntity);
        for (int layer = 0; layer < (tint == -1 ? 1 : 2); layer++) {
            boolean accent = layer == 1;
            TransformedInstance base = instance(parts.base(), accent, tint);
            SocketLook.base(base.translate(visualPos.getX(), visualPos.getY(), visualPos.getZ()), builtState);
            statics.add(base);
            TransformedInstance collar = instance(parts.collar(), accent, tint);
            SocketLook.collar(collar.translate(visualPos.getX(), visualPos.getY(), visualPos.getZ()), builtState, leaning);
            statics.add(collar);
            lids.add(instance(parts.lid(), accent, tint));
        }
        lidAngle = Float.NaN;
        swingLid(partialTick);
        relight();
    }

    private TransformedInstance instance(PartialModel model, boolean accent, int tint) {
        TransformedInstance instance = instancerProvider()
                .instancer(InstanceTypes.TRANSFORMED, Models.partial(accent ? ModPartialModels.accentOf(model) : model))
                .createInstance();
        instance.setIdentityTransform();
        if (accent) {
            instance.colorArgb(tint);
        }
        return instance;
    }

    @Override
    public void beginFrame(DynamicVisual.Context ctx) {
        if (blockEntity.getBlockState() != builtState || blockEntity.accent != builtAccent) {
            build(ctx.partialTick());
            return;
        }
        swingLid(ctx.partialTick());
    }

    private void swingLid(float partialTick) {
        float angle = SocketLook.lidAngle(blockEntity, partialTick);
        if (angle == lidAngle) {
            return;
        }
        lidAngle = angle;
        for (TransformedInstance lid : lids) {
            lid.setIdentityTransform().translate(visualPos.getX(), visualPos.getY(), visualPos.getZ());
            SocketLook.lid(lid, builtState, leaning, angle);
            lid.setChanged();
        }
    }

    private void relight() {
        relight(pos, statics.toArray(new TransformedInstance[0]));
        relight(pos, lids.toArray(new TransformedInstance[0]));
    }

    @Override
    public void updateLight(float partialTick) {
        relight();
    }

    @Override
    public void collectCrumblingInstances(Consumer<Instance> consumer) {
        statics.forEach(consumer);
        lids.forEach(consumer);
    }

    private void clear() {
        statics.forEach(Instance::delete);
        lids.forEach(Instance::delete);
        statics.clear();
        lids.clear();
    }

    @Override
    protected void _delete() {
        blockEntity.visualized = false;
        clear();
    }
}
