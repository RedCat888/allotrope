package dev.allotrope.render;

/** Identity-first uniform index lookup exposed by {@code FrontendRenderPipelineFastMixin}. */
public interface FastUniformLookup {
    int allotrope$uniformIndex(String name);
}
