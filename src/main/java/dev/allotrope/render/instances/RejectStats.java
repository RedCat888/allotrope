package dev.allotrope.render.instances;

import java.util.HashMap;
import java.util.Map;

/** Stats-only counters for why a model submit stayed on the standard path. Written only when CubeModel.STATS. */
public final class RejectStats {
    public static long disabled, ordered, notLiving, uvOrDecal, pipeline, sorted, unsupported;
    public static final Map<String, Long> PIPELINES = new HashMap<>();
    public static final Map<String, Long> MODELS = new HashMap<>();

    private RejectStats() {
    }

    public static String summary() {
        return "disabled=" + disabled + " ordered=" + ordered + " notLiving=" + notLiving + " uvOrDecal=" + uvOrDecal
                + " pipeline=" + pipeline + " sorted=" + sorted + " unsupported=" + unsupported
                + " pipelines=" + PIPELINES + " unsupportedModels=" + MODELS;
    }
}
