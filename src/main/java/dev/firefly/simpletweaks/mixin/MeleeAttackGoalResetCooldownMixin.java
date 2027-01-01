package dev.firefly.simpletweaks.mixin;

import dev.firefly.simpletweaks.util.mobs.MobAffixCombat;
import net.minecraft.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.entity.mob.PathAwareEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** FRENZIED shortens the vanilla 20-tick melee cooldown; vanilla ignores attack speed for this goal. */
@Mixin(MeleeAttackGoal.class)
public abstract class MeleeAttackGoalResetCooldownMixin {

    @Shadow
    @Final
    protected PathAwareEntity mob;

    @Shadow
    private int cooldown;

    @Inject(method = "resetCooldown", at = @At("TAIL"))
    private void simpletweaks$shortenCooldown(CallbackInfo ci) {
        this.cooldown = MobAffixCombat.INSTANCE.meleeCooldownTicks(this.mob, this.cooldown);
    }
}
