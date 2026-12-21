package dev.allotrope.util;

/** Fast O(1) bitmask check for empty equipment slots on {@code EntityEquipment}. */
public interface EntityEquipmentAccess {
    boolean allotrope$hasNoHandOrArmor();
}
