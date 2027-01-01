package dev.firefly.simpletweaks.network.packets

import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.util.mobs.MobTraitsSync
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking

/** Client half of the mob traits payloads; writes a map only, so no game-thread hop is needed. */
object PacketMobTraitsReceiver {

    private const val LOGGED = 3
    private var logged = 0

    fun register() {
        ClientPlayNetworking.registerGlobalReceiver(PacketMobTraits.ID) { payload, _ ->
            MobTraitsSync.put(
                payload.entityId,
                payload.elementOrdinal,
                payload.resistancePercent,
                payload.affixMask,
            )
        }
        ClientPlayNetworking.registerGlobalReceiver(PacketMobTraitsV2.ID) { payload, _ ->
            MobTraitsSync.putV2(
                payload.entityId,
                payload.elementOrdinal,
                payload.resistancePercent,
                payload.affixMask,
                payload.affixTiers,
                payload.resistTier,
                payload.secondaryElementOrdinal,
                payload.weakElementOrdinal,
            )
            if (logged < LOGGED) {
                logged++
                FSTLog.log("MobTraits") {
                    "outcome=traits-v2-synced, entityId=${payload.entityId}, " +
                        "element=${payload.elementOrdinal}, resist=${payload.resistancePercent}, " +
                        "tier=${payload.resistTier}, affixes=${payload.affixMask}, " +
                        "affixTiers=${payload.affixTiers}"
                }
            }
        }
    }
}
