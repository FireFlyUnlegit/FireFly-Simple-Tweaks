package dev.firefly.simpletweaks.util.mobs

import net.minecraft.entity.LivingEntity
import net.minecraft.entity.mob.MobEntity
import kotlin.math.roundToInt

/** Tunables for the affixes that change attack timing / reach instead of attributes. */
object MobAffixCombat {

    const val MAX_MELEE_REACH = 3.0
    const val REACH_PER_TIER = 0.32
    const val MIN_MELEE_COOLDOWN = 4
    const val FRENZIED_COOLDOWN_PER_TIER = 0.08f

    fun meleeCooldownTicks(mob: MobEntity, baseTicks: Int): Int {
        val tier = MobAffixes.tierOf(mob, MobAffix.FRENZIED)
        if (tier <= 0) return baseTicks
        val factor = 1f - FRENZIED_COOLDOWN_PER_TIER * tier
        return (baseTicks * factor).roundToInt().coerceAtLeast(MIN_MELEE_COOLDOWN)
    }

    fun reachBonus(mob: MobEntity): Double {
        val tier = MobAffixes.tierOf(mob, MobAffix.REACH)
        return if (tier <= 0) 0.0 else REACH_PER_TIER * tier
    }

    fun withinMaxReach(mob: MobEntity, target: LivingEntity): Boolean =
        mob.squaredDistanceTo(target) <= MAX_MELEE_REACH * MAX_MELEE_REACH
}
