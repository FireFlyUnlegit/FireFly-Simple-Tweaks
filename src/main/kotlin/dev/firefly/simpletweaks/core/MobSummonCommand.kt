package dev.firefly.simpletweaks.core

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.util.elements.ElementType
import dev.firefly.simpletweaks.util.mobs.LevelledMob
import dev.firefly.simpletweaks.util.mobs.MobAffix
import dev.firefly.simpletweaks.util.mobs.MobAffixes
import dev.firefly.simpletweaks.util.mobs.MobBosses
import dev.firefly.simpletweaks.util.mobs.MobLevels
import net.minecraft.command.CommandRegistryAccess
import net.minecraft.command.argument.RegistryEntryReferenceArgumentType
import net.minecraft.command.argument.Vec3ArgumentType
import net.minecraft.entity.mob.MobEntity
import net.minecraft.nbt.NbtCompound
import net.minecraft.registry.RegistryKeys
import net.minecraft.server.command.CommandManager
import net.minecraft.server.command.ServerCommandSource
import net.minecraft.server.command.SummonCommand
import net.minecraft.text.Text
import net.minecraft.util.math.Vec3d

/**
 * `<root> summon <entity> [pos <x> <y> <z>] [level <n>] [element <id|none>]
 * [affixes <id+id|none>] [boss]` — summons a mob with explicit level, element, elite affixes and boss flag.
 *
 * Options are independent and may be written in any order. Values are written into the same NBT keys
 * `MobLevelMixin` persists, so the mob behaves identically to one that rolled those values naturally
 * (name tag, stats, boss bar, elemental attacks, affix behaviour).
 */
object MobSummonCommand {

    private const val KEY_USAGE = "commands.simple_tweaks.summon.usage"
    private const val KEY_SUCCESS = "commands.simple_tweaks.summon.success"
    private const val KEY_SUCCESS_ENTITY = "commands.simple_tweaks.summon.success_entity"
    private const val KEY_NOT_A_MOB = "commands.simple_tweaks.summon.not_a_mob"
    private const val KEY_BAD_ELEMENT = "commands.simple_tweaks.summon.bad_element"
    private const val KEY_BAD_AFFIX = "commands.simple_tweaks.summon.bad_affix"
    private const val KEY_BAD_AFFIX_TIER = "commands.simple_tweaks.summon.bad_affix_tier"
    private const val KEY_BOSS_LEVEL = "commands.simple_tweaks.summon.boss_level"
    private const val KEY_BOSS_ON = "commands.simple_tweaks.summon.boss_on"
    private const val KEY_BOSS_OFF = "commands.simple_tweaks.summon.boss_off"

    // These keys mirror MobLevelMixin's persisted NBT layout.
    private const val NBT_LEVEL = "simple_tweaks:mob_level"
    private const val NBT_ELEMENT = "simple_tweaks:mob_element"
    private const val NBT_ELEMENT_VERSION = "simple_tweaks:mob_element_version"
    private const val NBT_AFFIX = "simple_tweaks:mob_affix"
    private const val NBT_AFFIX_TIERS = "simple_tweaks:mob_affix_tiers"
    private const val NBT_BOSS = "simple_tweaks:mob_boss"
    private const val NBT_PROCESSED = "simple_tweaks:mob_spawn_processed"

    private const val ELEMENT_SCHEME_VERSION = 2

    private val NOT_A_MOB = SimpleCommandExceptionType(Text.translatable(KEY_NOT_A_MOB))
    private val BAD_ELEMENT = Dynamic2CommandExceptionType { raw, valid -> Text.translatable(KEY_BAD_ELEMENT, raw, valid) }
    private val BAD_AFFIX = Dynamic2CommandExceptionType { raw, valid -> Text.translatable(KEY_BAD_AFFIX, raw, valid) }
    private val BAD_AFFIX_TIER = Dynamic2CommandExceptionType { raw, valid -> Text.translatable(KEY_BAD_AFFIX_TIER, raw, valid) }
    private val BOSS_LEVEL = SimpleCommandExceptionType(Text.translatable(KEY_BOSS_LEVEL, MobBosses.MIN_LEVEL))

    private enum class Option { POS, LEVEL, ELEMENT, AFFIXES, BOSS }

