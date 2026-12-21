package dev.allotrope.mixin.cube_instances;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.Allotrope;
import dev.allotrope.render.instances.CubeBatch;
import dev.allotrope.render.instances.CubeModel;
import dev.allotrope.render.instances.CubePipeline;
import dev.allotrope.render.instances.DeferredPrecomputedToken;
import dev.allotrope.render.instances.ParallelCubeBatch;
import dev.allotrope.render.instances.ParallelEntityPipeline;
import dev.allotrope.render.instances.PrecomputedBatchToken;
import dev.allotrope.render.instances.PrecomputedModelToken;
import dev.allotrope.render.instances.RejectStats;
import java.util.List;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelFeatureRenderer.class)
public abstract class ModelFeatureRendererMixin extends RenderTypeFeatureRenderer<ModelFeatureRenderer.Submit<?>> {
    @Shadow @Final private PoseStack poseStack;
    @Shadow private <S> void prepareModel(ModelFeatureRenderer.Submit<S> submit) {
        throw new AssertionError();
    }
    @Unique private CubeBatch allotrope$batch;
    @Unique private int allotrope$groups;

    @Inject(method = "buildGroup", at = @At("HEAD"), cancellable = true)
    private void allotrope$parallelBuildGroup(FeatureFrameContext context, List<ModelFeatureRenderer.Submit<?>> submits, CallbackInfo ci) {
        if (ParallelCubeBatch.prepareGroup(currentGroup, submits, this::prepareModel)) {
            allotrope$batch = null;
            if (CubeModel.STATS && ++allotrope$groups % 500 == 0) {
                Allotrope.LOG.info("[cube_instances] models={} boxes={} draws={}", CubeModel.models, CubeModel.boxes, CubeModel.draws);
                Allotrope.LOG.info("[cube_instances] rejects {}", RejectStats.summary());
            }
            ci.cancel();
        }
    }

    @Inject(method = "prepareModel", at = @At("HEAD"), cancellable = true)
    private <S> void allotrope$instance(ModelFeatureRenderer.Submit<S> submit, CallbackInfo ci) {
        CubeBatch previous = allotrope$batch;
        allotrope$batch = null;
        Object state = submit.state();
        if (state instanceof DeferredPrecomputedToken dtok) {
            if (CubeModel.enabled && currentGroup.canReorder) {
                ParallelEntityPipeline.joinAndFlushDeferred(currentGroup, dtok.order);
            } else {
                ParallelEntityPipeline.cancelDeferred();
            }
            ci.cancel();
            return;
        }
        if (state instanceof PrecomputedBatchToken batchTok) {
            if (CubeModel.enabled && currentGroup.canReorder && batchTok.totalBoxes > 0) {
                RenderType type = submit.renderType();
                CubeBatch b = previous != null && previous.sameType(type) ? previous : null;
                int spanCount = batchTok.spanCount;
                long[] ptrs = batchTok.ptrs;
                int[] boxes = batchTok.boxes;
                if (b != null && b.remainingBoxes() >= batchTok.totalBoxes) {
                    b.appendSpans(ptrs, boxes, 0, spanCount, batchTok.totalBoxes);
                } else if (batchTok.totalBoxes <= CubeBatch.MAX_BOXES) {
                    b = new CubeBatch(currentGroup, type, batchTok.pipeline);
                    b.appendSpans(ptrs, boxes, 0, spanCount, batchTok.totalBoxes);
                } else {
                    // Split cleanly at span boundaries to stay within MAX_BOXES per draw
                    int idx = 0;
                    while (idx < spanCount) {
                        if (b == null || b.remainingBoxes() < boxes[idx]) {
                            b = new CubeBatch(currentGroup, type, batchTok.pipeline);
                        }
                        int cap = b.remainingBoxes();
                        int runStart = idx;
                        int runBoxes = 0;
                        while (idx < spanCount && runBoxes + boxes[idx] <= cap) {
                            runBoxes += boxes[idx];
                            idx++;
                        }
                        b.appendSpans(ptrs, boxes, runStart, idx - runStart, runBoxes);
                    }
                }
                allotrope$batch = b;
            }
            ci.cancel();
            return;
        }
        if (state instanceof PrecomputedModelToken tok) {
            if (CubeModel.enabled && currentGroup.canReorder && tok.boxes > 0) {
                RenderType type = submit.renderType();
                allotrope$batch = previous != null && previous.acceptsBoxes(type, tok.boxes)
                        ? previous : new CubeBatch(currentGroup, type, tok.pipeline);
                allotrope$batch.appendPrecomputed(tok.ptr, tok.boxes);
            }
            ci.cancel();
            return;
        }
        if (!CubeModel.enabled || !currentGroup.canReorder || !(submit.state() instanceof LivingEntityRenderState)
                || submit.uvMapping() != null || submit.sheetedDecalPose() != null) {
            if (CubeModel.STATS) {
                if (!CubeModel.enabled) RejectStats.disabled++;
                else if (!currentGroup.canReorder) RejectStats.ordered++;
                else if (!(submit.state() instanceof LivingEntityRenderState)) RejectStats.notLiving++;
                else RejectStats.uvOrDecal++;
            }
            return;
        }
        RenderType type = submit.renderType();
        CubePipeline pipeline = CubePipeline.forPipeline(type.nonOitPipeline);
        if (pipeline == null || type.sortOnUpload()) {
            if (CubeModel.STATS) {
                if (pipeline == null) {
                    RejectStats.pipeline++;
                    RejectStats.PIPELINES.merge(String.valueOf(type.nonOitPipeline == null ? null : type.nonOitPipeline.getLocation()), 1L, Long::sum);
                } else RejectStats.sorted++;
            }
            return;
        }
        CubeModel model = ((CubeModel.Holder) submit.model()).allotrope$boxes();
        if (model == CubeModel.UNSUPPORTED) {
            if (CubeModel.STATS) {
                RejectStats.unsupported++;
                RejectStats.MODELS.merge(submit.model().getClass().getSimpleName(), 1L, Long::sum);
            }
            return;
        }

        allotrope$batch = previous != null && previous.accepts(type, model)
                ? previous : new CubeBatch(currentGroup, type, pipeline);
        poseStack.last().set(submit.pose());
        submit.model().setupAnim(submit.state());
        allotrope$batch.emit(submit.model(), model, poseStack, submit.tintedColor(), submit.overlayCoords(), submit.lightCoords());
        ci.cancel();
    }

    @Inject(method = "buildGroup", at = @At("RETURN"))
    private void allotrope$finish(FeatureFrameContext context, List<ModelFeatureRenderer.Submit<?>> submits, CallbackInfo ci) {
        allotrope$batch = null;
        if (CubeModel.STATS && ++allotrope$groups % 500 == 0) {
            Allotrope.LOG.info("[cube_instances] models={} boxes={} draws={}", CubeModel.models, CubeModel.boxes, CubeModel.draws);
            Allotrope.LOG.info("[cube_instances] rejects {}", RejectStats.summary());
        }
    }
}
