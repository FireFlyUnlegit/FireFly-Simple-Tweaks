package dev.firefly.simpletweaks.client

import dev.firefly.simpletweaks.core.config.ConfigBounds
import dev.firefly.simpletweaks.core.config.DamageIndicatorConfig
import dev.firefly.simpletweaks.core.config.GeneralConfig
import dev.firefly.simpletweaks.core.config.MobEnhancementConfig
import dev.firefly.simpletweaks.core.config.MobInfoBarConfig
import dev.firefly.simpletweaks.core.config.SimpleTweaksConfig
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.screen.Screen
import net.minecraft.client.gui.tooltip.Tooltip
import net.minecraft.client.gui.widget.ClickableWidget
import net.minecraft.client.gui.widget.ButtonWidget
import net.minecraft.client.gui.widget.TextFieldWidget
import net.minecraft.text.Text
import net.minecraft.util.Formatting
import kotlin.math.min

/**
 * In-game config screen: a category column on the left, the options of the selected category on the
 * right.
 *
 * Categories replace the old page tabs — a page split was forced by the 9-row height budget, and it
 * scattered one subsystem's options across numbering that meant nothing to a player. Everything below
 * the window is one scrollable column, so a category can grow past the visible height without a new
 * page appearing.
 *
 * Every widget writes through [SimpleTweaksConfig.save] immediately; [clearAndInit] then rebuilds the
 * widgets so labels and clamped values reflect what was stored.
 */
