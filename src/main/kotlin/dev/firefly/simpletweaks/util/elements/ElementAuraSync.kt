package dev.firefly.simpletweaks.util.elements

import net.minecraft.entity.Entity
import java.util.concurrent.ConcurrentHashMap

/**
 * Client-side mirror of every entity's elemental aura, filled by `PacketElementAura`.
 *
 * `ElementAuras` is server state in a `WeakHashMap`; a client never sees it, so without this the reaction
 * theory is invisible -- a player can only learn an aura exists from the number that pops out when it is
 * consumed. Keyed by entity id for the same reasons `MobLevelSync` is: ids are what the tracking rebuild
 * uses, and a recycled id is simply overwritten by the next packet (including the "no aura" one).
 */
object ElementAuraSync {

    private class Aura(val element: ElementType, val units: Float)

    private val auras = ConcurrentHashMap<Int, Aura>()

    /** Called by the client packet receiver; a negative ordinal clears the entry. */
    fun put(entityId: Int, elementOrdinal: Int, units: Float) {
        val element = ElementType.ofOrdinal(elementOrdinal)
        if (element == null) {
            auras.remove(entityId)
        } else {
            auras[entityId] = Aura(element, units)
        }
    }

    /** The synced aura as `(element, units)`, or `null` when the entity carries none. */
    fun peek(entity: Entity): Pair<ElementType, Float>? {
        val aura = auras[entity.id] ?: return null
        return aura.element to aura.units
    }

    /** Drops everything; called on a world change so a new session cannot inherit stale ids. */
    fun clear() {
        auras.clear()
    }
}
