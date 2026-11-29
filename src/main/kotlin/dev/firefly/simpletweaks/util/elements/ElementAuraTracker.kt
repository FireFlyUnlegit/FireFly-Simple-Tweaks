package dev.firefly.simpletweaks.util.elements

import dev.firefly.simpletweaks.compat.event.PlayerEvent
import dev.firefly.simpletweaks.compat.event.SubscribeEvent
import dev.firefly.simpletweaks.compat.event.TickEvent
import dev.firefly.simpletweaks.core.Listenable
import dev.firefly.simpletweaks.network.NetworkManager
import dev.firefly.simpletweaks.network.packets.PacketElementAura
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents
import net.minecraft.entity.Entity
import net.minecraft.entity.LivingEntity
import net.minecraft.server.network.ServerPlayerEntity
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.floor

/**
 * Server half of the aura read-out: pushes `PacketElementAura` whenever an entity's aura **changes shape**.
 *
 * ## Why a tracker instead of a send at every `attach`
 * `ElementAuras` has ~35 call sites and the aura also *decays*, so "packet at every write" would still
 * miss the expiry and would put a send inside handlers that can run for hundreds of entities per tick
 * (`ElementSpread`, `Multitude`). The per-player table here sends **only on change**, keyed by
 * "element + whole units", so a 3.0 -> 0.9 linear decay costs three packets instead of 190.
 *
 * ## Cleanup
 * The table is dropped on `STOP_TRACKING` and on logout. Entity-id churn in a long session is exactly the
 * leak `DEVLOG` lists as open item #9, so this table is not allowed to add another one — and a recycled id
 * is overwritten by the tracking-start send anyway.
 */
object ElementAuraTracker : Listenable {

    /**
     * Scan radius in blocks. Deliberately **not** `MobInfoBarConfig.maxDistance`: that is a per-client
     * render knob, and letting it decide how much the server scans would make a display setting pay for
     * itself on the server tick. 32 covers the bar's default 24 with room for a raised client value.
     */
    private const val REACH = 32.0

    /** Element ordinal + whole units; one comparable value instead of a pair. */
    private class Sent(val ordinal: Int, val bucket: Int)

    private val sent: MutableMap<ServerPlayerEntity, MutableMap<Int, Sent>> =
        Collections.synchronizedMap(WeakHashMap())

    /**
     * Tracking seams. Both bodies only read `ElementAuras` (a weak map) and write [sent], never the world,
     * so no thread hop is needed.
     */
    fun registerTracking() {
        EntityTrackingEvents.START_TRACKING.register { entity, player ->
            // Always sent, including "no aura": a recycled entity id must not keep the dead mob's icon.
            if (entity !is LivingEntity) return@register
            sync(player, entity, force = true)
        }
        EntityTrackingEvents.STOP_TRACKING.register { entity, player ->
            table(player).remove(entity.id)
            // Tell the client to drop the icon too; otherwise the map only shrinks on disconnect.
            NetworkManager.sendToClient(PacketElementAura(entity.id, ElementType.NONE_ORDINAL, 0f), player)
        }
    }

    /**
     * Every other tick per player, over [REACH]. Bucketing is in whole units, so waiting one tick costs
     * no visible resolution and halves the cost of the widest scan the mod runs.
     */
    @SubscribeEvent
    fun onPlayerTick(e: TickEvent.PlayerTickEvent) {
        if (e.phase != TickEvent.Phase.END) return
        val player = e.player as? ServerPlayerEntity ?: return
        if ((player.age and 1) != 0) return
        val box = player.boundingBox.expand(REACH)
        for (entity in player.serverWorld.getEntitiesByClass(LivingEntity::class.java, box) { it.isAlive }) {
            if (entity === player) continue
            sync(player, entity, force = false)
        }
    }

    /** Called on logout so a stale table cannot outlive the player object. */
    fun forget(player: ServerPlayerEntity) {
        sent.remove(player)
    }

    @SubscribeEvent
    fun onLogout(e: PlayerEvent.PlayerLoggedOutEvent) {
        val player = e.player as? ServerPlayerEntity ?: return
        forget(player)
    }

    private fun sync(player: ServerPlayerEntity, entity: Entity, force: Boolean) {
        if (entity !is LivingEntity) return
        val aura = ElementAuras.peek(entity)
        val ordinal = aura?.first?.ordinal ?: ElementType.NONE_ORDINAL
        val units = aura?.second ?: 0f
        val state = Sent(ordinal, floor(units).toInt())
        val current = table(player).put(entity.id, state)
        if (!force && current != null && current.ordinal == state.ordinal && current.bucket == state.bucket) {
            return
        }
        NetworkManager.sendToClient(PacketElementAura(entity.id, ordinal, units), player)
    }

    private fun table(player: ServerPlayerEntity): MutableMap<Int, Sent> =
        sent.getOrPut(player) { HashMap() }
}
