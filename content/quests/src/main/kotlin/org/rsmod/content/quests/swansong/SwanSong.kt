package org.rsmod.content.quests.swansong

import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.gardenoftranquillity.GARDEN_OF_TRANQUILLITY
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.inv.Inventory
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Swan Song (OSRS Wiki): Herman Caranos of the Piscatoris Fishing Colony, the Wise Old Man, the
 * sea troll ambush, Herman's odd jobs ([SwanColony]: Franklin's wall, Arnold's monkfish), the
 * army from the necromancer ([SwanArmy]: Wizard Frumscone, Malignius Mortifer, the master
 * crafters) and the Sea Troll Queen. Stages: [SwanStage] (cache varbit `swansong`, end 200).
 *
 * Start: 100 QP, One Small Favour and Garden of Tranquillity (QuestGates toggle; dbrow
 * `requirement_check_skills_on_start=false`, so the six skills are checked where they are used:
 * Firemaking at the firebox, Smithing at the press, Fishing and Cooking by the skills, Magic at
 * Frumscone, Crafting at the Crafting Guild door).
 *
 * Simplified (not instanced): the colony is the real map; the fights are personal spawns that
 * return when you come back (a logout ends a fight, the kills made so far are kept in the cache
 * varbits). The Wise Old Man doesn't cast Saradomin Strike during the ambush, the final battle's
 * army cutscene is its transcript lines, and the queen is fought on the colony's north shore.
 */
