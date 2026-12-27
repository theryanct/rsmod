package org.rsmod.content.quests.insearchofthemyreque

// HOOK-owned locs (one op handler per id; the spec binds none of these):
//   route_treebase_initial / route_treebase_done   the trees at either end of the rope bridge (Climb / Cross-bridge)
//   route_swampbridge_broken / swamp_bridge1       the bridge's pieces (Repair / Cross)

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.BOAT_FIXED
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.BRIDGE_REPAIRED
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.CURPILE
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.CYREG
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.CYREG_TALKED
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.ENTERED
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.HELLHOUND_DEAD
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.membersWanted
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.STARTED
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.VELIAF
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.WEAPONS
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Search of the Myreque's Kotlin parts (spec: content/quests/specs/in_search_of_the_myreque.toml). The anchor wires
 * them in:
 * ```
 * with(myreque) { bindScenes() }
 * with(spec) { bind(IN_SEARCH_OF_THE_MYREQUE, SPEC, InSearchOfTheMyreque::class.java, myreque.hooks()) }
 * ```
 * - `hook:cyreg` (5-19): Cyreg Paddlehorn turned away once (10), talked round (15), his three planks with a druid
 *   pouch (20).
 * - `hook:curpile`: Curpile Fyod's three of six questions, all right (55); wrong, knocked out to Mort'ton.
 * - `hook:enter_cave`: the tunnels' cave into the hideout (60 the first time), the hideout's own back out.
 * - `hook:armed`, `hook:hand_over_weapons` (71), `hook:hellhound`: Veliaf takes the weapons and the skeleton
 *   hellhound attacks; its kill sets 85 and shows the Stranger in Vanstrom's chair.
 * - `hook:spoken_<member>`: Quest Helper's five spoken bits at 65.
 * - The rope bridge to Curpile (bindScenes): mended piece by piece, 52 with the last piece.
 *
 * The code is the quest's own from before its move to the spec (rsmod-backlog#1308), unchanged in what it does.
 */
