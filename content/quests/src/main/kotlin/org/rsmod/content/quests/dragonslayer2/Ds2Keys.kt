package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import kotlin.math.atan2
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FORGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.ghostsahoy.wearingGhostspeak
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II's key pieces (ds2 125: "You now need to collect the four parts of the key").
 * Each piece has its own varbit, as in Quest Helper. This file is Tristan's (Morytania) piece,
 * `ds2_mory` (6107):
 * - 10: Reldo asked about Tristan.
 * - 15: the census records found (the red book in the library).
 * - 20: the book handed to Reldo; 25: he read it, so Port Phasmatys next (one conversation).
 * - 35: Sarah Corvo says it is buried in Mort Myre.
 * - 40: Ava says to make an orb (pipe, dragonstone, 2 molten glass).
 * - 46: the inert orb handed to Ava; 50: she gave back the locator orb (one conversation).
 * - 55: the piece dug up.
 *
 * The dig spot is one of the Wiki's 24 (`ds2_mory_coord` = its index + 1). The orb's Feel costs
 * 10 hitpoints, down to 1, and points the way.
 *
 * TODO: Robert's Karamjan, Robert's Ungael (Vorkath: Ryan's call #4, and the voyage: call #1) and
 * Camorra's (Kourend crypt) pieces, then reforging the key.
 */
class Ds2Keys
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf(
            "Reldo" to Ds2KeyNpcs.reldo,
            "Sarah" to Ds2KeyNpcs.sarah,
            "Ava" to Ds2KeyNpcs.ava,
            "Ghost villager" to Ds2KeyNpcs.villager,
        )
    }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.mory: Int
        get() = player.vars[Ds2KeyVarBits.mory]

    private fun ProtectedAccess.setMory(value: Int) = VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory, value)

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, Ds2KeyNpcs.reldo, DRAGON_SLAYER_II, wants = { ds2 in KEYS until FORGE && mory < SARAH }) { talkReldo(it) }
            register(npcTypes, Ds2KeyNpcs.villager, DRAGON_SLAYER_II, wants = { ds2 in KEYS until FORGE && mory in RELDO_READ until SARAH && wearingGhostspeak() }) {
                runQuestSection(it, dialogue, "Talking to a ghost villager", speakers = speakers)
            }
            register(npcTypes, Ds2KeyNpcs.sarah, DRAGON_SLAYER_II, wants = { ds2 >= KEYS }) { talkSarah(it) }
            register(npcTypes, Ds2KeyNpcs.ava, DRAGON_SLAYER_II, wants = { ds2 in KEYS until FORGE && mory in SARAH until PIECE }) { talkAva(it) }
        }
        // Using the book on Reldo, or the inert orb on Ava, runs the same conversation.
        with(HandIns) {
            useOnTalk(Ds2KeyNpcs.reldo, Ds2KeyObjs.census)
            useOnTalk(Ds2KeyNpcs.ava, Ds2KeyObjs.inert_orb)
        }
        check(onLocOpLabel(locTypes, Ds2KeyLocs.bookcase, "Search") { searchBookcase() }) {
            "DS2: ds2_varrock_bookcase has no 'Search' op"
        }
        onOpHeldU(Ds2KeyObjs.pipe, Ds2KeyObjs.dragonstone) { blowOrb() }
        onHeldOpLabel(objTypes, Ds2KeyObjs.orb, "Feel") { feelOrb() }
        QuestDigSpots.register { digPiece() }
    }

    /* Reldo and the census records */

    private suspend fun ProtectedAccess.talkReldo(npc: Npc) {
        when {
            mory == 0 -> {
                var asked = false
                runQuestSection(npc, dialogue, "Talking to Reldo", SimpleQuestHooks(options = mapOf("Ask about Tristan." to { asked = true })), speakers)
                if (asked && mory == 0) setMory(RELDO)
            }
            mory < RELDO_READ && carries(Ds2KeyObjs.census) -> {
                var asked = false
                runQuestSection(npc, dialogue, "Talking to Reldo with the book", SimpleQuestHooks(options = mapOf("Ask about Tristan." to { asked = true })), speakers)
                if (asked && mory < RELDO_READ) {
                    invDel(inv, Ds2KeyObjs.census, count = 1)
                    setMory(BOOK_GIVEN)
                    setMory(RELDO_READ)
                }
            }
            mory < RELDO_READ -> runQuestSection(npc, dialogue, "Talking to him before finding the book", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Reldo again", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.searchBookcase() {
        if (ds2 < KEYS || mory !in RELDO until RELDO_READ || carries(Ds2KeyObjs.census)) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        runQuestSection(null, dialogue, "Finding the book")
        invAddOrDrop(objRepo, Ds2KeyObjs.census)
        if (mory == RELDO) setMory(CENSUS)
    }

    /* Sarah Corvo (a ghost: the amulet of ghostspeak) */

    private suspend fun ProtectedAccess.talkSarah(npc: Npc) {
        if (!wearingGhostspeak()) {
            startDialogue(npc) {
                // Authored (not Wiki): Ghosts Ahoy's ghost without the amulet.
                chatNpc(neutral, "Woooo wooo wooooo woooo")
                mesbox("You cannot understand the ghost.") // Authored (not Wiki).
            }
            return
        }
        if (mory in RELDO_READ until SARAH) {
            runQuestSection(npc, dialogue, "Talking to Sarah Corvo", speakers = speakers)
            if (mory in RELDO_READ until SARAH) setMory(SARAH)
            return
        }
        runQuestSection(npc, dialogue, "Talking to her again", speakers = speakers)
    }

    /* Ava and the locator orb */

    private suspend fun ProtectedAccess.talkAva(npc: Npc) {
        var asked = false
        val ask = mapOf("I need your help with a key piece." to suspend { asked = true })
        when {
            mory == SARAH -> {
                runQuestSection(npc, dialogue, "Talking to Ava", SimpleQuestHooks(options = ask), speakers)
                if (asked && mory == SARAH) setMory(AVA)
            }
            mory == AVA && carries(Ds2KeyObjs.inert_orb) -> {
                runQuestSection(npc, dialogue, "Talking to Ava after making the orb", SimpleQuestHooks(options = ask), speakers)
                if (asked && mory == AVA && carries(Ds2KeyObjs.inert_orb)) {
                    invDel(inv, Ds2KeyObjs.inert_orb, count = 1)
                    setMory(ORB_GIVEN)
                    invAddOrDrop(objRepo, Ds2KeyObjs.orb)
                    // The piece's resting place: one of the Wiki's 24 spots in Mort Myre.
                    VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory_coord, random.of(1, DIG_SPOTS.size))
                    setMory(ORB)
                }
            }
            mory == AVA -> runQuestSection(npc, dialogue, "Talking to her again before making the orb", SimpleQuestHooks(options = ask), speakers)
            else -> {
                val has = ownsOrb()
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("If the player has an orb already:" to { has }, "If the player lost their orb:" to { !has }),
                        options = ask,
                    )
                runQuestSection(npc, dialogue, "Talking to her again after receiving the orb", hooks, speakers)
                if (asked && !has) invAddOrDrop(objRepo, Ds2KeyObjs.orb)
            }
        }
        // TODO(final): her other options ("Devices, please." etc.) run Animal Magnetism's menu.
    }

    private fun ProtectedAccess.ownsOrb(): Boolean =
        invTotal(inv, Ds2KeyObjs.orb) > 0 || invTotal(bank, Ds2KeyObjs.orb) > 0

    /** Wiki: a glassblowing pipe on a cut dragonstone, with two molten glass, makes the inert orb. */
    private fun ProtectedAccess.blowOrb() {
        if (ds2 < KEYS || mory != AVA) {
            mes("Nothing interesting happens.")
            return
        }
        if (invTotal(inv, Ds2KeyObjs.molten_glass) < ORB_GLASS) {
            mes("You need two molten glass to make the orb.") // Authored (not Wiki).
            return
        }
        invDel(inv, Ds2KeyObjs.molten_glass, count = ORB_GLASS)
        invDel(inv, Ds2KeyObjs.dragonstone, count = 1)
        invAdd(inv, Ds2KeyObjs.inert_orb)
        mes("You craft a glass orb with the dragonstone in the centre.") // Authored (not Wiki).
    }

    /** Wiki: 10 hitpoints a use, never below 1; it pulls you towards the piece. */
    private fun ProtectedAccess.feelOrb() {
        val hp = stat(stats.hitpoints)
        if (hp > 1) statSub(stats.hitpoints, constant = (hp - 1).coerceAtMost(ORB_DAMAGE), percent = 0)
        mes("The locator orb is unstable and hurts you as you use it.") // Authored (not Wiki).
        val spot = digSpot()
        if (spot == null || ds2 < KEYS || mory != ORB) {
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
        if (ds2 < KEYS || mory < ORB) return false
        if (player.coords.level != spot.level || player.coords.chebyshevDistance(spot) > DIG_RANGE) return false
        // Wiki (destroy): "You'll have to recover it from Mort Myre."
        if (owns(Ds2KeyObjs.piece)) return false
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

        private const val ORB_GLASS = 2
        private const val ORB_DAMAGE = 10
        /** Tiles from the spot a dig still finds it (the spots are read off the Wiki's map). */
        const val DIG_RANGE = 2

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

internal object Ds2KeyNpcs : NpcReferences() {
    val reldo = find("reldo_normal")
    val villager = find("ahoy_ghost_villager")
    val sarah = find("sarah_corvo")
    val ava = find("anma_assistant")
}

internal object Ds2KeyLocs : LocReferences() {
    val bookcase = find("ds2_varrock_bookcase")
}

internal object Ds2KeyObjs : ObjReferences() {
    val census = find("ds2_tristan_book")
    val pipe = find("glassblowingpipe")
    val dragonstone = find("dragonstone")
    val molten_glass = find("molten_glass")
    val inert_orb = find("ds2_orb_inert")
    val orb = find("ds2_orb")
    val piece = find("dragonkin_key_mory")
}

internal object Ds2KeyVarBits : VarBitReferences() {
    val mory = find("ds2_mory")
    val mory_coord = find("ds2_mory_coord")
    val frem = find("ds2_frem")
}
