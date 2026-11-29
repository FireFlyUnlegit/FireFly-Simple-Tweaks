package dev.firefly.simpletweaks.damageindicator

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.compat.event.CriticalHitEvent
import dev.firefly.simpletweaks.compat.event.EventResult
import dev.firefly.simpletweaks.compat.event.LivingDamageEvent
import dev.firefly.simpletweaks.compat.event.SubscribeEvent
import dev.firefly.simpletweaks.core.Listenable
import dev.firefly.simpletweaks.core.config.DamageIndicatorConfig
import dev.firefly.simpletweaks.core.registerEvents
import dev.firefly.simpletweaks.network.NetworkManager
import dev.firefly.simpletweaks.network.packets.PacketDamageIndicator
import dev.firefly.simpletweaks.util.elements.ElementCombat
import dev.firefly.simpletweaks.util.elements.ElementType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.entity.LivingEntity
import net.minecraft.server.MinecraftServer
import net.minecraft.server.network.ServerPlayerEntity
import java.util.UUID
import kotlin.math.abs

/**
 * Server half of the damage indicator: decides *what* numbers to show and sends them.
 *
 * <h2>Design (1.12.2's, preserved)</h2>
 * This is **not** an event-driven "report the damage" system. It is a **health-differ**:
 * <ol>
 *   <li>at the end of every server tick it walks each world's players, gathers the [LivingEntity]s
 *       within `DamageIndicatorConfig.maxDistance` and compares each entity's
 *       `health + absorptionAmount` against the value it saw last tick;</li>
 *   <li>a difference bigger than `0.001` becomes a number — positive is a heal, negative is damage —
 *       and is broadcast to every player within 64 blocks. A delta **below
 *       `DamageIndicatorConfig.minHealthChange`** (non-zero only when the user raised it) is skipped
 *       entirely: no packet (`build=cleanup26`).</li>
 * </ol>
 * The measured delta **is** the whole number. Nothing recorded on a damage event reaches the client any
 * more (`build=cleanup47`): the health difference is taken after every handler, absorption and clamp has
 * run, so the value on screen is exactly what the health bar did. See `PacketDamageIndicator` for why the
 * 1.12.2 "original damage" figure was deleted instead of fixed — it was a pre-clamp number and could be
 * three times the health the target actually had left.
 *
 * <h2>Why [LivingDamageEvent] is still subscribed</h2>
 * Only for the optional physical/elemental split (`DamageIndicatorConfig.splitElemental`): the health
 * differ cannot tell a converted hit's two halves apart, because it only ever sees the total. The event
 * is used as a *composition* record (which element contributed how much this tick), never as the
 * displayed value.
 *
 * <h2>Why that seam is [LivingDamageEvent] and not [dev.firefly.simpletweaks.compat.event.LivingHurtEvent]</h2>
 * 1.12.2 hooked Forge's `LivingHurtEvent`. In Forge 1.12.2 that fires **after**
 * `applyArmorCalculations` and `applyPotionDamageCalculations` and **before** absorption is
 * subtracted. The port's two candidate seams do not sit in the same place:
 * <pre>
 *   compat.event.LivingHurtEvent   -> Entity#damage HEAD          = BEFORE armor   (not equivalent)
 *   compat.event.LivingDamageEvent -> LivingEntity#applyDamage    = after armor+resistance, before absorption
 * </pre>
 * So [LivingDamageEvent] is the positionally correct analogue, and it is the seam that makes the split
 * components comparable with each other (both are post-armour). Using `LivingHurtEvent` here would have
 * silently inflated every component by the target's armor factor — the same class of mistake recorded in
 * `docs/phase4-mixin-notes.md`.
 *
 * <h2>Deliberate differences from 1.12.2</h2>
 * <ul>
 *   <li>{@code DimensionManager.getWorlds()} → {@code MinecraftServer#getWorlds()} (1.12.2 iterated
 *       every loaded dimension; 1.21 exposes them on the server).</li>
 *   <li>`getEntitiesWithinAABB` → {@code World#getNonSpectatingEntities}. 1.12.2 had no spectator
 *       mode, so this is the closest available equivalent; the effect is that spectators neither
 *       receive numbers for themselves nor act as scan centres.</li>
 *   <li>The 1.12.2 `FMLCommonHandler.instance().minecraftServerInstance == null` guard is gone —
 *       {@code END_SERVER_TICK} only fires when there is a server.</li>
 * </ul>
 */
