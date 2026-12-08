package org.rsmod.api.player.features

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.stat.UnpackedStatType

/**
 * The `::features` menu and its helpers, shared by the commands and the Settings tab button (the
 * former "Bonds" button).
 */
@Singleton
public class FeatureMenu @Inject constructor(private val statTypes: StatTypeList) {
    /** Opens the toggle menu; must run inside a protected access. */
    public suspend fun open(access: ProtectedAccess): Unit = access.featureMenu()

    public fun toggle(player: Player, feature: Feature) {
        val enabled = !player.isFeatureOn(feature)
        player.setFeature(feature, enabled)
        player.mes("${feature.displayName}: ${onOff(enabled)}.")
    }

    /** Applies a typed rate (a number, or `reset`/`default`) to [stat] for [player]. */
    public fun applySkillRate(player: Player, stat: UnpackedStatType, input: String) {
        if (input.isEmpty()) {
            return
        }
        val isReset =
            input == "0" ||
                input.equals("reset", ignoreCase = true) ||
                input.equals("default", ignoreCase = true)
        if (isReset) {
            player.setSkillXpOverride(stat, null)
            player.mes("${stat.displayName} xp rate reset: ${describeSkillRate(player, stat)}.")
            return
        }
        val rate = input.removeSuffix("x").toDoubleOrNull()
        if (rate == null || !rate.isFinite() || rate < MIN_RATE || rate > MAX_RATE) {
            player.mes("Xp rate must be from $MIN_RATE to ${MAX_RATE.toInt()}, or 0 to reset.")
            return
        }
        player.setSkillXpOverride(stat, rate)
        player.mes("${stat.displayName} xp rate is now ${formatRate(player.skillXpRate(stat))}x.")
    }

    public fun describeSkillRate(player: Player, stat: UnpackedStatType): String {
        val rate = formatRate(player.skillXpRate(stat))
        return when {
            player.skillXpOverride(stat) != null -> "${rate}x (set)"
            skillXpDefault(stat) != null -> "${rate}x (default)"
            else -> "${rate}x (::xprate)"
        }
    }

    public fun findStat(name: String): UnpackedStatType? =
        skillStats().firstOrNull {
            it.internalName.equals(name, ignoreCase = true) ||
                it.displayName.equals(name, ignoreCase = true)
        }

    /**
     * Top level: one line per [FeatureCategory] that has features (data-driven from [Feature]),
     * then Rates, Reset all, Close. Every submenu ends with "Back" to return here.
     */
    private suspend fun ProtectedAccess.featureMenu() {
        while (true) {
            val categories =
                FeatureCategory.entries.filter { category -> Feature.entries.any { it.category == category } }
            val lines =
                categories.map { "${it.displayName}..." } +
                    listOf("Rates...", "Reset all features", "Close")
            val index = menu(title = "Features", hotkeys = false, choices = lines)
            when {
                index < categories.size -> categoryMenu(categories[index])
                index == categories.size -> ratesMenu()
                index == categories.size + 1 -> resetAll()
                else -> return
            }
        }
    }

    /** The toggles in one category, each with its current state. */
    private suspend fun ProtectedAccess.categoryMenu(category: FeatureCategory) {
        while (true) {
            val toggles = Feature.entries.filter { it.category == category }
            val extra =
                if (category == FeatureCategory.Loot) {
                    listOf("Valuable drop threshold: ${"%,d".format(player.lootNotifyThreshold)} coins...")
                } else {
                    emptyList()
                }
            val lines =
                toggles.map { "${it.displayName}: ${onOff(player.isFeatureOn(it))}" } + extra + listOf("Back")
            val index = menu(title = category.displayName, hotkeys = false, choices = lines)
            if (index < toggles.size) {
                toggle(player, toggles[index])
            } else if (index < toggles.size + extra.size) {
                val value = countDialog("Valuable drop threshold in coins (0 = default, 1):")
                player.setLootNotifyThreshold(value.takeIf { it > 0 })
                player.mes("Valuable drop threshold: ${"%,d".format(player.lootNotifyThreshold)} coins.")
            } else {
                return
            }
        }
    }

    private suspend fun ProtectedAccess.ratesMenu() {
        while (true) {
            val lines =
                listOf(
                    "Skill xp rates...",
                    "Slayer point multiplier: ${player.slayerPointMultiplier}x...",
                    "Minigame point multiplier: ${player.minigamePointMultiplier}x...",
                    "Thieving success: ${player.thievingSuccessLabel}...",
                    "Bosses: ${player.bossDifficulty.label}, auto-prayer " +
                        "${if (player.bossAutoPrayer) "on" else "off"}, drops ${player.bossDropMultiplier}x...",
                    "Back",
                )
            when (menu(title = "Rates", hotkeys = false, choices = lines)) {
                0 -> skillRateMenu()
                1 -> slayerPointsMenu()
                2 -> minigamePointsMenu()
                3 -> thievingSuccessMenu()
                4 -> bossMenu()
                else -> return
            }
        }
    }

