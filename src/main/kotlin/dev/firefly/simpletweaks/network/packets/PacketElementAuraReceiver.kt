package dev.firefly.simpletweaks.network.packets

import dev.firefly.simpletweaks.util.elements.ElementAuraSync
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking

/** Client half of [PacketElementAura]. Body only writes a `ConcurrentHashMap`, so no `execute` hop. */
object PacketElementAuraReceiver {

    fun register() {
        ClientPlayNetworking.registerGlobalReceiver(PacketElementAura.ID) { payload, _ ->
            ElementAuraSync.put(payload.entityId, payload.element, payload.units)
        }
    }
}
