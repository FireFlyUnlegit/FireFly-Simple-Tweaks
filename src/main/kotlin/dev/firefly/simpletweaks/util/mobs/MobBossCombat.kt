package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.event.LivingDamageEvent
import dev.firefly.simpletweaks.compat.event.LivingHurtEvent
import dev.firefly.simpletweaks.compat.event.SubscribeEvent
import dev.firefly.simpletweaks.core.Listenable
import dev.firefly.simpletweaks.util.elements.ElementAuras
import dev.firefly.simpletweaks.util.elements.ElementMarks
import net.minecraft.entity.mob.MobEntity

/**
 * Boss behaviour: every hit attaches an element (forced past the attachment ICD, because a boss should
 * show reactions on the first swing), and 5% of the damage it actually deals comes back as health.
 *
 * The element goes through [ElementMarks.recordAndReact] with a `null` attacker: a boss has no weapon, so
 * reaction scaling must use the base constants rather than borrowing a player's gear.
 */
object MobBossCombat : Listenable {

    @SubscribeEvent
    fun onLivingHurt(e: LivingHurtEvent) {
        if (e.isCanceled) return
        val boss = e.source.attacker as? MobEntity ?: return
        if (!MobBosses.isBoss(boss)) return
        val target = e.entityLiving
        if (target === boss || !target.isAlive) return
        val element = MobBosses.nextElement(target)
        val outcome = ElementMarks.recordAndReact(
            attacker = null,
            target = target,
            element = element,
            damage = e.amount,
            units = ElementAuras.STRONG,
            forceAttach = true,
            source = e.source,
            dealer = boss,
        )
        if (outcome.amplify > 1f) {
            e.amount *= outcome.amplify
        }
    }

    @SubscribeEvent
    fun onLivingDamage(e: LivingDamageEvent) {
        val boss = e.source.attacker as? MobEntity ?: return
        if (!MobBosses.isBoss(boss)) return
        if (boss.health >= boss.maxHealth) return
        boss.heal(e.amount * MobBosses.LIFESTEAL)
    }
}
