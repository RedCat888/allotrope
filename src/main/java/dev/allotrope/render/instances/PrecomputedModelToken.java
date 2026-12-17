package dev.allotrope.render.instances;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;

/**
 * Pooled token passed as the state of a {@code ModelFeatureRenderer.Submit} when a worker in
 * {@link ParallelEntityPipeline} has already animated the model and emitted its 112-byte cuboid instances
 * into the worker's native buffer.
 */
public final class PrecomputedModelToken {
    public long ptr;
    public int boxes;
    public CubePipeline pipeline;
    // Fallback metadata in case the target group is non-reorderable
    public Model<?> fallbackModel;
    public Object fallbackState;
    public PoseStack.Pose fallbackPose;
    public int fallbackLight;
    public int fallbackOverlay;
    public int fallbackTint;

    public void set(long ptr, int boxes, CubePipeline pipeline,
                    Model<?> fallbackModel, Object fallbackState, PoseStack.Pose fallbackPose,
                    int fallbackLight, int fallbackOverlay, int fallbackTint) {
        this.ptr = ptr;
        this.boxes = boxes;
        this.pipeline = pipeline;
        this.fallbackModel = fallbackModel;
        this.fallbackState = fallbackState;
        this.fallbackPose = fallbackPose;
        this.fallbackLight = fallbackLight;
        this.fallbackOverlay = fallbackOverlay;
        this.fallbackTint = fallbackTint;
    }

    public void clear() {
        this.ptr = 0;
        this.boxes = 0;
        this.pipeline = null;
        this.fallbackModel = null;
        this.fallbackState = null;
        this.fallbackPose = null;
    }
}