@OptIn(InternalApi::class)
@Singleton
class InSearchOfTheMyrequeHooks
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val aiInteractions: AiPlayerInteractions,
    private val rng: GameRandom,
    private val fight: QuestBossFight,
    private val spawns: TempSpawns,
) {
    private val dialogue by lazy { QuestDialogue.load(InSearchOfTheMyrequeHooks::class.java, DIALOGUE) }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Cyreg Paddlehorn" to npcTypes[MyqNpcs.cyreg],
            "Curpile Fyod" to npcTypes[MyqNpcs.curpile],
            "Veliaf Hurtz" to npcTypes[MyqNpcs.veliaf],
            "Harold Evans" to npcTypes[MyqNpcs.harold],
            "Radigad Ponfit" to npcTypes[MyqNpcs.radigad],
            "Polmafi Ferdygris" to npcTypes[MyqNpcs.polmafi],
            "Sani Piliu" to npcTypes[MyqNpcs.sani],
            "Ivan Strom" to npcTypes[MyqNpcs.ivan],
        )
    }

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("cyreg") { npc -> npc?.let { talkCyreg(it) } }
            action("curpile") { npc -> npc?.let { talkCurpile(it) } }
            action("enter_cave") { enterCave() }
            // The option hands the weapons over before the section reads "If the player does have the weapons:" (the
            // hand-written quest read it before the chat): just handed over (71) still counts as having them.
            predicate("armed") { it.hasWeapons() || it.questState(IN_SEARCH_OF_THE_MYREQUE) == WEAPONS }
            action("hand_over_weapons") { handOverWeapons() }
            // In Aid of the Myreque has Radigad, Polmafi and Ivan while it wants them (the hand-written quest's rule).
            predicate("aid_wants") { membersWanted(it) }
            action("hellhound") { spawnHellhound(player) }
            action("hellhound_again") {
                mes("Watch out for the skeleton hellhound!") // Authored (not Wiki).
                spawnHellhound(player)
            }
            // Authored line (not Wiki): the quest's requirements, a game message as before the move.
            action("refuse") { mes("You need to have completed Nature Spirit and have 25 Agility to help the Myreque.") }
            action("spoken_sani") { spoken(0) }
            action("spoken_harold") { spoken(1) }
            action("spoken_radigad") { spoken(2) }
            action("spoken_polmafi") { spoken(3) }
            action("spoken_ivan") { spoken(4) }
        }

    fun ScriptContext.bindScenes() {
        fight.start(this, HELLHOUND)
        // The chair shows the Stranger from 85 on: also for a save from before this was set on the kill.
        onPlayerLogin { if (player.questState(IN_SEARCH_OF_THE_MYREQUE) >= HELLHOUND_DEAD) showStranger(player) }
        onLocOpLabel(locTypes, BridgeLocs.tree, "Climb") { tree(it) }
        onLocOpLabel(locTypes, BridgeLocs.tree_mended, "Cross-bridge") { tree(it) }
        onLocOpLabel(locTypes, BridgeLocs.broken, "Repair") { repair(it) }
        onLocOpLabel(locTypes, BridgeLocs.whole, "Cross") { step(it) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(IN_SEARCH_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (stage < to) player.setQuestState(IN_SEARCH_OF_THE_MYREQUE, to)
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /** The Canifis pub chair shows the Stranger instead of Vanstrom from now on. */
    private fun showStranger(player: Player) {
        if (player.vars[MyqVarBits.vanstrom_hide] != 1) {
            VarPlayerIntMapSetter.set(player, MyqVarBits.vanstrom_hide, 1)
        }
    }

    private fun Player.hasWeapons(): Boolean {
        // Slots summed: the swords don't stack (the predicate gets a Player, not ProtectedAccess.carries).
        fun has(obj: org.rsmod.game.type.obj.ObjType, count: Int = 1) =
            inv.sumOf { if (it?.id == obj.id) it.count else 0 } >= count
        return has(MyqObjs.longsword) && has(MyqObjs.sword, 2) && has(MyqObjs.mace) && has(MyqObjs.warhammer) && has(MyqObjs.dagger)
    }

    /* Cyreg */

    private suspend fun ProtectedAccess.talkCyreg(npc: Npc) {
        val pouch = carries(MyqObjs.druid_pouch) || carries(MyqObjs.druid_pouch_empty)
        var planks = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have a druid pouch in their inventory:" to { !pouch },
                        "If the player has a Druid Pouch in their inventory:" to { pouch },
                        "If the player has three planks:" to { carries(MyqObjs.plank, PLANKS) },
                        "If the player has fewer than three planks:" to { !carries(MyqObjs.plank, PLANKS) },
                    ),
                options =
                    mapOf(
                        "What kind of a man are you to say that you don't care?" to { advance(CYREG) },
                        "Here are some planks for you." to { planks = carries(MyqObjs.plank, PLANKS) },
                    ),
            )
        section(npc, if (stage >= CYREG) "Talking to Cyreg after convincing him" else "Talking to Cyreg", hooks)
        if (stage == STARTED) advance(CYREG_TALKED) // QH 5 -> 10
        if (stage >= CYREG && !planks && pouch && carries(MyqObjs.plank, PLANKS)) {
            // The convinced boatman still needs his planks (Authored, not Wiki).
            mes("The boatman takes three wooden planks from you and uses them to fix his boat.")
            planks = true
        }
        if (planks) {
            invDel(inv, MyqObjs.plank, PLANKS)
            advance(BOAT_FIXED)
        }
    }

    /* Curpile's questions */

    private class Question(val text: String, val answers: List<String>, val correct: Int)

    private suspend fun ProtectedAccess.talkCurpile(npc: Npc) {
        if (stage < BOAT_FIXED) {
            startDialogue(npc) { chatNpc(neutral, "Hey. What're you doin' here?") }
            return
        }
        var correct = 0
        val pool = QUESTIONS.toMutableList()
        val picked = List(QUIZ_LENGTH) { rng.pick(pool).also { pool.remove(it) } }
        val armed = player.hasWeapons()
        startDialogue(npc) {
            chatNpc(neutral, "Hey. What're you doin' here?")
            chatPlayer(neutral, "I've come to help the Myreque. I've brought weapons.")
            if (!armed) {
                chatNpc(angry, "It don't look like you have suitable weapons to me! Get out of here you fake!")
                return@startDialogue
            }
            chatNpc(
                neutral,
                "Okay, I's got an idea. Say I asks you a few questions and you answer them all " +
                    "correct and so on... Well that'd make me trust you's. How's dat sound?",
            )
            chatPlayer(neutral, "Sounds fine to me... Go ahead, shoot!")
            for ((i, q) in picked.withIndex()) {
                chatNpc(neutral, "Okay, ${ORDINALS[i]} question. ${q.text}")
                val a = q.answers
                val choice = choice5(a[0], 0, a[1], 1, a[2], 2, a[3], 3, a[4], 4, title = q.text)
                chatPlayer(neutral, a[choice])
                if (choice == q.correct) correct++
                chatNpc(neutral, AFTER_ANSWER[i])
            }
            when (correct) {
                QUIZ_LENGTH ->
                    chatNpc(
                        happy,
                        "Okay, I believes ya... You can go on in. Head through the doors behind the " +
                            "tree. Once you's in, take the first cave on the right.",
                    )
                0 -> chatNpc(angry, "I'm sorry but you got no questions correct! Go on get outta here...")
                1 -> chatNpc(angry, "I'm sorry but you only got one question correct! Go on get outta here...")
                else -> chatNpc(angry, "I'm sorry but you only got two questions correct! Go on get outta here...")
            }
        }
        if (!armed) return
        if (correct == QUIZ_LENGTH) {
            advance(CURPILE)
        } else {
            mesbox("Curpile knocks you out and takes you back to Mort'ton.")
            telejump(MORTTON)
        }
    }

    /* The hideout */

    /** The hideout's own cave entrance (the player beside it) leads back out to the tunnels; every other one in. */
    private suspend fun ProtectedAccess.enterCave() {
        if (player.coords.level == HIDEOUT_CAVE.level && player.coords.chebyshevDistance(HIDEOUT_CAVE) <= CAVE_REACH) {
            telejump(TUNNELS)
            return
        }
        if (stage < CURPILE && stage < IN_SEARCH_OF_THE_MYREQUE.complete) {
            mes("You'd better not go wandering into strange caves.") // Authored (not Wiki).
            return
        }
        telejump(HIDEOUT)
        if (stage == CURPILE) {
            section(null, "When first entering the hideout")
            advance(ENTERED)
        }
    }

    /** Veliaf's "Let's talk about the weapons.": all six, or nothing. */
    private fun ProtectedAccess.handOverWeapons() {
        if (stage != VELIAF || !player.hasWeapons()) return
        invDel(inv, MyqObjs.longsword)
        invDel(inv, MyqObjs.sword, 2)
        invDel(inv, MyqObjs.mace)
        invDel(inv, MyqObjs.warhammer)
        invDel(inv, MyqObjs.dagger)
        advance(WEAPONS)
    }

    /** The player's own hellhound; talking again sets the same one on them. */
    private fun spawnHellhound(player: Player) {
        val hound = spawns.spawn(player, HELLHOUND, MyqNpcs.hellhound, HELLHOUND_SPOT, HELLHOUND_TICKS, onKilled = ::hellhoundKilled)
        hound.opPlayer2(player, aiInteractions)
    }

    private fun hellhoundKilled(player: Player) {
        if (player.questState(IN_SEARCH_OF_THE_MYREQUE) != WEAPONS) return
        player.setQuestState(IN_SEARCH_OF_THE_MYREQUE, HELLHOUND_DEAD)
        showStranger(player)
        player.mes("The skeleton hellhound collapses into a pile of bones. Talk to Veliaf.") // Authored.
    }

    /** thsfm_spoken_allmyreque: Sani 0, Harold 1, Radigad 2, Polmafi 3, Ivan 4. */
    private fun ProtectedAccess.spoken(bit: Int) {
        if (stage == VELIAF) vars[MyqVarBits.spoken] = vars[MyqVarBits.spoken] or (1 shl bit)
    }

    /* The rope bridge in the Hollows */

    /*
     * The rope bridge between two trees in the Hollows, the only way to Curpile Fyod (OSRS Wiki "Tree (rope bridge)",
     * Quest Helper). Climb the south tree, mend the three broken pieces one by one (each a plank and 75 steel nails,
     * with a hammer) and come down by the north tree. Once mended, either tree crosses in one click.
     *
     * Every piece is saved when its plank and nails are taken (`bridgerung1` to `3`); the third sets stage
     * BRIDGE_REPAIRED, the stage from which the cache hides the pieces' own "Cross". Anyone at that stage or past it
     * has a whole bridge, also when the pieces were never saved.
     *
     * The bridge is solid ground to the walker (as its objects are in the cache), so every step on it is a scripted
     * move. The moves stop only where an option still leads off: on the first or last tile, or on a piece mended so
     * far. Authored (not Wiki): the messages, the animations and the times.
     */

    private suspend fun ProtectedAccess.tree(tree: BoundLocInfo) {
        val south = tree.coords.z < DECK.first
        when {
            player.onBridge() -> climbTo(if (south) BRIDGE_SOUTH else BRIDGE_NORTH)
            player.bridgeMended() -> crossAll(northwards = south)
            // Nobody gets to the north side before the bridge is whole; if someone does, they can leave.
            !south -> climbTo(BRIDGE_SOUTH)
            player.questState(IN_SEARCH_OF_THE_MYREQUE) < BOAT_FIXED ->
                mes("The rope bridge up there looks broken. You have no reason to climb up.") // Authored (not Wiki).
            else -> climbTo(deck(DECK.first))
        }
    }

    private suspend fun ProtectedAccess.crossAll(northwards: Boolean) {
        val ends = if (northwards) DECK.first to DECK.last else DECK.last to DECK.first
        climbTo(deck(ends.first))
        walkTo(deck(ends.second))
        climbTo(if (northwards) BRIDGE_NORTH else BRIDGE_SOUTH)
    }

    /** Mends the piece just north of the player and walks onto it; the last one leads straight down the other side. */
    private suspend fun ProtectedAccess.repair(piece: BoundLocInfo) {
        val rung = piece.coords.z - DECK.first - 1
        val bit = BridgeVarBits.rungs.getOrNull(rung) ?: return
        if (player.coords != piece.coords.translateZ(-1)) {
            mes("You can't reach that from here.") // Authored (not Wiki).
            return
        }
        if (!player.hasAnyTool(BridgeObjs.hammers)) {
            mes("You need a hammer to repair the bridge.") // Authored (not Wiki).
            return
        }
        if (!hasMaterials()) {
            mes("You need a plank and $NAILS steel nails to repair this part of the bridge.") // Authored (not Wiki).
            return
        }
        anim(BridgeSeqs.hammer)
        delay(REPAIR_TICKS)
        if (!hasMaterials()) return
        invDel(inv, BridgeObjs.plank, 1)
        invDel(inv, BridgeObjs.steel_nails, NAILS)
        VarPlayerIntMapSetter.set(player, bit, 1)
        val last = player.allPieces()
        if (last && player.questState(IN_SEARCH_OF_THE_MYREQUE) < BRIDGE_REPAIRED) {
            player.setQuestState(IN_SEARCH_OF_THE_MYREQUE, BRIDGE_REPAIRED)
        }
        mes(if (last) "You repair the last part of the bridge." else "You repair part of the bridge.") // Authored (not Wiki).
        walkTo(piece.coords)
        if (last) climbTo(BRIDGE_NORTH)
    }

    private fun ProtectedAccess.hasMaterials(): Boolean =
        invTotal(inv, BridgeObjs.plank) > 0 && invTotal(inv, BridgeObjs.steel_nails) >= NAILS

    /** One step along the part that is whole, either way. */
    private suspend fun ProtectedAccess.step(piece: BoundLocInfo) {
        if (!player.onBridge() || player.coords.chebyshevDistance(piece.coords) != 1) {
            mes("You can't go any further that way.") // Authored (not Wiki).
            return
        }
        walkTo(piece.coords)
    }

    private suspend fun ProtectedAccess.climbTo(to: CoordGrid) {
        anim(seqs.human_reachforladder)
        delay(1)
        telejump(to)
    }

    private suspend fun ProtectedAccess.walkTo(to: CoordGrid) {
        val from = player.coords
        val ticks = from.chebyshevDistance(to)
        val face = if (to.z > from.z) Constants.em_face_north else Constants.em_face_south
        anim(BridgeSeqs.walk)
        exactMove(from, to, 0, ticks * CLIENT_CYCLES_PER_TICK, face)
        delay(ticks)
        if (player.coords != to) telejump(to)
        resetAnim()
    }

    private fun Player.onBridge(): Boolean = coords.level == 0 && coords.x == BRIDGE_X && coords.z in DECK

    private fun Player.bridgeMended(): Boolean = bridgeMended(this)

    private fun Player.allPieces(): Boolean = BridgeVarBits.rungs.all { vars[it] == 1 }

    companion object {
        const val DIALOGUE = "in_search_of_the_myreque"

        /**
         * Whether [player] crosses the Hollows rope bridge in one click (either tree's "Cross-bridge"): at stage
         * BRIDGE_REPAIRED or past it, or with all three pieces mended. The only way to its north side (Dragon Slayer
         * II's first dig spot asks the same).
         */
        fun bridgeMended(player: Player): Boolean =
            player.questState(IN_SEARCH_OF_THE_MYREQUE) >= BRIDGE_REPAIRED ||
                BridgeVarBits.rungs.all { player.vars[it] == 1 }

        private const val PLANKS = 3
        private const val QUIZ_LENGTH = 3
        /** The hellhound's spec, and its key among the player's spawns. */
        private const val HELLHOUND = "skeleton_hellhound_myreque"
        private const val HELLHOUND_TICKS = 500

        private val ORDINALS = listOf("first", "second", "third and final")
        private val AFTER_ANSWER =
            listOf(
                "Okay, interesting answer. That's the first question done.",
                "An interesting response. That's the second question answered.",
                "Hmm. Very interesting. That's the third question answered.",
            )

        /** Curpile's six questions (OSRS Wiki transcript), with the right answer's index. */
        private val QUESTIONS =
            listOf(
                Question(
                    "Name the only female member of the Myreque.",
                    listOf("Sani Piliu.", "Santi Peliou.", "Sani Peridou.", "Sandi Pherimou.", "I don't know."),
                    0,
                ),
                Question(
                    "Who is the youngest member of the Myreque?",
                    listOf("Sani Piliu.", "Ivan Strom.", "Veliaf Hurtz.", "Radigad Ponfit.", "I don't know."),
                    1,
                ),
                Question(
                    "Who is the leader of the Myreque in Mort Myre?",
                    listOf("Sani Piliu.", "Harold Evans.", "Veliaf Hurtz.", "Radigad Ponfit.", "I don't know."),
                    2,
                ),
                Question(
                    "Which member of the Myreque was originally a scholar?",
                    listOf("Sani Piliu.", "Harold Evans.", "Radigad Ponfit.", "Polmafi Ferdygris.", "I don't know."),
                    3,
                ),
                Question(
                    "What is the name of the boatman who helps the Myreque?",
                    listOf("Geof Paddleman.", "Cyreg Paddlebone.", "Gyrec Paddlehorn.", "Cyreg Paddlehorn.", "I don't know."),
                    3,
                ),
                Question(
                    "What vampyre family rules over Morytania?",
                    listOf("Drunken.", "Drakan.", "Draynor.", "Praymore.", "I don't know."),
                    1,
                ),
            )

        /** Authored arrival tiles (Ryan-test). */
        private val MORTTON = CoordGrid(3522, 3286, 0)
        private val TUNNELS = CoordGrid(3488, 9816, 0)
        private val HIDEOUT = CoordGrid(3507, 9834, 0)
        private val HELLHOUND_SPOT = CoordGrid(3510, 9840, 0)
        /** Map loc: the hideout's own cave entrance. */
        private val HIDEOUT_CAVE = CoordGrid(3505, 9831, 0)
        /** The hook gets no loc: beside the hideout's cave (its footprint's edge) is within this; the hideout tile isn't. */
        private const val CAVE_REACH = 2

        private const val BRIDGE_X = 3502

        /** The bridge's four tiles; the first is whole from the start, the other three need mending. */
        private val DECK = 3427..3430

        /** At the foot of each tree (Shortest Path, "Cross-bridge Tree 5003"). */
        val BRIDGE_SOUTH = CoordGrid(3502, 3425, 0)
        val BRIDGE_NORTH = CoordGrid(3502, 3432, 0)

        /** Wiki: "75 steel nails per plank". */
        const val NAILS = 75
        private const val REPAIR_TICKS = 3
        private const val CLIENT_CYCLES_PER_TICK = 30

        private fun deck(z: Int) = CoordGrid(BRIDGE_X, z, 0)
    }
}

