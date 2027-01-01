package dev.firefly.simpletweaks.mixin;

import dev.firefly.simpletweaks.util.elements.ElementType;
import dev.firefly.simpletweaks.util.mobs.AffixedMob;
import dev.firefly.simpletweaks.util.mobs.BossMob;
import dev.firefly.simpletweaks.util.mobs.ElementalMob;
import dev.firefly.simpletweaks.util.mobs.LevelledMob;
import dev.firefly.simpletweaks.util.mobs.ResistantMob;
import dev.firefly.simpletweaks.util.mobs.SpawnProcessedMob;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.nbt.NbtCompound;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stores the mob's level on the entity and keeps it across save/load.
 *
 * <p>The three stat modifiers would already survive a reload (vanilla writes attribute modifiers into the
 * entity's NBT), but the **displayed** level would not: it lives in this field. Deriving it back out of a
 * modifier amount at display time would mean reading floats every frame a name tag is drawn, which is
 * why the number is stored separately.
 *
 * <h2>Why {@code MobEntity} and not a subclass</h2>
 * {@code MobEntity} **declares** both methods (verified with {@code javap}: {@code public void
 * writeCustomDataToNbt(NbtCompound)} and the matching read), and every vanilla mob override calls
 * {@code super} — so injecting at {@code TAIL} here runs once per mob, after the subclass has written its
 * own data, and before it returns. Injecting into {@code LivingEntity} instead would also work but would
 * run for players, which have no level.
 *
 * <h2>Read ordering</h2>
 * {@code readCustomDataFromNbt} runs while the entity is being constructed from NBT, i.e. <b>before</b>
 * {@code initialize} (which is only called for genuinely new spawns). A mob loaded from disk therefore
 * arrives with a non-zero level, and {@code MobLevels.ensureLevel}'s "already levelled" guard stops it
 * from being re-rolled with whatever the difficulty happens to be now. That is the behaviour we want:
 * level is a spawn-time property, not a per-load property.
 */
@Mixin(MobEntity.class)
public abstract class MobLevelMixin implements LevelledMob, ElementalMob, ResistantMob, AffixedMob, BossMob, SpawnProcessedMob {

    /** NBT key; namespaced so it cannot collide with a vanilla or other-mod key. */
    private static final String NBT_LEVEL = "simple_tweaks:mob_level";

    /** NBT key for the attack element ordinal; absent = plain mob. */
    private static final String NBT_ELEMENT = "simple_tweaks:mob_element";

    /** NBT key that stamps **which ordinal scheme** [NBT_ELEMENT] was written with. */
    private static final String NBT_ELEMENT_VERSION = "simple_tweaks:mob_element_version";

    /** NBT key for the elite affix bitmask; absent = plain mob. */
    private static final String NBT_AFFIX = "simple_tweaks:mob_affix";

    /** NBT key for the 3-bit-per-affix tier pack (1..5 per affix). */
    private static final String NBT_AFFIX_TIERS = "simple_tweaks:mob_affix_tiers";

    private static final String NBT_RESIST_TIER = "simple_tweaks:mob_resist_tier";
    private static final String NBT_SECONDARY_ELEMENT = "simple_tweaks:mob_secondary_element";
    private static final String NBT_WEAK_ELEMENT = "simple_tweaks:mob_weak_element";

    /**
     * Ordinal scheme version.
     *
     * <p>v1 (no marker) had a `PHYSICAL` element at ordinal 0, so every element was one higher than
     * today. v2 removed it, which shifted `FIRE` from 1 to 0. A save written by v1 therefore has to be
     * shifted down on load, otherwise a fire zombie comes back as a frost one and a light one loses its
     * element entirely (its ordinal no longer exists).
     */
    private static final int ELEMENT_SCHEME_VERSION = 2;

    /** Present only on a boss; absent keeps plain mobs out of the boss-bar path entirely. */
    private static final String NBT_BOSS = "simple_tweaks:mob_boss";

    /** Present once the spawn enrichment pass has decided level/element/affix/boss for this mob. */
    private static final String NBT_PROCESSED = "simple_tweaks:mob_spawn_processed";

    /** `0` = not levelled yet. See {@link LevelledMob}. */
    @Unique
    private int simpletweaks$mobLevel = 0;

    /**
     * Attack element ordinal, or `-1` for "no element". See {@link ElementalMob}.
     *
     * Default `-1` and not `0`: `0` is a real element (FIRE), which would make every plain mob look
     * like it had one and send [dev.firefly.simpletweaks.util.mobs.MobElements] down the
     * "already assigned" path without ever assigning one.
     */
    @Unique
    private int simpletweaks$mobElement = ElementType.NONE_ORDINAL;

    /** Elite affix bitmask, `0` = plain. See {@link AffixedMob}. */
    @Unique
    private int simpletweaks$mobAffix = 0;

    @Unique
    private long simpletweaks$mobAffixTiers = 0L;

    @Unique
    private int simpletweaks$mobResistTier = 0;

    @Unique
    private int simpletweaks$mobSecondaryElement = ElementType.NONE_ORDINAL;

    @Unique
    private int simpletweaks$mobWeakElement = ElementType.NONE_ORDINAL;

    /** Boss flag. See {@link BossMob}. */
    @Unique
    private boolean simpletweaks$mobBoss = false;

    /** Spawn enrichment marker. See {@link SpawnProcessedMob}. */
    @Unique
    private boolean simpletweaks$mobSpawnProcessed = false;

    @Override
    public int getMobLevel() {
        return simpletweaks$mobLevel;
    }

    @Override
    public void setMobLevel(int level) {
        this.simpletweaks$mobLevel = level;
    }

    @Override
    public int getMobElement() {
        return simpletweaks$mobElement;
    }

    @Override
    public void setMobElement(int ordinal) {
        this.simpletweaks$mobElement = ordinal;
    }

    @Override
    public int getMobAffix() {
        return simpletweaks$mobAffix;
    }

    @Override
    public void setMobAffix(int mask) {
        this.simpletweaks$mobAffix = mask;
    }

    @Override
    public long getMobAffixTiers() {
        return simpletweaks$mobAffixTiers;
    }

    @Override
    public void setMobAffixTiers(long tiers) {
        this.simpletweaks$mobAffixTiers = tiers;
    }

    @Override
    public int getMobResistTier() {
        return simpletweaks$mobResistTier;
    }

    @Override
    public void setMobResistTier(int tier) {
        this.simpletweaks$mobResistTier = tier;
    }

    @Override
    public int getMobSecondaryElement() {
        return simpletweaks$mobSecondaryElement;
    }

    @Override
    public void setMobSecondaryElement(int ordinal) {
        this.simpletweaks$mobSecondaryElement = ordinal;
    }

    @Override
    public int getMobWeakElement() {
        return simpletweaks$mobWeakElement;
    }

    @Override
    public void setMobWeakElement(int ordinal) {
        this.simpletweaks$mobWeakElement = ordinal;
    }

    @Override
    public boolean getMobBoss() {
        return simpletweaks$mobBoss;
    }

    @Override
    public void setMobBoss(boolean boss) {
        this.simpletweaks$mobBoss = boss;
    }

    @Override
    public boolean getMobSpawnProcessed() {
        return simpletweaks$mobSpawnProcessed;
    }

    @Override
    public void setMobSpawnProcessed(boolean processed) {
        this.simpletweaks$mobSpawnProcessed = processed;
    }

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void simpletweaks$writeMobLevel(NbtCompound nbt, CallbackInfo ci) {
        if (simpletweaks$mobLevel > 0) {
            nbt.putInt(NBT_LEVEL, simpletweaks$mobLevel);
        }
        if (simpletweaks$mobElement != ElementType.NONE_ORDINAL) {
            nbt.putInt(NBT_ELEMENT, simpletweaks$mobElement);
            nbt.putInt(NBT_ELEMENT_VERSION, ELEMENT_SCHEME_VERSION);
        }
        if (simpletweaks$mobAffix != 0) {
            nbt.putInt(NBT_AFFIX, simpletweaks$mobAffix);
            if (simpletweaks$mobAffixTiers != 0L) {
                nbt.putLong(NBT_AFFIX_TIERS, simpletweaks$mobAffixTiers);
            }
        }
        if (simpletweaks$mobResistTier > 0) {
            nbt.putInt(NBT_RESIST_TIER, simpletweaks$mobResistTier);
        }
        if (simpletweaks$mobSecondaryElement != ElementType.NONE_ORDINAL) {
            nbt.putInt(NBT_SECONDARY_ELEMENT, simpletweaks$mobSecondaryElement);
        }
        if (simpletweaks$mobWeakElement != ElementType.NONE_ORDINAL) {
            nbt.putInt(NBT_WEAK_ELEMENT, simpletweaks$mobWeakElement);
        }
        if (simpletweaks$mobBoss) {
            nbt.putBoolean(NBT_BOSS, true);
        }
        if (simpletweaks$mobSpawnProcessed) {
            nbt.putBoolean(NBT_PROCESSED, true);
        }
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void simpletweaks$readMobLevel(NbtCompound nbt, CallbackInfo ci) {
        if (nbt.contains(NBT_LEVEL)) {
            simpletweaks$mobLevel = nbt.getInt(NBT_LEVEL);
        }
        if (nbt.contains(NBT_ELEMENT)) {
            int raw = nbt.getInt(NBT_ELEMENT);
            if (!nbt.contains(NBT_ELEMENT_VERSION)) {
                // v1: ordinal 0 was the retired `PHYSICAL`, 1..7 were FIRE..LIGHT.
                raw = raw == 0 ? ElementType.NONE_ORDINAL : raw - 1;
            }
            // `ElementType.ofOrdinal` already treats an out-of-range ordinal as "no element", so a save
            // from a build with more elements degrades instead of throwing here.
            simpletweaks$mobElement = raw;
        }
        if (nbt.contains(NBT_AFFIX)) {
            simpletweaks$mobAffix = nbt.getInt(NBT_AFFIX);
        }
        if (nbt.contains(NBT_AFFIX_TIERS)) {
            simpletweaks$mobAffixTiers = nbt.getLong(NBT_AFFIX_TIERS);
        }
        if (nbt.contains(NBT_RESIST_TIER)) {
            simpletweaks$mobResistTier = nbt.getInt(NBT_RESIST_TIER);
        }
        if (nbt.contains(NBT_SECONDARY_ELEMENT)) {
            simpletweaks$mobSecondaryElement = nbt.getInt(NBT_SECONDARY_ELEMENT);
        }
        if (nbt.contains(NBT_WEAK_ELEMENT)) {
            simpletweaks$mobWeakElement = nbt.getInt(NBT_WEAK_ELEMENT);
        }
        if (nbt.contains(NBT_BOSS)) {
            simpletweaks$mobBoss = nbt.getBoolean(NBT_BOSS);
        }
        if (nbt.contains(NBT_PROCESSED)) {
            simpletweaks$mobSpawnProcessed = nbt.getBoolean(NBT_PROCESSED);
        }
    }
}
