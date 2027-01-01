package dev.firefly.simpletweaks.core

import dev.firefly.simpletweaks.core.config.MobEnhancementConfig
import dev.firefly.simpletweaks.util.elements.ElementType
import dev.firefly.simpletweaks.util.mobs.AffixedMob
import dev.firefly.simpletweaks.util.mobs.BossMob
import dev.firefly.simpletweaks.util.mobs.ElementalMob
import dev.firefly.simpletweaks.util.mobs.LevelledMob
import dev.firefly.simpletweaks.util.mobs.MobAffixes
import dev.firefly.simpletweaks.util.mobs.MobBosses
import dev.firefly.simpletweaks.util.mobs.MobElements
import dev.firefly.simpletweaks.util.mobs.MobLevelSync
import dev.firefly.simpletweaks.util.mobs.MobLevels
import dev.firefly.simpletweaks.util.mobs.MobTraitsSync
import dev.firefly.simpletweaks.util.mobs.SpawnProcessedMob
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.minecraft.entity.mob.MobEntity
import net.minecraft.server.world.ServerWorld

/**
 * Spawn enrichment for **every** mob: level, element, elite affixes, boss upgrade.
 *
 * `ServerEntityEvents.ENTITY_LOAD` is the single funnel for natural spawns, spawners, spawn eggs,
 * `/summon`, chunk loads and command-made mobs. A persisted `SpawnProcessedMob` marker makes the pass
 * run once per mob lifetime; a mob read back from NBT only has its boss glow restored and its traits
 * re-announced, never re-rolled.
 *
 * Seams that run earlier (`MobEntityEnchantMixin` during `initialize`) may already set the level and
 * element. Those values are kept, their stat modifiers are rebuilt idempotently, and the remaining rolls
 * (affixes, boss) are completed here — which is what makes short-form `/summon` and hand-written NBT work.
 */
object MobSpawnEnhancer {

    /** How far a player can be and still receive the level/trait packets. */
    private const val ANNOUNCE_RANGE = 160.0

    fun register() {
        ServerEntityEvents.ENTITY_LOAD.register { entity, world ->
            if (entity !is MobEntity) return@register
            val levelled = entity as? LevelledMob ?: return@register
            val processed = (entity as? SpawnProcessedMob)?.mobSpawnProcessed == true
            if (processed) {
                MobElements.ensureProfile(entity)
                val mask = (entity as? AffixedMob)?.mobAffix ?: 0
                if (mask != 0) MobAffixes.apply(entity, mask)
                if (MobBosses.isBoss(entity)) MobBosses.restyle(entity)
                announce(entity, world, levelled.mobLevel)
                return@register
            }
            if (!MobEnhancementConfig.enabled || !MobEnhancementConfig.levelsEnabled) return@register

            val effective = MobLevels.effectiveDifficulty(entity, world, world.getLocalDifficulty(entity.blockPos))
            enrich(entity, world, effective)
            (entity as? SpawnProcessedMob)?.mobSpawnProcessed = true
            announce(entity, world, levelled.mobLevel)
        }
    }

    /**
     * Decides any missing level/element/affix/boss values and applies their stat modifiers.
     * Idempotent: pre-set fields are honoured and their modifiers overwritten by fixed id.
     */
    fun enrich(mob: MobEntity, world: ServerWorld, effectiveDifficulty: Float) {
        val levelled = mob as? LevelledMob ?: return
        val elemental = mob as? ElementalMob
        val affixed = mob as? AffixedMob
        val boss = mob as? BossMob

        if (levelled.mobLevel <= 0) {
            MobLevels.ensureLevel(mob, effectiveDifficulty, world.random)
        } else {
            MobLevels.apply(mob, levelled.mobLevel)
        }

        if (MobEnhancementConfig.elementsEnabled && elemental != null &&
            elemental.mobElement == ElementType.NONE_ORDINAL
        ) {
            MobElements.tryAssign(mob, world.random, effectiveDifficulty)
        }
        MobElements.ensureProfile(mob)

        if (affixed != null) {
            if (affixed.mobAffix != 0) MobAffixes.apply(mob, affixed.mobAffix)
            else MobAffixes.roll(mob, world.random, levelled.mobLevel)
        }

        if (boss != null) {
            if (boss.mobBoss) {
                MobBosses.applyStats(mob)
                MobBosses.restyle(mob)
            } else {
                MobBosses.tryMakeBoss(mob, world, levelled.mobLevel)
            }
        }
    }

    private fun announce(mob: MobEntity, world: ServerWorld, level: Int) {
        if (level > 0) {
            for (player in world.players) {
                if (player.squaredDistanceTo(mob) <= ANNOUNCE_RANGE * ANNOUNCE_RANGE) {
                    MobLevelSync.announce(mob.id, level, player)
                }
            }
        }
        MobTraitsSync.announceToNearby(mob, ANNOUNCE_RANGE)
    }
}
