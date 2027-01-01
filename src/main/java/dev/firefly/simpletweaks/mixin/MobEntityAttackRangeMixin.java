package dev.firefly.simpletweaks.mixin;

import dev.firefly.simpletweaks.util.mobs.MobAffixCombat;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.Box;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** REACH expands the melee attack box, never beyond 3.0 blocks from the mob's centre. */
@Mixin(MobEntity.class)
public abstract class MobEntityAttackRangeMixin {

    @Shadow
    protected abstract Box getAttackBox();

    @Inject(method = "isInAttackRange", at = @At("HEAD"), cancellable = true)
    private void simpletweaks$extendReach(LivingEntity target, CallbackInfoReturnable<Boolean> cir) {
        MobEntity self = (MobEntity) (Object) this;
        double bonus = MobAffixCombat.INSTANCE.reachBonus(self);
        if (bonus <= 0.0) return;
        if (!MobAffixCombat.INSTANCE.withinMaxReach(self, target)) return;
        if (this.getAttackBox().expand(bonus, 0.0, bonus).intersects(target.getBoundingBox())) {
            cir.setReturnValue(true);
        }
    }
}
