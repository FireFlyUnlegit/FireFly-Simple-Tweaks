package dev.firefly.simpletweaks.network.packets

import dev.firefly.simpletweaks.SimpleTweaks
import net.minecraft.network.RegistryByteBuf
import net.minecraft.network.codec.PacketCodec
import net.minecraft.network.packet.CustomPayload
import net.minecraft.util.Identifier

/**
 * Server → client traits payload carrying the richer affinity profile and affix tiers.
 * Kept as a new payload id instead of changing [PacketMobTraits]'s wire shape (AGENTS §4.11).
 */
class PacketMobTraitsV2(
    val entityId: Int,
    val elementOrdinal: Int,
    val resistancePercent: Int,
    val affixMask: Int,
    val affixTiers: Long,
    val resistTier: Int,
    val secondaryElementOrdinal: Int,
    val weakElementOrdinal: Int,
) : CustomPayload {

    override fun getId(): CustomPayload.Id<PacketMobTraitsV2> = ID

    companion object {
        val ID = CustomPayload.Id<PacketMobTraitsV2>(Identifier.of(SimpleTweaks.MOD_ID, "mob_traits_v2"))

        val CODEC: PacketCodec<RegistryByteBuf, PacketMobTraitsV2> = PacketCodec.of(
            { value, buf ->
                buf.writeVarInt(value.entityId)
                buf.writeVarInt(value.elementOrdinal + 1)
                buf.writeVarInt(value.resistancePercent)
                buf.writeVarInt(value.affixMask)
                buf.writeLong(value.affixTiers)
                buf.writeVarInt(value.resistTier)
                buf.writeVarInt(value.secondaryElementOrdinal + 1)
                buf.writeVarInt(value.weakElementOrdinal + 1)
            },
            { buf ->
                PacketMobTraitsV2(
                    buf.readVarInt(),
                    buf.readVarInt() - 1,
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readLong(),
                    buf.readVarInt(),
                    buf.readVarInt() - 1,
                    buf.readVarInt() - 1,
                )
            },
        )
    }
}
