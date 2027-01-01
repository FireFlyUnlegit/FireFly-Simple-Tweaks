package dev.firefly.simpletweaks.core.config

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.firefly.simpletweaks.SimpleTweaks
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Files
import java.nio.file.Path

/**
 * JSON-backed replacement for Forge's annotation config system (phase 1c).
 *
 * <h2>What 1.12.2 had, and what replaces it</h2>
 * <pre>
 *   Forge:  config/simple_tweaks.cfg, written by ConfigManager from @Config annotations,
 *           two categories (GeneralSettings, DamageIndicator), reloaded on ConfigChangedEvent.
 *   1.21:   config/simple_tweaks.json, written by Gson from the values in [GeneralConfig] and
 *           [DamageIndicatorConfig], one file with two sections, loaded once at mod init.
 * </pre>
 *
 * Cloth Config was deliberately **not** added: it would be a new dependency plus a new options screen,
 * and the options screen is phase-6 work. A plain JSON file keeps this layer dependency-free and
 * diff-able, which matters more here than an in-game GUI.
 *
 * <h2>File shape</h2>
 * ```json
 * {
 *   "general":         { "disableAnvilCostLimit": true, "maxAnvilCost": 2147483647, ... },
 *   "damageIndicator": { "duration": 40, "scale": 1.2, ... }
 * }
 * ```
 * Keys are the 1.12.2 **field names**, so a field can be checked against the old source by name.
 * Unknown keys are ignored; missing keys fall back to the documented default.
 *
 * <h2>Two deliberate behaviours</h2>
 * <ol>
 *   <li><b>The file is written back on every load.</b> That normalises a hand-edited file (adds
 *       missing keys, applies Forge's old `&#64;RangeInt` / `&#64;RangeDouble` clamping) and means a user
 *       can discover every option without reading the source. Cheap: once per game start.</li>
 *   <li><b>Nothing in here can throw.</b> A malformed or unreadable file logs a warning and leaves the
 *       defaults in place — the same "bad config must not stop the mod from loading" property Forge
 *       gave, which is easy to lose when replacing it by hand.</li>
 * </ol>
 */
object SimpleTweaksConfig {

    private val GSON = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    private data class GameplaySnapshot(
        val mobEnhancement: JsonObject,
        val enchantTuning: JsonObject,
        val attributeCaps: JsonObject,
    )

    /** Gameplay sections of the global file, kept intact while a world's own values are in memory. */
    @Volatile
    private var globalGameplaySnapshot: GameplaySnapshot? = null

    /** `config/simple_tweaks.json` in the game directory (server or client). */
    val path: Path get() = FabricLoader.getInstance().configDir.resolve("${SimpleTweaks.MOD_ID}.json")

    /**
     * Loads the file into the two config objects, then writes the normalised result back.
     * Must run before anything reads a config value — [SimpleTweaks.onInitialize] calls it first.
     */
    fun load() {
        val root = try {
            val p = path
            if (Files.exists(p)) JsonParser.parseString(Files.readString(p)).asJsonObject else JsonObject()
        } catch (e: Exception) {
            SimpleTweaks.LOGGER.warn(
                "Could not read {} — falling back to defaults. Cause: {}", path, e.toString()
            )
            JsonObject()
        }

        readGeneral(root.objectOrEmpty("general"))
        readMobEnhancement(root.objectOrEmpty("mobEnhancement"))
        readDamageIndicator(root.objectOrEmpty("damageIndicator"))
        readAttributeCaps(root.objectOrEmpty("attributeCaps"))
        readMobInfoBar(root.objectOrEmpty("mobInfoBar"))
        readEnchantTuning(root.objectOrEmpty("enchantTuning"))
        captureGlobalGameplayDefaults()

        save()

        SimpleTweaks.LOGGER.info(
            "Config loaded from {} (anvilLimit={}, enchantTableLimit={}, damageIndicator={}, " +
                "cancelVanillaDmgIndicator={}, mobEnhance={})",
            path,
            GeneralConfig.disableAnvilCostLimit,
            GeneralConfig.disableEnchantmentTableLimit,
            DamageIndicatorConfig.enabled,
            GeneralConfig.cancelVanillaDamageIndicator,
            MobEnhancementConfig.enabled
        )
    }