    private data class Options(
        val pos: Vec3d? = null,
        val level: Int = 1,
        val element: ElementType? = null,
        val affixes: Int = 0,
        val affixTiers: Long = 0L,
        val boss: Boolean = false,
    )

    private data class ParsedAffixes(val mask: Int, val tiers: Long)

    private val ALL_OPTIONS = Option.entries.toList()

    fun node(registryAccess: CommandRegistryAccess): LiteralArgumentBuilder<ServerCommandSource> =
        CommandManager.literal("summon")
            .requires { it.hasPermissionLevel(2) }
            .executes { ctx ->
                ctx.source.sendError(Text.translatable(KEY_USAGE))
                0
            }
            .then(
                attachOptions(
                    CommandManager.argument(
                        "entity",
                        RegistryEntryReferenceArgumentType.registryEntry(registryAccess, RegistryKeys.ENTITY_TYPE),
                    ),
                    { Options() },
                    ALL_OPTIONS,
                )
            )

    private fun <T : ArgumentBuilder<ServerCommandSource, T>> attachOptions(
        node: T,
        options: (CommandContext<ServerCommandSource>) -> Options,
        remaining: List<Option>,
    ): T {
        node.executes { ctx -> summon(ctx, options(ctx)) }
        for (option in remaining) {
            val rest = remaining - option
            when (option) {
                Option.POS -> {
                    val arg = CommandManager.argument("pos", Vec3ArgumentType.vec3())
                    attachOptions(arg, { ctx -> options(ctx).copy(pos = Vec3ArgumentType.getVec3(ctx, "pos")) }, rest)
                    node.then(CommandManager.literal("pos").then(arg))
                }
                Option.LEVEL -> {
                    val arg = CommandManager.argument("level", IntegerArgumentType.integer(1))
                    attachOptions(arg, { ctx -> options(ctx).copy(level = IntegerArgumentType.getInteger(ctx, "level")) }, rest)
                    node.then(CommandManager.literal("level").then(arg))
                }
                Option.ELEMENT -> {
                    val arg = CommandManager.argument("element", StringArgumentType.word()).suggests { _, builder ->
                        val prefix = builder.remaining.lowercase()
                        (listOf("none") + ElementType.ATTACKABLE.map { it.id })
                            .filter { it.startsWith(prefix) }
                            .forEach { builder.suggest(it) }
                        builder.buildFuture()
                    }
                    attachOptions(
                        arg,
                        { ctx -> options(ctx).copy(element = parseElement(StringArgumentType.getString(ctx, "element"))) },
                        rest,
                    )
                    node.then(CommandManager.literal("element").then(arg))
                }
                Option.AFFIXES -> {
                    val arg = CommandManager.argument("affixes", StringArgumentType.word()).suggests { _, builder ->
                        val text = builder.remaining.lowercase()
                        val head = text.substringBeforeLast('+', "")
                        val prefix = if (head.isEmpty()) "" else "$head+"
                        val tail = text.substringAfterLast('+')
                        val dot = tail.indexOf('.')
                        if (dot >= 0) {
                            val id = tail.substring(0, dot)
                            val tierPrefix = tail.substring(dot + 1)
                            if (MobAffix.entries.any { it.id == id }) {
                                for (tier in 1..5) {
                                    if (tier.toString().startsWith(tierPrefix)) {
                                        builder.suggest("$prefix$id:$tier")
                                    }
                                }
                            }
                        } else {
                            (listOf("none") + MobAffix.entries.map { it.id })
                                .filter { it.startsWith(tail) }
                                .forEach { builder.suggest("$prefix$it") }
                        }
                        builder.buildFuture()
                    }
                    attachOptions(
                        arg,
                        { ctx ->
                            val parsed = parseAffixes(StringArgumentType.getString(ctx, "affixes"))
                            options(ctx).copy(
                                affixes = parsed.mask,
                                affixTiers = parsed.tiers,
                            )
                        },
                        rest,
                    )
                    node.then(CommandManager.literal("affixes").then(arg))
                }
                Option.BOSS -> {
                    val lit = CommandManager.literal("boss")
                    attachOptions(lit, { ctx -> options(ctx).copy(boss = true) }, rest)
                    node.then(lit)
                }
            }
        }
        return node
    }

