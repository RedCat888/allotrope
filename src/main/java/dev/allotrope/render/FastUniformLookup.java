package dev.allotrope.render;

/** O(1) 64-slot bitmask uniform metadata exposed by {@code FrontendRenderPipelineFastMixin}. */
public interface FastUniformLookup {
    int allotrope$uniformIndex(String name);
    byte[] allotrope$slotToIdx();
    long allotrope$slotMask();
}
