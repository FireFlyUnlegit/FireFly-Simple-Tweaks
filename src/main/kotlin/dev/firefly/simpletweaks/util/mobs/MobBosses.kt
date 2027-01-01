package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.core.config.MobEnhancementConfig
import dev.firefly.simpletweaks.util.elements.ElementAuras
import dev.firefly.simpletweaks.util.elements.ElementType
import net.minecraft.entity.Entity
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.attribute.EntityAttribute
import net.minecraft.entity.attribute.EntityAttributeModifier
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.entity.mob.CreeperEntity
import net.minecraft.entity.mob.HostileEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.registry.entry.RegistryEntry
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.Identifier
import net.minecraft.util.math.Box

/** Implemented by `MobLevelMixin`: `true` for a boss. Persisted in NBT. */
interface BossMob {
    var mobBoss: Boolean
}

/**
 * Boss variant of a hostile mob: much tougher stats, a boss bar, full knockback resistance, 5% lifesteal
 * and an elemental hit that always attaches, so every swing can start a reaction.
 *
 * At most one boss may exist within [MobEnhancementConfig.bossChunks] chunks; the check runs only after
 * the chance roll, so a full mob farm pays the entity scan on the rare spawn rather than on every mob.
 */
object MobBosses {

    const val MIN_LEVEL = 8
    const val HEALTH_MULTIPLIER = 12.0
    const val ATTACK_MULTIPLIER = 2.5
    const val ARMOR_BONUS = 16.0
    const val TOUGHNESS_BONUS = 8.0
    const val SPEED_MULTIPLIER = 0.15
    const val KNOCKBACK_RESISTANCE = 1.0
    const val SCALE_BONUS = 0.8
    const val LIFESTEAL = 0.05f
    const val BAR_RANGE = 96.0

    private val HEALTH_ID = Identifier.of("simple_tweaks", "boss_health")
    private val ATTACK_ID = Identifier.of("simple_tweaks", "boss_attack")
    private val ARMOR_ID = Identifier.of("simple_tweaks", "boss_armor")
    private val TOUGHNESS_ID = Identifier.of("simple_tweaks", "boss_toughness")
    private val SPEED_ID = Identifier.of("simple_tweaks", "boss_speed")
    private val KNOCKBACK_ID = Identifier.of("simple_tweaks", "boss_knockback")
    private val SCALE_ID = Identifier.of("simple_tweaks", "boss_scale")

    fun isBoss(entity: Entity?): Boolean = (entity as? BossMob)?.mobBoss == true

    /**
     * Rolls the boss upgrade for a freshly spawned, already levelled mob.
     *
     * Returns `false` for anything that must not become a boss: a creeper (its explosion would make the
     * bar a one-frame event), a non-hostile mob, a mob that already is one, or a spawn inside the radius
     * of an existing boss.
     */
    fun tryMakeBoss(mob: MobEntity, world: ServerWorld, level: Int): Boolean {
        if (!MobEnhancementConfig.enabled) return false
        if (!MobEnhancementConfig.levelsEnabled) return false
        if (!MobEnhancementConfig.bossEnabled) return false
        if (mob !is HostileEntity) return false
        if (mob is CreeperEntity) return false
        val boss = mob as? BossMob ?: return false
        if (boss.mobBoss) return false
        if (level < MIN_LEVEL) return false
        if (world.random.nextFloat() * 100f >= MobEnhancementConfig.bossChancePercent) return false
        if (bossNear(world, mob, MobEnhancementConfig.bossChunks)) {
            FSTLog.log("MobBoss") { "mob=${mob.type.name.string}, outcome=near-existing-boss" }
            return false
        }

        boss.mobBoss = true
        applyStats(mob)
        restyle(mob)
        FSTLog.log("MobBoss") {
            "mob=${mob.type.name.string}, level=$level, " +
                "chunks=${MobEnhancementConfig.bossChunks}, outcome=boss"
        }
        return true
    }

    private fun bossNear(world: ServerWorld, mob: MobEntity, chunks: Int): Boolean {
        val radius = chunks.coerceAtLeast(1) * 16.0
        val box = Box.from(mob.pos).expand(radius)
        return world.getEntitiesByClass(MobEntity::class.java, box) { !it.isRemoved && isBoss(it) }.isNotEmpty()
    }

    /** Fixed modifier ids: a reload cannot stack them and a second call is an overwrite. */
    fun applyStats(mob: MobEntity, heal: Boolean = true) {
        // MULTIPLIED_TOTAL, not MULTIPLIED_BASE: the boss factor has to multiply the already levelled
        // value, and the level table adds into the base bucket.
        add(mob, EntityAttributes.GENERIC_MAX_HEALTH, HEALTH_ID, HEALTH_MULTIPLIER - 1.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        add(mob, EntityAttributes.GENERIC_ATTACK_DAMAGE, ATTACK_ID, ATTACK_MULTIPLIER - 1.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        add(mob, EntityAttributes.GENERIC_ARMOR, ARMOR_ID, ARMOR_BONUS, EntityAttributeModifier.Operation.ADD_VALUE)
        add(mob, EntityAttributes.GENERIC_ARMOR_TOUGHNESS, TOUGHNESS_ID, TOUGHNESS_BONUS, EntityAttributeModifier.Operation.ADD_VALUE)
        add(mob, EntityAttributes.GENERIC_MOVEMENT_SPEED, SPEED_ID, SPEED_MULTIPLIER, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE)
        add(mob, EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, KNOCKBACK_ID, KNOCKBACK_RESISTANCE, EntityAttributeModifier.Operation.ADD_VALUE)
        add(mob, EntityAttributes.GENERIC_SCALE, SCALE_ID, SCALE_BONUS, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE)
        if (heal) mob.heal(mob.maxHealth)
    }

    /**
     * Glow is a synced flag and attribute tweaks only run at spawn, so a boss loaded from a save has to be
     * restatted here; `heal = false` keeps a chunk reload from topping the boss back up.
     */
    fun restyle(mob: MobEntity) {
        applyStats(mob, heal = false)
        mob.isGlowing = true
    }

    private fun add(
        mob: MobEntity,
        attribute: RegistryEntry<EntityAttribute>,
        id: Identifier,
        amount: Double,
        operation: EntityAttributeModifier.Operation,
    ) {
        val instance = mob.getAttributeInstance(attribute) ?: return
        instance.removeModifier(id)
        instance.addPersistentModifier(EntityAttributeModifier(id, amount, operation))
    }

    /**
     * The element the boss's next hit attaches: never the one already on the target, so a hit on an
     * attached target is guaranteed to be a reaction rather than a re-attach of the same element.
     */
    fun nextElement(target: LivingEntity): ElementType {
        val current = ElementAuras.elementOf(target)
        val pool = ElementType.ATTACKABLE.filter { it != current }
        val candidates = if (pool.isEmpty()) ElementType.ATTACKABLE else pool
        return candidates[target.world.random.nextInt(candidates.size)]
    }
}
