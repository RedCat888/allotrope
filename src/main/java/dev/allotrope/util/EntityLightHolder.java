package dev.allotrope.util;

/** Per-entity intra-tick packed light cache accessor. */
public interface EntityLightHolder {
    long allotrope$lightTick();
    int allotrope$lightEpoch();
    long allotrope$lightPos();
    boolean allotrope$lightFire();
    int allotrope$lightValue();
    void allotrope$setLightCache(long tick, int epoch, long pos, boolean fire, int value);
}
