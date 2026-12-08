package org.rsmod.content.minigames.castlewars

import jakarta.inject.Inject
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Castle Wars, Fishing Trawler style (Ryan 2026-12-08: group/PvP minigames are walk on, done,
 * rewards free; no npc opponents). Talking to Lanthus plays a game for you:
 * - it counts as a shut-out win: [WIN_TICKETS] tickets (the Wiki's non-Castle-Wars-world table),
 *   scaled by the minigame point multiplier, given only with room for them;
 * - it counts as an Ice Barrage on an opponent ([CastleWarsBarrageEvent]), so Ardougne Elite
 *   "Cast Ice Barrage on another player within Castle Wars." is done.
 * Lanthus's reward shop (Trade) stays with TeamRewardsScript, free. A player saved inside the old
 * game's area is put back in the lobby without the team cloaks on login.
 * All lines here are authored.
 */
class CastleWarsScript @Inject constructor(private val eventBus: EventBus) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(CwNpcs.lanthus) { playGame(it.npc) }
        onPlayerLogin { player.loginCleanup() }
    }

    private suspend fun ProtectedAccess.playGame(npc: Npc) {
        val count = player.minigamePoints(WIN_TICKETS)
        if (invAdd(inv, CwObjs.ticket, count).failure) {
            mes("You have no space for your Castle Wars tickets.") // Authored (not Wiki).
            return
        }
        mes("You receive $count Castle Wars ${if (count == 1) "ticket" else "tickets"}.") // Authored (not Wiki).
        eventBus.publish(CastleWarsBarrageEvent(player, player))
        startDialogue(npc) {
            chatNpc(happy, "Another victory for your side! Here are your tickets.") // Authored (not Wiki).
        }
    }

    private fun Player.loginCleanup() {
        if (!coords.inCastleWars()) return
        takeCloaks(this)
        coords = LOBBY
    }

    companion object {
        /** Wiki "Rewards", non-Castle-Wars worlds: a win with the enemy on 0. */
        const val WIN_TICKETS = 3

        /** The lobby, by the portals. */
        val LOBBY = CoordGrid(2440, 3089, 0)

        fun CoordGrid.inCastleWars(): Boolean =
            (x in 2368..2431 && z in 3072..3135) || (x in 2360..2432 && z in 9470..9540)

        fun takeCloaks(player: Player) {
            val cloaks =
                setOf(
                    CwObjs.cloak_saradomin.id,
                    CwObjs.cloak_zamorak.id,
                    CwObjs.banner_saradomin.id,
                    CwObjs.banner_zamorak.id,
                )
            val back = player.worn[Wearpos.Back.slot]
            if (back != null && back.id in cloaks) player.worn[Wearpos.Back.slot] = null
            val hand = player.worn[Wearpos.RightHand.slot]
            if (hand != null && hand.id in cloaks) player.worn[Wearpos.RightHand.slot] = null
            for (slot in player.inv.indices) {
                val obj = player.inv[slot] ?: continue
                if (obj.id in cloaks) player.inv[slot] = null
            }
        }
    }
}