    /** Reloads gameplay sections from the global file before a world picks them up as its defaults. */
    fun reloadGameplayDefaultsFromGlobal() {
        val root = try {
            val p = path
            if (Files.exists(p)) JsonParser.parseString(Files.readString(p)).asJsonObject else JsonObject()
        } catch (e: Exception) {
            SimpleTweaks.LOGGER.warn("Could not read {} for gameplay defaults — using code defaults. Cause: {}", path, e.toString())
            JsonObject()
        }
        resetGameplayToDefaults()
        readMobEnhancement(root.objectOrEmpty("mobEnhancement"))
        readAttributeCaps(root.objectOrEmpty("attributeCaps"))
        readEnchantTuning(root.objectOrEmpty("enchantTuning"))
        captureGlobalGameplayDefaults()
    }

    fun resetGameplayToDefaults() {
        MobEnhancementConfig.resetToDefaults()
        AttributeCapConfig.clear()
        EnchantTuningConfig.clear()
    }

    /** Reads a per-save gameplay file; returns false when it cannot be parsed. */
    fun loadGameplayFile(file: Path): Boolean {
        val root = try {
            JsonParser.parseString(Files.readString(file)).asJsonObject
        } catch (e: Exception) {
            SimpleTweaks.LOGGER.warn("Could not read per-save gameplay config {} — falling back to defaults. Cause: {}", file, e.toString())
            return false
        }
        resetGameplayToDefaults()
        readMobEnhancement(root.objectOrEmpty("mobEnhancement"))
        readAttributeCaps(root.objectOrEmpty("attributeCaps"))
        readEnchantTuning(root.objectOrEmpty("enchantTuning"))
        return true
    }

    /** Serialises only the per-save gameplay sections. */
    fun serializeGameplay(): String {
        val root = JsonObject().apply {
            add("mobEnhancement", mobEnhancement())
            add("attributeCaps", attributeCaps())
            add("enchantTuning", enchantTuning())
        }
        return GSON.toJson(root, JsonObject::class.java)
    }

    private fun captureGlobalGameplayDefaults() {
        globalGameplaySnapshot = GameplaySnapshot(
            mobEnhancement = mobEnhancement(),
            enchantTuning = enchantTuning(),
            attributeCaps = attributeCaps(),
        )
    }


    private fun readGeneral(s: JsonObject) {
        GeneralConfig.cancelVanillaDamageIndicator = s.bool("cancelVanillaDamageIndicator", true)
        GeneralConfig.disableAnvilCostLimit = s.bool("disableAnvilCostLimit", true)
        GeneralConfig.maxAnvilCost = s.int("maxAnvilCost", Int.MAX_VALUE)
            .coerceIn(ConfigBounds.ANVIL_COST)
        GeneralConfig.disableEnchantmentTableLimit = s.bool("disableEnchantmentTableLimit", true)
        GeneralConfig.maxEnchantmentPower = s.int("maxEnchantmentPower", 15)
            .coerceIn(ConfigBounds.ENCHANT_POWER)
        GeneralConfig.enabledEnchantmentColor = s.bool("enabledEnchantmentColor", true)
        GeneralConfig.enabledSpecialParticles = s.bool("enabledSpecialParticles", true)
        GeneralConfig.enableSwordBlocking = s.bool("enableSwordBlocking", true)
        GeneralConfig.autoSprintEnabled = s.bool("autoSprintEnabled", false)
        GeneralConfig.autoSprintOmniSprint = s.bool("autoSprintOmniSprint", false)
        // New in cleanup86: the bar-shaped health HUD is on by default (it is the whole feature).
        GeneralConfig.barHealthHud = s.bool("barHealthHud", true)
        GeneralConfig.barDecimalPlaces = s.int("barDecimalPlaces", 2)
            .coerceIn(ConfigBounds.BAR_DECIMALS)
        GeneralConfig.barCompactNumbers = s.bool("barCompactNumbers", false)
        GeneralConfig.debugLogging = s.bool("debugLogging", false)
        GeneralConfig.compactScientific = s.bool("compactScientific", false)
    }

