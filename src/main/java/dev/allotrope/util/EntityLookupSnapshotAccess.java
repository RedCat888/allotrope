package dev.allotrope.util;

/** Cached flat array snapshot of {@code EntityLookup} values, invalidated only on entity add/remove. */
public interface EntityLookupSnapshotAccess {
    Object[] allotrope$snapshot();
    int allotrope$snapshotSize();
}