class SimpleTweaksConfigScreen(private val parent: Screen?) :
    Screen(Text.literal("FireFly's Simple Tweaks")) {

    private companion object {
        const val KEY_PREFIX = "gui.simple_tweaks.config."
        const val ROW_H = 18
        const val FIELD_W = 86
        const val SIDEBAR_X = 10
        const val SIDEBAR_W = 88
        const val SIDEBAR_TOP = 30
        const val SIDEBAR_ROW_H = 20
        const val PANEL_GAP = 8
        const val PANEL_TOP = 22

        val CATEGORIES = listOf(
            "section.general",
            "section.damage",
            "section.mob",
            "section.mobInfo",
            "section.hud",
            "section.movement",
        )

        fun key(name: String): Text = Text.translatable(KEY_PREFIX + name)
    }

    private var category = 0
    private var scroll = 0

    private var panelX = 0
    private var panelR = 0
    private var rowsTop = 0
    private var rowsBottom = 0

    /** Last-built rows: label plus the y it was drawn at, so [render] can stripe and truncate them. */
    private data class DrawnRow(val label: Text, val y: Int)

    private val drawn = mutableListOf<DrawnRow>()

    /** One option: its label is drawn by [render], its control is a widget created at a given y. */
    private class Option(val label: Text, val widget: (Int) -> ClickableWidget)

    /** Options of the current category, rebuilt on [init] so render and wheel input share one list. */
    private var options: List<Option> = emptyList()

    private fun controlX(): Int = panelR - 6 - FIELD_W

    private fun boolOption(name: String, get: () -> Boolean, set: (Boolean) -> Unit): Option =
        Option(key(name)) { y ->
            val on = get()
            ButtonWidget.builder(
                Text.translatable(KEY_PREFIX + if (on) "on" else "off")
                    .formatted(if (on) Formatting.GREEN else Formatting.DARK_GRAY),
            ) {
                set(!get())
                SimpleTweaksConfig.save()
                clearAndInit()
            }.dimensions(controlX(), y + 1, FIELD_W, ROW_H - 4).build()
        }

    /**
     * Numeric option as a text field: typing reaches any value inside [ConfigBounds], which clicking
     * +/- could not. Applies live and clamps; a partial entry (`-`, `.`) parses to null and is left
     * alone so the caret does not jump.
     */
    private fun numOption(
        name: String,
        get: () -> Double,
        set: (Double) -> Unit,
        min: Double,
        max: Double,
        raw: (Double) -> String = { value ->
            if (value == value.toInt().toDouble()) value.toInt().toString()
            else String.format(java.util.Locale.ROOT, "%.2f", value)
        },
    ): Option = Option(key(name)) { y ->
        val field = TextFieldWidget(
            this.textRenderer,
            controlX(),
            y + 1,
            FIELD_W,
            ROW_H - 4,
            key(name),
        ).apply {
            setMaxLength(12)
            text = raw(get())
            setChangedListener { input ->
                val parsed = input.trim().replace(',', '.').toDoubleOrNull() ?: return@setChangedListener
                if (!parsed.isFinite()) return@setChangedListener
                set(parsed.coerceIn(min, max))
                SimpleTweaksConfig.save()
            }
        }
        field.setTooltip(Tooltip.of(Text.translatable(KEY_PREFIX + "range", raw(min), raw(max))))
        field
    }

    /** A row that opens another screen instead of holding a value. */
    private fun buttonOption(name: String, widget: (Int) -> ClickableWidget): Option =
        Option(key(name)) { y -> widget(y) }

    private fun bool(name: String, get: () -> Boolean, set: (Boolean) -> Unit) = boolOption(name, get, set)

    private fun optionsOf(category: Int): List<Option> = when (category) {
        0 -> listOf(
            bool("cancelVanillaDamageIndicator", { GeneralConfig.cancelVanillaDamageIndicator }) {
                GeneralConfig.cancelVanillaDamageIndicator = it
            },
            bool("disableAnvilCostLimit", { GeneralConfig.disableAnvilCostLimit }) {
                GeneralConfig.disableAnvilCostLimit = it
            },
            numOption(
                "maxAnvilCost", { GeneralConfig.maxAnvilCost.toDouble() },
                { GeneralConfig.maxAnvilCost = it.toInt() },
                ConfigBounds.ANVIL_COST.first.toDouble(), ConfigBounds.ANVIL_COST.last.toDouble(),
            ),
            bool("disableEnchantmentTableLimit", { GeneralConfig.disableEnchantmentTableLimit }) {
                GeneralConfig.disableEnchantmentTableLimit = it
            },
            numOption(
                "maxEnchantmentPower", { GeneralConfig.maxEnchantmentPower.toDouble() },
                { GeneralConfig.maxEnchantmentPower = it.toInt() },
                ConfigBounds.ENCHANT_POWER.first.toDouble(), ConfigBounds.ENCHANT_POWER.last.toDouble(),
            ),
            bool("enabledEnchantmentColor", { GeneralConfig.enabledEnchantmentColor }) {
                GeneralConfig.enabledEnchantmentColor = it
            },
            bool("enabledSpecialParticles", { GeneralConfig.enabledSpecialParticles }) {
                GeneralConfig.enabledSpecialParticles = it
            },
            bool("enableSwordBlocking", { GeneralConfig.enableSwordBlocking }) {
                GeneralConfig.enableSwordBlocking = it
            },
        )

        1 -> listOf(
            bool("damageIndicator.enabled", { DamageIndicatorConfig.enabled }) {
                DamageIndicatorConfig.enabled = it
            },
            bool("damageIndicator.splitElemental", { DamageIndicatorConfig.splitElemental }) {
                DamageIndicatorConfig.splitElemental = it
            },
            numOption(
                "damageIndicator.minHealthChange", { DamageIndicatorConfig.minHealthChange },
                { DamageIndicatorConfig.minHealthChange = it },
                ConfigBounds.DAMAGE_MIN_HEALTH_CHANGE.start, ConfigBounds.DAMAGE_MIN_HEALTH_CHANGE.endInclusive,
                raw = {
                    if (it == it.toInt().toDouble()) it.toInt().toString()
                    else String.format(java.util.Locale.ROOT, "%.1f", it)
                },
            ),
            numOption(
                "damageIndicator.duration", { DamageIndicatorConfig.duration.toDouble() },
                { DamageIndicatorConfig.duration = it.toInt() },
                ConfigBounds.DAMAGE_DURATION.first.toDouble(), ConfigBounds.DAMAGE_DURATION.last.toDouble(),
            ),
            numOption(
                "damageIndicator.riseDuration", { DamageIndicatorConfig.riseDuration.toDouble() },
                { DamageIndicatorConfig.riseDuration = it.toInt() },
                ConfigBounds.DAMAGE_RISE.first.toDouble(), ConfigBounds.DAMAGE_RISE.last.toDouble(),
            ),
            numOption(
                "damageIndicator.maxDistance", { DamageIndicatorConfig.maxDistance.toDouble() },
                { DamageIndicatorConfig.maxDistance = it.toInt() },
                ConfigBounds.DAMAGE_DISTANCE.first.toDouble(), ConfigBounds.DAMAGE_DISTANCE.last.toDouble(),
            ),
            numOption(
                "damageIndicator.scale", { DamageIndicatorConfig.scale },
                { DamageIndicatorConfig.scale = it },
                ConfigBounds.DAMAGE_SCALE.start, ConfigBounds.DAMAGE_SCALE.endInclusive,
                raw = { String.format(java.util.Locale.ROOT, "%.1f", it) },
            ),
            numOption(
                "damageIndicator.yStartFactor", { DamageIndicatorConfig.yStartFactor },
                { DamageIndicatorConfig.yStartFactor = it },
                ConfigBounds.DAMAGE_Y_START.start, ConfigBounds.DAMAGE_Y_START.endInclusive,
                raw = { String.format(java.util.Locale.ROOT, "%.1f", it) },
            ),
            bool("damageIndicator.symbol", { DamageIndicatorConfig.symbol }) {
                DamageIndicatorConfig.symbol = it
            },
            bool("damageIndicator.percentageMode", { DamageIndicatorConfig.percentageMode }) {
                DamageIndicatorConfig.percentageMode = it
            },
            bool("damageIndicator.showShadow", { DamageIndicatorConfig.showShadow }) {
                DamageIndicatorConfig.showShadow = it
            },
            bool("damageIndicator.compactNumbers", { DamageIndicatorConfig.compactNumbers }) {
                DamageIndicatorConfig.compactNumbers = it
            },
        )

        2 -> listOf(
            bool("mobEnhancement.enabled", { MobEnhancementConfig.enabled }) {
                MobEnhancementConfig.enabled = it
            },
            bool("mobEnhancement.enchantmentsEnabled", { MobEnhancementConfig.enchantmentsEnabled }) {
                MobEnhancementConfig.enchantmentsEnabled = it
            },
            bool("mobEnhancement.levelsEnabled", { MobEnhancementConfig.levelsEnabled }) {
                MobEnhancementConfig.levelsEnabled = it
            },
            bool("mobEnhancement.elementsEnabled", { MobEnhancementConfig.elementsEnabled }) {
                MobEnhancementConfig.elementsEnabled = it
            },
            bool("mobEnhancement.affixesEnabled", { MobEnhancementConfig.affixesEnabled }) {
                MobEnhancementConfig.affixesEnabled = it
            },
            bool("mobEnhancement.bossEnabled", { MobEnhancementConfig.bossEnabled }) {
                MobEnhancementConfig.bossEnabled = it
            },
            numOption(
                "mobEnhancement.bossChancePercent", { MobEnhancementConfig.bossChancePercent.toDouble() },
                { MobEnhancementConfig.bossChancePercent = it.toInt() },
                ConfigBounds.BOSS_CHANCE_PERCENT.first.toDouble(), ConfigBounds.BOSS_CHANCE_PERCENT.last.toDouble(),
            ),
            numOption(
                "mobEnhancement.bossChunks", { MobEnhancementConfig.bossChunks.toDouble() },
                { MobEnhancementConfig.bossChunks = it.toInt() },
                ConfigBounds.BOSS_CHUNKS.first.toDouble(), ConfigBounds.BOSS_CHUNKS.last.toDouble(),
            ),
            bool("mobEnhancement.regenEnabled", { MobEnhancementConfig.regenEnabled }) {
                MobEnhancementConfig.regenEnabled = it
            },
            numOption(
                "mobEnhancement.levelUpOnHitPlayer", { MobEnhancementConfig.levelUpOnHitPlayer.toDouble() },
                { MobEnhancementConfig.levelUpOnHitPlayer = it.toInt() },
                ConfigBounds.LEVEL_UP_PERCENT.first.toDouble(), ConfigBounds.LEVEL_UP_PERCENT.last.toDouble(),
            ),
            numOption(
                "mobEnhancement.levelUpOnKill", { MobEnhancementConfig.levelUpOnKill.toDouble() },
                { MobEnhancementConfig.levelUpOnKill = it.toInt() },
                ConfigBounds.LEVEL_UP_PERCENT.first.toDouble(), ConfigBounds.LEVEL_UP_PERCENT.last.toDouble(),
            ),
            numOption(
                "mobEnhancement.levelUpWhenHurt", { MobEnhancementConfig.levelUpWhenHurt.toDouble() },
                { MobEnhancementConfig.levelUpWhenHurt = it.toInt() },
                ConfigBounds.LEVEL_UP_PERCENT.first.toDouble(), ConfigBounds.LEVEL_UP_PERCENT.last.toDouble(),
            ),
            numOption(
                "mobEnhancement.regenPercent", { MobEnhancementConfig.regenPercent.toDouble() },
                { MobEnhancementConfig.regenPercent = it.toInt() },
                ConfigBounds.MOB_REGEN_PERCENT.first.toDouble(), ConfigBounds.MOB_REGEN_PERCENT.last.toDouble(),
            ),
        )

        3 -> listOf(
            bool("mobInfoBar.enabled", { MobInfoBarConfig.enabled }) {
                MobInfoBarConfig.enabled = it
            },
            buttonOption("mobInfoBar.hpText") { y ->
                ButtonWidget.builder(key("mobInfoBar.hpText." + MobInfoBarConfig.hpText.name.lowercase())) {
                    MobInfoBarConfig.hpText = when (MobInfoBarConfig.hpText) {
                        MobInfoBarConfig.HpText.NONE -> MobInfoBarConfig.HpText.ABSOLUTE
                        MobInfoBarConfig.HpText.ABSOLUTE -> MobInfoBarConfig.HpText.PERCENT
                        MobInfoBarConfig.HpText.PERCENT -> MobInfoBarConfig.HpText.NONE
                    }
                    SimpleTweaksConfig.save()
                    clearAndInit()
                }.dimensions(controlX(), y + 1, FIELD_W, ROW_H - 4).build()
            },
            bool("mobInfoBar.showArmor", { MobInfoBarConfig.showArmor }) {
                MobInfoBarConfig.showArmor = it
            },
            bool("mobInfoBar.showPlayers", { MobInfoBarConfig.showPlayers }) {
                MobInfoBarConfig.showPlayers = it
            },
            bool("mobInfoBar.showElementAura", { MobInfoBarConfig.showElementAura }) {
                MobInfoBarConfig.showElementAura = it
            },
            bool("mobInfoBar.showMobTraits", { MobInfoBarConfig.showMobTraits }) {
                MobInfoBarConfig.showMobTraits = it
            },
            bool("mobInfoBar.hideVanillaName", { MobInfoBarConfig.hideVanillaName }) {
                MobInfoBarConfig.hideVanillaName = it
            },
            numOption(
                "mobInfoBar.backgroundOpacity", { MobInfoBarConfig.backgroundOpacity.toDouble() },
                { MobInfoBarConfig.backgroundOpacity = it.toInt().coerceIn(ConfigBounds.MOB_INFO_BACKGROUND) },
                ConfigBounds.MOB_INFO_BACKGROUND.first.toDouble(), ConfigBounds.MOB_INFO_BACKGROUND.last.toDouble(),
            ),
            numOption(
                "mobInfoBar.maxDistance", { MobInfoBarConfig.maxDistance },
                { MobInfoBarConfig.maxDistance = it },
                ConfigBounds.MOB_INFO_DISTANCE.start, ConfigBounds.MOB_INFO_DISTANCE.endInclusive,
                raw = { String.format(java.util.Locale.ROOT, "%.0f", it) },
            ),
            numOption(
                "mobInfoBar.scalePercent", { MobInfoBarConfig.scalePercent.toDouble() },
                { MobInfoBarConfig.scalePercent = it.toInt().coerceIn(ConfigBounds.MOB_INFO_SCALE_PERCENT) },
                ConfigBounds.MOB_INFO_SCALE_PERCENT.first.toDouble(), ConfigBounds.MOB_INFO_SCALE_PERCENT.last.toDouble(),
                raw = { it.toInt().toString() },
            ),
        )

        4 -> listOf(
            bool("barHealthHud", { GeneralConfig.barHealthHud }) {
                GeneralConfig.barHealthHud = it
            },
            numOption(
                "barDecimalPlaces", { GeneralConfig.barDecimalPlaces.toDouble() },
                { GeneralConfig.barDecimalPlaces = it.toInt().coerceIn(ConfigBounds.BAR_DECIMALS) },
                ConfigBounds.BAR_DECIMALS.first.toDouble(), ConfigBounds.BAR_DECIMALS.last.toDouble(),
                raw = { it.toInt().toString() },
            ),
            bool("barCompactNumbers", { GeneralConfig.barCompactNumbers }) {
                GeneralConfig.barCompactNumbers = it
            },
            bool("compactScientific", { GeneralConfig.compactScientific }) {
                GeneralConfig.compactScientific = it
            },
            bool("debugLogging", { GeneralConfig.debugLogging }) {
                GeneralConfig.debugLogging = it
            },
            buttonOption("attributeCaps") { y ->
                ButtonWidget.builder(key("attributeCaps.open")) {
                    client?.setScreen(AttributeCapsScreen(this))
                }.dimensions(controlX(), y + 1, FIELD_W, ROW_H - 4).build()
            },
        )

        else -> listOf(
            bool("autoSprintEnabled", { GeneralConfig.autoSprintEnabled }) {
                GeneralConfig.autoSprintEnabled = it
            },
            bool("autoSprintOmniSprint", { GeneralConfig.autoSprintOmniSprint }) {
                GeneralConfig.autoSprintOmniSprint = it
            },
        )
    }

    private fun visibleRows(): Int =
        ((rowsBottom - rowsTop) / ROW_H).coerceAtLeast(1)

    override fun init() {
        drawn.clear()
        panelX = SIDEBAR_X + SIDEBAR_W + PANEL_GAP
        panelR = this.width - 10
        rowsTop = PANEL_TOP + 26
        // Leaves room for the hint line, which is drawn inside the panel below the last row.
        rowsBottom = this.height - 62

        options = optionsOf(category)
        val visible = visibleRows()
        scroll = scroll.coerceIn(0, (options.size - visible).coerceAtLeast(0))

        // Category column. The open category is left inactive: it reads as "you are here" without a
        // separate highlight having to fight the button background.
        for ((index, name) in CATEGORIES.withIndex()) {
            val button = ButtonWidget.builder(key(name)) {
                if (category != index) {
                    category = index
                    scroll = 0
                    clearAndInit()
                }
            }.dimensions(SIDEBAR_X, SIDEBAR_TOP + index * SIDEBAR_ROW_H, SIDEBAR_W, SIDEBAR_ROW_H - 2).build()
            button.active = index != category
            addDrawableChild(button)
        }

        val last = min(options.size, scroll + visible)
        for (index in scroll until last) {
            val y = rowsTop + (index - scroll) * ROW_H
            val option = options[index]
            addDrawableChild(option.widget(y))
            drawn.add(DrawnRow(option.label, y))
        }

        addDrawableChild(
            ButtonWidget.builder(key("done")) { close() }
                .dimensions(this.width / 2 - 60, this.height - 30, 120, 20).build(),
        )
    }

    override fun renderBackground(context: DrawContext, mouseX: Int, mouseY: Int, delta: Float) {
        super.renderBackground(context, mouseX, mouseY, delta)
        val sidebarBottom = this.height - 36
        context.fill(SIDEBAR_X - 4, SIDEBAR_TOP - 6, SIDEBAR_X + SIDEBAR_W + 4, sidebarBottom, 0x66000000.toInt())
        context.fill(SIDEBAR_X - 4, SIDEBAR_TOP - 6, SIDEBAR_X - 3, sidebarBottom, 0x40FFFFFF)
        context.fill(SIDEBAR_X + SIDEBAR_W + 3, SIDEBAR_TOP - 6, SIDEBAR_X + SIDEBAR_W + 4, sidebarBottom, 0x40FFFFFF)
        context.fill(
            SIDEBAR_X - 2, SIDEBAR_TOP + category * SIDEBAR_ROW_H,
            SIDEBAR_X + SIDEBAR_W + 2, SIDEBAR_TOP + category * SIDEBAR_ROW_H + SIDEBAR_ROW_H - 2,
            0x40FFFFFF,
        )

        context.fill(panelX - 4, PANEL_TOP, panelR + 4, this.height - 36, 0x66000000.toInt())
        context.fill(panelX - 4, PANEL_TOP, panelX - 3, this.height - 36, 0x40FFFFFF)
        context.fill(panelR + 3, PANEL_TOP, panelR + 4, this.height - 36, 0x40FFFFFF)
    }

    override fun render(context: DrawContext, mouseX: Int, mouseY: Int, delta: Float) {
        super.render(context, mouseX, mouseY, delta)

        context.drawTextWithShadow(this.textRenderer, this.title, SIDEBAR_X, 12, 0xFFFFFF)
        context.drawTextWithShadow(
            this.textRenderer,
            key(CATEGORIES[category]),
            panelX, PANEL_TOP + 8, 0xFFD0D0,
        )

        // Rows: label on the left, control on the right (already placed by the widgets).
        val hovered = drawn.firstOrNull { mouseY >= it.y && mouseY < it.y + ROW_H }?.y
        for (row in drawn) {
            if (row.y == hovered) {
                context.fill(panelX - 4, row.y, panelR + 4, row.y + ROW_H - 1, 0x20FFFFFF)
            }
            context.drawTextWithShadow(
                this.textRenderer,
                truncate(row.label, controlX() - panelX - 12),
                panelX,
                row.y + 5,
                0xFFFFFF,
            )
            context.fill(panelX - 4, row.y + ROW_H - 1, panelR + 4, row.y + ROW_H, 0x18FFFFFF)
        }

        // Scrollbar: only when the category is taller than the panel, so its presence is informative.
        val total = options.size
        val visible = visibleRows()
        if (total > visible) {
            val trackTop = rowsTop
            val trackH = visible * ROW_H
            val thumbH = (trackH * visible / total).coerceAtLeast(8)
            val maxScroll = (total - visible).coerceAtLeast(1)
            val thumbY = trackTop + (trackH - thumbH) * scroll / maxScroll
            context.fill(panelR - 2, trackTop, panelR, trackTop + trackH, 0x30FFFFFF)
            context.fill(panelR - 2, thumbY, panelR, thumbY + thumbH, 0x90FFFFFF.toInt())
        }

        context.drawTextWithShadow(
            this.textRenderer,
            truncate(key("save_hint"), panelR - panelX),
            panelX,
            this.height - 52,
            0x707070,
        )
    }

    override fun mouseScrolled(
        mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double,
    ): Boolean {
        val total = options.size
        val visible = visibleRows()
        if (total <= visible) return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
        if (verticalAmount != 0.0) {
            val step = if (verticalAmount > 0) -1 else 1
            scroll = (scroll + step).coerceIn(0, total - visible)
            clearAndInit()
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    private fun truncate(text: Text, maxWidth: Int): Text {
        if (this.textRenderer.getWidth(text) <= maxWidth) return text
        val ellipsis = "..."
        val limit = (maxWidth - this.textRenderer.getWidth(ellipsis)).coerceAtLeast(1)
        return Text.literal(this.textRenderer.trimToWidth(text, limit).string + ellipsis)
    }

    override fun close() {
        this.client?.setScreen(parent)
    }

    override fun shouldPause(): Boolean = false
}
