package dev.firefly.simpletweaks.util.mobs

import dev.firefly.simpletweaks.network.NetworkManager
import dev.firefly.simpletweaks.network.packets.PacketMobTraitsV2
import dev.firefly.simpletweaks.util.elements.ElementType
import net.minecraft.entity.Entity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Client mirror of a mob's element, resistance profile, affix mask and affix tiers, filled by
 * [PacketMobTraitsV2] (and the legacy [dev.firefly.simpletweaks.network.packets.PacketMobTraits]).
 */
object MobTraitsSync {

    class Traits(
        val element: ElementType?,
        val resistancePercent: Int,
        val affixMask: Int,
        val affixTiers: Long = 0L,
        val resistTier: Int = 0,
        val secondaryElement: ElementType? = null,
        val weakness: ElementType? = null,
    )

    private val traits = ConcurrentHashMap<Int, Traits>()

    /** Traits already sent to each player this session, keyed `playerUUID -> entity id -> traits stamp`. */
    private val announced: MutableMap<UUID, MutableMap<Int, Long>> =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap())

    fun put(entityId: Int, elementOrdinal: Int, resistancePercent: Int, affixMask: Int) {
        traits[entityId] = Traits(ElementType.ofOrdinal(elementOrdinal), resistancePercent, affixMask)
    }

    fun putV2(
        entityId: Int,
        elementOrdinal: Int,
        resistancePercent: Int,
        affixMask: Int,
        affixTiers: Long,
        resistTier: Int,
        secondaryElementOrdinal: Int,
        weakElementOrdinal: Int,
    ) {
        traits[entityId] = Traits(
            ElementType.ofOrdinal(elementOrdinal),
            resistancePercent,
            affixMask,
            affixTiers,
            resistTier,
            ElementType.ofOrdinal(secondaryElementOrdinal),
            ElementType.ofOrdinal(weakElementOrdinal),
        )
    }

    fun peek(entity: Entity): Traits? = traits[entity.id]

    /** Drops the client table when leaving a world so a new session does not inherit stale ids. */
    fun clear() {
        traits.clear()
    }

    /** Reads the live server-side state of [mob] into the wire shape. */
    fun traitsOf(mob: MobEntity): Traits {
        val element = MobElements.elementOf(mob)
        val resistance = element?.let { (MobElements.resistanceFor(mob, it) * 100f).toInt() } ?: 0
        val mask = (mob as? AffixedMob)?.mobAffix ?: 0
        val tiers = if (mask != 0) MobAffixes.packedTiersOf(mob, mask) else 0L
        val resistTier = if (element != null) MobElements.resistTierOf(mob) else 0
        val secondary = if (element != null) MobElements.secondaryOf(mob) else null
        val weak = if (element != null) MobElements.weakOf(mob) else null
        return Traits(element, resistance, mask, tiers, resistTier, secondary, weak)
    }

    fun announce(mob: MobEntity, player: ServerPlayerEntity) {
        val traits = traitsOf(mob)
        if (!changed(player.uuid, mob.id, stamp(traits))) return
        NetworkManager.sendToClient(
            PacketMobTraitsV2(
                mob.id,
                traits.element?.ordinal ?: ElementType.NONE_ORDINAL,
                traits.resistancePercent,
                traits.affixMask,
                traits.affixTiers,
                traits.resistTier,
                traits.secondaryElement?.ordinal ?: ElementType.NONE_ORDINAL,
                traits.weakness?.ordinal ?: ElementType.NONE_ORDINAL,
            ),
            player,
        )
    }

    fun announceToNearby(mob: MobEntity, range: Double = 160.0) {
        val world = mob.world as? ServerWorld ?: return
        val squared = range * range
        for (player in world.players) {
            if (player.squaredDistanceTo(mob) <= squared) announce(mob, player)
        }
    }

    /**
     * Server bookkeeping without the packet — true when this player has not been told these exact
     * values for this entity id yet.
     */
    fun changed(playerId: UUID, entityId: Int, stamp: Long): Boolean {
        val perPlayer = announced.getOrPut(playerId) { ConcurrentHashMap() }
        return perPlayer.put(entityId, stamp) != stamp
    }

    fun forget(playerId: UUID) {
        announced.remove(playerId)
    }

    private fun stamp(traits: Traits): Long {
        var h = 17L
        h = h * 31 + (traits.element?.ordinal ?: ElementType.NONE_ORDINAL)
        h = h * 31 + traits.resistancePercent
        h = h * 31 + traits.affixMask
        h = h * 31 + traits.affixTiers
        h = h * 31 + traits.resistTier
        h = h * 31 + (traits.secondaryElement?.ordinal ?: ElementType.NONE_ORDINAL)
        h = h * 31 + (traits.weakness?.ordinal ?: ElementType.NONE_ORDINAL)
        return h
    }
}