    /**
     * Mob-enhancement options (new section, no 1.12.2 counterpart — defaults are this port's choice).
     *
     * Both keys are read immediately after load: [MobEnhancementConfig.enabled] by the spawn-path guard
     * and [MobEnhancementConfig.enchantmentsEnabled] by `tryApplyAtSpawn`. Neither is persisted back into
     * the world, so flipping them takes effect on the next spawn without a restart.
     */
    private fun readMobEnhancement(s: JsonObject) {
        MobEnhancementConfig.enabled = s.bool("enabled", true)
        MobEnhancementConfig.enchantmentsEnabled = s.bool("enchantmentsEnabled", true)
        MobEnhancementConfig.levelsEnabled = s.bool("levelsEnabled", true)
        MobEnhancementConfig.elementsEnabled = s.bool("elementsEnabled", true)
        MobEnhancementConfig.affixesEnabled = s.bool("affixesEnabled", true)
        MobEnhancementConfig.bossEnabled = s.bool("bossEnabled", true)
        MobEnhancementConfig.bossChancePercent = s.int("bossChancePercent", 5)
            .coerceIn(ConfigBounds.BOSS_CHANCE_PERCENT)
        MobEnhancementConfig.bossChunks = s.int("bossChunks", 8)
            .coerceIn(ConfigBounds.BOSS_CHUNKS)
        // Level-up chances, in percent (0..100), so the screen can show them as plain integers.
        MobEnhancementConfig.levelUpOnHitPlayer = s.int("levelUpOnHitPlayer", 3)
            .coerceIn(ConfigBounds.LEVEL_UP_PERCENT)
        MobEnhancementConfig.levelUpOnKill = s.int("levelUpOnKill", 10)
            .coerceIn(ConfigBounds.LEVEL_UP_PERCENT)
        MobEnhancementConfig.levelUpWhenHurt = s.int("levelUpWhenHurt", 1)
            .coerceIn(ConfigBounds.LEVEL_UP_PERCENT)
        // Out-of-combat regen: percent of max health per second, after a fixed 10 s of not being hurt.
        MobEnhancementConfig.regenEnabled = s.bool("regenEnabled", true)
        MobEnhancementConfig.regenPercent = s.int("regenPercent", 2)
            .coerceIn(ConfigBounds.MOB_REGEN_PERCENT)
        // cleanup27: persistent difficulty bonus (`/fst difficulty modify`). Bounded so a typo cannot
        // turn every spawn into a level-5000 mob.
        MobEnhancementConfig.difficultyModifier = s.dbl("difficultyModifier", 0.0)
            .coerceIn(ConfigBounds.DIFFICULTY_MODIFIER).toFloat()
    }

    private fun readDamageIndicator(s: JsonObject) {
        DamageIndicatorConfig.enabled = s.bool("enabled", true)
        DamageIndicatorConfig.symbol = s.bool("symbol", true)
        // Bounds copied from the 1.12.2 @RangeInt / @RangeDouble annotations.
        DamageIndicatorConfig.duration = s.int("duration", 40)
            .coerceIn(ConfigBounds.DAMAGE_DURATION)
        DamageIndicatorConfig.riseDuration = s.int("riseDuration", 10)
            .coerceIn(ConfigBounds.DAMAGE_RISE)
        DamageIndicatorConfig.maxDistance = s.int("maxDistance", 64)
            .coerceIn(ConfigBounds.DAMAGE_DISTANCE)
        DamageIndicatorConfig.scale = s.dbl("scale", 1.2).coerceIn(ConfigBounds.DAMAGE_SCALE)
        DamageIndicatorConfig.percentageMode = s.bool("percentageMode", false)
        // cleanup26: below this absolute health delta no number is spawned. 0 = no filtering, which is
        // why the default does not change any pre-existing behaviour.
        DamageIndicatorConfig.minHealthChange = s.dbl("minHealthChange", 0.0)
            .coerceIn(ConfigBounds.DAMAGE_MIN_HEALTH_CHANGE)
        DamageIndicatorConfig.splitElemental = s.bool("splitElemental", false)
        DamageIndicatorConfig.showShadow = s.bool("showShadow", true)
        DamageIndicatorConfig.compactNumbers = s.bool("compactNumbers", false)
        DamageIndicatorConfig.yStartFactor = s.dbl("yStartFactor", 1.0)
            .coerceIn(ConfigBounds.DAMAGE_Y_START)
    }

