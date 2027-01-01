package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.WorldSide
import dev.firefly.simpletweaks.compat.event.LivingEvent
import dev.firefly.simpletweaks.compat.event.LivingHurtEvent
import dev.firefly.simpletweaks.compat.event.SubscribeEvent
import dev.firefly.simpletweaks.core.Listenable
import dev.firefly.simpletweaks.util.elements.ElementType
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.effect.StatusEffectInstance
import net.minecraft.entity.effect.StatusEffects
import net.minecraft.entity.mob.MobEntity

/**
 * Behaviour half of the affixes that are not attribute modifiers. Every value is tier-scaled;
 * THORNS keeps the reentrancy guard against two thorns mobs reflecting forever.
 */
object MobAffixListener : Listenable {

    private val reflecting = ThreadLocal.withInitial { false }

    @SubscribeEvent
    fun onLivingHurt(e: LivingHurtEvent) {
        if (e.isCanceled) return
        val victim = e.entityLiving
        val element = ElementType.of(e.source)
        if (victim is MobEntity && element != null) {
            MobElements.recordAdaptiveHit(victim, element)
        }
        val attacker = e.source.attacker as? LivingEntity ?: return
        if (attacker === victim) return

        if (attacker is MobEntity) {
            if (attacker.health < attacker.maxHealth) {
                val vampiric = MobAffixes.vampiricHeal(attacker)
                if (vampiric > 0f) attacker.heal(e.amount * vampiric)
            }
            val venomTier = MobAffixes.tierOf(attacker, MobAffix.VENOMOUS)
            if (venomTier > 0) {
                victim.addStatusEffect(
                    StatusEffectInstance(
                        StatusEffects.POISON,
                        MobAffixes.venomTicks(venomTier),
                        MobAffixes.venomAmplifier(venomTier),
                    ),
                    attacker,
                )
            }
            val blazingTier = MobAffixes.tierOf(attacker, MobAffix.BLAZING)
            if (blazingTier > 0) victim.setOnFireFor(MobAffixes.burningSeconds(blazingTier))
            val corrosiveTier = MobAffixes.tierOf(attacker, MobAffix.CORROSIVE)
            if (corrosiveTier > 0) {
                victim.addStatusEffect(
                    StatusEffectInstance(
                        StatusEffects.WEAKNESS,
                        MobAffixes.corrosiveTicks(corrosiveTier),
                        MobAffixes.corrosiveAmplifier(corrosiveTier),
                    ),
                    attacker,
                )
            }
            val chillingTier = MobAffixes.tierOf(attacker, MobAffix.CHILLING)
            if (chillingTier > 0) {
                victim.addStatusEffect(
                    StatusEffectInstance(
                        StatusEffects.SLOWNESS,
                        MobAffixes.chillingTicks(chillingTier),
                        MobAffixes.chillingAmplifier(chillingTier),
                    ),
                    attacker,
                )
            }
            val blindingTier = MobAffixes.tierOf(attacker, MobAffix.BLINDING)
            if (blindingTier > 0 && attacker.random.nextFloat() < MobAffixes.blindingChance(blindingTier)) {
                victim.addStatusEffect(
                    StatusEffectInstance(StatusEffects.BLINDNESS, MobAffixes.blindingTicks(blindingTier)),
                    attacker,
                )
            }
            val berserkTier = MobAffixes.tierOf(attacker, MobAffix.BERSERK)
            if (berserkTier > 0 && attacker.maxHealth > 0f) {
                e.amount *= 1f + MobAffixes.berserkBonus(berserkTier, attacker.health / attacker.maxHealth)
            }
            val executionerTier = MobAffixes.tierOf(attacker, MobAffix.EXECUTIONER)
            if (executionerTier > 0 && victim.maxHealth > 0f && victim.health / victim.maxHealth <= 0.35f) {
                e.amount *= 1f + MobAffixes.executionerBonus(executionerTier)
            }
        }

        if (victim is MobEntity) {
            val thornsTier = MobAffixes.tierOf(victim, MobAffix.THORNS)
            if (thornsTier > 0 && !reflecting.get()) {
                reflecting.set(true)
                try {
                    attacker.damage(attacker.damageSources.thorns(victim), e.amount * MobAffixes.thornsShare(thornsTier))
                } finally {
                    reflecting.set(false)
                }
            }
        }
    }

    @SubscribeEvent
    fun onLivingUpdate(e: LivingEvent.LivingUpdateEvent) {
        val mob = e.entityLiving as? MobEntity ?: return
        if (WorldSide.isClient(mob.world)) return
        val tier = MobAffixes.tierOf(mob, MobAffix.REGENERATING)
        if (tier <= 0) return
        if (mob.age % MobAffixes.regenInterval(tier) != 0) return
        if (mob.health >= mob.maxHealth) return
        mob.heal(mob.maxHealth * MobAffixes.regenFraction(tier))
    }
}
