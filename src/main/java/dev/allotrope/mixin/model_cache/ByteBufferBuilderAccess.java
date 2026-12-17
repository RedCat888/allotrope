package dev.allotrope.mixin.model_cache;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ByteBufferBuilder.class)
public interface ByteBufferBuilderAccess {
    @Accessor("pointer") long allotrope$pointer();
    @Accessor("writeOffset") long allotrope$writeOffset();
    @Accessor("writeOffset") void allotrope$setWriteOffset(long writeOffset);
}
