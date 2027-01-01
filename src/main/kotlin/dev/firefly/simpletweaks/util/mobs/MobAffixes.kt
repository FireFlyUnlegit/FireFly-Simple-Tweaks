package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.core.config.MobEnhancementConfig
import net.minecraft.entity.Entity
import net.minecraft.entity.attribute.EntityAttribute
import net.minecraft.entity.attribute.EntityAttributeModifier
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.entity.mob.MobEntity
import net.minecraft.util.Identifier
import net.minecraft.util.math.random.Random

/** Implemented by `MobLevelMixin`: affix bitmask and 3-bit-per-affix tier pack (tier 1..5). */
interface AffixedMob {
    var mobAffix: Int
    var mobAffixTiers: Long
}

/**
 * Elite affix rolled at spawn on top of level and element. Tiers I-V scale both stats and behaviour;
 * the tier follows the mob's level (I at Lv1-10, II at 11-20, III at 21-30, IV at 31-40, V at 41+).
 */
enum class MobAffix(val id: String, val color: Int) {
    ARMORED("armored", 0x9AA0A6),
    SWIFT("swift", 0x7FE3FF),
    VAMPIRIC("vampiric", 0xC05070),
    WARDED("warded", 0xB48CFF),
    FRENZIED("frenzied", 0xFF9A3C),
    HARDENED("hardened", 0xD8C48A),
    MASSIVE("massive", 0xE05A5A),
    FEROCIOUS("ferocious", 0xFFD24A),
    REGENERATING("regenerating", 0x64E986),
    VENOMOUS("venomous", 0x9ACD32),
    THORNS("thorns", 0xC9A227),
    BLAZING("blazing", 0xFF7A1A),
    SPELLWARD("spellward", 0x8FD3FF),
    ADAPTIVE("adaptive", 0x7CE0B0),
    STEADFAST("steadfast", 0xD0B080),
    CORROSIVE("corrosive", 0xB6E34A),
    CHILLING("chilling", 0x8CC8FF),
    BLINDING("blinding", 0xF2E8A0),
    EXECUTIONER("executioner", 0xE06060),
    BERSERK("berserk", 0xFF5544),
    REACH("reach", 0xFFB070),
    ;

    fun modifierId(): Identifier = Identifier.of("simple_tweaks", "mob_affix_$id")

    fun langKey(): String = "mob_affix.simple_tweaks.$id"

    fun mask(): Int = 1 shl ordinal
}

object MobAffixes {

    private const val BASE_CHANCE = 0.05f
    private const val CHANCE_PER_LEVEL = 0.012f
    private const val MAX_CHANCE = 0.35f
    private const val BASE_AFFIXES = 1
    private const val LEVELS_PER_EXTRA_AFFIX = 10
    private const val MAX_ROLLED_AFFIXES = 6
    private const val EXTRA_AFFIX_CHANCE = 0.20f
    private const val EXTRA_TIER_CHANCE = 0.15f
    private const val MAX_TIER = 5
    private const val BITS_PER_AFFIX = 3
    private const val TIER_MASK = 0x7L

    /** Tier for a mob level: Lv1-10 I, 11-20 II, 21-30 III, 31-40 IV, 41+ V. */
    fun tierForLevel(level: Int): Int = (1 + (level - 1).coerceAtLeast(0) / 10).coerceAtMost(MAX_TIER)

    fun roman(tier: Int): String = when (tier.coerceIn(0, 5)) {
        1 -> "I"
        2 -> "II"
        3 -> "III"
        4 -> "IV"
        5 -> "V"
        else -> ""
    }

    fun affixesOf(mask: Int): List<MobAffix> =
        MobAffix.entries.filter { mask and it.mask() != 0 }

    fun has(mask: Int, affix: MobAffix): Boolean = mask and affix.mask() != 0

    /** Guaranteed affix count for a naturally rolled mob: 1 at Lv1-9, +1 every 10 levels, capped at 6. */
    fun affixCountForLevel(level: Int): Int =
        (BASE_AFFIXES + level.coerceAtLeast(1) / LEVELS_PER_EXTRA_AFFIX).coerceIn(1, MAX_ROLLED_AFFIXES)

    fun tierFromPacked(packed: Long, affix: MobAffix): Int =
        ((packed ushr (affix.ordinal * BITS_PER_AFFIX)) and TIER_MASK).toInt().coerceIn(0, MAX_TIER)

    private fun pack(packed: Long, affix: MobAffix, tier: Int): Long {
        val shift = affix.ordinal * BITS_PER_AFFIX
        val cleared = packed and (TIER_MASK shl shift).inv()
        return cleared or ((tier.coerceIn(0, MAX_TIER).toLong() and TIER_MASK) shl shift)
    }

