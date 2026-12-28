package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.content.quests.clientofkourend.VeosTravel
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BOAT_BUILT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BUILD_BOAT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DIARY_FOUND
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DIARY_READ
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DOORS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FORGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FOSSIL_LANDING
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEY_FORGED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.LITHKREN_LANDING
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.LOOK_AROUND_DOORS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.MAP_FINDS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.MAP_SOLVED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.PIECES
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.PUZZLE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.REQUIRED_QP
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.REQUIRED_SKILLS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.TUNNEL
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BLOCKAGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Ds2Release
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.MapFind
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.ghostsahoy.GaObjs
import org.rsmod.content.quests.totc.BobSearches
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.game.entity.Player
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import java.util.WeakHashMap

/**
 * Dragon Slayer II's Kotlin parts in chapters 1-3, called by the spec (content/quests/specs/dragon_slayer_ii.toml): the
 * requirements' pyre-ship lesson and the release gate, mining the blockage, the map pieces (finds, hand-ins, the puzzle),
 * the rowboat (build, crossings), the charred skeleton and Aivas' diary.
 */
@Singleton
public class DragonSlayerIIHooks
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val crypt: Ds2CryptHooks,
    private val maze: Ds2MazeHooks,
    private val voyage: Ds2VoyageHooks,
    private val battle: Ds2Battle,
    private val finale: Ds2Finale,
    private val company: Ds2Company,
    private val npcInteractions: NpcInteractions,
    private val diaries: AchievementDiaries,
) {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf("Alec Kincade" to Ds2Npcs.alec, "Dallas Jones" to Ds2Npcs.dallas, "Jardric" to Ds2Npcs.jardric_boat)
    }

    /** The map puzzle each player has open (temp varps: kept here, rewritten on every open). */
    // transient: a relog or restart only reshuffles the puzzle (its varps are temp in the cache too).
    private val layouts = WeakHashMap<Player, Ds2FossilMap.Layout>()

    /** How many map pieces the player's last hand-in took (the section's "does not have map pieces" branch). */
    // transient: read within the same chat as the hand-in that wrote it.
    private val lastHandIn = WeakHashMap<Player, Int>()

    /** Players who said "Let's do it!" to the map: it opens once the chat has ended, after their own line. */
    // transient: set and read within one chat with Dallas (a close before its end drops the opening, not progress).
    private val mapChosen = WeakHashMap<Player, Unit>()

    private val ProtectedAccess.state: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DRAGON_SLAYER_II, value)

    public fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            predicate("ds2_meets") { meetsRequirements(it) }
            predicate("ds2_closed") { !Ds2Release.open }
            action("mine_blockage") { mineBlockage() }
            action("map_find_chest_1") { searchForPieces(MAP_FINDS[0]) }
            action("map_find_chest_2") { searchForPieces(MAP_FINDS[1]) }
            action("map_find_fungi") { searchForPieces(MAP_FINDS[2]) }
            action("map_find_briar") { searchForPieces(MAP_FINDS[3]) }
            action("map_find_mushtree") { searchForPieces(MAP_FINDS[4]) }
            action("hand_in_pieces") { handInPieces() }
            predicate("ds2_handed_none") { (lastHandIn[it] ?: 0) == 0 }
            predicate("ds2_pieces_left") { piecesLeft(it) > 0 }
            rewrite("[amount]") { piecesLeft(it).toString() }
            action("open_map") { openMap() }
            action("map_chosen") { mapChosen[player] = Unit }
            action("map_declined") { mapChosen.remove(player) }
            action("map_if_chosen") { if (mapChosen.remove(player) != null) openMap() }
            action("build_rowboat") { buildRowboat() }
            action("row_to_lithkren") { rowToLithkren() }
            action("row_to_fossil") { telejump(FOSSIL_LANDING) }
            action("search_skeleton") { searchSkeleton() }
            // Bob waits at A Tail of Two Cats' spot; its compass points there (Ds2Dream).
            action("bob_search") { BobSearches.refresh(player) }
            // Tristan's key piece (ds2_mory): Reldo's and Ava's asks, and the ghosts' amulet.
            action("reldo_tristan") { reldoTristan() }
            action("ava_key_piece") { avaKeyPiece() }
            predicate("ava_spare") { avaSpare.remove(it) != null }
            // Ava: the orb's making (125-129), and a lost locator orb again while the pieces are open and the Mort Myre
            // piece is lost too (at 135 with no dragon key: the orb is the only way back to its spot).
            predicate("ava_wants") { avaWants(it) }
            predicate("ghostspeak") { GaObjs.ghostspeak in it.worn || GaObjs.ghostspeak_enchanted in it.worn }
            // Camorra's key piece: the Shayzien Crypts.
            crypt.addTo(this)
            // Robert's Karamjan key piece: the Karamjan Temple's maze.
            maze.addTo(this)
            // The voyage to Ungael: Brundt's ship (Ds2Voyage.kt).
            voyage.addTo(this)
            // The battle's Part II: the debris crossings and the checkpoint (Ds2Battle.kt).
            battle.addTo(this)
            // Part V: Galvek on the grand ship, and the ending (Ds2Finale.kt).
            finale.addTo(this)
            // Reforging the key: the forge burns once all three dragon heads are lit (Ds2Forge.kt).
            predicate("forge_lit") { Ds2Forge.forgeLit(it) }
            // The anvil remakes the key at 130, and at 135 again while no dragon key is owned (destroyed).
            predicate("forge_open") { it.ds2ForgeOpen() }
            action("remake_key") { remakeKey() }
            // A World United: Song of the Elves isn't built, so it's always King Lathas; the Fremennik name is Trials'.
            rewrite("[Lathas/Thoros]") { "Lathas" }
            rewrite("[Fremennik name]") { it.fremennikName }
            // A leader's other topics ("Talk about something else.", "Ask about a Seal of Passage."...): their own talk.
            // A multinpc's own talk sits on the form this player sees (Istoria's _2op/_3op), else on the spawned type.
            action("talk_elsewhere") { npc ->
                if (npc != null) {
                    val seen = npcInteractions.multiNpc(npc.visType, player.vars)
                    val type = if (seen != null && QuestTalk.hasDefault(seen)) seen else npc.type
                    with(QuestTalk) { talkDefault(npc, type) }
                }
            }
            // Veos's "Can you take me somewhere?" during the lead-in: his boat, as his own talk sails it.
            action("veos_travel") { with(VeosTravel) { askAndSail(diaries) } }
            // Authored (not Wiki): the dining room is private until the meeting.
            action("dining_locked") { mesbox("The door is locked.") }
            // The third leader's agreement moves the quest on at once (the option itself), so a chat closed after
            // the topic can't leave all three agreed at 160; the again talks and Roald's call it too, for accounts
            // already left there.
            action("all_recruited") { company.gather(player) }
            action("company_back") { company.bring(player) }
            action("company_escaped") { company.escaped(player) }
        }

    /* Reforging the key */

    /** The spec's anvil rules checked the forge, the pieces and a hammer; the section asks before it uses them. */
    private suspend fun ProtectedAccess.remakeKey() {
        val pieces = listOf(Ds2ForgeObjs.piece_frem, Ds2ForgeObjs.piece_zeah, Ds2ForgeObjs.piece_mory, Ds2ForgeObjs.piece_karam)
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes" to
                            {
                                // Asked again here: the section's chat takes time. At 135 (a destroyed key remade) the
                                // state stays, so nothing is counted twice; owning a key already, no second one.
                                if (pieces.all { carries(it) } && player.ds2ForgeOpen()) {
                                    for (piece in pieces) invDel(inv, piece, count = 1)
                                    invAddOrDrop(objRepo, Ds2ForgeObjs.dragon_key)
                                    if (state < KEY_FORGED) player.setQuestState(DRAGON_SLAYER_II, KEY_FORGED)
                                }
                            }
                    )
            )
        runQuestSection(null, dialogue, "Using all four dragon key pieces on the anvil", hooks)
    }

    /* Tristan's key piece */

    // transient: the lost orb noted at Ava's ask, given after her line that says so (the chat's own order).
    private val avaSpare = WeakHashMap<Player, Unit>()

    private val ProtectedAccess.mory: Int
        get() = player.vars[Ds2KeyVarBits.mory]

    private fun ProtectedAccess.setMory(value: Int) = VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory, value)

    /** "Ask about Tristan.": the first ask (-> 10), or the census records handed over and read (-> 20 -> 25). */
    private fun ProtectedAccess.reldoTristan() {
        when {
            mory == 0 -> setMory(Ds2Keys.RELDO)
            mory < Ds2Keys.RELDO_READ && carries(Ds2KeyObjs.census) -> {
                invDel(inv, Ds2KeyObjs.census, count = 1)
                setMory(Ds2Keys.BOOK_GIVEN)
                setMory(Ds2Keys.RELDO_READ)
            }
        }
    }

    /** "I need your help with a key piece.": 35 -> 40; the inert orb for the locator orb and its spot (-> 46 -> 50). */
    private fun ProtectedAccess.avaKeyPiece() {
        when {
            mory == Ds2Keys.SARAH -> setMory(Ds2Keys.AVA)
            mory == Ds2Keys.AVA && carries(Ds2KeyObjs.inert_orb) -> {
                invDel(inv, Ds2KeyObjs.inert_orb, count = 1)
                setMory(Ds2Keys.ORB_GIVEN)
                invAddOrDrop(objRepo, Ds2KeyObjs.orb)
                // The piece's resting place: one of the Wiki's 24 spots in Mort Myre (the bridge's only if crossable).
                VarPlayerIntMapSetter.set(player, Ds2KeyVarBits.mory_coord, Ds2Keys.drawSpot(player, random))
                setMory(Ds2Keys.ORB)
            }
            mory >= Ds2Keys.ORB_GIVEN && !ownsOrb() -> avaSpare[player] = Unit
        }
    }

    private fun ProtectedAccess.ownsOrb(): Boolean = invTotal(inv, Ds2KeyObjs.orb) > 0 || invTotal(bank, Ds2KeyObjs.orb) > 0

    /**
     * The spec's hook:ava_wants: the orb's own stretch (125-129, ds2_mory 35 to the dig), orb and piece both lost later,
     * or after the quest with no orb owned (her other options then go to her own talk, hook:talk_elsewhere).
     */
    private fun avaWants(player: Player): Boolean {
        val mory = player.vars[Ds2KeyVarBits.mory]
        val making = player.questState(DRAGON_SLAYER_II) in KEYS until FORGE && mory in Ds2Keys.SARAH until Ds2Keys.PIECE
        val lostBoth = mory >= Ds2Keys.ORB_GIVEN && player.ds2PiecesOpen() &&
            !player.ds2Owns(Ds2KeyObjs.orb) && !player.ds2Owns(Ds2KeyObjs.piece)
        // Wiki "Ava": "During and after Dragon Slayer II, players can talk to Ava to receive locator orbs" (free); after
        // it, one with none owned (rsmod-backlog#1572). The Wiki's post-quest option wording isn't in our transcript.
        val afterQuest = player.questState(DRAGON_SLAYER_II) == DragonSlayerII.COMPLETE &&
            mory >= Ds2Keys.ORB_GIVEN && !player.ds2Owns(Ds2KeyObjs.orb)
        return making || lostBoth || afterQuest
    }

    /** The start's requirements, with the Wiki's "Started the Barbarian Training pyre-ship portion" (Otto's lesson). */
    private fun meetsRequirements(player: Player): Boolean =
        player.questPoints >= REQUIRED_QP &&
            REQUIRED_SKILLS.all { (stat, level) -> player.statBase(stat) >= level } &&
            DragonSlayerII.REQUIRED_QUESTS.all { player.isQuestComplete(it) } &&
            player.vars[Ds2VarBits.barbarian_pyre] >= 1

    /* The blockage */

    private suspend fun ProtectedAccess.mineBlockage() {
        if (state != BLOCKAGE) return
        if (Mining.findPickaxe(player, objTypes) == null) {
            // Authored (not Wiki).
            mes("You need a pickaxe to mine through the blockage.")
            return
        }
        // Authored (not Wiki).
        mes("You swing your pickaxe at the blockage...")
        delay(MINE_TICKS)
        mes("...and it crumbles away, revealing a tunnel.")
        setState(TUNNEL)
    }

    /* The House on the Hill: the map pieces and the puzzle */

    private fun piecesLeft(player: Player): Int = MAP_FINDS.sumOf { find -> find.pieces.count { player.vars[it.given] == 0 } }

    /** Gives Dallas every map piece carried (and flags it); all 24 with him -> the puzzle (45). */
    private fun ProtectedAccess.handInPieces() {
        var given = 0
        for (piece in MAP_FINDS.flatMap { it.pieces }) {
            if (!carries(piece.obj)) continue
            invDel(inv, piece.obj)
            VarPlayerIntMapSetter.set(player, piece.given, 1)
            given++
        }
        lastHandIn[player] = given
        if (state in PIECES until PUZZLE && piecesLeft(player) == 0) setState(PUZZLE)
    }

    private suspend fun ProtectedAccess.searchForPieces(find: MapFind) {
        if (state !in PIECES until PUZZLE) return
        val missing = find.pieces.filter { player.vars[it.given] == 0 && !carries(it.obj) }
        if (missing.isEmpty()) {
            // Authored (not Wiki).
            mes("You find nothing else of interest.")
            return
        }
        if (inv.freeSpace() < missing.size) {
            // Authored (not Wiki).
            mes("You need ${missing.size} free inventory spaces to take the map pieces.")
            return
        }
        for (piece in missing) invAdd(inv, piece.obj)
        // Authored (not Wiki): the walkthrough only counts what each spot holds.
        mes(if (missing.size == 1) "You find a map piece." else "You find ${missing.size} map pieces.")
    }

    private fun ProtectedAccess.openMap() {
        if (state !in PUZZLE until MAP_SOLVED) return
        val layout = layouts.getOrPut(player) { Ds2FossilMap.testLayout?.copy() ?: Ds2FossilMap.shuffled(random) }
        writeLayout(layout)
        ifOpenMainModal(Ds2Interfaces.map)
        ifSetEvents(Ds2Components.grid, 0 until Ds2FossilMap.SLOTS, IfEvent.Op1, IfEvent.Op2, IfEvent.Op10, IfEvent.Depth1, IfEvent.DragTarget)
    }

    private fun ProtectedAccess.writeLayout(layout: Ds2FossilMap.Layout) {
        for (slot in Ds2FossilMap.FREE) writeSlot(layout, slot)
    }

    internal fun ProtectedAccess.rotatePiece(slot: Int, op: IfButtonOp) {
        val layout = layouts[player] ?: return
        if (state !in PUZZLE until MAP_SOLVED) return
        if (!layout.rotate(slot, op.slot)) return
        writeSlot(layout, slot)
        checkSolved(layout)
    }

    internal fun ProtectedAccess.swapPieces(from: Int?, to: Int?) {
        val layout = layouts[player] ?: return
        if (state !in PUZZLE until MAP_SOLVED || from == null || to == null) return
        if (!layout.swap(from, to)) return
        writeSlot(layout, from)
        writeSlot(layout, to)
        checkSolved(layout)
    }

    private fun ProtectedAccess.writeSlot(layout: Ds2FossilMap.Layout, slot: Int) {
        val i = Ds2FossilMap.FREE.indexOf(slot)
        VarPlayerIntMapSetter.set(player, Ds2VarBits.map_pieces[i], layout.pieces[slot])
        VarPlayerIntMapSetter.set(player, Ds2VarBits.map_angles[i], layout.angles[slot])
    }

    /** Solved: the puzzle closes and the grid shows the map (Dallas then has his say). */
    private fun ProtectedAccess.checkSolved(layout: Ds2FossilMap.Layout) {
        if (!layout.isSolved()) return
        layouts.remove(player)
        ifClose()
        setState(MAP_SOLVED)
    }

    /* To Lithkren */

    /** The rowboat space: the boat from the Wiki's materials (nails of any kind). */
    private suspend fun ProtectedAccess.buildRowboat() {
        if (state !in BUILD_BOAT until BOAT_BUILT) return
        val missing =
            buildList {
                if (!carries(Ds2Objs.hammer)) add("a hammer")
                if (!carries(Ds2Objs.saw)) add("a saw")
                if (invTotal(inv, Ds2Objs.oak_plank) < BOAT_PLANKS) add("$BOAT_PLANKS oak planks")
                if (invTotal(inv, Ds2Objs.swamp_paste) < BOAT_PASTE) add("$BOAT_PASTE swamp paste")
                if (nailCount() < BOAT_NAILS) add("$BOAT_NAILS nails")
            }
        if (missing.isNotEmpty()) {
            // Authored (not Wiki): Jardric's list, as a message.
            mes("You need ${missing.joinToString(", ")} to build the boat.")
            return
        }
        anim(Ds2Seqs.build)
        delay(BUILD_TICKS)
        invDel(inv, Ds2Objs.oak_plank, BOAT_PLANKS)
        invDel(inv, Ds2Objs.swamp_paste, BOAT_PASTE)
        var nails = BOAT_NAILS
        for (type in Ds2Objs.nails) {
            if (nails == 0) break
            val used = minOf(nails, invTotal(inv, type))
            if (used > 0) {
                invDel(inv, type, used)
                nails -= used
            }
        }
        setState(BOAT_BUILT)
        // "After building the boat": the build box, then "Are you ready to go?" ("I'm ready." rows you over).
        val hooks = SimpleQuestHooks(options = mapOf("I'm ready." to { rowToLithkren() }))
        runQuestSection(null, dialogue, "After building the boat", hooks, speakers)
    }

    private fun ProtectedAccess.nailCount(): Int = Ds2Objs.nails.sumOf { invTotal(inv, it) }

    /** Over to Lithkren's shore; the first time (65-74) Dallas goes off to explore and the doors are next (75). */
    private fun ProtectedAccess.rowToLithkren() {
        telejump(LITHKREN_LANDING)
        if (state in BOAT_BUILT until DOORS) setState(DOORS)
    }

    /* Under Lithkren */

    private suspend fun ProtectedAccess.searchSkeleton() {
        if (owns(Ds2Objs.diary)) {
            // Authored (not Wiki).
            mes("You find nothing else of interest.")
            return
        }
        runQuestSection(null, dialogue, "Searching the charred skeleton")
        invAddOrDrop(objRepo, Ds2Objs.diary)
        if (state == LOOK_AROUND_DOORS) setState(DIARY_FOUND)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    /** Aivas' diary (Transcript:Aivas' diary), a page at a time. */
    internal suspend fun ProtectedAccess.readDiary() {
        for (page in DragonSlayerII.AIVAS_DIARY) mesbox(page)
        if (state in DIARY_FOUND until DIARY_READ) setState(DIARY_READ)
    }

    private companion object {
        const val MINE_TICKS = 3
        const val BOAT_PLANKS = 8
        const val BOAT_PASTE = 10
        // Wiki: bring extra nails "in case some bend". Construction has no nail-bend roll yet, so the build takes
        // exactly 12.
        const val BOAT_NAILS = 12
        const val BUILD_TICKS = 3
    }
}
