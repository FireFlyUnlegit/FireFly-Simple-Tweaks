package dev.firefly.simpletweaks.util.mobs

/** Implemented by `MobLevelMixin`: true once spawn enrichment (level/element/affix/boss) has been decided. */
interface SpawnProcessedMob {
    var mobSpawnProcessed: Boolean
}
