package org.rsmod.content.quests.barbariantraining

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The whirlpool in the lake above Baxtorian Falls (Wiki "Whirlpool (Baxtorian Falls)", transcript
 * resource `whirlpool.dialogue`): "Dive in".
 * - Before Otto's pyre ship lesson (`brut_craft_ship` 0): swept down the falls, about 6 damage,
 *   washed up on the river bank below.
 * - After it: into the Ancient Cavern (1768,5366,1, the RuneLite shortest-path transport). The
 *   first dive asks for confirmation (`brut_tried_pool`).
 * The way out (aged logs) and the cavern's stairs are generic transports (loc_transports.tsv).
 */
class BarbarianWhirlpool @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        for (pool in listOf(WhirlpoolLocs.whirlpool, WhirlpoolLocs.whirlpool_invis)) {
            onLocOpLabel(locTypes, pool, "Dive in") { dive() }
        }
    }

    private suspend fun ProtectedAccess.dive() {
        if (player.vars[BarbarianVarBits.craft_ship] < BarbarianTraining.LESSON_TAUGHT) {
            sweptAway()
            return
        }
        if (player.vars[BarbarianVarBits.tried_pool] == 0) {
            mesbox(
                "You realise that you are about to attempt entry an unknown and potentially " +
                    "hideously dangerous place, with no known exits. Doughty barbarian warriors " +
                    "have entered, never to return."
            )
            val enter =
                choice2(
                    "Yes, I wish to enter the unknown.",
                    true,
                    "No, I fear the unknown perils.",
                    false,
                    title = "Are you really sure you wish to enter?",
                )
            if (!enter) {
                mes("You decide that discretion is the better part of valour.")
                return
            }
            VarPlayerIntMapSetter.set(player, BarbarianVarBits.tried_pool, 1)
        }
        anim(WhirlpoolSeqs.jump)
        mes("You dive into the swirling maelstrom of the whirlpool.")
        delay(2)
        mes("You are swirled beneath the water, the darkness and pressure are overwhelming.")
        telejump(CAVERN_ENTRY)
        mes("Mystical forces guide you into a cavern below the whirlpool.")
    }

    private suspend fun ProtectedAccess.sweptAway() {
        anim(WhirlpoolSeqs.jump)
        mes("You are swept, out of control, through horrific underwater currents.")
        delay(2)
        mes("You are swirled beneath the water, dashed against sharp rocks.")
        telejump(RIVER_BANK)
        // Authored (not Wiki): the currents never finish the player off.
        val hp = stat(stats.hitpoints)
        if (hp > 1) {
            player.queueHit(delay = 0, type = HitType.Typeless, damage = minOf(SWEPT_DAMAGE, hp - 1))
        }
        mes("You find yourself on the banks of the river, far below the lake.")
    }

    private companion object {
        /** RuneLite shortest-path: whirlpool 25274 -> 1768 5366 1. */
        val CAVERN_ENTRY = CoordGrid(1768, 5366, 1)

        /**
         * Authored (not Wiki): the bank below the falls by the Tourist Information Centre; the same
         * shore the aged logs land on (shortest-path: 2531 3446 0).
         */
        val RIVER_BANK = CoordGrid(2531, 3446, 0)

        /** Wiki: "about 6 hitpoints of damage". */
        const val SWEPT_DAMAGE = 6
    }
}

internal object WhirlpoolLocs : LocReferences() {
    val whirlpool = find("brut_whirlpool")
    val whirlpool_invis = find("brut_whirlpool_invis")
}

internal object WhirlpoolSeqs : SeqReferences() {
    val jump = find("brut_player_jump_whirlpool")
}