class SwanSong
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val queenFight: QuestBossFight,
) : PluginScript() {
    /** Each player's ambush trolls / queen (temp spawns; gone after a logout). */
    private val ambushes = HashMap<Int, MutableList<Npc>>()
    private val queens = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        NpcWanderRules.holdInPlace(npcTypes[SwanNpcs.queen].id)
        // She fights from spec sea_troll_queen and still goes when her FIGHT_TICKS are up.
        queenFight.start(this, "sea_troll_queen", leaves = true)
        with(QuestTalk) {
            // Outside the colony the base shows Herman (to 20) then the Wise Old Man (30-55); in
            // the office Herman is plain and the Wise Old Man is his own base.
            forwardBase(npcTypes, SwanNpcs.outside, SwanNpcs.herman)
            forwardBase(npcTypes, SwanNpcs.wom_office, SwanNpcs.wom_colony)
            forwardBase(npcTypes, SwanNpcs.wom_multi, SwanNpcs.wise_old_man)
            register(npcTypes, SwanNpcs.herman, SWAN_SONG, wants = { true }) { talkHerman(it) }
            register(npcTypes, SwanNpcs.wom_colony, SWAN_SONG, wants = { true }) { talkWomColony(it) }
            register(
                npcTypes,
                SwanNpcs.wise_old_man,
                SWAN_SONG,
                wants = { player.swanStage in SwanStage.STARTED until SwanStage.AT_COLONY },
            ) {
                talkWomDraynor(it)
            }
            register(npcTypes, SwanNpcs.wom_ambush, SWAN_SONG, wants = { true }) {
                swanSection(it, "Attempting to talk to him during the battle", speakers = emptyMap())
            }
        }
        onLocOpLabel(locTypes, SwanLocs.hole, "Enter") { enterHole(it) }
        onLocOpLabel(locTypes, SwanLocs.gate_l, "Open") { openGate(it) }
        onLocOpLabel(locTypes, SwanLocs.gate_r, "Open") { openGate(it) }
        onEvent<NpcKilledEvent> { killed(this) }
        JournalStages.register(SWAN_SONG) { journalStep(it) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.swanStage

    /** OSF + GotQ + 100 QP, with the QuestGates toggle on (One Small Favour's pattern). */
    private fun ProtectedAccess.eligible(): Boolean =
        !player.isFeatureOn(Feature.QuestGates) ||
            (player.isQuestComplete(ONE_SMALL_FAVOUR) &&
                player.isQuestComplete(GARDEN_OF_TRANQUILLITY) &&
                player.questPoints >= REQUIRED_QP)

    /** Whether [npc] (a clicked base, or the shown type in tests) is the Wise Old Man. */
    private fun ProtectedAccess.isWom(npc: Npc): Boolean =
        npc.type.id == SwanNpcs.wom_office.id ||
            npc.type.id == SwanNpcs.wom_colony.id ||
            (npc.type.id == SwanNpcs.outside.id && stage >= SwanStage.AT_COLONY)

    /** Voices for a conversation with [npc]: the other speakers' chatheads. */
    private fun ProtectedAccess.voices(npc: Npc?): Map<String, NpcType> =
        when {
            npc == null -> SWAN_SPEAKERS
            isWom(npc) -> SWAN_SPEAKERS_HERMAN - "Wise Old Man"
            else -> SWAN_SPEAKERS
        }

    /* Herman Caranos */

    private suspend fun ProtectedAccess.talkHerman(npc: Npc) {
        if (npc.type.id == SwanNpcs.outside.id && stage >= SwanStage.AT_COLONY) {
            talkWomOutside(npc)
            return
        }
        hermanFor(npc)
    }

    /** Herman's conversation at this stage, with [npc] (Herman, or the Wise Old Man beside him). */
    private suspend fun ProtectedAccess.hermanFor(npc: Npc) {
        val voices = voices(npc)
        when (val stage = stage) {
            0 -> startingOut(npc)
            in SwanStage.STARTED until SwanStage.INSIDE ->
                swanSection(npc, "Talking to Herman again", speakers = voices)
            SwanStage.INSIDE -> {
                swanSection(npc, "Talking to Herman", speakers = voices)
                if (this.stage == SwanStage.INSIDE) player.setSwanStage(SwanStage.JOBS)
            }
            SwanStage.JOBS,
            SwanStage.TASKS_DONE -> jobs(npc, voices)
            SwanStage.ARMY,
            SwanStage.DECLINED -> swanSection(npc, "Talking to the Herman again", speakers = voices)
            SwanStage.NECROMANCER ->
                swanSection(npc, "Talking to Herman again before talking to Malignius", speakers = voices)
            in SwanStage.BONES until SwanStage.SEEDS -> armyWait(npc, voices)
            SwanStage.SEEDS,
            SwanStage.FINAL_TALK -> finalBattle(npc, voices)
            SwanStage.QUEEN -> queenAgain(npc, voices)
            SwanStage.QUEEN_DEAD -> reward(npc, voices)
            else ->
                if (stage >= SwanStage.COMPLETE) {
                    swanSection(npc, "After Swan Song", dialogue = SwanDialogue.herman, speakers = voices)
                }
        }
    }

    private suspend fun ProtectedAccess.startingOut(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not meet the quest requirements:" to { !eligible() },
                        "If the player has not completed Legends' Quest:" to { true },
                        "If the player has completed Legends' Quest:" to { false },
                        // Garden of Tranquillity (required) has you meet the Wise Old Man.
                        "If the player has either spoken to the Wise Old Man before or watched the Draynor bank robbery:" to { true },
                        "If the player does not know he robbed the bank:" to { true },
                    ),
                options =
                    mapOf(
                        "I'm a brave adventurer! Can I try?" to {
                            if (eligible()) player.setSwanStage(SwanStage.STARTED)
                        }
                    ),
                rewrites = { it.replace("[amount]", player.questPoints.toString()) },
            )
        swanSection(npc, "Starting out", hooks, speakers = SWAN_SPEAKERS)
    }

    /** The odd jobs: back to Herman once Franklin and Arnold are both helped. */
    private suspend fun ProtectedAccess.jobs(npc: Npc, voices: Map<String, NpcType>) {
        val franklin = player.sub(SwanVarBits.franklin)
        val arnold = player.sub(SwanVarBits.arnold)
        if (franklin >= SwanSub.FRANKLIN_DONE && arnold >= SwanSub.ARNOLD_DONE) {
            // Wiki walkthrough: Magic 66 is needed from here (the army).
            if (player.magicLvl < MAGIC_LEVEL) {
                startDialogue(npc) {
                    chatPlayer(neutral, "I've finished helping Franklin and Arnold now.")
                    // authored: the Wiki gives no line for the Magic requirement.
                    chatNpcSpecific(
                        "Wise Old Man",
                        SwanNpcs.wom_colony,
                        neutral,
                        "Hmm. What comes next needs a Magic level of $MAGIC_LEVEL, ${player.displayName}. Come back when you have it.",
                    )
                }
                return
            }
            player.setSwanStage(SwanStage.ARMY)
            swanSection(npc, "Talking to the Herman", speakers = voices)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't helped either of them:" to { franklin == 0 && arnold == 0 },
                        "If the player has started helping either of them:" to { true },
                    )
            )
        swanSection(npc, "Talking to Herman again (2)", hooks, speakers = voices)
    }

    /** 110-130: still gathering the army (no transcript for these stages). */
    private suspend fun ProtectedAccess.armyWait(npc: Npc, voices: Map<String, NpcType>) {
        val herman = if (isWom(npc)) null else npc
        startDialogue(npc) {
            if (herman != null) {
                chatNpc(neutral, "${player.displayName} - have you brought an army?")
            } else {
                chatNpcSpecific("Herman Caranos", SwanNpcs.herman, neutral, "${player.displayName} - have you brought an army?")
            }
            // authored: the transcript has no line for the necromancer stages.
            chatPlayer(neutral, "Not yet - Malignius Mortifer is helping me raise one.")
        }
    }

    /** 140: the army in a pot. "I'm ready" opens it and the battle starts (state saved first). */
    private suspend fun ProtectedAccess.finalBattle(npc: Npc, voices: Map<String, NpcType>) {
        if (!carries(SwanObjs.bone_seeds)) {
            // authored: the transcript assumes the bone seeds are carried.
            startDialogue(npc) { chatPlayer(neutral, "I'd better get some more bone seeds from Malignius first.") }
            return
        }
        var fight = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "I'm ready. Let's fight!" to {
                            if (stage in SwanStage.SEEDS..SwanStage.FINAL_TALK && carries(SwanObjs.bone_seeds)) {
                                invDel(inv, SwanObjs.bone_seeds, 1)
                                player.setSwanStage(SwanStage.QUEEN)
                                fight = true
                            }
                        }
                    )
            )
        commitOnClose({ if (fight) toQueen() }) {
            swanSection(npc, "The Final Battle", hooks, speakers = voices)
            if (fight) swanSection(null, "Final battle cutscene")
        }
        // Talked it through but not "I'm ready": QH 150.
        if (!fight && player.swanStage == SwanStage.SEEDS) player.setSwanStage(SwanStage.FINAL_TALK)
    }

    /** 160 (after a logout or a lost fight): see the battle again, then back to the queen. */
    private suspend fun ProtectedAccess.queenAgain(npc: Npc, voices: Map<String, NpcType>) {
        var replay = false
        var move = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes, I missed it. Show me the battle again." to { replay = true },
                        "No, I'm ready to move on with the quest." to { move = true },
                    ),
                actions =
                    mapOf(
                        "above" to { replay = true },
                        "The player is transported in front of the queen." to { move = true },
                    ),
            )
        commitOnClose({ if (replay || move) toQueen() }) {
            swanSection(npc, "Entering the colony without defeating the queen", hooks, speakers = voices)
            if (replay) swanSection(null, "Final battle cutscene")
        }
    }

    private fun ProtectedAccess.toQueen() {
        telejump(SwanCoords.FRONT_OF_QUEEN)
        spawnQueen(player)
    }

    private fun spawnQueen(player: Player) {
        val current = queens[player.uid.packed]
        if (current != null && current.isSlotAssigned) return
        val queen = Npc(npcTypes[SwanNpcs.queen], SwanCoords.QUEEN)
        npcRepo.add(queen, FIGHT_TICKS)
        queens[player.uid.packed] = queen
        queen.opPlayer2(player, aiInteractions)
    }

    /** 180: Herman's reward. The quest completes once the token is handed over. */
    private suspend fun ProtectedAccess.reward(npc: Npc, voices: Map<String, NpcType>) {
        var rewarded = false
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        // "Finally, I'd like to give you a little token of my thanks." (empty action).
                        "" to { rewarded = true },
                        // He vanishes with the quest's end state (swan_wom_office hides him at 200).
                        "The Wise Old Man teleports away." to {},
                        "Player performs the Cry emote." to { anim(seqs.emote_cry) },
                        "Player performs the Headbang emote." to { anim(seqs.emote_dance_headbang) },
                    )
            )
        swanSection(npc, "After killing the Sea Troll Queen", speakers = voices)
        commitOnClose({ if (rewarded) finish() }) {
            swanSection(npc, "Talking to Herman one last time", hooks, speakers = voices)
        }
    }

    private fun ProtectedAccess.finish() {
        if (stage != SwanStage.QUEEN_DEAD) return
        statAdvance(stats.magic, MAGIC_XP * xpMods.get(player, stats.magic))
        statAdvance(stats.prayer, PRAYER_XP * xpMods.get(player, stats.prayer))
        statAdvance(stats.fishing, FISHING_XP * xpMods.get(player, stats.fishing))
        invAddOrDrop(objRepo, SwanObjs.coins, REWARD_COINS)
        player.setSub(SwanVarBits.arnold, SwanSub.ARNOLD_DONE)
        completeQuest(SWAN_SONG)
    }

    /* The Wise Old Man */

    /** Draynor (10-29): the runes. "More..." is his usual conversation. */
    private suspend fun ProtectedAccess.talkWomDraynor(npc: Npc) {
        val first = stage == SwanStage.STARTED
        val section =
            if (first) "Talking to the Wise Old Man"
            else "Talking to the Wise Old Man again if the player didn't bring the runes before"
        var more = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If player already has them with them:" to { handRunes() },
                        "If the player does not have the required runes:" to {
                            if (stage == SwanStage.STARTED) player.setSwanStage(SwanStage.RUNES)
                            true
                        },
                        "If the player is carrying all the runes:" to { handRunes() },
                        "If the player does not have all of the required runes:" to { true },
                    ),
                options = mapOf("More..." to { more = true }),
            )
        swanSection(npc, section, hooks, speakers = emptyMap())
        if (more) with(QuestTalk) { talkDefault(npc, SwanNpcs.wise_old_man) }
    }

    /** Hands over 5 blood, 10 lava and 10 mist runes if carried (state saved with them). */
    private fun ProtectedAccess.handRunes(): Boolean {
        if (!carries(SwanObjs.blood, BLOOD_RUNES) || !carries(SwanObjs.lava, LAVA_RUNES)) return false
        if (!carries(SwanObjs.mist, MIST_RUNES)) return false
        invDel(inv, SwanObjs.blood, BLOOD_RUNES)
        invDel(inv, SwanObjs.lava, LAVA_RUNES)
        invDel(inv, SwanObjs.mist, MIST_RUNES)
        player.setSwanStage(SwanStage.AT_COLONY)
        return true
    }

    /** Outside the colony (30-55): ready to fight, the tunnel, after the ambush. */
    private suspend fun ProtectedAccess.talkWomOutside(npc: Npc) {
        when (stage) {
            SwanStage.AT_COLONY -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                "I'm ready to fight." to {
                                    if (stage == SwanStage.AT_COLONY) player.setSwanStage(SwanStage.READY)
                                }
                            )
                    )
                swanSection(npc, "Returning to the colony", hooks, speakers = emptyMap())
            }
            SwanStage.READY -> swanSection(npc, "Talking to the Wise Old Man again", speakers = emptyMap())
            else -> {
                val nodes =
                    SwanDialogue.quest.section("After defeating the sea trolls") +
                        SwanDialogue.quest.section("Speaking to the Wise Old Man after defeating the sea trolls")
                runNodes(npc, nodes, speakers = emptyMap())
            }
        }
    }

    /** In the office (65-180): his greeting, then Herman's conversation. */
    private suspend fun ProtectedAccess.talkWomColony(npc: Npc) {
        if (npc.type.id == SwanNpcs.outside.id || stage in SwanStage.AT_COLONY until SwanStage.INSIDE) {
            talkWomOutside(npc)
            return
        }
        val greeting: List<Node> =
            when (stage) {
                SwanStage.JOBS,
                SwanStage.TASKS_DONE ->
                    if (jobsDone()) SwanDialogue.quest.section("Talking to the Wise Old Man (2)")
                    else SwanDialogue.quest.section("Talking to Wise Old Man again")
                SwanStage.ARMY,
                SwanStage.DECLINED -> SwanDialogue.quest.section("Talking to the Wise Old Man again (2)")
                else -> emptyList()
            }
        // The greeting's "above"/"below" hands over to Herman: run only its lines here.
        val lines = greeting.filter { it is Node.Line }
        if (lines.isNotEmpty()) runNodes(npc, lines, speakers = emptyMap())
        hermanFor(npc)
    }

    private fun ProtectedAccess.jobsDone(): Boolean =
        player.sub(SwanVarBits.franklin) >= SwanSub.FRANKLIN_DONE &&
            player.sub(SwanVarBits.arnold) >= SwanSub.ARNOLD_DONE

    /* The tunnel, the ambush and the gate */

    private suspend fun ProtectedAccess.enterHole(hole: BoundLocInfo) {
        val outside = hole.coords.z < SwanCoords.HOLE_NORTH.z
        if (!outside) {
            telejump(SwanCoords.SOUTH_OF_HOLE)
            return
        }
        telejump(SwanCoords.NORTH_OF_HOLE)
        delay(1)
        if (stage == SwanStage.READY) ambush()
    }

    /** The trolls not yet killed come out of the trees (the kills so far are kept). */
    private suspend fun ProtectedAccess.ambush() {
        val current = ambushes[player.uid.packed]
        if (current != null && current.any { it.isSlotAssigned }) return
        val wom = Npc(npcTypes[SwanNpcs.wom_ambush], SwanCoords.WOM_AMBUSH)
        npcRepo.add(wom, FIGHT_TICKS)
        val spawned = mutableListOf(wom)
        ambushes[player.uid.packed] = spawned
        swanSection(wom, "Right after entering the tunnel", speakers = emptyMap())
        val left = SwanSub.AMBUSH_TROLLS - player.sub(SwanVarBits.ambush)
        for (coords in SwanCoords.AMBUSH.take(left)) {
            val troll = Npc(npcTypes[SwanNpcs.troll_ambush], coords)
            npcRepo.add(troll, FIGHT_TICKS)
            troll.opPlayer2(player, aiInteractions)
            spawned += troll
        }
    }

    private suspend fun ProtectedAccess.openGate(gate: BoundLocInfo) {
        if (stage < SwanStage.TROLLS_DEAD) {
            mes("The gate is locked.") // authored: the colony is shut until the trolls are beaten.
            return
        }
        passThroughWall(gate)
        if (stage == SwanStage.TROLLS_DEAD && player.coords.z >= SwanCoords.GATE_INSIDE.z - 1) {
            player.setSwanStage(SwanStage.INSIDE)
            swanSection(null, "After entering the colony")
        }
    }

    /** Ambush trolls (by type, the credited player) and the queen. */
    private fun killed(event: NpcKilledEvent) {
        val player = event.hero
        val type = event.npc.type.id
        when {
            type == SwanNpcs.troll_ambush.id && player.swanStage == SwanStage.READY -> {
                val kills = player.sub(SwanVarBits.ambush) + 1
                if (kills < SwanSub.AMBUSH_TROLLS) {
                    player.setSub(SwanVarBits.ambush, kills)
                    return
                }
                player.setSub(SwanVarBits.ambush, 0)
                player.setSwanStage(SwanStage.TROLLS_DEAD)
                ambushes.remove(player.uid.packed)?.forEach { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
            }
            type == SwanNpcs.queen.id && player.swanStage == SwanStage.QUEEN -> {
                queens.remove(player.uid.packed)
                player.setSwanStage(SwanStage.QUEEN_DEAD)
            }
        }
    }

    /* Journal */

    /** The current Quick guide step (the journal file's step numbers). */
    private fun journalStep(player: Player): Int? {
        val stage = player.swanStage
        return when {
            stage <= 0 || stage >= SwanStage.COMPLETE -> null
            stage < SwanStage.AT_COLONY -> 2
            stage == SwanStage.AT_COLONY -> 3
            stage < SwanStage.INSIDE -> 4
            stage == SwanStage.INSIDE -> 5
            stage == SwanStage.JOBS -> jobsStep(player)
            stage < SwanStage.NECROMANCER -> 16
            stage < SwanStage.CRAFTERS -> 17
            stage == SwanStage.CRAFTERS -> 18
            stage == SwanStage.POT -> if (player.inv.count(SwanObjs.airtight_pot) > 0) 20 else 19
            stage == SwanStage.SEEDS -> 21
            stage == SwanStage.QUEEN -> 22
            else -> 23
        }
    }

    private fun jobsStep(player: Player): Int {
        val franklin = player.sub(SwanVarBits.franklin)
        val fixed = SwanVarBits.walls.count { player.vars[it] == 1 }
        val sheets = player.inv.count(SwanObjs.iron_sheet)
        val arnold = player.sub(SwanVarBits.arnold)
        val given = player.sub(SwanVarBits.fish)
        val cooked = player.inv.count(SwanObjs.fresh)
        val raw = player.inv.count(SwanObjs.raw_fresh)
        return when {
            franklin == 0 -> 6
            franklin < SwanSub.FRANKLIN_LIT -> 7
            franklin == SwanSub.FRANKLIN_LIT && fixed + sheets < WALLS -> 8
            franklin == SwanSub.FRANKLIN_LIT && fixed < WALLS -> 9
            arnold == 0 -> 10
            arnold < SwanSub.ARNOLD_DONE && given + cooked >= SwanSub.MONKFISH -> 13
            arnold < SwanSub.ARNOLD_DONE && given + cooked + raw >= SwanSub.MONKFISH -> 12
            arnold < SwanSub.ARNOLD_DONE -> 11
            franklin < SwanSub.FRANKLIN_DONE -> 14
            else -> 15
        }
    }

    private fun Inventory.count(obj: ObjType): Int = objs.sumOf { o -> if (o != null && o.id == obj.id) o.count else 0 }

    /**
     * Every stage, as constants of this class (the dialogue tree walk visits the stages its quest
     * script declares; [SwanStage] is a top-level object).
     */
    @Suppress("unused")
    private object WalkStages {
        const val STARTED = SwanStage.STARTED
        const val RUNES = SwanStage.RUNES
        const val AT_COLONY = SwanStage.AT_COLONY
        const val READY = SwanStage.READY
        const val TROLLS_DEAD = SwanStage.TROLLS_DEAD
        const val INSIDE = SwanStage.INSIDE
        const val JOBS = SwanStage.JOBS
        const val ARMY = SwanStage.ARMY
        const val DECLINED = SwanStage.DECLINED
        const val NECROMANCER = SwanStage.NECROMANCER
        const val BONES = SwanStage.BONES
        const val CRAFTERS = SwanStage.CRAFTERS
        const val POT = SwanStage.POT
        const val SEEDS = SwanStage.SEEDS
        const val QUEEN = SwanStage.QUEEN
        const val QUEEN_DEAD = SwanStage.QUEEN_DEAD
    }

    companion object {
        val SWAN_SONG: QuestDef =
            QuestDef(
                name = "Swan Song",
                varbit = { SwanVarBits.quest },
                complete = SwanStage.COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "15,000 Magic XP",
                        "10,000 Prayer XP",
                        "50,000 Fishing XP",
                        "25,000 coins",
                        "Access to the Piscatoris Fishing Colony",
                        "The ability to fish monkfish",
                    ),
                scrollObj = { SwanObjs.monkfish },
            )

        private const val REQUIRED_QP = 100
        private const val MAGIC_LEVEL = 66
        private const val BLOOD_RUNES = 5
        private const val LAVA_RUNES = 10
        private const val MIST_RUNES = 10
        private const val WALLS = 5
        private const val FIGHT_TICKS = 3000
        private const val MAGIC_XP = 15000.0
        private const val PRAYER_XP = 10000.0
        private const val FISHING_XP = 50000.0
        private const val REWARD_COINS = 25000
    }
}
