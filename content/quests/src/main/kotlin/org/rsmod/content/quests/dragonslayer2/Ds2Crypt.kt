package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: Camorra's (Kourend) key piece, `ds2_zeah` (6106), as in Quest Helper:
 * - 20: Amelia points to the Shayzien Crypts.
 * - 25: the loose plaque on Camorra's tomb read (the busts can be taken: cache multilocs).
 * - 30: the busts placed right; the tomb opens.
 * - 35: the piece taken from the tomb.
 *
 * The crypt (levels 3 to 1 under the Graveyard of Heroes) needs a lit light source to enter (Wiki).
 * Its ladders are the generic ladder fallback's; the exit and Camorra's doors are bound here.
 *
 * The riddle (Transcript:Tomb (Dragon Slayer II)) seats the four heroes around a table: one of the
 * 24 seatings, kept in varp `ds2_crypt_riddle` (the seating's index + 1). Its sentences follow the
 * Wiki's example plaque for any seating; Quest Helper reads the north bust off "The one from X sat
 * at the north", the south off "opposite the one with the Y", the west off "The one with a Z
 * asked". A wrong answer sends the player back to the top floor with a new riddle (Wiki).
 *
 * TODO(final): the optional lead-in (Veos / Cabin Boy Herbert, Istoria and Imerominia in the
 * Library Historical Archive); the crypt's skeletons (world spawns; the zombies are in the quests
 * npcs.toml, placed from the Wiki map by area, for the Kourend Hard diary).
 */
