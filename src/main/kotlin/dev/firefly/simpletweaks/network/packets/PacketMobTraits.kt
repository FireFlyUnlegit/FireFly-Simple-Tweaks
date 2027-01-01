package dev.firefly.simpletweaks.network.packets

import dev.firefly.simpletweaks.SimpleTweaks
import net.minecraft.network.RegistryByteBuf
import net.minecraft.network.codec.PacketCodec
import net.minecraft.network.packet.CustomPayload
import net.minecraft.util.Identifier

/**
 * Server → client: a mob's element, its final resistance (percent) and its elite affix mask.
 *
 * Sent on `START_TRACKING` and again from `MobSpawnEnhancer` (both fire for the same mob, neither is
 * ordered before the other), deduplicated server-side by [dev.firefly.simpletweaks.util.mobs.MobTraitsSync].
 * The resistance is the **final** number, not the inputs: the client must not re-derive it, or the bar
 * and the actual hit would drift apart the moment the formula changes.
 */
class PacketMobTraits(
    val entityId: Int,
    val elementOrdinal: Int,
    val resistancePercent: Int,
    val affixMask: Int,
) : CustomPayload {

    override fun getId(): CustomPayload.Id<PacketMobTraits> = ID

    companion object {
        val ID = CustomPayload.Id<PacketMobTraits>(Identifier.of(SimpleTweaks.MOD_ID, "mob_traits"))

        val CODEC: PacketCodec<RegistryByteBuf, PacketMobTraits> = PacketCodec.of(
            { value, buf ->
                buf.writeVarInt(value.entityId)
                // `NONE_ORDINAL` is -1; +1 keeps the varint non-negative.
                buf.writeVarInt(value.elementOrdinal + 1)
                buf.writeVarInt(value.resistancePercent)
                buf.writeVarInt(value.affixMask)
            },
            { buf ->
                PacketMobTraits(
                    buf.readVarInt(),
                    buf.readVarInt() - 1,
                    buf.readVarInt(),
                    buf.readVarInt(),
                )
            },
        )
    }
}