    /** Per-attribute bound overrides; absent attribute = vanilla limits. */
    private fun readAttributeCaps(s: JsonObject) {
        AttributeCapConfig.clear()
        for ((id, element) in s.entrySet()) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val min = obj.get("min")?.takeIf { it.isJsonPrimitive }?.asDouble
            val max = obj.get("max")?.takeIf { it.isJsonPrimitive }?.asDouble
            AttributeCapConfig.put(id, AttributeCapConfig.Cap(min, max))
        }
    }

    private fun readMobInfoBar(s: JsonObject) {
        MobInfoBarConfig.enabled = s.bool("enabled", true)
        MobInfoBarConfig.hpText = runCatching {
            MobInfoBarConfig.HpText.valueOf(s.str("hpText", "PERCENT").uppercase())
        }.getOrDefault(MobInfoBarConfig.HpText.PERCENT)
        MobInfoBarConfig.showArmor = s.bool("showArmor", true)
        MobInfoBarConfig.showPlayers = s.bool("showPlayers", false)
        MobInfoBarConfig.showElementAura = s.bool("showElementAura", true)
        MobInfoBarConfig.showMobTraits = s.bool("showMobTraits", true)
        MobInfoBarConfig.hideVanillaName = s.bool("hideVanillaName", true)
        MobInfoBarConfig.backgroundOpacity = s.int("backgroundOpacity", 35).coerceIn(ConfigBounds.MOB_INFO_BACKGROUND)
        MobInfoBarConfig.maxDistance = s.dbl("maxDistance", 24.0).coerceIn(ConfigBounds.MOB_INFO_DISTANCE)
        MobInfoBarConfig.scalePercent = s.int("scalePercent", 100).coerceIn(ConfigBounds.MOB_INFO_SCALE_PERCENT)
    }

    /** Server-side enchantment switchboard; the list is a JSON array of registry paths. */
    private fun readEnchantTuning(s: JsonObject) {
        EnchantTuningConfig.banned = s.strings("banned").toSet()
    }

    private fun enchantTuning(): JsonObject = JsonObject().apply {
        add("banned", JsonArray().apply { EnchantTuningConfig.banned.forEach { add(it) } })
    }

    private fun mobInfoBar(): JsonObject = JsonObject().apply {
        addProperty("enabled", MobInfoBarConfig.enabled)
        addProperty("hpText", MobInfoBarConfig.hpText.name)
        addProperty("showArmor", MobInfoBarConfig.showArmor)
        addProperty("showPlayers", MobInfoBarConfig.showPlayers)
        addProperty("showElementAura", MobInfoBarConfig.showElementAura)
        addProperty("showMobTraits", MobInfoBarConfig.showMobTraits)
        addProperty("hideVanillaName", MobInfoBarConfig.hideVanillaName)
        addProperty("backgroundOpacity", MobInfoBarConfig.backgroundOpacity)
        addProperty("maxDistance", MobInfoBarConfig.maxDistance)
        addProperty("scalePercent", MobInfoBarConfig.scalePercent)
    }

    private fun attributeCaps(): JsonObject {
        val out = JsonObject()
        for ((id, cap) in AttributeCapConfig.all()) {
            out.add(id, JsonObject().apply {
                cap.min?.let { addProperty("min", it) }
                cap.max?.let { addProperty("max", it) }
            })
        }
        return out
    }

    // ------------------------------------------------------------------ write

    /**
     * Writes the current in-memory values to [path], normalised.
     *
     * Used by [load] (which always normalises the file it just read) and by the config GUI, where a
     * widget callback calls this immediately after mutating a field — so a change is persisted even if
     * the game later crashes, and closing the screen needs no extra bookkeeping.
     */
    fun save() {
        try {
            Files.createDirectories(path.parent)
            Files.writeString(path, GSON.toJson(write(), JsonObject::class.java))
        } catch (e: Exception) {
            SimpleTweaks.LOGGER.warn("Could not write {} — values still applied. Cause: {}", path, e.toString())
        }
        if (WorldGameplayConfig.isActive()) {
            WorldGameplayConfig.saveActive()
        } else {
            captureGlobalGameplayDefaults()
        }
    }

    private fun write(): JsonObject {
        val general = JsonObject().apply {
            addProperty("cancelVanillaDamageIndicator", GeneralConfig.cancelVanillaDamageIndicator)
            addProperty("disableAnvilCostLimit", GeneralConfig.disableAnvilCostLimit)
            addProperty("maxAnvilCost", GeneralConfig.maxAnvilCost)
            addProperty("disableEnchantmentTableLimit", GeneralConfig.disableEnchantmentTableLimit)
            addProperty("maxEnchantmentPower", GeneralConfig.maxEnchantmentPower)
            addProperty("enabledEnchantmentColor", GeneralConfig.enabledEnchantmentColor)
            addProperty("enabledSpecialParticles", GeneralConfig.enabledSpecialParticles)
            addProperty("enableSwordBlocking", GeneralConfig.enableSwordBlocking)
            addProperty("autoSprintEnabled", GeneralConfig.autoSprintEnabled)
            addProperty("autoSprintOmniSprint", GeneralConfig.autoSprintOmniSprint)
            addProperty("barHealthHud", GeneralConfig.barHealthHud)
            addProperty("barDecimalPlaces", GeneralConfig.barDecimalPlaces)
        addProperty("barCompactNumbers", GeneralConfig.barCompactNumbers)
        addProperty("debugLogging", GeneralConfig.debugLogging)
        addProperty("compactScientific", GeneralConfig.compactScientific)
        }
        val indicator = JsonObject().apply {
            addProperty("enabled", DamageIndicatorConfig.enabled)
            addProperty("symbol", DamageIndicatorConfig.symbol)
            addProperty("duration", DamageIndicatorConfig.duration)
            addProperty("riseDuration", DamageIndicatorConfig.riseDuration)
            addProperty("maxDistance", DamageIndicatorConfig.maxDistance)
            addProperty("scale", DamageIndicatorConfig.scale)
            addProperty("percentageMode", DamageIndicatorConfig.percentageMode)
            addProperty("minHealthChange", DamageIndicatorConfig.minHealthChange)
            addProperty("splitElemental", DamageIndicatorConfig.splitElemental)
            addProperty("showShadow", DamageIndicatorConfig.showShadow)
        addProperty("compactNumbers", DamageIndicatorConfig.compactNumbers)
            addProperty("yStartFactor", DamageIndicatorConfig.yStartFactor)
        }
        val gameplay = if (WorldGameplayConfig.isActive()) {
            globalGameplaySnapshot ?: GameplaySnapshot(mobEnhancement(), enchantTuning(), attributeCaps())
                .also { globalGameplaySnapshot = it }
        } else {
            GameplaySnapshot(mobEnhancement(), enchantTuning(), attributeCaps())
        }
        return JsonObject().apply {
            add("general", general)
            add("mobEnhancement", gameplay.mobEnhancement.deepCopy())
            add("damageIndicator", indicator)
            add("attributeCaps", gameplay.attributeCaps.deepCopy())
            add("mobInfoBar", mobInfoBar())
            add("enchantTuning", gameplay.enchantTuning.deepCopy())
        }
    }

    private fun mobEnhancement(): JsonObject = JsonObject().apply {
        addProperty("enabled", MobEnhancementConfig.enabled)
        addProperty("enchantmentsEnabled", MobEnhancementConfig.enchantmentsEnabled)
        addProperty("levelsEnabled", MobEnhancementConfig.levelsEnabled)
        addProperty("elementsEnabled", MobEnhancementConfig.elementsEnabled)
        addProperty("affixesEnabled", MobEnhancementConfig.affixesEnabled)
        addProperty("bossEnabled", MobEnhancementConfig.bossEnabled)
        addProperty("bossChancePercent", MobEnhancementConfig.bossChancePercent)
        addProperty("bossChunks", MobEnhancementConfig.bossChunks)
        addProperty("levelUpOnHitPlayer", MobEnhancementConfig.levelUpOnHitPlayer)
        addProperty("levelUpOnKill", MobEnhancementConfig.levelUpOnKill)
        addProperty("levelUpWhenHurt", MobEnhancementConfig.levelUpWhenHurt)
        addProperty("regenEnabled", MobEnhancementConfig.regenEnabled)
        addProperty("regenPercent", MobEnhancementConfig.regenPercent)
        addProperty("difficultyModifier", MobEnhancementConfig.difficultyModifier)
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Reads are tolerant by construction: a key of the wrong JSON type, or absent, yields [def]
     * instead of an exception. Forge's config reader behaved the same way, and a config file is
     * exactly the kind of input a user will hand-edit into an invalid state.
     */
    private fun JsonObject.objectOrEmpty(key: String): JsonObject =
        runCatching { if (has(key) && get(key).isJsonObject) getAsJsonObject(key) else JsonObject() }
            .getOrDefault(JsonObject())

    private fun JsonObject.bool(key: String, def: Boolean): Boolean =
        runCatching { if (has(key) && get(key).isJsonPrimitive && get(key).asJsonPrimitive.isBoolean) get(key).asBoolean else def }
            .getOrDefault(def)

    private fun JsonObject.int(key: String, def: Int): Int =
        runCatching { if (has(key) && get(key).isJsonPrimitive) get(key).asInt else def }.getOrDefault(def)

    private fun JsonObject.dbl(key: String, def: Double): Double =
        runCatching { if (has(key) && get(key).isJsonPrimitive) get(key).asDouble else def }.getOrDefault(def)

    private fun JsonObject.str(key: String, def: String): String =
        runCatching { if (has(key) && get(key).isJsonPrimitive) get(key).asString else def }.getOrDefault(def)

    private fun JsonObject.strings(key: String): List<String> =
        runCatching {
            if (!has(key) || !get(key).isJsonArray) emptyList()
            else getAsJsonArray(key).mapNotNull { element ->
                element.takeIf { it.isJsonPrimitive }?.asString
            }
        }.getOrDefault(emptyList())
}