class Ds2Crypt
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy { mapOf("Amelia" to Ds2CryptNpcs.amelia, "Jonathan" to Ds2CryptNpcs.jonathan) }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.zeah: Int
        get() = player.vars[Ds2CryptVarBits.zeah]

    private fun ProtectedAccess.setZeah(value: Int) = VarPlayerIntMapSetter.set(player, Ds2CryptVarBits.zeah, value)

    private val plinths by lazy {
        mapOf(
            PLINTH_NORTH to Ds2CryptVarBits.plinth_north,
            PLINTH_EAST to Ds2CryptVarBits.plinth_east,
            PLINTH_SOUTH to Ds2CryptVarBits.plinth_south,
            PLINTH_WEST to Ds2CryptVarBits.plinth_west,
        )
    }

    private val busts by lazy {
        mapOf(
            BUST_TRISTAN to Ds2CryptObjs.bust_tristan,
            BUST_CAMORRA to Ds2CryptObjs.bust_camorra,
            BUST_AIVAS to Ds2CryptObjs.bust_aivas,
            BUST_ROBERT to Ds2CryptObjs.bust_robert,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, Ds2CryptNpcs.amelia, DRAGON_SLAYER_II, wants = { ds2 >= KEYS && zeah < OPENED }) {
                val first = zeah < AMELIA
                runQuestSection(it, dialogue, if (first) "Talking to Amelia" else "Talking to Amelia again", speakers = speakers)
                if (first && zeah < AMELIA) setZeah(AMELIA)
            }
            default(npcTypes, Ds2CryptNpcs.amelia) { talkAmeliaStandard(it) }
            register(npcTypes, Ds2CryptNpcs.jonathan, DRAGON_SLAYER_II, wants = { ds2 >= KEYS && zeah < PIECE }) {
                runQuestSection(it, dialogue, "Talking to Jonathan", speakers = speakers)
            }
            default(npcTypes, Ds2CryptNpcs.jonathan) { talkJonathanStandard(it) }
        }
        check(onLocOpLabel(locTypes, Ds2CryptLocs.entry, "Enter") { enterCrypt() }) { "DS2: ds2_tomb_entry has no 'Enter' op" }
        check(onLocOpLabel(locTypes, Ds2CryptLocs.exit, "Climb-up") { telejump(SURFACE) }) { "DS2: ds2_tomb_exit has no 'Climb-up' op" }
        for (door in listOf(Ds2CryptLocs.door_l, Ds2CryptLocs.door_r)) {
            check(onLocOpLabel(locTypes, door, "Open") { passDoor(it) }) { "DS2: Camorra's tomb door has no 'Open' op" }
        }
        check(onLocOpLabel(locTypes, Ds2CryptLocs.tomb_inspect, "Inspect") { inspectTomb() }) { "DS2: no tomb 'Inspect' op" }
        check(onLocOpLabel(locTypes, Ds2CryptLocs.tomb_open, "Search") { searchTomb() }) { "DS2: no tomb 'Search' op" }
        for ((hero, loc) in listOf(BUST_TRISTAN to Ds2CryptLocs.bust_tristan, BUST_CAMORRA to Ds2CryptLocs.bust_camorra, BUST_AIVAS to Ds2CryptLocs.bust_aivas, BUST_ROBERT to Ds2CryptLocs.bust_robert)) {
            check(onLocOpLabel(locTypes, loc, "Take") { takeBust(hero) }) { "DS2: bust $hero has no 'Take' op" }
        }
        for (plinth in listOf(Ds2CryptLocs.plinth_tristan, Ds2CryptLocs.plinth_camorra, Ds2CryptLocs.plinth_aivas, Ds2CryptLocs.plinth_robert)) {
            check(onLocOpLabel(locTypes, plinth, "Take-from") { takeFromPlinth(it) }) { "DS2: plinth has no 'Take-from' op" }
        }
        // Item-on-loc: the plinths are multilocs; bind the empty child and the four bases.
        val plinthLocs = listOf(Ds2CryptLocs.plinth_empty, Ds2CryptLocs.plinth_north, Ds2CryptLocs.plinth_east, Ds2CryptLocs.plinth_south, Ds2CryptLocs.plinth_west)
        for (loc in plinthLocs) {
            for ((hero, bust) in busts) onOpLocU(loc, bust) { placeBust(it.loc, hero) }
        }
    }

    /* Amelia and Jonathan outside the quest (Transcript:Amelia, Transcript:Jonathan). */

    private suspend fun ProtectedAccess.talkAmeliaStandard(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello there.") // Wiki: Transcript:Amelia
            chatNpc(neutral, "Hello. Do you need something?") // Wiki: Transcript:Amelia
            chatPlayer(neutral, "Nope. Just thought I'd say hi.") // Wiki: Transcript:Amelia
        }
    }

    private suspend fun ProtectedAccess.talkJonathanStandard(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello there.") // Wiki: Transcript:Jonathan
            chatNpc(neutral, "Hello, lovely day we're having.") // Wiki: Transcript:Jonathan
            chatPlayer(neutral, "Same as every day really, the weather is very consistent around here.") // Wiki: Transcript:Jonathan
        }
    }

    /* The crypt */

    private suspend fun ProtectedAccess.enterCrypt() {
        if (!hasLight()) {
            mesbox("It's very dark down there. You'll need a light source to go in.") // Authored (not Wiki).
            return
        }
        telejump(CRYPT_TOP)
    }

    /** Held or worn lit light sources (Wiki "Light source"; the same list as Temple of Ikov's). */
    private fun ProtectedAccess.hasLight(): Boolean =
        Ds2CryptObjs.lights.any { carries(it) || invTotal(worn, it) > 0 }

    /** Camorra's doors: a south-edge wall on 9944, so through to 9943 and back. */
    private fun ProtectedAccess.passDoor(door: BoundLocInfo) {
        val inside = player.coords.z < door.coords.z
        telejump(CoordGrid(player.coords.x, if (inside) door.coords.z else door.coords.z - 1, door.coords.level))
    }

    /* The tomb and its riddle */

    private suspend fun ProtectedAccess.inspectTomb() {
        mesbox("Here lies Camorra Shayzien<br>Founder of Shayzien House.") // Wiki: Transcript:Tomb (Dragon Slayer II)
        if (ds2 < KEYS || zeah < AMELIA) return
        if (zeah < PLAQUE) {
            mesbox("As you inspect the inscription on the tomb, you notice that the plaque it is on is loose. You remove the plaque, revealing a second inscription.") // Wiki: Transcript:Tomb (Dragon Slayer II)
        }
        mesbox(riddleText(riddle()))
        if (zeah < PLAQUE) setZeah(PLAQUE)
    }

    /** The current seating (north, east, south, west), made on first reading. */
    private fun ProtectedAccess.riddle(): List<Int> {
        var index = player.vars[Ds2CryptVarps.riddle]
        if (index !in 1..SEATINGS.size) {
            index = random.of(1, SEATINGS.size)
            VarPlayerIntMapSetter.set(player, Ds2CryptVarps.riddle, index)
        }
        return SEATINGS[index - 1]
    }

    private fun ProtectedAccess.takeBust(hero: Int) {
        val bust = busts.getValue(hero)
        if (carries(bust) || plinths.values.any { player.vars[it] == hero }) {
            mes("You already have that bust.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, bust)
    }

    private fun ProtectedAccess.takeFromPlinth(loc: BoundLocInfo) {
        val varbit = plinths[loc.coords] ?: return
        val hero = player.vars[varbit]
        if (hero == 0) return
        VarPlayerIntMapSetter.set(player, varbit, 0)
        invAddOrDrop(objRepo, busts.getValue(hero))
    }

    private suspend fun ProtectedAccess.placeBust(loc: BoundLocInfo, hero: Int) {
        val varbit = plinths[loc.coords] ?: return
        if (zeah != PLAQUE || player.vars[varbit] != 0) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, busts.getValue(hero), count = 1)
        VarPlayerIntMapSetter.set(player, varbit, hero)
        val placed = SEAT_ORDER.map { player.vars[plinths.getValue(it)] }
        if (placed.any { it == 0 }) return
        if (placed == riddle()) {
            setZeah(OPENED)
            mes("You hear a click from Camorra's tomb.") // Authored (not Wiki).
            return
        }
        // Wiki: "you'll be teleported back to the top floor, and the puzzle resets and changes."
        for (varbit2 in plinths.values) VarPlayerIntMapSetter.set(player, varbit2, 0)
        for (bust in busts.values) while (carries(bust)) invDel(inv, bust, count = 1)
        VarPlayerIntMapSetter.set(player, Ds2CryptVarps.riddle, 0)
        mes("The busts slide off their plinths and the floor gives way beneath you!") // Authored (not Wiki).
        telejump(CRYPT_TOP)
    }

    private suspend fun ProtectedAccess.searchTomb() {
        if (zeah >= PIECE && owns(Ds2CryptObjs.piece)) {
            mes("You find nothing else in the tomb.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, Ds2CryptObjs.piece)
        objbox(Ds2CryptObjs.piece, "You find a dragon key piece in the tomb.") // Authored (not Wiki).
        if (zeah < PIECE) setZeah(PIECE)
        DragonSlayerII.countPieces(player)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    companion object {
        const val AMELIA = 20
        const val PLAQUE = 25
        const val OPENED = 30
        const val PIECE = 35

        /** The plinth/bust ids (cache multilocs): 1 Tristan, 2 Camorra, 3 Aivas, 4 Robert. */
        const val BUST_TRISTAN = 1
        const val BUST_CAMORRA = 2
        const val BUST_AIVAS = 3
        const val BUST_ROBERT = 4

        /** The plinths (map): north, east, south, west of the tomb, level 1. */
        val PLINTH_NORTH = CoordGrid(1503, 9941, 1) // Beside Quest Helper CryptPuzzle.java:229 (1504,9941,1); the exact tile is authored, off by 1 tiles (Manhattan).
        val PLINTH_EAST = CoordGrid(1506, 9938, 1) // Beside Quest Helper CryptPuzzle.java:230 (1506,9939,1); the exact tile is authored, off by 1 tiles (Manhattan).
        val PLINTH_SOUTH = CoordGrid(1503, 9936, 1) // Beside Quest Helper CryptPuzzle.java:231 (1504,9936,1); the exact tile is authored, off by 1 tiles (Manhattan).
        val PLINTH_WEST = CoordGrid(1501, 9938, 1) // Beside Quest Helper CryptPuzzle.java:232 (1501,9939,1); the exact tile is authored, off by 1 tiles (Manhattan).
        val SEAT_ORDER = listOf(PLINTH_NORTH, PLINTH_EAST, PLINTH_SOUTH, PLINTH_WEST)

        /** Beside the exit ladder (1483,9950,3) on the top floor; the surface beside the entrance. */
        val CRYPT_TOP = CoordGrid(1484, 9950, 3) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        val SURFACE = CoordGrid(1483, 3547, 0) // Beside Quest Helper DragonSlayerII.java:813 (1483,3548,0); the exact tile is authored, off by 1 tiles (Manhattan).

        /** Every seating: heroes at (north, east, south, west). */
        val SEATINGS: List<List<Int>> =
            buildList {
                val heroes = listOf(BUST_TRISTAN, BUST_CAMORRA, BUST_AIVAS, BUST_ROBERT)
                for (n in heroes) for (e in heroes - n) for (s in heroes - n - e) add(listOf(n, e, s, (heroes - n - e - s).single()))
            }

        private class Hero(val name: String, val town: String, val weapon: String, val article: String, val his: String, val him: String)

        private val HEROES =
            mapOf(
                BUST_TRISTAN to Hero("Tristan", "Karville", "sword", "a", "his", "him"),
                BUST_CAMORRA to Hero("Camorra", "Saranthium", "axe", "an", "her", "her"),
                BUST_AIVAS to Hero("Aivas", "Zartharim", "crossbow", "a", "his", "him"),
                BUST_ROBERT to Hero("Robert", "Arkney", "bow", "a", "his", "him"),
            )

        /**
         * The plaque for a seating, in the Wiki example's words (that one is Aivas north, Robert
         * east, Tristan south, Camorra west): each clue holds for the seating it is built from.
         */
        fun riddleText(seating: List<Int>): String {
            val (n, e, s, w) = seating.map { HEROES.getValue(it) }
            return "It was on that fateful day that they met, the heroes Robert, Camorra, Tristan and Aivas. " +
                "They came from across the land to sit at the round table and plan their victory. " +
                "${w.name} came from the town of ${w.town} and sat next to the one with ${n.article} ${n.weapon}. " +
                "The one from ${n.town} sat at the north of the table, opposite the one with the ${s.weapon}. " +
                "The one with ${w.article} ${w.weapon} asked the one to their right what the journey from ${s.town} was like. " +
                "Suddenly, ${n.name} stood up, surprising the one from ${e.town} on ${n.his} left. " +
                "${s.name} was showing off ${s.his} ${s.weapon} when the ${e.weapon} wielder next to ${s.him} called for silence. " +
                "By the end of the night the plan had been made and they prepared for the wars to come. But who sat where?"
        }
    }
}

internal object Ds2CryptNpcs : NpcReferences() {
    val amelia = find("shayzien_historian")
    val jonathan = find("hosidius_historian")
}

internal object Ds2CryptLocs : LocReferences() {
    val entry = find("ds2_tomb_entry")
    val exit = find("ds2_tomb_exit")
    val door_l = find("ds2_tomb_door_camorra_l")
    val door_r = find("ds2_tomb_door_camorra_r")
    val tomb_inspect = find("ds2_tombstone_camorra_inspect")
    val tomb_open = find("ds2_tombstone_camorra_open")
    val bust_tristan = find("ds2_tomb_bust_tristan_op")
    val bust_camorra = find("ds2_tomb_bust_camorra_op")
    val bust_aivas = find("ds2_tomb_bust_aivas_op")
    val bust_robert = find("ds2_tomb_bust_robert_op")
    val plinth_empty = find("ds2_tomb_plinth_empty")
    val plinth_north = find("ds2_tomb_plinth_north")
    val plinth_east = find("ds2_tomb_plinth_east")
    val plinth_south = find("ds2_tomb_plinth_south")
    val plinth_west = find("ds2_tomb_plinth_west")
    val plinth_tristan = find("ds2_tomb_plinth_tristan")
    val plinth_camorra = find("ds2_tomb_plinth_camorra")
    val plinth_aivas = find("ds2_tomb_plinth_aivas")
    val plinth_robert = find("ds2_tomb_plinth_robert")
}

internal object Ds2CryptObjs : ObjReferences() {
    val bust_tristan = find("ds2_bust_tristan")
    val bust_camorra = find("ds2_bust_camorra")
    val bust_aivas = find("ds2_bust_aivas")
    val bust_robert = find("ds2_bust_robert")
    val piece = find("dragonkin_key_zeah")
    val lights =
        listOf(
            find("lit_candle"),
            find("lit_black_candle"),
            find("torch_lit"),
            find("oil_lamp_lit"),
            find("candle_lantern_lit"),
            find("candle_lantern_black_lit"),
            find("oil_lantern_lit"),
            find("bullseye_lantern_lit"),
            find("tog_sapphire_lantern_lit"),
            find("cave_goblin_mining_helmet_lit"),
        )
}

internal object Ds2CryptVarBits : VarBitReferences() {
    val zeah = find("ds2_zeah")
    val plinth_north = find("ds2_plinth_north")
    val plinth_east = find("ds2_plinth_east")
    val plinth_south = find("ds2_plinth_south")
    val plinth_west = find("ds2_plinth_west")
}

internal object Ds2CryptVarps : VarpReferences() {
    val riddle = find("ds2_crypt_riddle")
}

internal object Ds2CryptVarpBuilds : VarpBuilder() {
    init {
        build("ds2_crypt_riddle") { temporary = false }
    }
}
