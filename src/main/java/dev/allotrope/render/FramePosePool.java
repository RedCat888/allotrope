package dev.allotrope.render;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * Frame-scoped arena pool for {@link PoseStack.Pose} and {@link Matrix4f} snapshots created during
 * {@link net.minecraft.client.renderer.SubmitNodeCollection} submission.
 *
 * <p>Owned by a {@link net.minecraft.client.renderer.SubmitNodeStorage} instance and reset in
 * {@code FeatureRenderDispatcher.PreparedFrame.close()} once all submitted features for that frame have finished
 * executing. Beyond {@link #MAX_POOLED} entries per frame, falls back to normal allocation so pathological scenes
 * cannot pin unbounded heap.
 */
public final class FramePosePool {
    private static final int MAX_POOLED = 65536;

    private PoseStack.Pose[] poses = new PoseStack.Pose[256];
    private int poseCreated;
    private int poseCursor;

    private Matrix4f[] matrices = new Matrix4f[128];
    private int matrixCreated;
    private int matrixCursor;

    public PoseStack.Pose copyPose(PoseStack.Pose src) {
        int idx = this.poseCursor;
        if (idx >= MAX_POOLED) {
            return src.copy();
        }
        this.poseCursor = idx + 1;
        PoseStack.Pose[] arr = this.poses;
        if (idx >= arr.length) {
            int nextLen = Math.min(MAX_POOLED, arr.length << 1);
            arr = java.util.Arrays.copyOf(arr, nextLen);
            this.poses = arr;
        }
        PoseStack.Pose p;
        if (idx < this.poseCreated) {
            p = arr[idx];
        } else {
            p = new PoseStack.Pose();
            arr[idx] = p;
            this.poseCreated = idx + 1;
        }
        p.set(src);
        return p;
    }

    public Matrix4f copyMatrix4f(Matrix4fc src) {
        int idx = this.matrixCursor;
        if (idx >= MAX_POOLED) {
            return new Matrix4f(src);
        }
        this.matrixCursor = idx + 1;
        Matrix4f[] arr = this.matrices;
        if (idx >= arr.length) {
            int nextLen = Math.min(MAX_POOLED, arr.length << 1);
            arr = java.util.Arrays.copyOf(arr, nextLen);
            this.matrices = arr;
        }
        Matrix4f m;
        if (idx < this.matrixCreated) {
            m = arr[idx];
        } else {
            m = new Matrix4f();
            arr[idx] = m;
            this.matrixCreated = idx + 1;
        }
        m.set(src);
        return m;
    }

    public void reset() {
        this.poseCursor = 0;
        this.matrixCursor = 0;
    }

    public interface StoragePoolHolder {
        FramePosePool allotrope$posePool();
    }

    public interface CollectionPoolHolder {
        void allotrope$setPosePool(FramePosePool pool);
    }
}