object DamageIndicatorHandler : Listenable {

    /**
     * Last sampled health plus the tick it was sampled on.
     *
     * `lastSeen` replaces the per-tick "still nearby" sweep: an entry that was not sampled on the previous
     * tick is treated as absent (`build=devVer.1.0.2`), so physical removal can wait for [SWEEP_INTERVAL]
     * without any observable difference.
     */
    private class HealthState(var health: Float, var lastSeen: Long)

    private val lastRealHealth = HashMap<UUID, HealthState>()

    /** Entities already handled this tick; reused so the tick loop allocates nothing. */
    private val processedThisTick = HashSet<UUID>()

    /**
     * Entities currently below `minHealthChange`, so the suppression probe logs on **entry** only.
     * Purely a logging concern — the filtering itself is stateless.
     */
    private val suppressedEntities = HashSet<UUID>()

    override fun init() {
        ServerTickEvents.END_SERVER_TICK.register { server -> onServerTickEnd(server) }
    }

    /**
     * 1.12.2 `onLivingHurt`, retargeted at [LivingDamageEvent] — see the class KDoc.
     *
     * `priority = 100` (`LOWEST`) is kept because 1.12.2 used it: other handlers get to modify the damage
     * first, so the composition recorded here is the value after every other enchantment's adjustment.
     */
    @SubscribeEvent(priority = 100)
    fun onLivingDamage(event: LivingDamageEvent) {
        if (!DamageIndicatorConfig.enabled) return
        val target = event.entityLiving
        // 1.12.2 guarded on `event.isClientSide`; kept so the client half of an integrated server
        // does not populate the maps.
        if (target.world.isClient) return

        val uuid = target.uuid

        // Composition for the split display. `LivingDamageEvent` fires once per `applyDamage`, i.e. once
        // per *damage instance*, so a converted hit shows up here as one physical instance and one
        // elemental instance and the two are summed independently. That is the whole reason the split is
        // possible at all: the health differ below only ever sees the total.
        if (DamageIndicatorConfig.splitElemental) {
            val bucket = composition.getOrPut(uuid) { Composition() }
            bucket.tick = tickCounter
            val element = ElementType.of(event.source)
            if (element == null) {
                bucket.nonElemental += event.amount
            } else {
                // One bucket **per element**, not one shared "elemental" sum. With a single sum a hit
                // carrying water + lightning (conversion rider + `heavenly_punishment`) collapsed into
                // one number coloured by whichever element landed last — the reported
                // "打开不合并之后还是只有两个数字".
                bucket.elemental.merge(element.ordinal, event.amount, Float::plus)
            }
        }
    }

    /** One entity's per-tick damage broken down by element. */
    private class Composition {
        /** Damage no element claims (a plain swing, `true_damage`, `moon`, `star`). */
        var nonElemental: Float = 0f

        /** `element ordinal -> damage this tick`, in arrival order so the numbers stay stable. */
        val elemental: LinkedHashMap<Int, Float> = LinkedHashMap()

        /**
         * [DamageIndicatorHandler.tickCounter] when this bucket last received a component.
         *
         * A bucket may outlive the tick it was filled in by one tick: a hit's elemental rider is dealt
         * from the world tick, i.e. after the physical instance, so a hit that spans a tick boundary used
         * to lose its elemental half ("我只看得到一段物理伤害"). One tick is the whole allowance —
         * anything older is stale by definition.
         */
        var tick: Long = -1L

        /** Total of every elemental share this tick; the over-clamp rescale needs the sum. */
        fun elementalTotal(): Float {
            var total = 0f
            for (value in elemental.values) total += value
            return total
        }
    }

    /** Increments once per [onServerTickEnd]; the age unit of [Composition.tick]. */
    private var tickCounter = 0L

    /** Ticks between memory sweeps of [lastRealHealth] and [suppressedEntities]. */
    private const val SWEEP_INTERVAL = 20L

    /**
     * Per-entity, per-tick composition buckets.
     *
     * Entries are removed when consumed and the whole map is cleared each tick when the option is off,
     * so it cannot grow: its size is bounded by "entities damaged this tick".
     */
    private val composition = HashMap<UUID, Composition>()

