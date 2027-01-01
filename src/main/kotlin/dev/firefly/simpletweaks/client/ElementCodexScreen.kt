package dev.firefly.simpletweaks.client

import dev.firefly.simpletweaks.util.elements.ElementReaction
import dev.firefly.simpletweaks.util.elements.ElementReactions
import dev.firefly.simpletweaks.util.elements.ElementType
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.screen.Screen
import net.minecraft.text.Text
import net.minecraft.util.Formatting
import org.joml.Quaternionf

/**
 * 7 × 7 reaction matrix: row is the mark already on the target, column is the element that triggers it.
 *
 * Read-only and fully client-side (the table is static), so it needs no packet. Colour cells only carry
 * the trigger element's colour; the real information is in the hover tooltip, because a matrix that
 * printed numbers in 49 cells would be unreadable at this size.
 */
class ElementCodexScreen(private val parent: Screen?) : Screen(Text.translatable("gui.simple_tweaks.codex.title")) {

    companion object {
        private const val CELL = 25
        private const val LABEL_W = 48

        /** Diagonal headers need vertical room: the longest name is ~45 px wide, ~32 px at 45°. */
        private const val HEADER_H = 30
        private val ELEMENTS = ElementType.entries

        private const val KEY_PREFIX = "gui.simple_tweaks.codex."
        private const val PANEL_BG = 0xC0101010.toInt()
        private const val PANEL_BORDER = 0xFF555555.toInt()
        private const val EMPTY_CELL = 0x30FFFFFF
        private const val CELL_BORDER = 0x60FFFFFF
        private const val HEADER = 0xFFD0D0D0.toInt()
    }

    private fun gridWidth() = LABEL_W + CELL * ELEMENTS.size
    private fun gridX() = this.width / 2 - gridWidth() / 2
    private fun gridY() = this.height / 2 - (HEADER_H + CELL * ELEMENTS.size) / 2 + 6

    override fun render(context: DrawContext, mouseX: Int, mouseY: Int, delta: Float) {
        super.render(context, mouseX, mouseY, delta)
        val x = gridX()
        val y = gridY()
        val w = gridWidth()
        val h = HEADER_H + CELL * ELEMENTS.size

        context.fill(x - 8, y - 22, x + w + 8, y + h + 6, PANEL_BG)
        context.drawBorder(x - 8, y - 22, w + 16, h + 28, PANEL_BORDER)
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, y - 18, 0xFFFFFFFF.toInt())
        context.drawCenteredTextWithShadow(
            this.textRenderer,
            Text.translatable(KEY_PREFIX + "hint").formatted(Formatting.GRAY),
            this.width / 2,
            y + h - 1,
            HEADER,
        )

        // Column headers: the triggering element. Drawn at 45° up-left from each column's right edge
        // because a full name is twice as wide as one cell, so horizontal headers overlap each other.
        val matrices = context.matrices
        for (col in ELEMENTS.indices) {
            val element = ELEMENTS[col]
            val label = name(element)
            val cx = x + LABEL_W + col * CELL + CELL - 2
            matrices.push()
            matrices.translate(cx.toFloat(), y + HEADER_H - 3f, 0f)
            matrices.multiply(Quaternionf().rotationZ((Math.PI / 4).toFloat()))
            context.drawTextWithShadow(
                this.textRenderer,
                label,
                -this.textRenderer.getWidth(label),
                -4,
                element.color,
            )
            matrices.pop()
        }

