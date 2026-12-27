package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import kotlin.math.atan2
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyrequeHooks
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II's key pieces (ds2 125: "You now need to collect the four parts of the key").
 * Each piece has its own varbit, as in Quest Helper. Tristan's (Morytania) piece, `ds2_mory` (6107):
 * - 10: Reldo asked about Tristan.
 * - 15: the census records found (the red book in the library).
 * - 20: the book handed to Reldo; 25: he read it, so Port Phasmatys next (one conversation).
 * - 35: Sarah Corvo says it is buried in Mort Myre.
 * - 40: Ava says to make an orb (pipe, dragonstone, 2 molten glass).
 * - 46: the inert orb handed to Ava; 50: she gave back the locator orb (one conversation).
 * - 55: the piece dug up.
 *
 * The talk, the bookcase and the orb's making are the spec's (dragon_slayer_ii.toml, hooks in DragonSlayerIIHooks).
 * Here: the orb's Feel (a held op) and the dig (the shared dig spots). The dig spot is one of the Wiki's 24
 * (`ds2_mory_coord` = its index + 1). The orb's Feel costs 10 hitpoints, down to 1, and points the way.
 *
 * Simplified: the first spot lies past the Hollows rope bridge (In Search of the Myreque), the only way there, and
 * Dragon Slayer II doesn't need that quest. It is drawn only for a player who can cross the bridge then ([drawSpot]),
 * and a saved first spot without the bridge is drawn again at the next Feel, so nobody is left with a piece out of reach.
 *
 * TODO: Robert's Karamjan, Robert's Ungael (Vorkath: Ryan's call #4, and the voyage: call #1) and
 * Camorra's (Kourend crypt) pieces, then reforging the key.
 */
class Ds2Keys
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.mory: Int
        get() = player.vars[Ds2KeyVarBits.mory]

    private fun ProtectedAccess.setMory(value: Int) = VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory, value)

    override fun ScriptContext.startup() {
        onHeldOpLabel(objTypes, Ds2KeyObjs.orb, "Feel") { feelOrb() }
        QuestDigSpots.register { digPiece() }
    }
    /** Wiki: 10 hitpoints a use, never below 1; it pulls you towards the piece. */
    private fun ProtectedAccess.feelOrb() {
        val hp = stat(stats.hitpoints)
        if (hp > 1) statSub(stats.hitpoints, constant = (hp - 1).coerceAtMost(ORB_DAMAGE), percent = 0)
        mes("The locator orb is unstable and hurts you as you use it.") // Authored (not Wiki).
        // A saved spot past the bridge the player can't cross: drawn again (see the class notes).
        if (mory == ORB && player.vars[Ds2KeyVarBits.mory_coord] == BRIDGE_SPOT && !InSearchOfTheMyrequeHooks.bridgeMended(player)) {
            VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory_coord, drawSpot(bridge = false, random))
        }
        val spot = digSpot()
        // Also after the dig, for a lost piece while the pieces are open (Wiki, destroy: "You'll have to recover it from
        // Mort Myre"): the piece lies at the same spot again, and without the pull it could not be found.
        val lost = mory > ORB && player.ds2PiecesOpen() && !owns(Ds2KeyObjs.piece)
        if (spot == null || ds2 < KEYS || (mory != ORB && !lost)) {
            mes("The orb doesn't seem to be pulling you anywhere.") // Authored (not Wiki).
            return
        }
        if (player.coords.level == spot.level && player.coords.chebyshevDistance(spot) <= DIG_RANGE) {
            mes("The orb is pulling you down. The key piece must be buried right here.") // Authored (not Wiki).
        } else {
            mes("The orb pulls you to the ${direction(player.coords, spot)}.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.digSpot(): CoordGrid? = DIG_SPOTS.getOrNull(player.vars[Ds2KeyVarBits.mory_coord] - 1)

    private fun ProtectedAccess.digPiece(): Boolean {
        val spot = digSpot() ?: return false
        // Only while the pieces are open (ds2PiecesOpen: until the forge, and at 135 again with no dragon key).
        if (!player.ds2PiecesOpen() || mory < ORB) return false
        if (player.coords.level != spot.level || player.coords.chebyshevDistance(spot) > DIG_RANGE) return false
        // Wiki (destroy): "You'll have to recover it from Mort Myre." Owned already: none more, but a save that owns
        // it at the orb's stage still counts it, so it is never stuck.
        if (owns(Ds2KeyObjs.piece)) {
            if (mory == ORB) setMory(PIECE)
            DragonSlayerII.countPieces(player)
            return false
        }
        // Never to the ground: a dropped piece would not be owned, and the spot would give another.
        if (inv.isFull()) {
            mes("You don't have enough inventory space to take the key piece.") // Authored (not Wiki).
            return true
        }
        invAddOrDrop(objRepo, Ds2KeyObjs.piece)
        mes("You dig up a dragon key piece!") // Authored (not Wiki).
        if (mory == ORB) setMory(PIECE)
        DragonSlayerII.countPieces(player)
        return true
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    companion object {
        const val RELDO = 10
        const val CENSUS = 15
        const val BOOK_GIVEN = 20
        const val RELDO_READ = 25
        const val SARAH = 35
        const val AVA = 40
        const val ORB_GIVEN = 46
        const val ORB = 50
        const val PIECE = 55

        private const val ORB_DAMAGE = 10
        /** Tiles from the spot a dig still finds it (the spots are read off the Wiki's map). */
        const val DIG_RANGE = 2

        /** `ds2_mory_coord` of the spot past the Hollows rope bridge (the Wiki's "lone purple spot" across a bridge). */
        const val BRIDGE_SPOT = 1

        /** A spot's `ds2_mory_coord`: any of [DIG_SPOTS], but [BRIDGE_SPOT] only when [bridge] (the player can cross it). */
        fun drawSpot(bridge: Boolean, random: GameRandom): Int =
            random.of(if (bridge) BRIDGE_SPOT else BRIDGE_SPOT + 1, DIG_SPOTS.size)

        /** [drawSpot] for [player], by the bridge's own condition. */
        fun drawSpot(player: Player, random: GameRandom): Int = drawSpot(InSearchOfTheMyrequeHooks.bridgeMended(player), random)

        /**
         * The Wiki's 24 possible spots (File:Dragon Slayer II - Morytania key piece dig strategy.png),
         * read off the map at 4 px a tile from the BKR, CKS and BIP fairy rings: within about 2
         * tiles of the real ones.
         */
        val DIG_SPOTS: List<CoordGrid> =
            listOf(
                3494 to 3454,
                3414 to 3431, 3456 to 3432, 3443 to 3420,
                3426 to 3402, 3426 to 3396, 3412 to 3378, 3442 to 3369, 3420 to 3344,
                3455 to 3393, 3472 to 3395, 3478 to 3365, 3456 to 3350, 3500 to 3329,
                3476 to 3418, 3488 to 3408, 3518 to 3400, 3494 to 3389, 3500 to 3367,
                3518 to 3441, 3544 to 3438, 3566 to 3444, 3572 to 3419, 3536 to 3414,
            ).map { (x, z) -> CoordGrid(x, z, 0) }

        private val DIRECTIONS = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")

        fun direction(from: CoordGrid, to: CoordGrid): String {
            val angle = Math.toDegrees(atan2((to.x - from.x).toDouble(), (to.z - from.z).toDouble()))
            return DIRECTIONS[Math.floorMod(Math.round(angle / 45.0).toInt(), DIRECTIONS.size)]
        }
    }
}

internal object Ds2KeyObjs : ObjReferences() {
    val census = find("ds2_tristan_book")
    val inert_orb = find("ds2_orb_inert")
    val orb = find("ds2_orb")
    val piece = find("dragonkin_key_mory")
}

internal object Ds2KeyVarBits : VarBitReferences() {
    val mory = find("ds2_mory")
    val mory_coord = find("ds2_mory_coord")
    val frem = find("ds2_frem")
}