    private suspend fun ProtectedAccess.resetAll() {
        val confirm =
            choice2(
                "Yes, reset every feature to its default.",
                true,
                "No, keep my settings.",
                false,
                title = "Reset all features?",
            )
        if (!confirm) {
            return
        }
        player.resetAllFeatures()
        player.mes("All features, xp rates and point multipliers are back to their defaults.")
    }

    private suspend fun ProtectedAccess.skillRateMenu() {
        val stats = skillStats()
        while (true) {
            val lines =
                stats.map { "${it.displayName}: ${describeSkillRate(player, it)}" } + listOf("Back")
            val index = menu(title = "Skill xp rates", hotkeys = false, choices = lines)
            if (index >= stats.size) {
                return
            }
            skillRateOptions(stats[index])
        }
    }

    /**
     * Rate picker for one skill. Numbers only (no typing letters: RuneLite key remapping swallows
     * them): presets cover the common rates including decimals, "Custom" takes a whole number
     * (0 = default), and "Reset to default" clears the override.
     */
    private suspend fun ProtectedAccess.skillRateOptions(stat: UnpackedStatType) {
        val presets = RATE_PRESETS.map { "${formatRate(it)}x" }
        val choices = presets + listOf("Custom (whole number)...", "Reset to default", "Back")
        val title = "${stat.displayName} xp rate: ${describeSkillRate(player, stat)}"
        val index = menu(title = title, hotkeys = false, choices = choices)
        when {
            index < presets.size -> setSkillRate(player, stat, RATE_PRESETS[index])
            index == presets.size -> {
                val value = countDialog("${stat.displayName} xp rate (whole number, 0 = default):")
                if (value == 0) {
                    resetSkillRate(player, stat)
                } else {
                    setSkillRate(player, stat, value.toDouble())
                }
            }
            index == presets.size + 1 -> resetSkillRate(player, stat)
            else -> return
        }
    }

    /** Slayer point multiplier: presets, a custom whole number, or reset to 1x. */
    private suspend fun ProtectedAccess.slayerPointsMenu() {
        val presets = SLAYER_POINT_PRESETS.map { "${it}x" }
        val choices = presets + listOf("Custom (whole number)...", "Reset to default (1x)", "Back")
        val title = "Slayer point multiplier: ${player.slayerPointMultiplier}x"
        val index = menu(title = title, hotkeys = false, choices = choices)
        when {
            index < presets.size -> setSlayerPoints(player, SLAYER_POINT_PRESETS[index])
            index == presets.size -> {
                val value = countDialog("Slayer point multiplier (whole number, 0 = default):")
                setSlayerPoints(player, value.takeIf { it > 0 })
            }
            index == presets.size + 1 -> setSlayerPoints(player, null)
            else -> return
        }
    }

    /** Bosses: difficulty (Normal = exact Wiki), auto protection prayer, drop multiplier. */
    private suspend fun ProtectedAccess.bossMenu() {
        while (true) {
            val lines =
                listOf(
                    "Difficulty: ${player.bossDifficulty.label}...",
                    "Auto protection prayer: ${if (player.bossAutoPrayer) "on" else "off"}",
                    "Drop multiplier: ${player.bossDropMultiplier}x...",
                    "Back",
                )
            when (menu(title = "Bosses", hotkeys = false, choices = lines)) {
                0 -> {
                    val all = BossDifficulty.entries
                    val choices =
                        all.map { "${it.label} (bosses hit for ${it.damagePercent}%)" } + "Back"
                    val index = menu(title = "Boss difficulty", hotkeys = false, choices = choices)
                    if (index in all.indices) {
                        player.setBossDifficulty(all[index])
                        player.mes("Boss difficulty is now ${player.bossDifficulty.label}.")
                    }
                }
                1 -> {
                    player.setBossAutoPrayer(!player.bossAutoPrayer)
                    val state = if (player.bossAutoPrayer) "on" else "off"
                    player.mes("Auto protection prayer against bosses is now $state.")
                }
                2 -> {
                    val presets = SLAYER_POINT_PRESETS.map { "${it}x" }
                    val choices = presets + listOf("Custom (whole number)...", "Reset to default (1x)", "Back")
                    val index =
                        menu(title = "Boss drops: ${player.bossDropMultiplier}x", hotkeys = false, choices = choices)
                    val value =
                        when {
                            index < presets.size -> SLAYER_POINT_PRESETS[index]
                            index == presets.size ->
                                countDialog("Boss drop multiplier (whole number, 0 = default):").takeIf { it > 0 }
                            index == presets.size + 1 -> null
                            else -> continue
                        }
                    if (value != null && value > MAX_BOSS_DROP_MULTIPLIER) {
                        player.mes("The boss drop multiplier must be from 1 to $MAX_BOSS_DROP_MULTIPLIER.")
                    } else {
                        player.setBossDropMultiplier(value)
                        player.mes("Boss drop multiplier is now ${player.bossDropMultiplier}x.")
                    }
                }
                else -> return
            }
        }
    }

