package dev.allotrope.mixin.model_cache;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BufferBuilder.class)
public interface BufferBuilderAccess {
    @Accessor("buffer") ByteBufferBuilder allotrope$buffer();
    @Accessor("vertices") int allotrope$vertices();
    @Accessor("vertices") void allotrope$setVertices(int v);
    @Accessor("vertexPointer") void allotrope$setVertexPointer(long p);
    @Accessor("elementsToFill") int allotrope$elementsToFill();
    @Accessor("elementsToFill") void allotrope$setElementsToFill(int e);
    @Accessor("vertexSize") int allotrope$vertexSize();
    @Accessor("format") VertexFormat allotrope$format();
    @Accessor("building") boolean allotrope$building();
}