// Every cache ref In Search of the Myreque's hooks use (re-check after cache updates).

internal object MyqNpcs : NpcReferences() {
    val cyreg = find("route_cyreg_paddlehorn")
    /** Child of route_curpile_fyod (route_hideout_npcs). */
    val curpile = find("route_curpile_fyod_child")
    /** Child of route_veliaf_hurtz_parent. */
    val veliaf = find("route_veliaf_hurtz")
    val harold = find("route_harold_evans_vis")
    val radigad = find("route_radigad_ponfit")
    val polmafi = find("route_polmafi_ferdygris")
    val sani = find("route_sani_piliu_vis")
    val ivan = find("route_ivan_strom")
    val hellhound = find("skeleton_hellhound")
}

internal object MyqObjs : ObjReferences() {
    val longsword = find("steel_longsword")
    val sword = find("steel_sword")
    val mace = find("steel_mace")
    val warhammer = find("steel_warhammer")
    val dagger = find("steel_dagger")
    val plank = find("woodplank")
    val druid_pouch = find("druid_pouch")
    val druid_pouch_empty = find("druid_pouch_empty")
}

internal object MyqVarBits : VarBitReferences() {
    /** multi_vanstrom_stranger_entity: 0 = Vanstrom Klause, 1 = the Stranger. */
    val vanstrom_hide = find("thsfm_vanstrom_hide")
    /** Quest Helper's five Myreque members spoken to at 65 (bit per member). */
    val spoken = find("thsfm_spoken_allmyreque")
}

internal object BridgeLocs : LocReferences() {
    /** How the map's `spooky_tree_base_forbridge` shows before and after all three pieces are mended. */
    val tree = find("route_treebase_initial")
    val tree_mended = find("route_treebase_done")
    /** How the map's `route_swampbridge_1` to `3` show, by `bridgerung1` to `3`. */
    val broken = find("route_swampbridge_broken")
    val whole = find("swamp_bridge1")
}

internal object BridgeObjs : ObjReferences() {
    val plank = find("woodplank")
    val steel_nails = find("nails")
    val hammers = listOf(find("hammer"), find("imcando_hammer"), find("imcando_hammer_offhand"))
}

internal object BridgeSeqs : SeqReferences() {
    val hammer = find("human_hammer_hit")
    val walk = find("human_walk_f")
}

internal object BridgeVarBits : VarBitReferences() {
    /** South to north. */
    val rungs = listOf(find("bridgerung1"), find("bridgerung2"), find("bridgerung3"))
}
