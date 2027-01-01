package dev.firefly.simpletweaks.core.config

import dev.firefly.simpletweaks.SimpleTweaks
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.minecraft.server.MinecraftServer
import net.minecraft.util.WorldSavePath
import java.nio.file.Files
import java.nio.file.Path

/**
 * Per-save gameplay overrides in `<save>/simple_tweaks.json`.
 *
 * Gameplay and balance keys (mob enhancement, enchantment bans, attribute caps) belong to the world;
 * display and input preferences stay in the global `config/simple_tweaks.json`.
 *
 * Load order:
 * 1. The global file's gameplay sections are the defaults for **new** worlds.
 * 2. An existing save file overrides every gameplay section completely.
 * 3. An old save without a file is reset to code defaults once, then a file is written.
 *
 * A brand-new world already has `level.dat` by SERVER_STARTING, so newness is checked at
 * SERVER_STARTED: a fresh overworld has `time == 0` and no player data; an old save has either.
 */
object WorldGameplayConfig {

    private const val FILE_NAME = "simple_tweaks.json"

    @Volatile
    private var worldFile: Path? = null

    @Volatile
    private var newWorld: Boolean = false

    @Volatile
    private var applied: Boolean = false

    fun register() {
        ServerLifecycleEvents.SERVER_STARTING.register { server ->
            newWorld = !Files.exists(server.getSavePath(WorldSavePath.LEVEL_DAT))
            worldFile = server.getSavePath(WorldSavePath.ROOT).resolve(FILE_NAME)
            applied = false
            SimpleTweaksConfig.reloadGameplayDefaultsFromGlobal()
        }
        ServerLifecycleEvents.SERVER_STARTED.register { server ->
            val file = worldFile ?: return@register
            val treatAsNew = newWorld || (server.overworld.time == 0L && !hasPlayerData(server))
            if (Files.exists(file)) {
                if (SimpleTweaksConfig.loadGameplayFile(file)) {
                    SimpleTweaks.LOGGER.info("Per-save gameplay config loaded from {}", file)
                } else {
                    SimpleTweaksConfig.resetGameplayToDefaults()
                    writeWorld(file)
                    SimpleTweaks.LOGGER.warn("Per-save gameplay config unreadable; reset to defaults at {}", file)
                }
            } else if (treatAsNew) {
                writeWorld(file)
                SimpleTweaks.LOGGER.info("Per-save gameplay config created from global defaults at {}", file)
            } else {
                SimpleTweaksConfig.resetGameplayToDefaults()
                writeWorld(file)
                SimpleTweaks.LOGGER.info("Per-save gameplay config created with code defaults for existing save at {}", file)
            }
            applied = true
        }
        ServerLifecycleEvents.SERVER_STOPPED.register {
            worldFile = null
            applied = false
        }
    }

    fun isActive(): Boolean = applied && worldFile != null

    fun saveActive() {
        if (!isActive()) return
        worldFile?.let(::writeWorld)
    }

    private fun writeWorld(file: Path) {
        try {
            Files.createDirectories(file.parent)
            Files.writeString(file, SimpleTweaksConfig.serializeGameplay())
        } catch (e: Exception) {
            SimpleTweaks.LOGGER.warn("Could not write per-save gameplay config {} — values still applied. Cause: {}", file, e.toString())
        }
    }

    private fun hasPlayerData(server: MinecraftServer): Boolean {
        val dir = server.getSavePath(WorldSavePath.PLAYERDATA)
        if (!Files.isDirectory(dir)) return false
        return Files.list(dir).use { stream -> stream.anyMatch { it.fileName.toString().endsWith(".dat") } }
    }
}
