package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.core.config.MobEnhancementConfig
import dev.firefly.simpletweaks.util.elements.ElementType
import net.minecraft.entity.mob.MobEntity
import net.minecraft.util.math.random.Random
import java.util.Collections
import java.util.WeakHashMap

/** Implemented by `MobLevelMixin` on `MobEntity`: the mob's attack element ordinal, or `NONE_ORDINAL`. */
interface ElementalMob {
    var mobElement: Int
}

/** Per-mob elemental resistance profile: grade I-V, a secondary affinity and a weakness. */
interface ResistantMob {
    var mobResistTier: Int
    var mobSecondaryElement: Int
    var mobWeakElement: Int
}

/**
 * Gives level-appropriate mobs an attack element and a varied elemental defence profile:
 * own element strongly resisted, a second element moderately resisted, one element is a weakness
 * (negative resistance), everything else neutral. Affixes (SPELLWARD / ADAPTIVE / WARDED) layer on top.
 */
object MobElements {

    const val ELEMENT_CHANCE_MIN = 0.15f
    const val ELEMENT_CHANCE_MAX = 0.60f
    const val DIFFICULTY_FOR_FULL_CHANCE = 2.0f
    const val CONVERSION_PER_5_LEVELS = 0.01f
    const val MAX_CONVERSION = 0.50f
    const val AURA_UNITS = 1.0f
    const val BONUS_SCALE = 0.50f

    /** Share of a mob's melee hit turned into its element; `0` below level 5. */
    fun conversionFraction(level: Int): Float =
        (level / 5 * CONVERSION_PER_5_LEVELS).coerceIn(0f, MAX_CONVERSION)

    /** Own-element resistance at tier I, plus [OWN_RESISTANCE_PER_TIER] per grade. */
    const val OWN_RESISTANCE_BASE = 0.25f
    const val OWN_RESISTANCE_PER_TIER = 0.10f

    /** Secondary affinity is weaker than the own element and grows more slowly. */
    const val SECONDARY_BASE = 0.10f
    const val SECONDARY_PER_TIER = 0.04f

    /** Weakness is stored as negative resistance; every grade adds 4 % extra damage taken. */
    const val WEAKNESS_BASE = 0.05f
    const val WEAKNESS_PER_TIER = 0.04f

    const val ADAPTIVE_PER_STACK = 0.05f
    const val ADAPTIVE_TICKS = 160L

    private const val MAX_TOTAL_RESISTANCE = 0.90f
    private const val MIN_TOTAL_RESISTANCE = -0.50f

    private class AdaptiveState(val element: ElementType, var stacks: Int, var expiresAt: Long)

    private val adaptive: MutableMap<MobEntity, AdaptiveState> =
        Collections.synchronizedMap(WeakHashMap())

    /**
     * Assigns an element and its profile once, at spawn. Idempotent, like [MobLevels.ensureLevel].
     */
    fun tryAssign(mob: MobEntity, random: Random, effectiveDifficulty: Float) {
        if (!MobEnhancementConfig.enabled) return
        if (!MobEnhancementConfig.elementsEnabled) return
        val elemental = mob as? ElementalMob ?: return
        if (elemental.mobElement != ElementType.NONE_ORDINAL) return

        val t = (effectiveDifficulty / DIFFICULTY_FOR_FULL_CHANCE).coerceIn(0f, 1f)
        val chance = ELEMENT_CHANCE_MIN + (ELEMENT_CHANCE_MAX - ELEMENT_CHANCE_MIN) * t
        if (random.nextFloat() >= chance) {
            FSTLog.log("MobElement") {
                "mob=${mob.type.name.string}, chance=${"%.2f".format(chance)}, " +
                    "difficulty=${"%.2f".format(effectiveDifficulty)}, " +
                    "outcome=mob-elemental-roll-failed"
            }
            return
        }

        val element = ElementType.ATTACKABLE[random.nextInt(ElementType.ATTACKABLE.size)]
        elemental.mobElement = element.ordinal
        val others = ElementType.ATTACKABLE.filter { it != element }
        val secondary = others[random.nextInt(others.size)]
        val weakPool = others.filter { it != secondary }
        val weak = weakPool[random.nextInt(weakPool.size)]
        val resistant = mob as? ResistantMob
        if (resistant != null) {
            val level = (mob as? LevelledMob)?.mobLevel ?: 1
            resistant.mobResistTier = MobAffixes.tierForLevel(level)
            resistant.mobSecondaryElement = secondary.ordinal
            resistant.mobWeakElement = weak.ordinal
        }

        FSTLog.log("MobElement") {
            "mob=${mob.type.name.string}, element=${element.id}, secondary=${secondary.id}, " +
                "weak=${weak.id}, tier=${resistant?.mobResistTier ?: 0}, " +
                "chance=${"%.2f".format(chance)}, difficulty=${"%.2f".format(effectiveDifficulty)}, " +
                "outcome=mob-elemental"
        }
    }

