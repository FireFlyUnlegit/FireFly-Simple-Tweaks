package dev.firefly.simpletweaks.client

import dev.firefly.simpletweaks.client.hud.HudBar
import dev.firefly.simpletweaks.compat.FSTLog
import dev.firefly.simpletweaks.core.config.ConfigBounds
import dev.firefly.simpletweaks.core.config.MobInfoBarConfig
import dev.firefly.simpletweaks.util.elements.ElementAuraSync
import dev.firefly.simpletweaks.util.elements.ElementType
import dev.firefly.simpletweaks.util.mobs.MobAffixes
import dev.firefly.simpletweaks.util.mobs.MobTraitsSync
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.MinecraftClient
import net.minecraft.client.font.TextRenderer
import net.minecraft.client.render.RenderLayer
import net.minecraft.client.render.WorldRenderer
import net.minecraft.client.render.Camera
import net.minecraft.client.render.VertexConsumer
import net.minecraft.client.render.VertexConsumerProvider
import net.minecraft.client.texture.GuiAtlasManager
import net.minecraft.client.texture.Sprite
import net.minecraft.client.util.math.MatrixStack
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.entity.mob.MobEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.text.Text
import net.minecraft.util.Identifier
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Floating name + health + armor above every mob, drawn with the same pieces as the player HUD bars in
 * [HudBar]: container/fill sprite pair, 1 px cut-corner frame, per-row gradient track, value centred in
 * the track.
 *
 * Everything is laid out in a local pixel space (Y down, the matrix flips it). Each element gets its own
 * depth between [Z_BACK] and [Z_HILITE]: coplanar quads in a translucent layer are sorted by camera
 * distance, and equal distances flipped order between frames, which flickered.
 */
object MobInfoBarRenderer {

    /** Design size: 0.0125 puts the 80 px track at roughly one block. */
    private const val BASE_SCALE = 0.0125f
    private const val ICON = HudBar.ICON.toFloat()
    private const val BAR_W = HudBar.WIDTH.toFloat()
    private const val BAR_H = HudBar.HEIGHT.toFloat()
    private const val GROUP_W = ICON + BAR_W
    private const val GROUP_LEFT = -GROUP_W / 2f
    private const val NAME_Y = -12f
    /** One text line above the name: the mob's own element / resistance / affixes, from `PacketMobTraits`. */
    private const val TRAITS_Y = NAME_Y - 9f
    /** Topmost line: the element aura currently attached to the target. */
    private const val AURA_Y = TRAITS_Y - 9f
    private const val ARMOR_Y = BAR_H + 1f
    private const val NAME_LIMIT = 28
    private const val MAX_BARS = 24
    private const val FADE = 4.0
    private const val LIGHT = 0xF000F0
    private const val THICK = 0.004f
    // Every quad sits behind z = 0 so the value text, icons and name (drawn at z = 0 with a polygon
    // offset) stay in front of the fill; putting the fill in front hid the health text entirely.
    private const val Z_BACK = -0.12f
    private const val Z_FRAME = -0.1f
    private const val Z_TRACK = -0.09f
    private const val Z_GHOST = -0.08f
    private const val Z_FILL = -0.07f
    private const val Z_HILITE = -0.05f

    private val HEART_CONTAINER = Identifier.ofVanilla("hud/heart/container")
    private val HEART_FULL = Identifier.ofVanilla("hud/heart/full")
    private val HEART_HALF = Identifier.ofVanilla("hud/heart/half")
    private val ARMOR_EMPTY = Identifier.ofVanilla("hud/armor_empty")
    private val ARMOR_FULL = Identifier.ofVanilla("hud/armor_full")

    private const val BORDER = 0xFF000000.toInt()
    private const val TRACK = 0xFF2B2B2B.toInt()
    private const val FILL_TOP = 0xFF8FE88F.toInt()
    private const val FILL_BOTTOM = 0xFF2C8A2C.toInt()
    private const val LOW_TOP = 0xFFFF7A7A.toInt()
    private const val LOW_BOTTOM = 0xFF8E1B1B.toInt()
    private const val HIGHLIGHT = 0x66FFFFFF
    private const val GHOST = 0x99FFFFFF.toInt()
    private const val LABEL = 0xFFFFFFFF.toInt()

