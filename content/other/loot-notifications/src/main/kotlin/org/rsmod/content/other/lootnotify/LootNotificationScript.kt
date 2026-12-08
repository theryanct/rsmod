package org.rsmod.content.other.lootnotify

import jakarta.inject.Inject
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.market.MarketPrices
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.features.lootNotifyThreshold
import org.rsmod.api.player.output.mes
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * OSRS loot drop notifications (Settings > Chat), as `::features` toggles because the All
 * Settings ones are client-only: "Valuable drop: <name> (<value> coins)" for a drop worth at least
 * the player's threshold (Grand Exchange price x count), "Untradeable drop: <name>" for an
 * untradeable one. Red, as in OSRS.
 */
class LootNotificationScript @Inject constructor(private val prices: MarketPrices) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcDropsEvent> { notify(hero, drops) }
    }

    private fun notify(player: Player, drops: List<Pair<UnpackedObjType, Int>>) {
        // Wiki (Settings): untradeable notifications only work with loot drop notifications on.
        if (!player.isFeatureOn(Feature.LootDropNotifications)) return
        val valuable = true
        val untradeable = player.isFeatureOn(Feature.UntradeableLootNotifications)
        for ((type, count) in drops) {
            val message = message(type, count, valuable, untradeable, player.lootNotifyThreshold) ?: continue
            player.mes(message)
        }
    }

    fun message(
        type: UnpackedObjType,
        count: Int,
        valuable: Boolean,
        untradeable: Boolean,
        threshold: Int,
    ): String? {
        if (!type.tradeable) {
            return if (untradeable) "<col=ef1020>Untradeable drop: ${label(type, count)}</col>" else null
        }
        if (!valuable) return null
        val value = (prices[type] ?: type.cost).toLong() * count
        if (value < threshold) return null
        return "<col=ef1020>Valuable drop: ${label(type, count)} (${"%,d".format(value)} coins)</col>"
    }

    private fun label(type: UnpackedObjType, count: Int): String =
        if (count > 1) "${"%,d".format(count)} x ${type.name}" else type.name
}