    /**
     * Fills in any missing profile fields and keeps the grade in sync with the mob's level.
     * Called at spawn/load, after command edits, and before resistance is read.
     */
    fun ensureProfile(mob: MobEntity) {
        val elemental = mob as? ElementalMob ?: return
        val own = ElementType.ofOrdinal(elemental.mobElement) ?: return
        val resistant = mob as? ResistantMob ?: return
        val level = (mob as? LevelledMob)?.mobLevel ?: 1
        resistant.mobResistTier = MobAffixes.tierForLevel(level)

        val others = ElementType.ATTACKABLE.filter { it != own }
        val seed = mob.uuid.hashCode()
        if (ElementType.ofOrdinal(resistant.mobSecondaryElement) == null ||
            resistant.mobSecondaryElement == own.ordinal
        ) {
            resistant.mobSecondaryElement = others[Math.floorMod(seed, others.size)].ordinal
        }
        val secondary = resistant.mobSecondaryElement
        if (ElementType.ofOrdinal(resistant.mobWeakElement) == null ||
            resistant.mobWeakElement == own.ordinal ||
            resistant.mobWeakElement == secondary
        ) {
            val weakPool = others.filter { it.ordinal != secondary }
            resistant.mobWeakElement = weakPool[Math.floorMod(seed xor 0x5A17, weakPool.size)].ordinal
        }
    }

    fun elementOf(mob: MobEntity): ElementType? =
        (mob as? ElementalMob)?.let { ElementType.ofOrdinal(it.mobElement) }

    fun resistTierOf(mob: MobEntity): Int =
        (mob as? ResistantMob)?.mobResistTier?.takeIf { it > 0 }
            ?: MobAffixes.tierForLevel((mob as? LevelledMob)?.mobLevel ?: 1)

    fun secondaryOf(mob: MobEntity): ElementType? {
        ensureProfile(mob)
        return ElementType.ofOrdinal((mob as? ResistantMob)?.mobSecondaryElement ?: ElementType.NONE_ORDINAL)
    }

    fun weakOf(mob: MobEntity): ElementType? {
        ensureProfile(mob)
        return ElementType.ofOrdinal((mob as? ResistantMob)?.mobWeakElement ?: ElementType.NONE_ORDINAL)
    }

    /** Records an elemental hit for ADAPTIVE; each hit adds one stack (max = affix tier), 8 s duration. */
    fun recordAdaptiveHit(mob: MobEntity, element: ElementType) {
        if (!MobEnhancementConfig.enabled || !MobEnhancementConfig.elementsEnabled) return
        val tier = MobAffixes.tierOf(mob, MobAffix.ADAPTIVE)
        if (tier <= 0) return
        val now = mob.world.time
        val state = adaptive[mob]
        if (state != null && state.element == element && now <= state.expiresAt) {
            state.stacks = (state.stacks + 1).coerceAtMost(tier)
            state.expiresAt = now + ADAPTIVE_TICKS
        } else {
            adaptive[mob] = AdaptiveState(element, 1, now + ADAPTIVE_TICKS)
        }
    }

    fun adaptiveBonus(mob: MobEntity, element: ElementType): Float {
        val state = adaptive[mob] ?: return 0f
        if (state.element != element || mob.world.time > state.expiresAt) {
            adaptive.remove(mob)
            return 0f
        }
        return ADAPTIVE_PER_STACK * state.stacks
    }

    fun clearAdaptive() {
        adaptive.clear()
    }

    /**
     * Elemental damage reduction for [element] on [mob]. Own element is strongly resisted, the secondary
     * affinity moderately, the weakness returns a negative value (extra damage); WARDED boosts own only,
     * while SPELLWARD and ADAPTIVE apply multiplicatively to every element.
     */
    fun resistanceFor(mob: MobEntity, element: ElementType): Float {
        if (!MobEnhancementConfig.enabled) return 0f
        if (!MobEnhancementConfig.elementsEnabled) return 0f
        val own = elementOf(mob) ?: return 0f
        ensureProfile(mob)
        val tier = resistTierOf(mob).coerceIn(1, 5)
        val resistant = mob as? ResistantMob
        val secondary = ElementType.ofOrdinal(resistant?.mobSecondaryElement ?: ElementType.NONE_ORDINAL)
        val weak = ElementType.ofOrdinal(resistant?.mobWeakElement ?: ElementType.NONE_ORDINAL)

        val base = when (element) {
            own -> (OWN_RESISTANCE_BASE + OWN_RESISTANCE_PER_TIER * tier + MobAffixes.wardedBonus(mob))
                .coerceAtMost(MAX_TOTAL_RESISTANCE)
            secondary -> SECONDARY_BASE + SECONDARY_PER_TIER * tier
            weak -> -(WEAKNESS_BASE + WEAKNESS_PER_TIER * tier)
            else -> 0f
        }
        val spell = MobAffixes.spellwardReduction(mob)
        val adaptiveBonus = adaptiveBonus(mob, element)
        val combined = 1f - (1f - base) * (1f - spell) * (1f - adaptiveBonus)
        return combined.coerceIn(MIN_TOTAL_RESISTANCE, MAX_TOTAL_RESISTANCE)
    }
}
