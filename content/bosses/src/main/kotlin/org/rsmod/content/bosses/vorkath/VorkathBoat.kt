package org.rsmod.content.bosses.vorkath

import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Temporary, until Dragon Slayer II opens: the way to Vorkath (specs/vorkath.toml) for every player, without the quest.
 * All of it goes when the quest opens and its own travel and Vorkath's quest gate come back.
 * - Torfinn's "Ungael" and "Rellekka" (op3) where the cache shows them (his travel and collect forms), both ways.
 * - His Talk-to offers the trip, one Authored line and an option, except while Dragon Slayer II wants him (the quest's
 *   own talk then runs as before): on the Rellekka docks while the quest is at its keys with the Fremennik part begun,
 *   on Ungael once the quest is at its keys. The Fremennik boat on Ungael (Travel) goes back too.
 * - No fee (no entry costs), and no quest value is written.
 * - A player in the quest between Brundt's word and the quest's own Vorkath is refused at the ice chunks (the arena's
 *   entry), one Authored line: the quest's Vorkath waits for them there.
 * The quest's numbers and tiles are its own (quests dragonslayer2/Ds2Ungael and DragonSlayerII); the strict route test,
 * which sees both modules, keeps these equal to them.
 */
public class VorkathBoat : PluginScript() {
    override fun ScriptContext.startup() {
        OpInterceptors.register(TorfinnClaim())
        onOpLoc1(VorkathBoatLocs.boat) { toRellekka() }
        BossEntryOverrides[VorkathScript.KEY] = {
            if (player.vars[VorkathBoatVarBits.frem] in FREM_TALKED until FREM_DEFEATED) {
                mes("Vorkath is waiting for you on the island; your quest comes first.") // Authored (not Wiki).
                true
            } else {
                false
            }
        }
    }

    /** Torfinn's Talk-to and op3 for anyone the quest doesn't want. */
    private inner class TorfinnClaim : OpInterceptors.NpcOp {
        private val rellekka by lazy { VorkathBoatNpcs.rellekka.map { it.id }.toSet() }
        private val rellekkaTravel by lazy { VorkathBoatNpcs.rellekkaTravel.map { it.id }.toSet() }
        private val ungael by lazy { VorkathBoatNpcs.ungael.map { it.id }.toSet() }

        override val auditName: String = "Vorkath: Torfinn's boat"

        override fun auditCovers(type: UnpackedNpcType, coords: CoordGrid, op: Int): Boolean =
            when (op) {
                1 -> type.id in rellekka || type.id in ungael
                3 -> type.id in rellekkaTravel || type.id in ungael
                else -> false
            }

        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean {
            val ids = setOf(npc.id, npc.visType.id)
            return when (op) {
                InteractionOp.Op1 ->
                    (ids.any { it in rellekka } && !questWantsRellekka(player)) || (ids.any { it in ungael } && !questWantsUngael(player))
                InteractionOp.Op3 -> ids.any { it in rellekkaTravel || it in ungael }
                else -> false
            }
        }

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            val toUngael = npc.id in rellekka || npc.visType.id in rellekka
            if (op == InteractionOp.Op3) {
                if (toUngael) toUngael() else toRellekka()
                return
            }
            if (toUngael) offerUngael(npc) else offerRellekka(npc)
        }
    }

    /** The quest's Rellekka Torfinn: quest state at its keys, before the forge, with the Fremennik part begun. */
    private fun questWantsRellekka(player: Player): Boolean =
        player.vars[VorkathBoatVarBits.quest] in QUEST_KEYS until QUEST_FORGE && player.vars[VorkathBoatVarBits.frem] >= FREM_TALKED

    /** The quest's Ungael Torfinn: quest state at its keys or later. */
    private fun questWantsUngael(player: Player): Boolean = player.vars[VorkathBoatVarBits.quest] >= QUEST_KEYS

    private suspend fun ProtectedAccess.offerUngael(npc: Npc) {
        var go = false
        startDialogue(npc) {
            chatNpc(neutral, "I can sail you to Ungael, if you want to face the dragon there.") // Authored (not Wiki).
            go = choice2("Take me to Ungael.", true, "Not now.", false) // Authored (not Wiki).
        }
        if (go) toUngael()
    }

    private suspend fun ProtectedAccess.offerRellekka(npc: Npc) {
        var go = false
        startDialogue(npc) {
            chatNpc(neutral, "Ready to sail back to Rellekka?") // Authored (not Wiki).
            go = choice2("Yes, take me back.", true, "Not yet.", false) // Authored (not Wiki).
        }
        if (go) toRellekka()
    }

    private fun ProtectedAccess.toUngael() = telejump(ARRIVAL)

    private fun ProtectedAccess.toRellekka() = telejump(RELLEKKA)

    public companion object {
        /** Ds2Ungael's `ds2_frem` values: Brundt's word (TALKED) and the quest's Vorkath defeated (DEFEATED). */
        public const val FREM_TALKED: Int = 10
        public const val FREM_DEFEATED: Int = 30
        /** DragonSlayerII's quest states KEYS and FORGE. */
        public const val QUEST_KEYS: Int = 125
        public const val QUEST_FORGE: Int = 130
        /** Ds2Ungael's ARRIVAL (Ungael's landing) and RELLEKKA (the docks beside Torfinn). */
        public val ARRIVAL: CoordGrid = CoordGrid(2278, 4034, 0)
        public val RELLEKKA: CoordGrid = CoordGrid(2641, 3696, 0)
    }
}

internal object VorkathBoatNpcs : NpcReferences() {
    private val base = find("torfinn_rellekka")
    private val noTravel = find("torfinn_no_travel")
    private val travelRellekka = find("torfinn_travel_rellekka")
    private val collectRellekka = find("torfinn_collect_rellekka")
    private val baseUngael = find("torfinn_ungael")
    private val travelUngael = find("torfinn_travel_ungael")
    private val collectUngael = find("torfinn_collect_ungael")

    /** Torfinn on the Rellekka docks: his world spawn and each form the cache shows. */
    val rellekka = listOf(base, noTravel, travelRellekka, collectRellekka)
    /** His forms with "Ungael" (op3). */
    val rellekkaTravel = listOf(travelRellekka, collectRellekka)
    /** Torfinn on Ungael: his world spawn and each form; each form has "Rellekka" (op3). */
    val ungael = listOf(baseUngael, travelUngael, collectUngael)
}

internal object VorkathBoatLocs : LocReferences() {
    val boat = find("ungael_boat")
}

internal object VorkathBoatVarBits : VarBitReferences() {
    val quest = find("ds2")
    val frem = find("ds2_frem")
}
