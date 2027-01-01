package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.mixin.accessors.MobEntityAccessor
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.ai.goal.Goal
import net.minecraft.entity.mob.MobEntity
import net.minecraft.server.world.ServerWorld
import java.util.EnumSet
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/** Session-only "group A hunts group B" assignments; targets are resolved by UUID each tick. */
object MobHate {

    const val DEFAULT_DURATION_SECONDS = 60
    const val MAX_DURATION_SECONDS = 3600
    const val MAX_RANGE = 128.0
    private const val MAX_RANGE_SQ = MAX_RANGE * MAX_RANGE

    private data class Assignment(val targets: Set<UUID>, val expiresAt: Long)

    private val assignments = ConcurrentHashMap<UUID, Assignment>()
    private val goals = WeakHashMap<MobEntity, HateTargetGoal>()

    fun assign(attackers: Collection<MobEntity>, targets: Collection<LivingEntity>, durationTicks: Long): Int {
        val targetIds = targets.filter { it.isAlive }.map { it.uuid }.toSet()
        if (targetIds.isEmpty()) return 0
        var assigned = 0
        for (mob in attackers) {
            if (!mob.isAlive || mob.world !is ServerWorld) continue
            assignments[mob.uuid] = Assignment(targetIds, mob.world.time + durationTicks)
            attach(mob)
            assigned++
            if (mob.target != null && !targetIds.contains(mob.target!!.uuid)) mob.setTarget(null)
        }
        if (assigned > 0) {
            FSTLog.log("MobHate") {
                "attackers=$assigned, targets=${targetIds.size}, duration=${durationTicks / 20}s, outcome=assigned"
            }
        }
        return assigned
    }

    private fun attach(mob: MobEntity) {
        if (goals.containsKey(mob)) return
        val goal = HateTargetGoal(mob)
        (mob as MobEntityAccessor).modTargetSelector.add(-1, goal)
        goals[mob] = goal
    }

    fun isHated(attacker: MobEntity, target: LivingEntity): Boolean {
        val entry = assignments[attacker.uuid] ?: return false
        val world = attacker.world as? ServerWorld ?: return false
        if (world.time > entry.expiresAt) {
            assignments.remove(attacker.uuid, entry)
            return false
        }
        return target.isAlive && target.world === world && entry.targets.contains(target.uuid)
    }

    fun pickTarget(mob: MobEntity): LivingEntity? {
        val entry = assignments[mob.uuid] ?: return null
        val world = mob.world as? ServerWorld ?: return null
        if (world.time > entry.expiresAt) {
            assignments.remove(mob.uuid, entry)
            return null
        }
        val current = mob.target
        if (current != null && current.isAlive && current.world === world &&
            entry.targets.contains(current.uuid) && mob.squaredDistanceTo(current) <= MAX_RANGE_SQ
        ) {
            return current
        }
        var best: LivingEntity? = null
        var bestDistance = MAX_RANGE_SQ
        for (id in entry.targets) {
            val candidate = world.getEntity(id) as? LivingEntity ?: continue
            if (candidate === mob || !candidate.isAlive) continue
            val distance = mob.squaredDistanceTo(candidate)
            if (distance <= bestDistance) {
                bestDistance = distance
                best = candidate
            }
        }
        return best
    }

    /** Clears every assignment when [mobs] is null, otherwise only the listed attackers. */
    fun clear(mobs: Collection<MobEntity>? = null): Int {
        if (mobs == null) {
            val count = assignments.size
            val affected = goals.keys.toList()
            assignments.clear()
            for (mob in affected) {
                if (mob.target != null) mob.setTarget(null)
            }
            if (count > 0) FSTLog.log("MobHate") { "cleared=$count, outcome=cleared-all" }
            return count
        }
        var count = 0
        for (mob in mobs) {
            val entry = assignments.remove(mob.uuid) ?: continue
            count++
            val current = mob.target
            if (current != null && entry.targets.contains(current.uuid)) mob.setTarget(null)
        }
        if (count > 0) FSTLog.log("MobHate") { "cleared=$count, outcome=cleared" }
        return count
    }
}

/** Target goal that overrides vanilla targeting while the mob has an active hate assignment. */
class HateTargetGoal(private val mob: MobEntity) : Goal() {

    private var chosen: LivingEntity? = null

    init {
        setControls(EnumSet.of(Goal.Control.TARGET))
    }

    override fun canStart(): Boolean {
        chosen = MobHate.pickTarget(mob)
        return chosen != null
    }

    override fun start() {
        val target = chosen
        if (target != null && target.isAlive) mob.setTarget(target)
    }

    override fun shouldContinue(): Boolean {
        val target = mob.target ?: return false
        return MobHate.isHated(mob, target)
    }

    override fun stop() {
        chosen = null
        mob.setTarget(null)
    }
}