    private val candidates = ArrayList<LivingEntity>(32)
    private val ghosts = HashMap<Int, HudBar.Smooth>()
    private val rows = ArrayList<Row>(MAX_BARS)
    private var loggedIcon = false

    /** Everything one frame needs about one bar, so each layer pass can re-push the same billboard. */
    private class Row {
        lateinit var entity: LivingEntity
        var pos: Vec3d = Vec3d.ZERO
        var alpha = 0f
        var ratio = 0f
        var ghost = 0f
        var low = false
        var showArmor = false
        var label = ""
        var auraText: String? = null
        var auraColor = 0
        var traitsText: String? = null
        var traitsColor = 0
        var hp = ""
        var armorText = ""
        var armorX = 0f
    }

    fun register() {
        WorldRenderEvents.AFTER_ENTITIES.register { context -> render(context) }
    }

    private fun render(context: WorldRenderContext) {
        if (!MobInfoBarConfig.enabled) return
        val client = MinecraftClient.getInstance()
        val world = context.world() ?: client.world ?: return
        val player = client.player ?: return
        if (client.options.hudHidden) return
        val matrices = context.matrixStack() ?: return
        val camera = context.camera()
        val consumers = context.consumers() as? VertexConsumerProvider.Immediate ?: return
        val textRenderer = client.textRenderer
        val tickDelta = client.renderTickCounter.getTickDelta(false)
        val atlas = client.guiAtlasManager

        val max = MobInfoBarConfig.maxDistance
        val reach = max + 8.0
        val look = Vec3d.fromPolar(camera.pitch, camera.yaw)

        candidates.clear()
        world.getEntitiesByClass(LivingEntity::class.java, Box.from(camera.pos).expand(reach)) { entity ->
            entity.isAlive && !entity.isInvisible && !entity.isRemoved && isTarget(entity, player)
        }.forEach { entity ->
            val pos = entity.getLerpedPos(tickDelta)
            val dist = pos.distanceTo(camera.pos)
            if (dist > max || dist < 0.01) return@forEach
            if (pos.subtract(camera.pos).dotProduct(look) < -0.1) return@forEach
            candidates.add(entity)
        }
        if (candidates.isEmpty()) {
            if (ghosts.size > 64) ghosts.clear()
            return
        }
        candidates.sortBy { it.squaredDistanceTo(camera.pos) }
        val drawn = min(candidates.size, MAX_BARS)

        rows.clear()
        for (index in 0 until drawn) {
            val entity = candidates[index]
            val pos = entity.getLerpedPos(tickDelta)
            val dist = pos.distanceTo(camera.pos)
            val alpha = ((max - dist) / FADE).coerceIn(0.0, 1.0).toFloat()
            if (alpha <= 0.02f) continue

            val maxHealth = entity.maxHealth.coerceAtLeast(1f)
            val health = entity.health.coerceIn(0f, maxHealth)
            val ratio = health / maxHealth
            val aura = aura(entity)
            val traits = traits(entity)
            val armor = entity.getAttributeValue(EntityAttributes.GENERIC_ARMOR)

            val row = Row()
            row.entity = entity
            row.pos = pos
            row.alpha = alpha
            row.ratio = ratio
            row.ghost = ghosts.getOrPut(entity.id) { HudBar.Smooth() }.update(ratio)
            row.low = ratio < 0.3f
            row.showArmor = MobInfoBarConfig.showArmor && armor > 0.0
            row.label = label(entity)
            row.auraText = aura?.first
            row.auraColor = aura?.second ?: 0
            row.traitsText = traits?.first
            row.traitsColor = traits?.second ?: 0
            row.hp = hpText(health, maxHealth, ratio)
            if (row.showArmor) {
                row.armorText = HudBar.number(armor)
                row.armorX = -(ICON + 2f + textRenderer.getWidth(row.armorText)) / 2f
            }
            rows.add(row)
        }
        if (rows.isEmpty()) return

        // One pass per layer. `VertexConsumerProvider.Immediate.getBuffer` finishes the layer that was
        // building as soon as a different layer is requested, so a buffer must never be held across a
        // layer switch — that is what used to throw "Not building!" here. Passes also keep panels behind
        // bars: translucent quads are distance-sorted inside a layer, so background and fill in one batch
        // could blend the panel on top of its own content.
        drawPanels(consumers, matrices, camera)
        drawBars(consumers, matrices, camera)
        drawIcons(consumers, matrices, camera, atlas)
        drawText(consumers, matrices, camera, textRenderer)
    }

