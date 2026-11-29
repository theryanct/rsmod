package org.rsmod.content.quests.forgettabletale

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.BOARDS
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.PART1
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.PART2
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.PART3
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.ROOM2
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.ROOM3
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.ROOM4
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.ROOM5
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.TUNNEL
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.WIPED
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.giantdwarf.prepared
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Forgettable Tale...: the boarded-up tunnel south of Keldagrim's cart station (map square
 * 29_77). Three chasms (one map, level 1) and three story rooms (level 2):
 * - a chasm: search the box for square stones, set them in the dwarven machinery (the
 *   `forget_puzzleN` interface: click a junction once for green / upper track, twice for yellow /
 *   lower, three times to clear), ride the cart; a platform box gives more stones (the cart takes
 *   you back), a dead end or an unset junction stops it, the right path leads on. Each chasm takes
 *   three paths (the Wiki's Part 1-3 images).
 * - room 2: the Red Axe's conversation is overheard; room 4: two crates and a bookcase hold the
 *   three documents; room 6: Hreidmar's chaos dwarves, and Grunsh wipes your memory.
 *
 * The junction graphs are read off the Wiki's solution images (the client draws the tracks; it
 * doesn't route the cart). Logging out in the mines puts you back in Keldagrim with the progress
 * kept (Wiki). The cart into the tunnel: this server places `forget_train_return_cart` on the
 * tunnel track (2926,10159), since the cache map has no cart there. Simplified: the cart rides
 * and the room 6 scene are dialogue, not camera cutscenes.
 */
class ForgettableTaleMines
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ForgettableTale::class.java, "forgettable_tale") }

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, FtLocs.keldagrim_cart, "Ride") { rideIn() }
        onLocOpLabel(locTypes, FtLocs.chasm_cart, "Ride") { ride() }
        onLocOpLabel(locTypes, FtLocs.chasm_cart, "Return") { returnPrompt() }
        onLocOpLabel(locTypes, FtLocs.machinery, "Control") { control() }
        onLocOpLabel(locTypes, FtLocs.card_box, "Search") { searchStartBox() }
        onLocOpLabel(locTypes, FtLocs.chasm_entrance, "Go-through") { leaveChasm() }
        onLocOpLabel(locTypes, FtLocs.story_prev, "Enter") { toKeldagrim() }
        onLocOpLabel(locTypes, FtLocs.story_next, "Enter") { storyNext(it) }
        onLocOpLabel(locTypes, FtLocs.crate_admin, "Search") { section("Searching the crate with administrative info") }
        onLocOpLabel(locTypes, FtLocs.crate_letter, "Search") { searchLetter() }
        onLocOpLabel(locTypes, FtLocs.crate_report, "Search") { searchReport() }
        onLocOpLabel(locTypes, FtLocs.bookcase, "Search") { searchBookcase() }
        for (stone in listOf(FtObjs.stone_green, FtObjs.stone_yellow)) {
            for (label in listOf("Destroy", "Drop")) {
                onHeldOpLabel(objTypes, stone, label) { section("Attempting to drop a square stone") }
            }
        }
        for (puzzle in PATHS.indices) {
            for ((index, button) in FtComponents.switches[puzzle].withIndex()) {
                onIfModalButton(button) { clickSwitch(puzzle, index) }
            }
            onIfModalButton(FtComponents.ok[puzzle]) { ifClose() }
        }
        onPlayerLogin {
            placeCart()
            // Wiki: logging out in the mines puts you back in the city, progress kept.
            if (inMines(player.coords)) player.coords = KELDAGRIM_RETURN
        }
    }

    private fun placeCart() {
        if (locRepo.findExact(CART_TILE, FtLocs.keldagrim_cart) != null) return
        locRepo.add(CART_TILE, FtLocs.keldagrim_cart, Int.MAX_VALUE, LocAngle.North, LocShape.CentrepieceStraight)
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.ftState

    private fun ProtectedAccess.setState(value: Int) {
        player.setFtState(value)
    }

    private fun ProtectedAccess.bit(varbit: VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int = 1) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    /** The chasm the player is solving (0-2), or -1. */
    private fun ProtectedAccess.puzzle(): Int =
        when (state) {
            in BOARDS..PART3 -> 0
            ROOM3 -> 1
            ROOM5 -> 2
            else -> -1
        }

    private suspend fun ProtectedAccess.section(title: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(title).prepared(random)
        startDialogue { QuestDialogueRunner(hooks, FT_SPEAKERS).run(this, nodes) }
    }

    /* Into and out of the mines */

    private suspend fun ProtectedAccess.rideIn() {
        if (state < BOARDS) {
            mes("The tunnel is boarded up.") // authored
            return
        }
        if (state >= WIPED) {
            mes("You can't remember why you would want to go down there.") // authored
            return
        }
        if (player.worn[org.rsmod.game.type.obj.Wearpos.RightHand.slot] != null ||
            player.worn[org.rsmod.game.type.obj.Wearpos.LeftHand.slot] != null
        ) {
            // Wiki: "need both hands free".
            mes("You need both hands free to ride the cart.") // authored
            return
        }
        when (state) {
            ROOM2 -> enterRoom2()
            ROOM4 -> telejumpNear(ROOM4_ARRIVE)
            else -> {
                telejumpNear(CHASM_START)
                if (state == BOARDS) {
                    setState(TUNNEL)
                    section("Entering the tunnel")
                }
            }
        }
    }

    private fun ProtectedAccess.toKeldagrim() {
        telejumpNear(KELDAGRIM_RETURN)
    }

    private suspend fun ProtectedAccess.returnPrompt() {
        var back = false
        section("Returning to Keldagrim on the cart", SimpleQuestHooks(options = mapOf("Yes." to { back = true })))
        if (back) toKeldagrim()
    }

    private suspend fun ProtectedAccess.leaveChasm() {
        when (puzzle()) {
            1 -> enterRoom2()
            2 -> telejumpNear(ROOM4_ARRIVE)
            else -> toKeldagrim()
        }
    }

    /* The chasms */

    private fun ProtectedAccess.held(green: Boolean): Int =
        invTotal(inv, if (green) FtObjs.stone_green else FtObjs.stone_yellow)

    private fun ProtectedAccess.placed(value: Int): Int = FtVarBits.switches.count { player.vars[it] == value }

    private fun ProtectedAccess.refreshCounters() {
        setBit(FtVarBits.green_left, (held(green = true) - placed(GREEN)).coerceAtLeast(0))
        setBit(FtVarBits.yellow_left, (held(green = false) - placed(YELLOW)).coerceAtLeast(0))
    }

    private fun ProtectedAccess.redraw(puzzle: Int) {
        refreshCounters()
        runClientScript(SCRIPT_SET_SWITCHES, puzzle + 1)
        runClientScript(SCRIPT_GREEN_COUNTER, FtComponents.green_counter[puzzle].packed)
        runClientScript(SCRIPT_YELLOW_COUNTER, FtComponents.yellow_counter[puzzle].packed)
    }

    private suspend fun ProtectedAccess.control() {
        val puzzle = puzzle()
        if (puzzle < 0 || (held(green = true) == 0 && held(green = false) == 0)) {
            section("Attempting to control the dwarven machinery without any square stones")
            return
        }
        ifOpenMainModal(FtInterfaces.puzzles[puzzle])
        // The junctions and OK have no static click events: enable them (else the clicks drop).
        for (button in FtComponents.switches[puzzle] + FtComponents.ok[puzzle]) {
            ifSetEvents(button, -1..-1, IfEvent.Op1)
        }
        runClientScript(SCRIPT_INIT_TRACKS, puzzle + 1)
        runClientScript(SCRIPT_INIT_SWITCHES, puzzle + 1)
        redraw(puzzle)
    }

    /** Wiki: once for green, twice for yellow, three times to take the stone out. */
    private fun ProtectedAccess.clickSwitch(puzzle: Int, index: Int) {
        if (puzzle() != puzzle) return
        val varbit = FtVarBits.switches[index]
        val current = player.vars[varbit]
        refreshCounters()
        val greenFree = player.vars[FtVarBits.green_left] + if (current == GREEN) 1 else 0
        val yellowFree = player.vars[FtVarBits.yellow_left] + if (current == YELLOW) 1 else 0
        val next =
            when (current) {
                0 -> if (greenFree > 0) GREEN else if (yellowFree > 0) YELLOW else 0
                GREEN -> if (yellowFree > 0) YELLOW else 0
                else -> 0
            }
        setBit(varbit, next)
        redraw(puzzle)
    }

    private suspend fun ProtectedAccess.ride() {
        val puzzle = puzzle()
        if (puzzle < 0) return
        when (val dest = route(PATHS[puzzle]) { player.vars[FtVarBits.switches[it]] }) {
            Dest.Blocked -> section("Riding the cart before the junction is switched")
            Dest.Dead -> section("Riding the cart to a dead end")
            Dest.Exit -> exit(puzzle)
            else -> {
                searchPlatformBox(puzzle, dest)
                section("Riding the cart back to the start")
            }
        }
    }

    private suspend fun ProtectedAccess.searchStartBox() {
        val puzzle = puzzle()
        if (puzzle < 0 || bit(FtVarBits.box_start)) {
            section("Searching a box again")
            return
        }
        val (green, yellow) = START_STONES[puzzle]
        giveStones(green, yellow)
        setBit(FtVarBits.box_start)
        if (puzzle == 0 && state < PART1) setState(PART1)
        section("Searching the first box" + SUFFIX[puzzle])
    }

    private suspend fun ProtectedAccess.searchPlatformBox(puzzle: Int, dest: Dest) {
        val varbit =
            when (dest) {
                Dest.Box1 -> FtVarBits.box1
                Dest.Box2 -> FtVarBits.box2
                else -> FtVarBits.box_empty
            }
        if (bit(varbit)) {
            section("Searching a box again")
            return
        }
        setBit(varbit)
        when (dest) {
            Dest.Box1 -> {
                val (green, yellow) = BOX1_STONES[puzzle]
                giveStones(green, yellow)
                if (puzzle == 0 && state < PART2) setState(PART2)
                section("Searching the second box" + SUFFIX[puzzle])
            }
            Dest.Box2 -> {
                val (green, yellow) = BOX2_STONES[puzzle]
                giveStones(green, yellow)
                if (puzzle == 0 && state < PART3) setState(PART3)
                section("Searching the third box" + SUFFIX[puzzle])
            }
            else -> section("Searching the fourth box")
        }
    }

    private fun ProtectedAccess.giveStones(green: Int, yellow: Int) {
        if (green > 0) invAdd(inv, FtObjs.stone_green, green, strict = false)
        if (yellow > 0) invAdd(inv, FtObjs.stone_yellow, yellow, strict = false)
        refreshCounters()
    }

    /** The chasm is crossed: the stones and junctions reset for the next one. */
    private fun ProtectedAccess.clearChasm() {
        invDel(inv, FtObjs.stone_green, held(green = true))
        invDel(inv, FtObjs.stone_yellow, held(green = false))
        for (varbit in FtVarBits.switches) setBit(varbit, 0)
        for (varbit in listOf(FtVarBits.box_start, FtVarBits.box1, FtVarBits.box2, FtVarBits.box_empty)) setBit(varbit, 0)
        refreshCounters()
    }

    private suspend fun ProtectedAccess.exit(puzzle: Int) {
        clearChasm()
        when (puzzle) {
            0 -> {
                setState(ROOM2)
                enterRoom2()
            }
            1 -> {
                setState(ROOM4)
                telejumpNear(ROOM4_ARRIVE)
            }
            else -> room6()
        }
    }

    /* The story rooms */

    private suspend fun ProtectedAccess.enterRoom2() {
        telejumpNear(ROOM2_ARRIVE)
        listen()
    }

    private suspend fun ProtectedAccess.listen() {
        if (bit(FtVarBits.room2_heard)) return
        val hooks =
            SimpleQuestHooks(
                rewrites = { text ->
                    // The conversation's last line: it's been heard (closing earlier replays it).
                    if (text.startsWith("Pesky human, huh?")) setBit(FtVarBits.room2_heard)
                    text
                }
            )
        section("Listening in on the Red Axe", hooks)
    }

    private suspend fun ProtectedAccess.storyNext(loc: BoundLocInfo) {
        val z = loc.coords.z
        when {
            z >= ROOM2_MIN_Z -> {
                if (state != ROOM2) return toKeldagrim()
                if (!bit(FtVarBits.room2_heard)) {
                    section("Attempting to enter the next room before the dialogue is finished")
                    listen()
                    return
                }
                setState(ROOM3)
                telejumpNear(CHASM_START)
                section("Entering the room")
            }
            z >= ROOM4_MIN_Z -> {
                if (state != ROOM4) return toKeldagrim()
                if (!bit(FtVarBits.room4_bookcase) || !bit(FtVarBits.room4_letter) || !bit(FtVarBits.room4_report)) {
                    section("Attempting to enter the next room without inspecting everything")
                    return
                }
                var deeper = false
                section("Entering the next room", SimpleQuestHooks(options = mapOf("Yes." to { deeper = true })))
                if (!deeper || state != ROOM4) return
                setState(ROOM5)
                telejumpNear(CHASM_START)
                section("Entering the room (2)")
            }
            else -> toKeldagrim()
        }
    }

    private suspend fun ProtectedAccess.searchLetter() {
        section("Searching the crate with the boatman's letter")
        if (state == ROOM4) setBit(FtVarBits.room4_letter)
        // Authored lines: the letter's text from the Wiki quest page (not the transcript).
        mesbox("I am writing to advise you that our secret preparations to the statue have been completed. All you need to do now is hit it with your boat. Take some gullible human along when you do, the mines are crawling with them these days.") // authored
        mesbox("The human will surely get the major blame. After this, the statue is going to be rebuilt in the image of our great director. You need not concern yourself with the how and why, but rest assured you will be compensated greatly.") // authored
        mesbox("Regards, Colonel Grimsson of the Red Axe") // authored
    }

    private suspend fun ProtectedAccess.searchReport() {
        section("Searching the third crate")
        if (state == ROOM4) setBit(FtVarBits.room4_report)
        // Authored lines: the report's text from the Wiki quest page (not the transcript).
        mesbox("Report on Intruder. We found a dwarf wandering in our mines. We weren't sure if he was a spy or simply an explorer, but we couldn't take any risks.") // authored
        mesbox("We decided to send him back with his memory wiped, rather than put him to use as one of our test subjects. We can't afford having to explain another mysterious disappearance at this point.") // authored
        mesbox("Additionally, we added something to the spell that would make him hungry for kebabs and thirsty for beer, so that whatever he can remember will be dismissed as the ravings of a drunken fool.") // authored
        mesbox("Grunsh did a good job, he seems to be fitting in well. Nevertheless, the spell seems to have...") // authored
    }

    private suspend fun ProtectedAccess.searchBookcase() {
        if (state != ROOM4 && !bit(FtVarBits.room4_bookcase)) {
            section("Searching other bookcases after finding the employee records")
            return
        }
        if (bit(FtVarBits.room4_bookcase)) {
            section("Searching the bookcase again")
        } else {
            section("Searching the bookcase")
            setBit(FtVarBits.room4_bookcase)
        }
        // Authored lines: the employee records from the Wiki quest page (not the transcript).
        mesbox("Red Axe Employee Records. Hreidmar, director of the Red Axe (employee #1): information classified.") // authored
        mesbox("Grimsson, the butcher of Barendir (employee #4297): once a soldier in the dwarven army, he made his way up the ranks to colonel and served with the Black Guard at Ice Mountain and in Kandarin.") // authored
        mesbox("At the battle of Barendir he mercilessly killed the trolls even as they retreated in defeat, and got his distinctive scar in a hand-to-hand battle with a particularly ferocious troll. After this battle Grimsson became more and more aggressive, even to his fellow dwarves.") // authored
        mesbox("Grunsh, Ogre Shaman (employee #38262): found lost and near death in the ice cold mountains above Keldagrim and taken in by the Red Axe, he turned out to be a powerful ogre shaman, steadfastly loyal to his rescuers.") // authored
        mesbox("Since dwarves cannot use magic, they must rely on other races as spellcasters. Grunsh fits the bill perfectly.") // authored
    }

    private suspend fun ProtectedAccess.room6() {
        telejumpNear(ROOM6_ARRIVE)
        val hooks =
            SimpleQuestHooks(
                rewrites = { text ->
                    // Grunsh's spell: you come to in Keldagrim.
                    if (text.startsWith("Er, what? Where am I?") && state == ROOM5) {
                        setState(WIPED)
                        telejumpNear(KELDAGRIM_RETURN)
                    }
                    text
                }
            )
        section("Room 6", hooks)
        if (state == ROOM5) {
            setState(WIPED)
            telejumpNear(KELDAGRIM_RETURN)
        }
    }

    /* Junction graphs */

    internal sealed class Dest {
        data class Junction(val index: Int) : Dest()

        object Box1 : Dest()

        object Box2 : Dest()

        /** Room 3's fourth box ("completely empty"). */
        object Empty : Dest()

        object Dead : Dest()

        object Exit : Dest()

        /** A junction on the path has no stone. */
        object Blocked : Dest()
    }

    internal companion object {
        const val GREEN = 1
        const val YELLOW = 2

        const val SCRIPT_GREEN_COUNTER = 1240
        const val SCRIPT_YELLOW_COUNTER = 1241
        const val SCRIPT_INIT_TRACKS = 1242
        const val SCRIPT_INIT_SWITCHES = 1243
        const val SCRIPT_SET_SWITCHES = 1244

        /** The tunnel track south of the station, in front of the boards (2926,10158). */
        val CART_TILE: CoordGrid = CoordGrid(2926, 10159, 0)
        val KELDAGRIM_RETURN: CoordGrid = CoordGrid(2926, 10161, 0)
        /** By the chasm cart (1864,4957), the machinery (1860,4955) and the box (1862,4954). */
        val CHASM_START: CoordGrid = CoordGrid(1862, 4956, 1)
        val ROOM2_ARRIVE: CoordGrid = CoordGrid(1868, 4983, 2)
        val ROOM4_ARRIVE: CoordGrid = CoordGrid(1898, 4965, 2)
        val ROOM6_ARRIVE: CoordGrid = CoordGrid(1862, 4939, 2)
        const val ROOM2_MIN_Z = 4975
        const val ROOM4_MIN_Z = 4955

        fun inMines(c: CoordGrid): Boolean = c.x in 1856..1919 && c.z in 4928..4991

        /** Section-title suffix of each chasm's box lines (repeated Wiki headings). */
        val SUFFIX = listOf("", " (2)", " (3)")

        /** (green, yellow) stones in the start box, the first and the second platform box. */
        val START_STONES = listOf(1 to 1, 1 to 2, 2 to 2)
        val BOX1_STONES = listOf(1 to 0, 1 to 0, 1 to 1)
        val BOX2_STONES = listOf(0 to 1, 1 to 0, 1 to 1)

        private fun j(c: Char) = Dest.Junction(c - 'a')

        private val D = Dest.Dead

        /** Per junction (a, b, ...): where green (upper) and yellow (lower) lead. */
        val PATHS: List<List<Pair<Dest, Dest>>> =
            listOf(
                listOf(
                    j('b') to j('c'), // a
                    j('d') to j('e'), // b
                    Dest.Box1 to j('f'), // c
                    D to Dest.Box2, // d (the top chest can't be reached)
                    Dest.Box2 to D, // e
                    j('g') to D, // f
                    Dest.Exit to j('h'), // g
                    D to D, // h
                ),
                listOf(
                    j('b') to j('c'), // a
                    j('d') to j('e'), // b
                    D to j('f'), // c
                    j('g') to j('j'), // d
                    D to Dest.Box1, // e
                    j('k') to j('h'), // f
                    D to j('i'), // g
                    D to D, // h
                    D to Dest.Empty, // i (the empty chest)
                    j('l') to D, // j
                    Dest.Box2 to D, // k
                    D to Dest.Exit, // l
                ),
                listOf(
                    j('b') to j('c'), // a
                    j('d') to D, // b
                    D to j('e'), // c
                    D to j('f'), // d
                    D to j('g'), // e
                    j('h') to Dest.Box1, // f
                    j('i') to D, // g
                    D to j('k'), // h
                    j('l') to D, // i
                    D to D, // j
                    j('n') to D, // k
                    Dest.Box2 to D, // l
                    D to D, // m
                    D to j('q'), // n
                    D to D, // o
                    D to D, // p
                    D to Dest.Exit, // q
                    D to D, // r
                    D to D, // s
                ),
            )

        /** Follows the junctions from `a`: [switch] gives each junction's stone (0 none). */
        fun route(graph: List<Pair<Dest, Dest>>, switch: (Int) -> Int): Dest {
            var at = 0
            repeat(graph.size + 1) {
                val (green, yellow) = graph[at]
                val next =
                    when (switch(at)) {
                        GREEN -> green
                        YELLOW -> yellow
                        else -> return Dest.Blocked
                    }
                if (next !is Dest.Junction) return next
                at = next.index
            }
            return Dest.Dead
        }
    }
}