    /**
     * Whether this tick's damage crit, and in which currency.
     *
     * The health differ cannot see a crit — a crit and a plain hit differ only in the amount, and the
     * amount is exactly what this mod's own handlers rewrite. So the seams that *know* record a flag here
     * and the emit path consumes it, with the same one-tick allowance as [Composition.tick].
     */
    private class CritMark(var tick: Long, var physical: Boolean, var elemental: Boolean)

    private val critMarks = HashMap<UUID, CritMark>()

    /** Records a crit against [target] for this tick. [elemental] = one elemental instance crit. */
    fun markCrit(target: LivingEntity, elemental: Boolean) {
        if (target.world.isClient) return
        val mark = critMarks.getOrPut(target.uuid) { CritMark(tickCounter, false, false) }
        mark.tick = tickCounter
        if (elemental) mark.elemental = true else mark.physical = true
    }

    /**
     * Melee crit seam.
     *
     * `priority = 100` (`LOWEST`) so a handler that *forces* a crit is already applied when the result is
     * read (`EnchantCritHandler` runs at `HIGHEST`).
     */
    @SubscribeEvent(priority = 100)
    fun onCriticalHit(event: CriticalHitEvent) {
        if (!DamageIndicatorConfig.enabled || !event.isEffectiveCrit) return
        val target = event.target as? LivingEntity ?: return
        markCrit(target, elemental = false)
    }

    /**
     * Same rule as `EventSeams#critMultiplier`: a `DENY` from a later handler suppresses the crit, so a
     * vanilla-charged swing that was vetoed must not be marked.
     */
    private val CriticalHitEvent.isEffectiveCrit: Boolean
        get() = result == EventResult.ALLOW || (isVanillaCritical && result == EventResult.DEFAULT)