    /** Minigame point multiplier (global): presets, a custom whole number, or reset to 1x. */
    private suspend fun ProtectedAccess.minigamePointsMenu() {
        val presets = SLAYER_POINT_PRESETS.map { "${it}x" }
        val choices = presets + listOf("Custom (whole number)...", "Reset to default (1x)", "Back")
        val title = "Minigame point multiplier: ${player.minigamePointMultiplier}x"
        val index = menu(title = title, hotkeys = false, choices = choices)
        when {
            index < presets.size -> setMinigamePoints(player, SLAYER_POINT_PRESETS[index])
            index == presets.size -> {
                val value = countDialog("Minigame point multiplier (whole number, 0 = default):")
                setMinigamePoints(player, value.takeIf { it > 0 })
            }
            index == presets.size + 1 -> setMinigamePoints(player, null)
            else -> return
        }
    }

    /**
     * Ryan: thieving success multiplier on the final chance (after gloves/cape/diary), capped at
     * 100%. Presets, "never fail", a custom value in tenths (15 = 1.5x), or reset to 1x.
     */
    private suspend fun ProtectedAccess.thievingSuccessMenu() {
        val presets = THIEVING_SUCCESS_PRESETS.map { it.first }
        val choices =
            presets + listOf("Never fail", "Custom (tenths: 15 = 1.5x)...", "Reset to default (1x)", "Back")
        val title = "Thieving success: ${player.thievingSuccessLabel}"
        val index = menu(title = title, hotkeys = false, choices = choices)
        when {
            index < presets.size -> player.setThievingSuccessTenths(THIEVING_SUCCESS_PRESETS[index].second)
            index == presets.size -> player.setThievingSuccessTenths(THIEVING_NEVER_FAIL)
            index == presets.size + 1 -> {
                val value = countDialog("Thieving success in tenths (15 = 1.5x, 0 = default):")
                player.setThievingSuccessTenths(value.takeIf { it > 0 })
            }
            index == presets.size + 2 -> player.setThievingSuccessTenths(null)
            else -> return
        }
        player.mes("Thieving success is now ${player.thievingSuccessLabel}.")
    }

    private fun setMinigamePoints(player: Player, multiplier: Int?) {
        if (multiplier != null && multiplier > MAX_MINIGAME_POINT_MULTIPLIER) {
            player.mes(
                "The minigame point multiplier must be from 1 to $MAX_MINIGAME_POINT_MULTIPLIER."
            )
            return
        }
        player.setMinigamePointMultiplier(multiplier)
        player.mes("Minigame point multiplier is now ${player.minigamePointMultiplier}x.")
    }

    private fun setSlayerPoints(player: Player, multiplier: Int?) {
        if (multiplier != null && multiplier > MAX_SLAYER_POINT_MULTIPLIER) {
            player.mes("The Slayer point multiplier must be from 1 to $MAX_SLAYER_POINT_MULTIPLIER.")
            return
        }
        player.setSlayerPointMultiplier(multiplier)
        player.mes("Slayer point multiplier is now ${player.slayerPointMultiplier}x.")
    }

    private fun setSkillRate(player: Player, stat: UnpackedStatType, rate: Double) {
        if (rate < MIN_RATE || rate > MAX_RATE) {
            player.mes("Xp rate must be from $MIN_RATE to ${MAX_RATE.toInt()}.")
            return
        }
        player.setSkillXpOverride(stat, rate)
        player.mes("${stat.displayName} xp rate is now ${formatRate(player.skillXpRate(stat))}x.")
    }

    private fun resetSkillRate(player: Player, stat: UnpackedStatType) {
        player.setSkillXpOverride(stat, null)
        player.mes("${stat.displayName} xp rate reset: ${describeSkillRate(player, stat)}.")
    }

    private fun skillStats(): List<UnpackedStatType> =
        statTypes.types.values.filter { it.internalName != "unreleased" }.sortedBy { it.id }

    private fun onOff(on: Boolean): String = if (on) "ON" else "OFF"

    private fun formatRate(rate: Double): String =
        rate.toBigDecimal().stripTrailingZeros().toPlainString()

    private companion object {
        private const val MIN_RATE = 0.01
        private const val MAX_RATE = 1000.0

        private val THIEVING_SUCCESS_PRESETS = listOf("1x" to 10, "1.5x" to 15, "2x" to 20, "5x" to 50)
        private val SLAYER_POINT_PRESETS = listOf(1, 2, 3, 5, 10)

        private val RATE_PRESETS =
            listOf(0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 5.0, 10.0, 25.0, 50.0, 100.0)
    }
}
