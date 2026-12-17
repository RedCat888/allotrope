package dev.allotrope.mixin.model_iter;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stores the 9 initial-pose floats inline on {@link ModelPart} so {@link #resetPose()} avoids chasing
 * the separate {@link PartPose} record object on every part of every visible entity every frame.
 */
@Mixin(ModelPart.class)
public abstract class ModelPartResetMixin {
    @Shadow public float x;
    @Shadow public float y;
    @Shadow public float z;
    @Shadow public float xRot;
    @Shadow public float yRot;
    @Shadow public float zRot;
    @Shadow public float xScale;
    @Shadow public float yScale;
    @Shadow public float zScale;

    @Unique private float allotrope$ix;
    @Unique private float allotrope$iy;
    @Unique private float allotrope$iz;
    @Unique private float allotrope$ixr;
    @Unique private float allotrope$iyr;
    @Unique private float allotrope$izr;
    @Unique private float allotrope$ixs = 1.0F;
    @Unique private float allotrope$iys = 1.0F;
    @Unique private float allotrope$izs = 1.0F;

    @Inject(method = "setInitialPose", at = @At("TAIL"))
    private void allotrope$cacheInitialPose(PartPose pose, CallbackInfo ci) {
        this.allotrope$ix = pose.x();
        this.allotrope$iy = pose.y();
        this.allotrope$iz = pose.z();
        this.allotrope$ixr = pose.xRot();
        this.allotrope$iyr = pose.yRot();
        this.allotrope$izr = pose.zRot();
        this.allotrope$ixs = pose.xScale();
        this.allotrope$iys = pose.yScale();
        this.allotrope$izs = pose.zScale();
    }

    /**
     * @author allotrope
     * @reason copy inline initial-pose floats without chasing PartPose
     */
    @Overwrite
    public void resetPose() {
        this.x = this.allotrope$ix;
        this.y = this.allotrope$iy;
        this.z = this.allotrope$iz;
        this.xRot = this.allotrope$ixr;
        this.yRot = this.allotrope$iyr;
        this.zRot = this.allotrope$izr;
        this.xScale = this.allotrope$ixs;
        this.yScale = this.allotrope$iys;
        this.zScale = this.allotrope$izs;
    }
}
