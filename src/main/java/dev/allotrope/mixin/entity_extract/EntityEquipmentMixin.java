package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.EntityEquipmentAccess;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tracks a bitmask of potentially non-empty {@link EquipmentSlot}s on {@link EntityEquipment} so checking empty
 * equipment (the common case for almost all passive mobs) is a single bitmask test with zero allocations.
 *
 * <p>Soundness: a {@code 0} bit guarantees the slot holds no non-empty stack (empty stacks are immutable and cannot
 * become non-empty without {@code set}/{@code setAll}). A {@code 1} bit falls back to checking the live stack, so
 * in-place stack depletion (e.g. broken armor or consumed items) remains 100% exact.
 */
@Mixin(EntityEquipment.class)
public abstract class EntityEquipmentMixin implements EntityEquipmentAccess {
    @Unique
    private static final int ALLOTROPE_HAND_ARMOR_MASK =
            (1 << EquipmentSlot.MAINHAND.ordinal())
                    | (1 << EquipmentSlot.OFFHAND.ordinal())
                    | (1 << EquipmentSlot.HEAD.ordinal())
                    | (1 << EquipmentSlot.CHEST.ordinal())
                    | (1 << EquipmentSlot.LEGS.ordinal())
                    | (1 << EquipmentSlot.FEET.ordinal());

    @Shadow @Final private EnumMap<EquipmentSlot, ItemStack> items;

    @Unique private int allotrope$maybeNonEmptyMask;

    @Inject(method = "<init>(Ljava/util/EnumMap;)V", at = @At("TAIL"))
    private void allotrope$initMask(EnumMap<EquipmentSlot, ItemStack> map, CallbackInfo ci) {
        this.allotrope$recomputeMask();
    }

    @Inject(method = "set", at = @At("HEAD"))
    private void allotrope$onSet(EquipmentSlot slot, ItemStack stack, CallbackInfoReturnable<ItemStack> cir) {
        int bit = 1 << slot.ordinal();
        if (stack == null || stack.isEmpty()) {
            this.allotrope$maybeNonEmptyMask &= ~bit;
        } else {
            this.allotrope$maybeNonEmptyMask |= bit;
        }
    }

    @Inject(method = "setAll", at = @At("TAIL"))
    private void allotrope$onSetAll(EntityEquipment other, CallbackInfo ci) {
        this.allotrope$recomputeMask();
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void allotrope$onClear(CallbackInfo ci) {
        this.allotrope$maybeNonEmptyMask = 0;
    }

    @Inject(method = "dropAll", at = @At("TAIL"))
    private void allotrope$onDropAll(LivingEntity entity, CallbackInfo ci) {
        this.allotrope$recomputeMask();
    }

    @Inject(method = "isEmpty", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastIsEmpty(CallbackInfoReturnable<Boolean> cir) {
        if (this.allotrope$maybeNonEmptyMask == 0) {
            cir.setReturnValue(true);
        }
    }

    @Override
    public boolean allotrope$hasNoHandOrArmor() {
        int m = this.allotrope$maybeNonEmptyMask & ALLOTROPE_HAND_ARMOR_MASK;
        if (m == 0) {
            return true;
        }
        return this.allotrope$verifyHandOrArmorEmpty(m);
    }

    @Unique
    private boolean allotrope$verifyHandOrArmorEmpty(int mask) {
        EnumMap<EquipmentSlot, ItemStack> map = this.items;
        if ((mask & (1 << EquipmentSlot.MAINHAND.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.MAINHAND);
            if (s != null && !s.isEmpty()) return false;
        }
        if ((mask & (1 << EquipmentSlot.OFFHAND.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.OFFHAND);
            if (s != null && !s.isEmpty()) return false;
        }
        if ((mask & (1 << EquipmentSlot.HEAD.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.HEAD);
            if (s != null && !s.isEmpty()) return false;
        }
        if ((mask & (1 << EquipmentSlot.CHEST.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.CHEST);
            if (s != null && !s.isEmpty()) return false;
        }
        if ((mask & (1 << EquipmentSlot.LEGS.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.LEGS);
            if (s != null && !s.isEmpty()) return false;
        }
        if ((mask & (1 << EquipmentSlot.FEET.ordinal())) != 0) {
            ItemStack s = map.get(EquipmentSlot.FEET);
            if (s != null && !s.isEmpty()) return false;
        }
        return true;
    }

    @Unique
    private void allotrope$recomputeMask() {
        int mask = 0;
        if (!this.items.isEmpty()) {
            for (Map.Entry<EquipmentSlot, ItemStack> e : this.items.entrySet()) {
                ItemStack s = e.getValue();
                if (s != null && !s.isEmpty()) {
                    mask |= 1 << e.getKey().ordinal();
                }
            }
        }
        this.allotrope$maybeNonEmptyMask = mask;
    }
}