        val hovered = cellAt(mouseX, mouseY, x, y)
        for (row in ELEMENTS.indices) {
            val mark = ELEMENTS[row]
            val ry = y + HEADER_H + row * CELL
            // Row label: the mark already applied.
            context.drawTextWithShadow(
                this.textRenderer,
                Text.translatable("element.simple_tweaks." + mark.id),
                x + 4,
                ry + CELL / 2 - 4,
                mark.color,
            )
            for (col in ELEMENTS.indices) {
                val trigger = ELEMENTS[col]
                val cx = x + LABEL_W + col * CELL
                val reaction = ElementReactions.of(mark, trigger)
                val fill = if (reaction == null) EMPTY_CELL else withAlpha(trigger.color, 0x9A)
                context.fill(cx, ry, cx + CELL - 1, ry + CELL - 1, fill)
                context.drawBorder(cx, ry, CELL, CELL, CELL_BORDER)
                if (hovered == row to col) {
                    context.drawBorder(cx - 1, ry - 1, CELL + 2, CELL + 2, 0xFFFFFFFF.toInt())
                }
                if (reaction != null) {
                    context.drawCenteredTextWithShadow(
                        this.textRenderer,
                        Text.literal(reaction.key.take(1).uppercase()),
                        cx + CELL / 2,
                        ry + CELL / 2 - 4,
                        0xFFFFFFFF.toInt(),
                    )
                }
            }
        }

        if (hovered != null) {
            val mark = ELEMENTS[hovered.first]
            val trigger = ELEMENTS[hovered.second]
            val reaction = ElementReactions.of(mark, trigger)
            val lines = if (reaction == null) {
                listOf(
                    Text.translatable(KEY_PREFIX + "none", name(mark), name(trigger))
                        .formatted(Formatting.GRAY)
                )
            } else {
                tooltip(mark, trigger, reaction)
            }
            context.drawTooltip(this.textRenderer, lines, mouseX, mouseY)
        }
    }

    private fun cellAt(mouseX: Int, mouseY: Int, x: Int, y: Int): Pair<Int, Int>? {
        val left = x + LABEL_W
        val top = y + HEADER_H
        if (mouseX < left || mouseY < top) return null
        val col = (mouseX - left) / CELL
        val row = (mouseY - top) / CELL
        if (col !in ELEMENTS.indices || row !in ELEMENTS.indices) return null
        return row to col
    }

    private fun tooltip(mark: ElementType, trigger: ElementType, reaction: ElementReaction): List<Text> {
        val lines = mutableListOf<Text>()
        lines.add(
            Text.translatable("reaction.simple_tweaks." + reaction.key)
                .formatted(Formatting.BOLD)
                .styled { it.withColor(trigger.color) }
        )
        lines.add(
            Text.translatable(KEY_PREFIX + "pair", name(mark), name(trigger))
                .formatted(Formatting.GRAY)
        )
        lines.add(Text.translatable(KEY_PREFIX + "damage", fmt(reaction.amplify)))
        if (reaction.quicken) lines.add(Text.translatable(KEY_PREFIX + "quicken", reaction.quickenTicks))
        lines.add(Text.translatable(KEY_PREFIX + "units", fmt(reaction.triggerUnits)))
        if (reaction.duration > 0) lines.add(Text.translatable(KEY_PREFIX + "duration", fmtTick(reaction.duration)))
        if (reaction.freezeTicks > 0) lines.add(Text.translatable(KEY_PREFIX + "freeze", fmtTick(reaction.freezeTicks)))
        if (reaction.slowTicks > 0) lines.add(Text.translatable(KEY_PREFIX + "slow", fmtTick(reaction.slowTicks), reaction.slownessAmplifier + 1))
        if (reaction.blindTicks > 0) lines.add(Text.translatable(KEY_PREFIX + "blind", fmtTick(reaction.blindTicks)))
        if (reaction.armorShredFraction > 0f) lines.add(Text.translatable(KEY_PREFIX + "shred", (reaction.armorShredFraction * 100).toInt()))
        return lines
    }

    private fun name(element: ElementType): Text = Text.translatable("element.simple_tweaks." + element.id)

    private fun fmt(value: Float): String =
        if (value == value.toInt().toFloat()) value.toInt().toString() else String.format(java.util.Locale.ROOT, "%.2f", value)

    private fun fmtTick(ticks: Int): String = String.format(java.util.Locale.ROOT, "%.1f", ticks / 20f)

    private fun withAlpha(color: Int, alpha: Int): Int = (alpha shl 24) or (color and 0xFFFFFF)

    override fun shouldPause(): Boolean = false

    override fun close() {
        this.client?.setScreen(parent)
    }
}
