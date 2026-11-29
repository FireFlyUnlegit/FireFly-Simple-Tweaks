package dev.firefly.simpletweaks.network.packets

import dev.firefly.simpletweaks.SimpleTweaks
import net.minecraft.network.RegistryByteBuf
import net.minecraft.network.codec.PacketCodec
import net.minecraft.network.packet.CustomPayload
import net.minecraft.util.Identifier

/**
 * Server -> client: the elemental aura on one entity, or `element` = `-1` for "no aura".
 *
 * Auras live in a `WeakHashMap` on the server (`ElementAuras`), so a client has no way to derive them --
 * exactly the situation `PacketMobLevel` was written for. Sent on the tick an entity's aura **changes
 * shape** (element, or the whole-number unit bucket), which is also what keeps the 3.0 -> 0.9 linear decay
 * from costing a packet per tick.
 */
class PacketElementAura(
    /** `Entity#getId`, the same id space `PacketMobLevel` uses. */
    val entityId: Int,
    /** `ElementType.ordinal`, or `ElementType.NONE_ORDINAL`. */
    val element: Int,
    val units: Float,
) : CustomPayload {

    override fun getId(): CustomPayload.Id<PacketElementAura> = ID

    companion object {

        val ID: CustomPayload.Id<PacketElementAura> =
            CustomPayload.Id(Identifier.of(SimpleTweaks.MOD_ID, "element_aura"))

        val CODEC: PacketCodec<RegistryByteBuf, PacketElementAura> = PacketCodec.of(
            { value: PacketElementAura, buf: RegistryByteBuf ->
                buf.writeVarInt(value.entityId)
                buf.writeVarInt(value.element)
                buf.writeFloat(value.units)
            },
            { buf: RegistryByteBuf ->
                PacketElementAura(buf.readVarInt(), buf.readVarInt(), buf.readFloat())
            },
        )
    }
}
