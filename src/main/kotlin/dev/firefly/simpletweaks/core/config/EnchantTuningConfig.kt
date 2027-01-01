package dev.firefly.simpletweaks.core.config

import dev.firefly.simpletweaks.enchantments.generated.GeneratedEnchantments
import net.minecraft.enchantment.Enchantment
import net.minecraft.registry.RegistryKey

/**
 * Server-side switchboard for the mod's own enchantments: a banned enchantment behaves as level 0 on
 * items, never rolls, and is stripped from loot.
 *
 * The list is **server-authoritative**: a client with the mod can still see the item's stored level, but
 * every effect path asks [isBanned] first, so banning does not need a resource pack or a restart.
 *
 * Read by `util/EnchantmentsUtil`, `util/EnchantPresence`, `util/LootEnchantmentGuard` and the
 * `/fst enchant blacklist` command.
 */
object EnchantTuningConfig {

    private val bannedIds = linkedSetOf<String>()

    /**
     * Banned enchantment ids (registry paths such as `fire_aspect`).
     *
     * Stored as a plain set of paths rather than `RegistryKey`s so the config file stays readable and a
     * removed enchantment degrades to "no longer banned" instead of a load error.
     */
    @JvmStatic
    var banned: Set<String>
        get() = bannedIds
        set(value) {
            bannedIds.clear()
            value.asSequence()
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .take(ConfigBounds.BANNED_ENCHANTS.last)
                .forEach { bannedIds.add(it) }
        }

    fun isBanned(key: RegistryKey<Enchantment>): Boolean = isBanned(key.value.path)

    fun isBanned(id: String): Boolean = bannedIds.contains(id)

    /** Returns false when [id] was already banned. */
    fun ban(id: String): Boolean = bannedIds.add(id.trim().lowercase())

    /** Returns false when [id] was not banned. */
    fun unban(id: String): Boolean = bannedIds.remove(id.trim().lowercase())

    fun clear() = bannedIds.clear()

    fun knownEnchantmentIds(): List<String> = GeneratedEnchantments.KEYS.map { it.value.path }.sorted()
}