    /** 1.12.2 `onServerTick` (`Phase.END` only). */
    private fun onServerTickEnd(server: MinecraftServer) {
        if (!DamageIndicatorConfig.enabled) return

        val maxDist = DamageIndicatorConfig.maxDistance.toDouble()
        // Read once per tick; 0 means "no filtering" (the pre-cleanup26 behaviour).
        val minChange = DamageIndicatorConfig.minHealthChange.toFloat()

        processedThisTick.clear()

        for (world in server.worlds) {
            val playersInWorld = world.players
            if (playersInWorld.isEmpty()) continue

            for (player in playersInWorld) {
                val box = player.boundingBox.expand(maxDist, maxDist, maxDist)
                val entities = world.getNonSpectatingEntities(LivingEntity::class.java, box)

                for (entity in entities) {
                    val uuid = entity.uuid

                    // An entity near two players must only be processed once per tick, otherwise the
                    // second player would see a zero diff and nothing (or a stale diff) would fire.
                    if (!processedThisTick.add(uuid)) continue

                    val currentRealHealth = entity.health + entity.absorptionAmount
                    val currentRealMaxHealth = entity.maxHealth + entity.absorptionAmount
                    val state = lastRealHealth[uuid]
                    // Only a sample from the previous tick is a valid baseline; anything older means the
                    // entity was out of range and must not produce a diff on its way back in.
                    val lastRealHealthValue = if (state != null && state.lastSeen == tickCounter - 1) state.health else null

                    if (lastRealHealthValue != null) {
                        val diff = currentRealHealth - lastRealHealthValue

                        if (abs(diff) > 0.001f) {
                            val isHeal = diff > 0
                            val amount = abs(diff)

                            if (minChange > 0f && amount < minChange) {
                                // Below the configured floor (`DamageIndicatorConfig.minHealthChange`):
                                // no number at all.
                                // Probe on the *transition* only: a suppressed delta repeats every tick
                                // while poison/regen ticks away, and the log must not flood (AGENTS §4.6).
                                if (suppressedEntities.add(uuid)) {
                                    FSTLog.log("DamageIndicator") {
                                        "outcome=below-threshold, diff=${"%.3f".format(diff)}, " +
                                            "amount=${"%.3f".format(amount)}, min=$minChange"
                                    }
                                }
                            } else {
                                suppressedEntities.remove(uuid)

                                // `cleanup47`: the number is the health that actually moved, and nothing
                                // else. There used to be an "original" figure recorded on the damage seam
                                // and rendered as `original(actual)` when it exceeded the remaining health;
                                // it was a *pre-clamp* value, so a 150-damage proc on a 48 HP mob read as
                                // "150" while the bar fell by 48. See `PacketDamageIndicator` for the full
                                // argument. `actualDamage` is capped at the pre-hit health because that is
                                // the most a health bar can lose.
                                val actualDamage =
                                    if (isHeal) amount else amount.coerceAtMost(lastRealHealthValue)

                                // Crit flags raised by the seams that know (see [CritMark]). A mark older
                                // than the one-tick allowance is dropped, never reported: a crit must not
                                // outlive the hit it belongs to.
                                val mark = critMarks.remove(uuid)?.takeIf { it.tick >= tickCounter - 1 }
                                val physicalCrit = mark?.physical == true
                                val elementalCrit = mark?.elemental == true
                                // A heal is never a crit.
                                val anyCrit = !isHeal && (physicalCrit || elementalCrit)

                                val afterRealHealth = if (isHeal) {
                                    (lastRealHealthValue + actualDamage).coerceAtMost(currentRealMaxHealth)
                                } else {
                                    (lastRealHealthValue - actualDamage).coerceAtLeast(0f)
                                }

                                // Element of whatever last hit this entity, so the number can be coloured
                                // per element. This handler is a health differ and cannot know; the
                                // element engine records it on the damage seam. A heal has no element.
                                val elementOrdinal =
                                    if (isHeal) ElementType.NONE_ORDINAL
                                    else ElementCombat.lastElementOrdinal(entity)

                                // Split display: emit the non-elemental and elemental halves as their
                                // own numbers. The components come from the damage seam and the health
                                // differ only ever sees the total, so this is the only way to show what
                                // the hit was made of.
                                //
                                // **A heal no longer suppresses the components** (`build=cleanup99`):
                                // with a big absorption shield (`healing_blade`) the rider's share is
                                // soaked and the absorption is refilled in the same tick, so the net
                                // delta can come out positive while the damage was very real. Dropping
                                // the bucket there is exactly the reported "只看到一段物理伤害".
                                val split = composition.remove(uuid)
                                val componentTotal =
                                    if (split == null) 0f else split.nonElemental + split.elementalTotal()
                                if (split != null && componentTotal > 0.001f) {
                                    // The components are *pre-clamp* and can sum to more than the target
                                    // had left; the health differ is the only part of this handler that
                                    // knows what the player actually watched happen. When they disagree
                                    // the observed delta wins and every component is scaled by the same
                                    // factor — the ratio between them (the whole point of the split)
                                    // survives, the total stops lying (`cleanup47`).
                                    //
                                    // A heal tick has no damage delta to scale against, so the components
                                    // are shown at face value.
                                    val componentScale =
                                        if (isHeal || componentTotal <= actualDamage + 0.001f) 1f
                                        else actualDamage / componentTotal
                                    val nonElemental = split.nonElemental * componentScale
                                    // `health + absorption` after a heal tick is the honest "after".
                                    val displayAfter = if (isHeal) currentRealHealth else afterRealHealth

                                    if (nonElemental > 0.001f && nonElemental >= minChange) {
                                        sendToNearbyPlayers(
                                            entity,
                                            nonElemental,
                                            false,
                                            entity.maxHealth,
                                            currentRealMaxHealth,
                                            displayAfter,
                                            ElementType.NONE_ORDINAL,
                                            PacketDamageIndicator.ROLE_NON_ELEMENTAL,
                                            crit = physicalCrit && !isHeal,
                                        )
                                    }

                                    // **One number per element.** A hit can carry several at once
                                    // (water conversion rider + lightning from `heavenly_punishment` +
                                    // their reaction shares), and merging them was what made the display
                                    // show two numbers instead of three.
                                    for ((ordinal, raw) in split.elemental) {
                                        val value = raw * componentScale
                                        if (value <= 0.001f || value < minChange) continue
                                        sendToNearbyPlayers(
                                            entity,
                                            value,
                                            false,
                                            entity.maxHealth,
                                            currentRealMaxHealth,
                                            displayAfter,
                                            ordinal,
                                            PacketDamageIndicator.ROLE_ELEMENTAL,
                                            crit = anyCrit,
                                        )
                                    }

                                    FSTLog.log("DamageIndicator") {
                                        "target=${entity.type.name.string}, diff=${"%.2f".format(diff)}, " +
                                            "isHeal=$isHeal, nonElemental=${"%.2f".format(nonElemental)}, " +
                                            "elemental=${"%.2f".format(componentTotal - split.nonElemental)}, " +
                                            "scale=${"%.3f".format(componentScale)}, " +
                                            "outcome=${if (isHeal) "split-on-heal-tick" else "split"}"
                                    }
                                } else {
                                    sendToNearbyPlayers(
                                        entity,
                                        actualDamage,
                                        isHeal,
                                        entity.maxHealth,
                                        currentRealMaxHealth,
                                        afterRealHealth,
                                        elementOrdinal,
                                        PacketDamageIndicator.ROLE_SINGLE,
                                        crit = anyCrit,
                                    )
                                }
                            }
                        }
                    }

                    if (state != null) {
                        state.health = currentRealHealth
                        state.lastSeen = tickCounter
                    } else {
                        lastRealHealth[uuid] = HealthState(currentRealHealth, tickCounter)
                    }
                }
            }
        }

        // Composition is per-tick state with a **one tick** allowance (see [Composition.tick]): a bucket
        // filled during tick N is still valid during the scan of tick N+1, because a hit's elemental rider
        // is dealt from the world tick and can land on the far side of a tick boundary. Anything older is
        // stale — keeping it would let a later hit inherit elements it never had and report the wrong
        // split (`build=cleanup63`).
        composition.entries.removeIf { it.value.tick < tickCounter - 1 }
        // Same one-tick allowance as the composition buckets.
        critMarks.entries.removeIf { it.value.tick < tickCounter - 1 }
        tickCounter++

        // Memory-only sweep: [HealthState.lastSeen] already makes a stale entry behave as absent, so this
        // only bounds the map and can run rarely instead of walking it every tick.
        if (tickCounter % SWEEP_INTERVAL == 0L) {
            lastRealHealth.entries.removeIf { it.value.lastSeen < tickCounter - SWEEP_INTERVAL }
            suppressedEntities.removeIf { it !in lastRealHealth }
        }
    }