    fun packInto(packed: Long, affix: MobAffix, tier: Int): Long = pack(packed, affix, tier)

    fun packedTiersOf(mob: MobEntity, mask: Int): Long {
        val level = (mob as? LevelledMob)?.mobLevel ?: 1
        val affixed = mob as? AffixedMob
        var packed = 0L
        for (affix in affixesOf(mask)) {
            val raw = if (affixed != null) tierFromPacked(affixed.mobAffixTiers, affix) else 0
            val tier = maxOf(raw, tierForLevel(level))
            packed = pack(packed, affix, tier)
        }
        return packed
    }

    /** Effective tier of [affix] on [entity], or `0` when the mob does not carry it. */
    fun tierOf(entity: Entity?, affix: MobAffix): Int {
        val affixed = entity as? AffixedMob ?: return 0
        if (!has(affixed.mobAffix, affix)) return 0
        val raw = tierFromPacked(affixed.mobAffixTiers, affix)
        if (raw > 0) return raw
        val level = (entity as? LevelledMob)?.mobLevel ?: 1
        return tierForLevel(level)
    }

    fun tierOf(mob: MobEntity, affix: MobAffix): Int = tierOf(mob as Entity?, affix)

    /** Explicitly writes a tier (used by the summon command / tests); 0 clears the stored override. */
    fun overrideTier(mob: MobEntity, affix: MobAffix, tier: Int) {
        val affixed = mob as? AffixedMob ?: return
        affixed.mobAffixTiers = pack(affixed.mobAffixTiers, affix, tier)
    }

    fun roll(mob: MobEntity, random: Random, level: Int) {
        if (!MobEnhancementConfig.enabled) return
        if (!MobEnhancementConfig.affixesEnabled) return
        val affixed = mob as? AffixedMob ?: return
        if (affixed.mobAffix != 0) return
        if (level <= 0) return

        val chance = (BASE_CHANCE + level * CHANCE_PER_LEVEL).coerceAtMost(MAX_CHANCE)
        if (random.nextFloat() >= chance) {
            FSTLog.log("MobAffix") {
                "mob=${mob.type.name.string}, level=$level, chance=${"%.2f".format(chance)}, outcome=none"
            }
            return
        }

        val baseCount = affixCountForLevel(level)
        val count = (baseCount + if (random.nextFloat() < EXTRA_AFFIX_CHANCE) 1 else 0)
            .coerceAtMost(MAX_ROLLED_AFFIXES)
        val pool = MobAffix.entries.toMutableList()
        var mask = 0
        repeat(count.coerceAtMost(pool.size)) {
            mask = mask or pool.removeAt(random.nextInt(pool.size)).mask()
        }

        var tiers = 0L
        for (affix in affixesOf(mask)) {
            val baseTier = tierForLevel(level)
            val tier = if (random.nextFloat() < EXTRA_TIER_CHANCE) (baseTier + 1).coerceAtMost(MAX_TIER) else baseTier
            tiers = pack(tiers, affix, tier)
        }
        affixed.mobAffix = mask
        affixed.mobAffixTiers = tiers
        apply(mob, mask)
        FSTLog.log("MobAffix") {
            "mob=${mob.type.name.string}, level=$level, " +
                "count=$count, affixes=${describe(mob, mask)}, outcome=affixed"
        }
    }

    /** Writes the stat affixes onto the mob; ids are fixed, so this is idempotent. */
    fun apply(mob: MobEntity, mask: Int) {
        val affixed = mob as? AffixedMob ?: return
        if (mask == 0) {
            affixed.mobAffixTiers = 0L
            return
        }
        val level = (mob as? LevelledMob)?.mobLevel ?: 1
        var packed = 0L
        for (affix in affixesOf(mask)) {
            val raw = tierFromPacked(affixed.mobAffixTiers, affix)
            val tier = maxOf(raw, tierForLevel(level))
            packed = pack(packed, affix, tier)
            when (affix) {
                MobAffix.ARMORED -> {
                    val base = 4.0 + level * 0.2
                    add(mob, EntityAttributes.GENERIC_ARMOR, affix,
                        base * (1.0 + 0.5 * (tier - 1)), EntityAttributeModifier.Operation.ADD_VALUE)
                }
                MobAffix.SWIFT -> add(
                    mob, EntityAttributes.GENERIC_MOVEMENT_SPEED, affix,
                    0.10 * (1.0 + 0.4 * (tier - 1)), EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                )
                MobAffix.FRENZIED -> add(
                    mob, EntityAttributes.GENERIC_ATTACK_SPEED, affix,
                    0.15 * (1.0 + 0.4 * (tier - 1)), EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                )
                MobAffix.HARDENED -> {
                    add(
                        mob, EntityAttributes.GENERIC_ARMOR_TOUGHNESS, affix,
                        4.0 + 2.0 * (tier - 1), EntityAttributeModifier.Operation.ADD_VALUE,
                    )
                    add(
                        mob, EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, affix,
                        0.25 + 0.06 * (tier - 1), EntityAttributeModifier.Operation.ADD_VALUE,
                    )
                }
                MobAffix.MASSIVE -> add(
                    mob, EntityAttributes.GENERIC_MAX_HEALTH, affix,
                    0.35 + 0.12 * (tier - 1), EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                )
                MobAffix.FEROCIOUS -> add(
                    mob, EntityAttributes.GENERIC_ATTACK_DAMAGE, affix,
                    0.25 + 0.08 * (tier - 1), EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE,
                )
                MobAffix.VAMPIRIC, MobAffix.WARDED, MobAffix.REGENERATING, MobAffix.VENOMOUS,
                MobAffix.THORNS, MobAffix.BLAZING, MobAffix.SPELLWARD, MobAffix.ADAPTIVE,
                MobAffix.STEADFAST, MobAffix.CORROSIVE, MobAffix.CHILLING, MobAffix.BLINDING,
                MobAffix.EXECUTIONER, MobAffix.BERSERK, MobAffix.REACH -> Unit
            }
        }
        affixed.mobAffixTiers = packed
    }

