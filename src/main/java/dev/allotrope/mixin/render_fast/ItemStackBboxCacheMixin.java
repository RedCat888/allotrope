package dev.allotrope.mixin.render_fast;

import dev.allotrope.util.LayerRenderStateAccess;
import java.util.function.Supplier;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lock-free 256-slot direct-mapped cache for single-layer {@link ItemStackRenderState#getModelBoundingBox()} keyed
 * by {@code (extents Supplier identity, ItemTransform identity, leftHand)}. Eliminates per-frame {@code AABB.Builder},
 * {@code Vector3f}, {@code PoseStack.Pose}, and vertex loop overhead for dropped items, item frames, and HUD items.
 */
@Mixin(ItemStackRenderState.class)
public abstract class ItemStackBboxCacheMixin {
    @Unique private static final int ALLOTROPE_BBOX_MASK = 255;
    @Unique private static final AllotropeBboxEntry[] ALLOTROPE_BBOX_CACHE = new AllotropeBboxEntry[ALLOTROPE_BBOX_MASK + 1];

    @Unique
    private record AllotropeBboxEntry(
            Supplier<Vector3fc[]> extents,
            ItemTransform transform,
            boolean leftHand,
            AABB aabb
    ) {}

    @Shadow ItemDisplayContext displayContext;
    @Shadow private int activeLayerCount;
    @Shadow private @Nullable AABB cachedModelBoundingBox;
    @Shadow private ItemStackRenderState.LayerRenderState[] layers;

    @Inject(method = "getModelBoundingBox", at = @At("HEAD"), cancellable = true)
    private void allotrope$cachedBboxHead(CallbackInfoReturnable<AABB> cir) {
        if (this.cachedModelBoundingBox != null || this.activeLayerCount != 1) {
            return;
        }
        ItemStackRenderState.LayerRenderState layer = this.layers[0];
        if (!(layer instanceof LayerRenderStateAccess acc) || acc.allotrope$hasLocalTransform()) {
            return;
        }
        Supplier<Vector3fc[]> ext = acc.allotrope$extents();
        ItemTransform tr = acc.allotrope$itemTransform();
        if (ext == null || tr == null) {
            return;
        }
        boolean left = this.displayContext.leftHand();
        int slot = allotrope$bboxSlot(ext, tr, left);
        AllotropeBboxEntry hit = ALLOTROPE_BBOX_CACHE[slot];
        if (hit != null && hit.extents == ext && hit.transform == tr && hit.leftHand == left) {
            this.cachedModelBoundingBox = hit.aabb;
            cir.setReturnValue(hit.aabb);
        }
    }

    @Inject(method = "getModelBoundingBox", at = @At("RETURN"))
    private void allotrope$cachedBboxStore(CallbackInfoReturnable<AABB> cir) {
        if (this.activeLayerCount != 1) {
            return;
        }
        AABB computed = cir.getReturnValue();
        if (computed == null) {
            return;
        }
        ItemStackRenderState.LayerRenderState layer = this.layers[0];
        if (!(layer instanceof LayerRenderStateAccess acc) || acc.allotrope$hasLocalTransform()) {
            return;
        }
        Supplier<Vector3fc[]> ext = acc.allotrope$extents();
        ItemTransform tr = acc.allotrope$itemTransform();
        if (ext == null || tr == null) {
            return;
        }
        boolean left = this.displayContext.leftHand();
        int slot = allotrope$bboxSlot(ext, tr, left);
        AllotropeBboxEntry cur = ALLOTROPE_BBOX_CACHE[slot];
        if (cur == null || cur.extents != ext || cur.transform != tr || cur.leftHand != left) {
            ALLOTROPE_BBOX_CACHE[slot] = new AllotropeBboxEntry(ext, tr, left, computed);
        }
    }

    @Unique
    private static int allotrope$bboxSlot(Supplier<Vector3fc[]> ext, ItemTransform tr, boolean left) {
        int h = System.identityHashCode(ext) * 31 + System.identityHashCode(tr);
        if (left) h ^= 0x9E3779B9;
        h ^= (h >>> 16);
        return h & ALLOTROPE_BBOX_MASK;
    }
}