    private fun drawPanels(
        consumers: VertexConsumerProvider.Immediate,
        matrices: MatrixStack,
        camera: Camera
    ) {
        if (MobInfoBarConfig.backgroundOpacity <= 0) return
        val vc = consumers.getBuffer(RenderLayer.getDebugFilledBox())
        val panel = (MobInfoBarConfig.backgroundOpacity * 255 / 100) shl 24
        for (row in rows) {
            val topY = when {
                row.auraText != null -> AURA_Y - 3f
                row.traitsText != null -> TRAITS_Y - 3f
                else -> NAME_Y - 3f
            }
            val bottomY = if (row.showArmor) ARMOR_Y + ICON else BAR_H
            billboard(matrices, row.entity, row.pos, camera)
            quad(vc, matrices, GROUP_LEFT - 4f, topY, -GROUP_LEFT + 4f, bottomY + 3f, Z_BACK, tint(panel, row.alpha))
            matrices.pop()
        }
        consumers.draw()
    }

    private fun drawBars(
        consumers: VertexConsumerProvider.Immediate,
        matrices: MatrixStack,
        camera: Camera
    ) {
        val vc = consumers.getBuffer(RenderLayer.getDebugFilledBox())
        val innerW = BAR_W - 2f
        for (row in rows) {
            billboard(matrices, row.entity, row.pos, camera)
            frame(vc, matrices, GROUP_LEFT + ICON, 0f, BAR_W, BAR_H, row.alpha)

            val filled = ceil(innerW * row.ratio).toInt()
            val ghostPx = ceil(innerW * row.ghost.coerceIn(0f, 1f)).toInt()
            if (ghostPx > filled) {
                quad(vc, matrices, GROUP_LEFT + ICON + 1f + filled, 1f, GROUP_LEFT + ICON + 1f + ghostPx, BAR_H - 1f, Z_GHOST, tint(GHOST, row.alpha))
            }
            fillRows(vc, matrices, GROUP_LEFT + ICON, BAR_W, BAR_H, row.ratio, row.low, row.alpha)
            matrices.pop()
        }
        consumers.draw()
    }

    private fun drawIcons(
        consumers: VertexConsumerProvider.Immediate,
        matrices: MatrixStack,
        camera: Camera,
        atlas: GuiAtlasManager
    ) {
        val container = atlas.getSprite(HEART_CONTAINER)
        val full = atlas.getSprite(HEART_FULL)
        val half = atlas.getSprite(HEART_HALF)
        val armorEmpty = atlas.getSprite(ARMOR_EMPTY)
        val armorFull = atlas.getSprite(ARMOR_FULL)
        val layerId = (container ?: full ?: half ?: armorEmpty ?: armorFull)?.atlasId ?: return
        val vc = consumers.getBuffer(RenderLayer.getTextPolygonOffset(layerId))
        for (row in rows) {
            billboard(matrices, row.entity, row.pos, camera)
            icon(vc, matrices, container, if (row.ratio < 0.6f) half else full, GROUP_LEFT, 0f, row.alpha)
            if (row.showArmor) icon(vc, matrices, armorEmpty, armorFull, row.armorX, ARMOR_Y, row.alpha)
            matrices.pop()
        }
        consumers.draw()
    }

