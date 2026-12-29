package org.rsmod.content.areas.misc.brimhavendungeon

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Brimhaven Dungeon (OSRS Wiki "Brimhaven Dungeon", "Saniboch", "Vines (Brimhaven Dungeon)",
 * "Stepping stones (Western Brimhaven Dungeon)"):
 *
 * - Saniboch (`tribesman_doorman`) takes 875 coins for one visit or 1,000,000 for permanent access
 *   (Transcript:Saniboch; cache varbits `karam_dungeon_entryfee` / `karam_dungeon_permanentaccess`).
 * - The entrance: the map places the op-less `dungeon_tree_closed`, and no multiloc offers the
 *   paid/unpaid trees per player, so [openEntrance] swaps it for `dungeon_tree_open` ("Enter") at
 *   startup. Entering spends a one-visit fee; unpaid players are sent to Saniboch (authored line).
 * - The five vines: going deeper needs an axe and the Wiki's Woodcutting level and completes the
 *   Karamja Medium task "Chop the vines to gain deeper access to Brimhaven Dungeon."; going out is
 *   free. Each vine's free direction is its `loc_transports.tsv` row (Shortest Path drops the
 *   axe-gated way in). Authored: every swing succeeds (the Wiki's cut-chance chart isn't modelled).
 * - The western lava stepping stones: from the north (deeper) 12 Agility, 7.5 xp either way, hopping
 *   the seven tiles the cache stones mark (GregHib/void's path). Either crossing completes "Cross
 *   the lava using the stepping stones within Brimhaven Dungeon."
 *
 * The exit, stairs and eastern stepping stones are data (generic-locs `loc_transports.tsv`); the
 * stairs task is credited in TransportFallback.
 */
class BrimhavenDungeon
@Inject
constructor(
    private val locRepo: LocRepository,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onGameStartup { openEntrance(locRepo) }
        onOpNpc1(BrimhavenNpcs.saniboch) { talk(it.npc) }
        onOpNpc3(BrimhavenNpcs.saniboch) { pay(it.npc) }
        onOpLoc1(BrimhavenLocs.entrance_open) { enter() }
        for (vine in VINES) onOpLoc1(vine.loc) { chopVine(vine) }
        onOpLoc1(BrimhavenLocs.stone_north) { crossStones(south = true) }
        onOpLoc1(BrimhavenLocs.stone_south) { crossStones(south = false) }
        // The inner pipe (21727) is an agility.tsv row; the entrance pipe (21728) waits for a source of its sides.
        logger.info { "Brimhaven Dungeon: entrance pipe not built (which end faces the entrance has no source)" }
    }

    /* Saniboch */

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Good day to you, Bwana.")
            while (true) {
                val pick =
                    choice4(
                        "Can I go through that door please?", 1,
                        "Where does this strange entrance lead?", 2,
                        "I'm impressed, that tree is growing on that shed.", 3,
                        "Good day to you too.", 4,
                    )
                when (pick) {
                    1 -> {
                        door()
                        return@startDialogue
                    }
                    2 -> {
                        chatPlayer(quiz, "Where does this strange entrance lead?")
                        chatNpc(neutral, "To a huge fearsome dungeon, populated by giants and strange dogs. Adventurers come from all around to explore its depths.")
                        chatNpc(neutral, "I know not what lies deeper in myself, for my skills in agility and woodcutting are inadequate.")
                    }
                    3 -> {
                        chatPlayer(neutral, "I'm impressed, that tree is growing on that shed.")
                        chatNpc(neutral, "My employer tells me it is an uncommon sort of tree called the Fyburglars tree.")
                    }
                    else -> {
                        chatPlayer(neutral, "Good day to you too.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /** Transcript:Saniboch, "Can I go through that door please?". */
    private suspend fun Dialogue.door() {
        chatPlayer(quiz, "Can I go through that door please?")
        if (paid()) {
            chatNpc(neutral, "Most certainly, you have already given me lots of nice coins.")
            return
        }
        chatNpc(neutral, "Most certainly, but I must charge you the sum of 875 coins first.")
        if (coins() < ENTRY_FEE) {
            when (choice2("I haven't got that much money with me.", false, "Can I pay you for permanent access?", true)) {
                false -> {
                    chatPlayer(neutral, "I haven't got that much money with me.")
                    riffRaff()
                }
                true -> permanent()
            }
            return
        }
        while (true) {
            val pick =
                choice4(
                    "Okay, here's 875 coins.", 1,
                    "Why is it worth the entry cost?", 2,
                    "Can I pay you for permanent access?", 3,
                    "Never mind.", 4,
                )
            when (pick) {
                1 -> {
                    chatPlayer(neutral, "Okay, here's 875 coins.")
                    payOnce()
                    return
                }
                2 -> {
                    chatPlayer(quiz, "Why is it worth the entry cost?")
                    chatNpc(neutral, "It leads to a huge fearsome dungeon, populated by giants and strange dogs. Adventurers come from all around to explore its depths.")
                    chatNpc(neutral, "I know not what lies deeper in myself, for my skills in agility and woodcutting are inadequate, but I hear tell of even greater dangers deeper in.")
                }
                3 -> {
                    permanent()
                    return
                }
                else -> {
                    chatPlayer(neutral, "Never mind.")
                    return
                }
            }
        }
    }

    /** Transcript:Saniboch, "Can I pay you for permanent access?". */
    private suspend fun Dialogue.permanent() {
        chatPlayer(quiz, "Can I pay you for permanent access?")
        chatNpc(neutral, "I suppose so, yes. My employer will let you in for free, forever, in exchange for 1,000,000 coins.")
        if (coins() < PERMANENT_FEE) {
            chatPlayer(neutral, "I haven't got 1,000,000 coins with me.")
            chatNpc(neutral, "Then perhaps you would rather pay 875 coins for one visit.")
            if (choice2("Okay, here's 875 coins.", true, "Never mind.", false)) {
                chatPlayer(neutral, "Okay, here's 875 coins.")
                if (coins() < ENTRY_FEE) riffRaff() else payOnce()
            }
            return
        }
        if (choice2("Okay, here's 1,000,000 coins.", true, "Never mind.", false)) {
            chatPlayer(neutral, "Okay, here's 1,000,000 coins.")
            payPermanent()
        }
    }

    /** Transcript:Saniboch, the right-click "Pay" option. */
    private suspend fun ProtectedAccess.pay(npc: Npc) {
        startDialogue(npc) {
            when {
                vars[BrimhavenVarBits.permanent_access] != 0 ->
                    chatNpc(neutral, "You have already given me lots of nice coins, you may go in.")
                vars[BrimhavenVarBits.entry_fee] != 0 -> {
                    chatNpc(neutral, "You have already given me lovely coins, so you may go in, and may your death be a glorious one!")
                    if (choice2("Okay, thanks.", false, "Can I pay you for permanent access?", true)) {
                        permanent()
                    } else {
                        chatPlayer(neutral, "Okay, thanks.")
                    }
                }
                coins() < ENTRY_FEE -> riffRaff()
                coins() < PERMANENT_FEE ->
                    if (choice2("Yes", true, "No", false, title = "Pay 875 coins to enter?")) payOnce()
                else ->
                    when (
                        choice3(
                            "Pay 875 coins to enter once", 1,
                            "Pay 1,000,000 coins for permanent access", 2,
                            "Cancel", 0,
                        )
                    ) {
                        1 -> payOnce()
                        2 -> payPermanent()
                    }
            }
        }
    }

    private suspend fun Dialogue.riffRaff() {
        chatNpc(neutral, "I'll want 875 coins to let you enter; this is a dungeon for the more wealthy discerning adventurer. Begone with you, riff raff.")
    }

    private suspend fun Dialogue.payOnce() {
        access.invDel(player.inv, objs.coins, ENTRY_FEE)
        vars[BrimhavenVarBits.entry_fee] = 1
        objbox(objs.coins, "You give Saniboch 875 coins.")
        chatNpc(neutral, "Many thanks. You may now pass the door. May your death be a glorious one!")
    }

    private suspend fun Dialogue.payPermanent() {
        access.invDel(player.inv, objs.coins, PERMANENT_FEE)
        vars[BrimhavenVarBits.permanent_access] = 1
        vars[BrimhavenVarBits.entry_fee] = 0
        objbox(objs.coins, "You give Saniboch 1,000,000 coins for permanent access to the dungeon.")
        chatNpc(neutral, "Many thanks. You may now pass the door as many times as you wish, and I will not charge you again. May your death be a glorious one!")
    }

    private fun Dialogue.paid(): Boolean =
        vars[BrimhavenVarBits.entry_fee] != 0 || vars[BrimhavenVarBits.permanent_access] != 0

    private fun Dialogue.coins(): Int = access.invTotal(player.inv, objs.coins)

    /* Entrance */

    private suspend fun ProtectedAccess.enter() {
        val permanent = vars[BrimhavenVarBits.permanent_access] != 0
        if (!permanent && vars[BrimhavenVarBits.entry_fee] == 0) {
            mes("Saniboch wants 875 coins before you can go in.") // Authored (not Wiki).
            return
        }
        if (!permanent) vars[BrimhavenVarBits.entry_fee] = 0
        delay(1)
        telejump(DUNGEON_LANDING)
    }

    /* Vines */

    private suspend fun ProtectedAccess.chopVine(vine: Vine) {
        // On the inner side: walk out through the vines by hand (Wiki: no axe or level needed).
        if (player.coords.chebyshevDistance(vine.inner) < player.coords.chebyshevDistance(vine.outer)) {
            delay(1)
            telejump(vine.outer)
            return
        }
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to cut through these vines.") // Authored (not Wiki).
            return
        }
        if (player.woodcuttingLvl < vine.level) {
            mes("You need a Woodcutting level of ${vine.level} to chop through these vines.") // Authored (not Wiki).
            return
        }
        mes("You swing your axe at the vines...") // Authored (not Wiki).
        anim(objTypes[axe].axeWoodcuttingAnim)
        delay(3)
        mes("You hack your way through the vines.") // Authored (not Wiki).
        telejump(vine.inner)
        diaries.complete(player, DiaryTask.KaramjaVines)
    }

    /* Lava stepping stones */

    private suspend fun ProtectedAccess.crossStones(south: Boolean) {
        if (south && player.agilityLvl < STONES_LEVEL) {
            mes("You need an Agility level of $STONES_LEVEL to cross these stepping stones.") // Authored (not Wiki).
            return
        }
        val path = if (south) STONE_PATH else STONE_PATH.reversed()
        telejump(path.first())
        spam("You carefully start crossing the stepping stones...") // Authored (not Wiki).
        for (tile in path.drop(1)) {
            anim(BrimhavenSeqs.stepping_stone_jump)
            delay(1)
            telejump(tile)
            delay(1)
        }
        statAdvance(stats.agility, STONES_XP)
        spam("... You safely cross to the other side.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.KaramjaLava)
    }

    /**
     * One vine at [loc]: [inner] and [outer] are its `loc_transports.tsv` row's origin and
     * destination (the data keeps only the axe-free way, out of the dungeon).
     */
    internal class Vine(val loc: LocType, val level: Int, val inner: CoordGrid, val outer: CoordGrid)

    companion object {
        /** Wiki "Saniboch". */
        const val ENTRY_FEE = 875
        const val PERMANENT_FEE = 1_000_000
        /** The dungeon exit's loc_transports.tsv origin (the tile in front of `karam_dungeon_exit`). */
        val DUNGEON_LANDING = CoordGrid(2713, 9564, 0)
        /** Cache: `dungeon_tree_closed` (op-less) in front of Saniboch. */
        val ENTRANCE = CoordGrid(2743, 3153, 0)
        /** Wiki "Stepping stones (Western Brimhaven Dungeon)". */
        const val STONES_LEVEL = 12
        const val STONES_XP = 7.5
        /**
         * North to south: the tile north of `karam_dungeon_stone1` (2649,9561), the stones and
         * `stonedisc` tiles, past `karam_dungeon_stone2` (2647,9558) to its south. GregHib/void
         * hops S,S,W,W,S,S,S.
         */
        val STONE_PATH =
            listOf(
                CoordGrid(2649, 9562, 0),
                CoordGrid(2649, 9561, 0),
                CoordGrid(2649, 9560, 0),
                CoordGrid(2648, 9560, 0),
                CoordGrid(2647, 9560, 0),
                CoordGrid(2647, 9559, 0),
                CoordGrid(2647, 9558, 0),
                CoordGrid(2647, 9557, 0),
            )

        /** Wiki "Vines (Brimhaven Dungeon)" levels by its map pins; rows from loc_transports.tsv. */
        internal val VINES by lazy {
            listOf(
                Vine(BrimhavenLocs.vine1, 10, CoordGrid(2689, 9564, 0), CoordGrid(2691, 9564, 0)),
                Vine(BrimhavenLocs.vine2, 27, CoordGrid(2683, 9570, 0), CoordGrid(2683, 9568, 0)),
                Vine(BrimhavenLocs.vine3, 22, CoordGrid(2674, 9499, 0), CoordGrid(2672, 9499, 0)),
                Vine(BrimhavenLocs.vine4, 34, CoordGrid(2676, 9479, 0), CoordGrid(2674, 9479, 0)),
                Vine(BrimhavenLocs.vine5, 34, CoordGrid(2695, 9482, 0), CoordGrid(2693, 9482, 0)),
            )
        }

        /** Swaps the op-less entrance tree for the "Enter" one (see the class KDoc). */
        fun openEntrance(locRepo: LocRepository) {
            val closed = locRepo.findExact(ENTRANCE, BrimhavenLocs.entrance_closed) ?: return
            locRepo.change(closed, BrimhavenLocs.entrance_open, Int.MAX_VALUE)
        }
    }
}

internal object BrimhavenNpcs : NpcReferences() {
    val saniboch = find("tribesman_doorman")
}

internal object BrimhavenLocs : LocReferences() {
    val entrance_closed = find("dungeon_tree_closed")
    val entrance_open = find("dungeon_tree_open")
    val vine1 = find("karam_dungeon_vineblocking1")
    val vine2 = find("karam_dungeon_vineblocking2")
    val vine3 = find("karam_dungeon_vineblocking3")
    val vine4 = find("karam_dungeon_vineblocking4")
    val vine5 = find("karam_dungeon_vineblocking5")
    val stone_north = find("karam_dungeon_stone1")
    val stone_south = find("karam_dungeon_stone2")
}

internal object BrimhavenVarBits : VarBitReferences() {
    val entry_fee = find("karam_dungeon_entryfee")
    val permanent_access = find("karam_dungeon_permanentaccess")
}

internal object BrimhavenSeqs : SeqReferences() {
    val stepping_stone_jump = find("human_steppingstonejump")
}
