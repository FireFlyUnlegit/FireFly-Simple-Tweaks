package dev.firefly.simpletweaks.mixin.accessors;

import net.minecraft.entity.ai.goal.GoalSelector;
import net.minecraft.entity.mob.MobEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the protected target selector so {@code MobHate} can install its hate target goal. */
@Mixin(MobEntity.class)
public interface MobEntityAccessor {

    @Accessor("targetSelector")
    GoalSelector getModTargetSelector();
}