    private fun parseElement(raw: String): ElementType? {
        if (raw.equals("none", ignoreCase = true)) return null
        return ElementType.byId(raw.lowercase())
            ?: throw BAD_ELEMENT.create(raw, "none, " + ElementType.ATTACKABLE.joinToString(", ") { it.id })
    }

    private fun parseAffixes(raw: String): ParsedAffixes {
        val tokens = raw.split('+').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens == listOf("none")) return ParsedAffixes(0, 0L)
        var mask = 0
        var tiers = 0L
        for (token in tokens) {
            val parts = token.split('.', ':', '=')
            val id = parts[0].trim()
            val affix = MobAffix.entries.firstOrNull { it.id == id }
                ?: throw BAD_AFFIX.create(token, "none, " + MobAffix.entries.joinToString(", ") { it.id })
            mask = mask or affix.mask()
            if (parts.size > 1) {
                val rawTier = parts[1].trim()
                val tier = rawTier.toIntOrNull()?.takeIf { it in 1..5 }
                    ?: throw BAD_AFFIX_TIER.create(rawTier.ifEmpty { token }, "1-5")
                tiers = MobAffixes.packInto(tiers, affix, tier)
            }
        }
        return ParsedAffixes(mask, tiers)
    }

    private fun summon(ctx: CommandContext<ServerCommandSource>, options: Options): Int {
        val source = ctx.source
        val entry = RegistryEntryReferenceArgumentType.getSummonableEntityType(ctx, "entity")
        // EntityType.getBaseClass() is hard-coded to Entity.class, so probe the constructed type instead.
        val isMob = entry.value().create(source.world) is MobEntity
        val hasMobOptions = options.level != 1 || options.element != null || options.affixes != 0 || options.boss
        if (!isMob && hasMobOptions) throw NOT_A_MOB.create()
        if (options.boss && options.level < MobBosses.MIN_LEVEL) throw BOSS_LEVEL.create()

        val pos = options.pos ?: source.position
        val nbt = NbtCompound()
        if (isMob) {
            nbt.putInt(NBT_LEVEL, options.level)
            options.element?.let {
                nbt.putInt(NBT_ELEMENT, it.ordinal)
                nbt.putInt(NBT_ELEMENT_VERSION, ELEMENT_SCHEME_VERSION)
            }
            if (options.affixes != 0) {
                nbt.putInt(NBT_AFFIX, options.affixes)
                var tiers = options.affixTiers
                for (affix in MobAffixes.affixesOf(options.affixes)) {
                    if (MobAffixes.tierFromPacked(tiers, affix) == 0) {
                        tiers = MobAffixes.packInto(tiers, affix, MobAffixes.tierForLevel(options.level))
                    }
                }
                nbt.putLong(NBT_AFFIX_TIERS, tiers)
            }
            if (options.boss) nbt.putBoolean(NBT_BOSS, true)
            // The command decides every value itself; ENTITY_LOAD must not roll a random affix/boss over it.
            nbt.putBoolean(NBT_PROCESSED, true)
        }

        val entity = SummonCommand.summon(source, entry, pos, nbt, false)
        if (entity !is MobEntity) {
            source.sendFeedback({ Text.translatable(KEY_SUCCESS_ENTITY, entity.displayName) }, true)
            return 1
        }

        if (options.level > 1) MobLevels.apply(entity, options.level)
        if (options.affixes != 0) MobAffixes.apply(entity, options.affixes)
        if (options.boss) {
            MobBosses.applyStats(entity)
            MobBosses.restyle(entity)
        }
        entity.heal(entity.maxHealth)

        val level = (entity as? LevelledMob)?.mobLevel ?: options.level
        val affixText = MobAffixes.describe(entity, options.affixes).ifEmpty { "none" }
        val bossText = Text.translatable(if (options.boss) KEY_BOSS_ON else KEY_BOSS_OFF)
        source.sendFeedback(
            {
                Text.translatable(
                    KEY_SUCCESS,
                    entity.displayName,
                    level,
                    options.element?.id ?: "none",
                    affixText,
                    bossText,
                )
            },
            true,
        )
        FSTLog.log("MobSummon") {
            "mob=${entity.type.name.string}, level=$level, element=${options.element?.id ?: "none"}, " +
                "affixes=$affixText, boss=${options.boss}, health=${"%.1f".format(entity.maxHealth)}, outcome=summoned"
        }
        return 1
    }
}