    private fun drawText(
        consumers: VertexConsumerProvider.Immediate,
        matrices: MatrixStack,
        camera: Camera,
        textRenderer: TextRenderer
    ) {
        val layer = TextRenderer.TextLayerType.POLYGON_OFFSET
        for (row in rows) {
            billboard(matrices, row.entity, row.pos, camera)
            val matrix = matrices.peek().positionMatrix
            if (row.label.isNotEmpty()) {
                textRenderer.draw(
                    row.label, -textRenderer.getWidth(row.label) / 2f, NAME_Y, tint(LABEL, row.alpha),
                    true, matrix, consumers, layer, 0, LIGHT
                )
            }
            val auraText = row.auraText
            if (auraText != null) {
                textRenderer.draw(
                    auraText, -textRenderer.getWidth(auraText) / 2f, AURA_Y, tint(row.auraColor, row.alpha),
                    true, matrix, consumers, layer, 0, LIGHT
                )
            }
            val traitsText = row.traitsText
            if (traitsText != null) {
                textRenderer.draw(
                    traitsText, -textRenderer.getWidth(traitsText) / 2f, TRAITS_Y,
                    tint(row.traitsColor, row.alpha), true, matrix, consumers, layer, 0, LIGHT
                )
            }
            if (row.hp.isNotEmpty()) {
                textRenderer.draw(
                    row.hp, GROUP_LEFT + ICON + (BAR_W - textRenderer.getWidth(row.hp)) / 2f, 1f,
                    tint(LABEL, row.alpha), true, matrix, consumers, layer, 0, LIGHT
                )
            }
            if (row.showArmor) {
                textRenderer.draw(
                    row.armorText, row.armorX + ICON + 2f, ARMOR_Y, tint(LABEL, row.alpha),
                    true, matrix, consumers, layer, 0, LIGHT
                )
            }
            matrices.pop()
        }
        consumers.draw()
    }

    /** Pushes a camera-facing, uniformly scaled pixel space above [entity]; caller must pop. */
    /** Tall models swing limbs well above a 1.8-block hitbox; give the bar room in proportion. */
    private fun headroom(entity: LivingEntity): Float =
        0.32f + (entity.height - 1.8f).coerceAtLeast(0f) * 0.8f

    private fun billboard(matrices: MatrixStack, entity: LivingEntity, pos: Vec3d, camera: Camera) {
        matrices.push()
        val headroom = headroom(entity)
        matrices.translate(
            pos.x - camera.pos.x,
            pos.y + entity.height + headroom - camera.pos.y,
            pos.z - camera.pos.z
        )
        matrices.multiply(camera.rotation)
        val scale = BASE_SCALE * MobInfoBarConfig.scalePercent.coerceIn(ConfigBounds.MOB_INFO_SCALE_PERCENT) / 100f
        matrices.scale(scale, -scale, scale)
    }

    /** Container sprite then fill sprite, the layering that gives vanilla icons their outline. */
    private fun icon(
        vc: VertexConsumer,
        matrices: MatrixStack,
        container: Sprite?,
        fill: Sprite?,
        x: Float,
        y: Float,
        alphaMul: Float
    ) {
        if (container != null) {
            if (!loggedIcon) {
                loggedIcon = true
                FSTLog.log("MobInfoBar") {
                    "icon atlas=${container.atlasId} u=${container.getFrameU(0f)}..${container.getFrameU(1f)} v=${container.getFrameV(0f)}..${container.getFrameV(1f)}"
                }
            }
            drawSprite(vc, matrices, container, x, y, ICON, tint(0xFFFFFFFF.toInt(), alphaMul))
        }
        if (fill != null) drawSprite(vc, matrices, fill, x, y, ICON, tint(0xFFFFFFFF.toInt(), alphaMul))
    }

    /** 1 px outline with cut corners, like `HudBar.frame`. */
    private fun frame(vc: VertexConsumer, matrices: MatrixStack, x: Float, y: Float, w: Float, h: Float, alphaMul: Float) {
        quad(vc, matrices, x + 1f, y, x + w - 1f, y + 1f, Z_FRAME, tint(BORDER, alphaMul))
        quad(vc, matrices, x + 1f, y + h - 1f, x + w - 1f, y + h, Z_FRAME, tint(BORDER, alphaMul))
        quad(vc, matrices, x, y + 1f, x + 1f, y + h - 1f, Z_FRAME, tint(BORDER, alphaMul))
        quad(vc, matrices, x + w - 1f, y + 1f, x + w, y + h - 1f, Z_FRAME, tint(BORDER, alphaMul))
        quad(vc, matrices, x + 1f, y + 1f, x + w - 1f, y + h - 1f, Z_TRACK, tint(TRACK, alphaMul))
    }