    /** 1.12.2 `sendToNearbyPlayers` — everyone within 64 blocks, including the target itself. */
    private fun sendToNearbyPlayers(
        target: LivingEntity,
        actualDamage: Float,
        isHeal: Boolean,
        maxHealth: Float,
        realMaxHealth: Float,
        afterRealHealth: Float,
        elementOrdinal: Int,
        role: Int,
        label: String = "",
        crit: Boolean = false,
    ) {
        val players = target.world.getNonSpectatingEntities(
            ServerPlayerEntity::class.java,
            target.boundingBox.expand(64.0),
        )
        for (player in players) {
            val packet = PacketDamageIndicator(
                target.id,
                actualDamage,
                isHeal,
                player === target,
                maxHealth,
                realMaxHealth,
                afterRealHealth,
                elementOrdinal,
                role,
                label,
                crit,
            )
            NetworkManager.sendToClient(packet, player)
        }
    }

    /**
     * Sends a **floating label** (a reaction name plus the damage it dealt) to everyone within 64
     * blocks.
     *
     * `ElementMarks.noticeReaction` calls this for every reaction. The wire carries the translation
     * **key**, and the client resolves it in the player's own language; `amount` is that reaction's own
     * bonus, drawn as a second line under the name. `elementOrdinal` colours both lines.
     *
     * A label reads as a crit only when the elemental instance that paid the reaction out crit. A melee
     * crit that merely *triggered* a reaction does not make the reaction itself a crit.
     */
    fun broadcastLabel(target: LivingEntity, labelKey: String, elementOrdinal: Int, amount: Float) {
        if (!DamageIndicatorConfig.enabled) return
        if (target.world.isClient) return
        val crit = critMarks[target.uuid]?.let { it.elemental && it.tick >= tickCounter - 1 } == true
        sendToNearbyPlayers(
            target,
            amount,
            false,
            target.maxHealth,
            target.maxHealth,
            target.health,
            elementOrdinal,
            PacketDamageIndicator.ROLE_LABEL,
            labelKey,
            crit,
        )
    }
}
