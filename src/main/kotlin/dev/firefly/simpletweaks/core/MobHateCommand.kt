package dev.firefly.simpletweaks.core

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.util.mobs.MobHate
import net.minecraft.command.argument.EntityArgumentType
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.server.command.CommandManager
import net.minecraft.server.command.ServerCommandSource
import net.minecraft.text.Text

/**
 * `<root> hate <attackers> <targets> [duration <seconds>]` and `<root> calm [attackers]`:
 * makes every mob in the attacker selector hunt the targets until the duration expires or cleared.
 */
object MobHateCommand {

    private const val KEY_USAGE = "commands.simple_tweaks.hate.usage"
    private const val KEY_SUCCESS = "commands.simple_tweaks.hate.success"
    private const val KEY_NO_ATTACKERS = "commands.simple_tweaks.hate.no_attackers"
    private const val KEY_NO_TARGETS = "commands.simple_tweaks.hate.no_targets"
    private const val KEY_CLEARED = "commands.simple_tweaks.calm.cleared"

    private val NO_ATTACKERS = SimpleCommandExceptionType(Text.translatable(KEY_NO_ATTACKERS))
    private val NO_TARGETS = SimpleCommandExceptionType(Text.translatable(KEY_NO_TARGETS))

    fun node(): LiteralArgumentBuilder<ServerCommandSource> =
        CommandManager.literal("hate")
            .requires { it.hasPermissionLevel(2) }
            .executes { ctx ->
                ctx.source.sendError(Text.translatable(KEY_USAGE))
                0
            }
            .then(
                CommandManager.literal("clear")
                    .executes { ctx -> clear(ctx, null) }
                    .then(
                        CommandManager.argument("attackers", EntityArgumentType.entities())
                            .executes { ctx -> clear(ctx, EntityArgumentType.getEntities(ctx, "attackers")) }
                    )
            )
            .then(
                CommandManager.argument("attackers", EntityArgumentType.entities())
                    .then(
                        CommandManager.argument("targets", EntityArgumentType.entities())
                            .executes { ctx ->
                                assign(ctx, MobHate.DEFAULT_DURATION_SECONDS * 20L)
                            }
                            .then(
                                CommandManager.literal("duration")
                                    .then(
                                        CommandManager.argument(
                                            "seconds",
                                            IntegerArgumentType.integer(1, MobHate.MAX_DURATION_SECONDS),
                                        ).executes { ctx ->
                                            assign(
                                                ctx,
                                                IntegerArgumentType.getInteger(ctx, "seconds") * 20L,
                                            )
                                        }
                                    )
                            )
                    )
            )

    fun calmNode(): LiteralArgumentBuilder<ServerCommandSource> =
        CommandManager.literal("calm")
            .requires { it.hasPermissionLevel(2) }
            .executes { ctx -> clear(ctx, null) }
            .then(
                CommandManager.argument("attackers", EntityArgumentType.entities())
                    .executes { ctx -> clear(ctx, EntityArgumentType.getEntities(ctx, "attackers")) }
            )

    private fun assign(ctx: CommandContext<ServerCommandSource>, durationTicks: Long): Int {
        val source = ctx.source
        val attackers = EntityArgumentType.getEntities(ctx, "attackers")
            .filterIsInstance<MobEntity>()
            .filter { it.isAlive }
        val targets = EntityArgumentType.getEntities(ctx, "targets")
            .filterIsInstance<LivingEntity>()
            .filter { it.isAlive }
        if (attackers.isEmpty()) throw NO_ATTACKERS.create()
        if (targets.isEmpty()) throw NO_TARGETS.create()
        val assigned = MobHate.assign(attackers, targets, durationTicks)
        if (assigned <= 0) throw NO_ATTACKERS.create()
        val seconds = durationTicks / 20L
        source.sendFeedback({ Text.translatable(KEY_SUCCESS, assigned, targets.size, seconds) }, true)
        FSTLog.log("MobHateCommand") {
            "attackers=$assigned, targets=${targets.size}, duration=${seconds}s, outcome=assigned"
        }
        return assigned
    }

    private fun clear(ctx: CommandContext<ServerCommandSource>, raw: Collection<net.minecraft.entity.Entity>?): Int {
        val source = ctx.source
        val mobs = raw?.filterIsInstance<MobEntity>()
        val cleared = if (raw == null) MobHate.clear() else MobHate.clear(mobs ?: emptyList())
        source.sendFeedback({ Text.translatable(KEY_CLEARED, cleared) }, true)
        FSTLog.log("MobHateCommand") { "cleared=$cleared, outcome=cleared" }
        return cleared
    }
}