    private fun fillRows(
        vc: VertexConsumer,
        matrices: MatrixStack,
        x: Float,
        w: Float,
        h: Float,
        ratio: Float,
        low: Boolean,
        alphaMul: Float
    ) {
        val top = if (low) LOW_TOP else FILL_TOP
        val bottom = if (low) LOW_BOTTOM else FILL_BOTTOM
        val innerX = x + 1f
        val innerY = 1f
        val innerW = w - 2f
        val innerH = (h - 2f).toInt()
        val filled = ceil(innerW * ratio.coerceIn(0f, 1f)).toInt()
        if (filled <= 0 || innerH <= 0) return
        for (row in 0 until innerH) {
            val t = if (innerH <= 1) 0f else row.toFloat() / (innerH - 1)
            quad(vc, matrices, innerX, innerY + row, innerX + filled, innerY + row + 1, Z_FILL, tint(lerp(top, bottom, t), alphaMul))
        }
        quad(vc, matrices, innerX, innerY, innerX + filled, innerY + 1f, Z_HILITE, tint(HIGHLIGHT, alphaMul))
    }

    private fun isTarget(entity: LivingEntity, viewer: LivingEntity): Boolean = when (entity) {
        viewer -> false
        is PlayerEntity -> MobInfoBarConfig.showPlayers
        is MobEntity -> true
        else -> false
    }

    /**
     * Aura read-out as (text, colour), or null when the entity carries none.
     *
     * Colour comes from [ElementType.color], so the line reads as the same element the damage numbers
     * use. The value is printed in **whole units** because that is the only resolution the server sends
     * (it re-syncs when the whole-number bucket changes), and because the reaction thresholds
     * (`STRONG` = 2, `ULTRA` = 4) sit exactly on whole numbers.
     */
    private fun aura(entity: LivingEntity): Pair<String, Int>? {
        if (!MobInfoBarConfig.showElementAura) return null
        val (element, units) = ElementAuraSync.peek(entity) ?: return null
        if (units <= 0f) return null
        val name = Text.translatable("element.simple_tweaks." + element.id).string
        return (name + " " + units.roundToInt()) to element.color
    }

    /**
     * Element · resistance · affix line, or null when the mob has neither — the same "no line, no space"
     * rule as [aura]. Colour: the element when there is one, else the first affix's colour.
     */
    private fun traits(entity: LivingEntity): Pair<String, Int>? {
        if (!MobInfoBarConfig.showMobTraits) return null
        if (entity !is MobEntity) return null
        val traits = MobTraitsSync.peek(entity) ?: return null
        val parts = ArrayList<String>(3)
        var color = 0xFFFFFF
        val element = traits.element
        if (element != null) {
            val head = StringBuilder(Text.translatable("element.simple_tweaks." + element.id).string)
            if (traits.resistancePercent > 0) head.append(' ').append(traits.resistancePercent).append('%')
            if (traits.resistTier > 0) head.append(' ').append(MobAffixes.roman(traits.resistTier))
            parts.add(head.toString())
            traits.secondaryElement?.let {
                parts.add(Text.translatable("mob_traits.simple_tweaks.secondary",
                    Text.translatable("element.simple_tweaks." + it.id).string).string)
            }
            traits.weakness?.let {
                parts.add(Text.translatable("mob_traits.simple_tweaks.weak",
                    Text.translatable("element.simple_tweaks." + it.id).string).string)
            }
            color = element.color
        }
        val affixes = MobAffixes.affixesOf(traits.affixMask)
        if (affixes.isNotEmpty()) {
            parts.add(affixes.joinToString(" ") { affix ->
                val tier = MobAffixes.tierFromPacked(traits.affixTiers, affix)
                val name = Text.translatable(affix.langKey()).string
                if (tier > 0) "$name ${MobAffixes.roman(tier)}" else name
            })
            if (element == null) color = affixes.first().color
        }
        if (parts.isEmpty()) return null
        return parts.joinToString(" ") to color
    }

