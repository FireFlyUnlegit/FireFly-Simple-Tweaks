package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.FSTLog
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.entity.boss.BossBar
import net.minecraft.entity.boss.ServerBossBar
import net.minecraft.entity.mob.MobEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.text.Text
import net.minecraft.util.Formatting
import java.util.UUID
import java.util.WeakHashMap

/**
 * One [ServerBossBar] per boss, created on `ENTITY_LOAD` (so a boss saved in a chunk comes back with its
 * bar) and driven from `END_WORLD_TICK`.
 *
 * Weak keys: a despawned or unloaded mob must not be pinned by a bar. Dead bosses are removed on the tick
 * after death, which is also the only place players are added/removed — the bar follows whoever is within
 * [MobBosses.BAR_RANGE].
 */
object MobBossBars {

    private val bars = WeakHashMap<MobEntity, ServerBossBar>()
    private val tracked = HashMap<ServerBossBar, MutableSet<UUID>>()

    fun register() {
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
            if (entity is MobEntity && MobBosses.isBoss(entity)) {
                MobBosses.restyle(entity)
                barFor(entity)
            }
        }
        ServerTickEvents.END_WORLD_TICK.register { world -> tick(world) }
    }

    private fun barFor(mob: MobEntity): ServerBossBar = bars.getOrPut(mob) {
        ServerBossBar(titleOf(mob), BossBar.Color.RED, BossBar.Style.PROGRESS).apply {
            setDarkenSky(false)
            setDragonMusic(false)
            setThickenFog(false)
            setVisible(true)
        }
    }

    private fun titleOf(mob: MobEntity): Text {
        val level = (mob as? LevelledMob)?.mobLevel ?: 0
        return Text.translatable("boss.simple_tweaks.name").formatted(Formatting.GOLD)
            .append(Text.literal(" Lv.$level ").formatted(Formatting.YELLOW))
            .append(mob.name.copy().formatted(Formatting.WHITE))
    }

    private fun tick(world: ServerWorld) {
        if (bars.isEmpty()) return
        val dead = mutableListOf<MobEntity>()
        for ((mob, bar) in bars) {
            if (mob.world !== world) continue
            if (mob.isRemoved || !mob.isAlive) {
                bar.setVisible(false)
                bar.clearPlayers()
                tracked.remove(bar)
                dead += mob
                continue
            }
            val max = mob.maxHealth
            bar.setPercent(if (max <= 0f) 0f else (mob.health / max).coerceIn(0f, 1f))
            if ((world.time and 15L) == 0L) bar.setName(titleOf(mob))
            syncPlayers(mob, bar, world)
        }
        dead.forEach { mob ->
            bars.remove(mob)
            FSTLog.log("MobBoss") { "mob=${mob.type.name.string}, outcome=bar-removed" }
        }
    }

    private fun syncPlayers(mob: MobEntity, bar: ServerBossBar, world: ServerWorld) {
        val seen = tracked.getOrPut(bar) { HashSet() }
        val range = MobBosses.BAR_RANGE * MobBosses.BAR_RANGE
        val near = HashSet<UUID>()
        for (player in world.players) {
            if (player.squaredDistanceTo(mob) > range) continue
            near += player.uuid
            if (seen.add(player.uuid)) bar.addPlayer(player)
        }
        for (uuid in seen) {
            if (uuid in near) continue
            world.server.playerManager.playerList.firstOrNull { it.uuid == uuid }?.let { bar.removePlayer(it) }
        }
        seen.retainAll(near)
    }
}