    private fun add(
        mob: MobEntity,
        attribute: net.minecraft.registry.entry.RegistryEntry<EntityAttribute>,
        affix: MobAffix,
        amount: Double,
        operation: EntityAttributeModifier.Operation,
    ) {
        val instance = mob.getAttributeInstance(attribute) ?: return
        instance.removeModifier(affix.modifierId())
        instance.addPersistentModifier(EntityAttributeModifier(affix.modifierId(), amount, operation))
    }

    fun describe(mob: MobEntity, mask: Int): String =
        affixesOf(mask).joinToString("+") { affix ->
            val tier = tierOf(mob, affix)
            if (tier > 0) "${affix.id} ${roman(tier)}" else affix.id
        }

    fun hasAffix(entity: Entity?, affix: MobAffix): Boolean {
        val mask = (entity as? AffixedMob)?.mobAffix ?: 0
        return has(mask, affix)
    }

    // ---- tier-scaled behaviour readers (0 / no-op when the affix is absent)

    fun wardedBonus(mob: MobEntity): Float {
        val tier = tierOf(mob, MobAffix.WARDED)
        return if (tier <= 0) 0f else 0.15f + 0.05f * (tier - 1)
    }

    fun spellwardReduction(mob: MobEntity): Float {
        val tier = tierOf(mob, MobAffix.SPELLWARD)
        return if (tier <= 0) 0f else 0.05f * tier
    }

    fun steadfastScale(mob: MobEntity): Float {
        val tier = tierOf(mob, MobAffix.STEADFAST)
        return if (tier <= 0) 1f else 1f - 0.08f * tier
    }

    fun vampiricHeal(mob: MobEntity): Float {
        val tier = tierOf(mob, MobAffix.VAMPIRIC)
        return if (tier <= 0) 0f else 0.25f + 0.05f * (tier - 1)
    }

    fun venomTicks(tier: Int): Int = 80 + 20 * (tier - 1).coerceAtLeast(0)
    fun venomAmplifier(tier: Int): Int = ((tier - 1).coerceAtLeast(0)) / 2
    fun burningSeconds(tier: Int): Float = 3.0f + 1.5f * (tier - 1).coerceAtLeast(0)
    fun thornsShare(tier: Int): Float = 0.20f + 0.06f * (tier - 1).coerceAtLeast(0)
    fun regenInterval(tier: Int): Int = 40 - 4 * (tier - 1).coerceAtLeast(0)
    fun regenFraction(tier: Int): Float = 0.015f + 0.004f * (tier - 1).coerceAtLeast(0)
    fun corrosiveTicks(tier: Int): Int = 60 + 20 * (tier - 1).coerceAtLeast(0)
    fun corrosiveAmplifier(tier: Int): Int = ((tier - 1).coerceAtLeast(0)) / 2
    fun chillingTicks(tier: Int): Int = 50 + 15 * (tier - 1).coerceAtLeast(0)
    fun chillingAmplifier(tier: Int): Int = ((tier - 1).coerceAtLeast(0)) / 2
    fun blindingChance(tier: Int): Float = 0.10f + 0.06f * tier
    fun blindingTicks(tier: Int): Int = 40 + 10 * tier
    fun executionerBonus(tier: Int): Float = 0.06f * tier.coerceAtLeast(0)
    fun berserkBonus(tier: Int, healthFraction: Float): Float =
        0.05f * tier.coerceAtLeast(0) * (1f - healthFraction.coerceIn(0f, 1f))
}