    private fun label(entity: LivingEntity): String {
        // getDisplayName is already decorated with `[Lv.N]` by EntityDisplayNameMixin; adding the level
        // here as well printed it twice.
        val name = (entity.displayName ?: entity.name).string.replace('\n', ' ')
        return if (name.length > NAME_LIMIT) name.substring(0, NAME_LIMIT) + "…" else name
    }

    /** First value form that fits the track; mirrors `HudBar.fitText`/`fitNumber`. */
    private fun hpText(health: Float, maxHealth: Float, ratio: Float): String {
        val renderer = MinecraftClient.getInstance().textRenderer
        val options = when (MobInfoBarConfig.hpText) {
            MobInfoBarConfig.HpText.NONE -> return ""
            MobInfoBarConfig.HpText.PERCENT -> listOf("${(ratio * 100f).roundToInt()}%")
            MobInfoBarConfig.HpText.ABSOLUTE -> listOf(
                "${HudBar.number(health.toDouble())}/${HudBar.number(maxHealth.toDouble())}",
                "${HudBar.one(health.toDouble())}/${HudBar.one(maxHealth.toDouble())}",
                "${HudBar.zero(health.toDouble())}/${HudBar.zero(maxHealth.toDouble())}",
                "${HudBar.compact(health.toDouble())}/${HudBar.compact(maxHealth.toDouble())}",
            )
        }
        val innerW = BAR_W - 2f
        return options.firstOrNull { renderer.getWidth(it) <= innerW } ?: options.last()
    }

    /** GUI-atlas sprite in the current billboard space; [size] is the edge length in pixels. */
    private fun drawSprite(
        vc: VertexConsumer,
        matrices: MatrixStack,
        sprite: Sprite,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        z: Float = 0f
    ) {
        val m = matrices.peek().positionMatrix
        val a = ((color ushr 24) and 0xFF) / 255f
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        // GUI sprites are animation strips: `hud/heart/container` is 9x18 (two frames stacked), so the raw
        // min/max V spans both frames and squashing that into a 9x9 quad smears the icon darker.
        // getFrameU/V return the atlas UVs of the frame that is currently on screen.
        val u0 = sprite.getFrameU(0f)
        val u1 = sprite.getFrameU(1f)
        val v0 = sprite.getFrameV(0f)
        val v1 = sprite.getFrameV(1f)
        vc.vertex(m, x, y, z).color(r, g, b, a).texture(u0, v0).light(LIGHT)
        vc.vertex(m, x, y + size, z).color(r, g, b, a).texture(u0, v1).light(LIGHT)
        vc.vertex(m, x + size, y + size, z).color(r, g, b, a).texture(u1, v1).light(LIGHT)
        vc.vertex(m, x + size, y, z).color(r, g, b, a).texture(u1, v0).light(LIGHT)
    }

    private fun quad(
        vc: VertexConsumer,
        matrices: MatrixStack,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        z: Float,
        color: Int
    ) {
        val a = ((color ushr 24) and 0xFF) / 255f
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        WorldRenderer.renderFilledBox(
            matrices, vc,
            x1.toDouble(), y1.toDouble(), z.toDouble(),
            x2.toDouble(), y2.toDouble(), (z + THICK).toDouble(),
            r, g, b, a
        )
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        fun mix(shift: Int): Int {
            val ca = (a ushr shift) and 0xFF
            val cb = (b ushr shift) and 0xFF
            return (ca + ((cb - ca) * t).toInt()).coerceIn(0, 255)
        }
        return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private fun tint(color: Int, factor: Float): Int {
        val alpha = (((color ushr 24) and 0xFF) * factor).toInt().coerceIn(1, 255)
        return (alpha shl 24) or (color and 0xFFFFFF)
    }
}
