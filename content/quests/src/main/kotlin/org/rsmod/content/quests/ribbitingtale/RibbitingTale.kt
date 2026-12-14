package org.rsmod.content.quests.ribbitingtale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseWoodcuttingLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocApLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ribbiting Tale of a Lily Pad Labour Dispute (OSRS Wiki, its Transcript and Quick guide).
 * Progress is the cache varbit `frog_quest` with Quest Helper's values (0..30, the quest row's
 * endstate 32); the cache multinpcs/multilocs switch on it:
 * - 0 Marcellus at the Locus Oasis (Children of the Sun, 15 Woodcutting) -> 2;
 * - 2 the blue frogs (Sue and Gary) -> 4; 4 Marcellus: only their leader -> 6;
 * - 6 Sue/Gary call an election -> 8; 8 Dave/Jane want oranges -> 10; chop the orange tree -> 12;
 * - 12 sabotage Cuthbert's lily pad -> 14; 14 Sue/Gary -> the hop-off (Cuthbert sinks) -> 16;
 * - 16 the frogs' terms -> 18; 18 Marcellus wants proof -> 20; 20 Sue/Gary: steal something -> 22;
 * - 22 the love letter (bed) gives the chest's combination, NALIA -> the plushy, 24;
 * - 24 plant the plushy in the capybara dung -> 26: Cuthbert, Lord of Dread attacks; kill him -> 28;
 * - 28 Marcellus accepts the terms -> 30; 30 Sue/Gary -> complete (32).
 * Completion sets `frog_quest_patch_unlocked` (the Locus Oasis hardwood patch and Marcellus the
 * farmer); before that the patch answers with Marcellus' Transcript line.
 *
 * Simplified (authored): the chest's combination lock (interface 809, five letter dials) is a text
 * input; the hop-off is its Transcript dialogue, not a cutscene.
 */
class RibbitingTale
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val spawns: TempSpawns,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RibbitingTale::class.java, "ribbiting_tale") }
    private val cuthbertCombatId by lazy { npcTypes[FrogNpcs.cuthbert_combat].id }

    private val speakers by lazy {
        mapOf<String, NpcType>(
            "Marcellus" to npcTypes[FrogNpcs.marcellus],
            "Frog" to npcTypes[FrogNpcs.gary_unnamed],
            "Sue" to npcTypes[FrogNpcs.sue_named],
            "Gary" to npcTypes[FrogNpcs.gary_named],
            "Dave" to npcTypes[FrogNpcs.dave_named],
            "Jane" to npcTypes[FrogNpcs.jane_named],
            "Cuthbert" to npcTypes[FrogNpcs.cuthbert_named],
            "Cuthbert, Lord of Dread" to npcTypes[FrogNpcs.cuthbert_combat],
        )
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RIBBITING_TALE) {
            statAdvance(stats.woodcutting, WC_XP * xpMods.get(player, stats.woodcutting))
            VarPlayerIntMapSetter.set(player, FrogVarBits.patch_unlocked, 1)
        }
        with(QuestTalk) {
            register(npcTypes, FrogNpcs.marcellus, RIBBITING_TALE, wants = { state < COMPLETE }) { marcellus(it) }
            default(npcTypes, FrogNpcs.marcellus_farmer) { section(it, "Talking to Marcellus (2)") }
            default(npcTypes, FrogNpcs.marcellus) { section(it, "Talking to Marcellus (2)") }
            for (frog in listOf(FrogNpcs.gary_unnamed, FrogNpcs.sue_unnamed, FrogNpcs.gary_named, FrogNpcs.sue_named)) {
                register(npcTypes, frog, RIBBITING_TALE, wants = { state < COMPLETE }) { garyOrSue(it) }
                default(npcTypes, frog) { section(it, "Talking to Gary or Sue (4)") }
            }
            for (frog in listOf(FrogNpcs.dave_named, FrogNpcs.jane_named)) {
                register(npcTypes, frog, RIBBITING_TALE, wants = { state < COMPLETE }) { daveOrJane(it) }
                default(npcTypes, frog) { section(it, "Talking to Dave or Jane (4)") }
            }
            register(npcTypes, FrogNpcs.cuthbert_named, RIBBITING_TALE, wants = { state in FROGS_MET..SABOTAGED }) {
                section(it, if (state == FROGS_MET) "Talking to Cuthbert" else "Talking to Cuthbert (2)")
            }
        }
        onLocOpLabel(locTypes, FrogLocs.tree_op, "Chop down") { chopTree() }
        onLocOpLabel(locTypes, FrogLocs.lily_pad_op, "Sabotage") { sabotage() }
        // The pad floats in the pond (water all round): reached from the bank, two tiles off.
        onLocApLabel(locTypes, FrogLocs.lily_pad_op, "Sabotage", range = 2) { sabotage() }
        onLocOpLabel(locTypes, FrogLocs.bed_op, "Search") { searchBed() }
        onLocOpLabel(locTypes, FrogLocs.chest, "Open") { openChest() }
        onLocOpLabel(locTypes, FrogLocs.poo_plant, "Plant-evidence") { plant() }
        onLocOpLabel(locTypes, FrogLocs.poo_inspect, "Inspect") { inspectDung() }
        onHeldOpLabel(objTypes, FrogObjs.letter, "Read") { readLetter() }
        // Any kill of Cuthbert, Lord of Dread by a player due to fight him counts (also one re-spawned at login).
        onEvent<NpcKilledEvent> {
            if (npc.type.id == cuthbertCombatId && hero.questState(RIBBITING_TALE) == PLANTED) {
                hero.setQuestState(RIBBITING_TALE, CUTHBERT_DEAD)
            }
        }
        // Logging out despawns Cuthbert (a temp npc); back at the dung he is waiting again.
        onPlayerLogin {
            if (player.questState(RIBBITING_TALE) == PLANTED && player.coords.chebyshevDistance(CUTHBERT_SPAWN) <= CUTHBERT_RANGE) {
                spawnCuthbert(player)
            }
        }
        FarmingHooks.vetoPatch(LOCUS_PATCH) {
            if (player.isQuestComplete(RIBBITING_TALE)) return@vetoPatch false
            section(null, "Interacting with the hardwood patch")
            true
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RIBBITING_TALE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RIBBITING_TALE, value)

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) =
        runQuestSection(npc, dialogue, title, hooks, speakers)

    /* Marcellus */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(CHILDREN_OF_THE_SUN) && player.baseWoodcuttingLvl >= WC_LEVEL

    private suspend fun ProtectedAccess.marcellus(npc: Npc) {
        when (state) {
            0 ->
                if (!meetsRequirements()) {
                    section(npc, "Talking to Marcellus without the requirements to start")
                } else {
                    section(npc, "Talking to Marcellus", SimpleQuestHooks(options = mapOf("Yes." to { if (state == 0) setState(STARTED) })))
                }
            STARTED -> section(npc, "Talking to Marcellus again")
            FROGS_MET -> {
                section(npc, "Talking to Marcellus after talking to Gary and Sue")
                setState(LEADER_ASKED)
            }
            LEADER_ASKED,
            ELECTION,
            ORANGES,
            TREE_CHOPPED,
            SABOTAGED,
            HOPPED -> section(npc, "Talking to Marcellus again (2)")
            TERMS -> {
                section(npc, "Talking to Marcellus after talking to Gary and Sue (2)")
                setState(PROOF_ASKED)
            }
            PROOF_ASKED,
            STEAL,
            PLUSHY_FOUND -> section(npc, "Talking to Marcellus again (3)")
            PLANTED -> section(npc, "Talking to Dave, Jane, or Marcellus before defeating Cuthbert")
            CUTHBERT_DEAD -> {
                section(npc, "Telling Marcellus of the evidence")
                setState(DEAL)
            }
            DEAL -> section(npc, "Talking to Marcellus again (4)")
        }
    }

    /* Sue and Gary (blue frogs) */

    private suspend fun ProtectedAccess.garyOrSue(npc: Npc) {
        when (state) {
            STARTED -> {
                section(npc, "Talking to the blue frogs")
                setState(FROGS_MET)
            }
            FROGS_MET -> section(npc, "Talking to Gary or Sue again")
            LEADER_ASKED -> {
                section(npc, "Talking to Gary or Sue")
                setState(ELECTION)
            }
            ELECTION,
            ORANGES,
            TREE_CHOPPED -> section(npc, "Talking to Gary or Sue again (2)")
            SABOTAGED -> {
                section(npc, "Talking to Gary or Sue after sabotaging the lily pad")
                section(npc, "Watching the frog hop-off")
                setState(HOPPED)
            }
            HOPPED -> {
                section(npc, "Talking to Gary or Sue (2)")
                setState(TERMS)
            }
            TERMS -> section(npc, "Talking to Gary or Sue again (3)")
            PROOF_ASKED -> {
                section(npc, "Talking to Gary or Sue (3)")
                setState(STEAL)
            }
            STEAL,
            PLUSHY_FOUND ->
                if (carries(FrogObjs.plushy)) {
                    section(npc, "Talking to Gary or Sue with the plushy")
                } else {
                    section(npc, "Talking to Gary or Sue again (4)")
                }
            PLANTED -> section(npc, "Talking to Gary or Sue before defeating Cuthbert")
            CUTHBERT_DEAD -> section(npc, "Talking to Gary or Sue after defeating Cuthbert")
            DEAL -> {
                section(npc, "Talking to Gary or Sue after Marcellus accepts the terms")
                completeQuest(RIBBITING_TALE)
            }
        }
    }

    /* Dave and Jane (yellow frogs, guarding the lily pads) */

    private suspend fun ProtectedAccess.daveOrJane(npc: Npc) {
        when (state) {
            FROGS_MET,
            LEADER_ASKED -> section(npc, "Talking to Dave or Jane")
            ELECTION -> {
                section(npc, "Talking to Dave or Jane (2)")
                setState(ORANGES)
            }
            ORANGES -> section(npc, "Talking to Dave or Jane again")
            TREE_CHOPPED,
            SABOTAGED -> section(npc, "Talking to Dave or Jane after chopping down the orange tree")
            HOPPED,
            TERMS,
            PROOF_ASKED,
            STEAL,
            PLUSHY_FOUND -> section(npc, "Talking to Dave or Jane after the hop-off")
            PLANTED -> section(npc, "Talking to Dave, Jane, or Marcellus before defeating Cuthbert")
            CUTHBERT_DEAD,
            DEAL -> section(npc, "Talking to Dave or Jane (3)")
        }
    }

    /* The orange tree and the lily pad */

    private suspend fun ProtectedAccess.chopTree() {
        if (state != ORANGES) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        if (!player.hasToolOf(objTypes, content.woodcutting_axe)) {
            mes("You need an axe to chop down this tree.")
            return
        }
        anim(seqs.human_woodcutting_bronze_axe)
        delay(CHOP_TICKS)
        setState(TREE_CHOPPED)
        section(null, "After chopping down the orange tree")
    }

    private suspend fun ProtectedAccess.sabotage() {
        when (state) {
            ELECTION,
            ORANGES -> section(null, "Attempting to sabotage the lily pad")
            TREE_CHOPPED -> {
                section(null, "Sabotaging the lily pad")
                setState(SABOTAGED)
            }
        }
    }

    /* The evidence: the love letter, the chest and the plushy */

    private suspend fun ProtectedAccess.searchBed() {
        if (state !in STEAL..PLUSHY_FOUND) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is already holding the love letter:" to { carries(FrogObjs.letter) },
                        "If the player has no inventory space:" to { inv.isFull() },
                    ),
                boxes = mapOf("You search the bed and find a love letter." to { invAdd(inv, FrogObjs.letter, 1); false }),
            )
        section(null, "Searching Marcellus' bed", hooks)
    }

    private suspend fun ProtectedAccess.readLetter() {
        // Wiki: Transcript:Love letter.
        mesbox(
            "My dearest Nalia,<br><br>As I gaze into the night sky, the stars shine like diamonds, reminding me of your " +
                "radiant beauty. Over the years, my love for you has only grown."
        )
        // Wiki: Transcript:Love letter.
        mesbox(
            "It matures like a fine cheese, developing a scent that is truly unforgettable. I pray to Ralos that we will " +
                "soon be united, and I also pray that this letter is not mysteriously lost like the last 28 I sent."
        )
        mesbox("Forever yours,<br>Marcellus") // Wiki: Transcript:Love letter.
    }

    private suspend fun ProtectedAccess.openChest() {
        when {
            state < STEAL -> mes("The chest is locked.") // Authored (not Wiki).
            state == STEAL -> {
                // Authored: interface 809's five letter dials, as a text input (Wiki answer NALIA).
                val code = stringDialog("Enter the combination:")
                if (!code.trim().equals(COMBINATION, ignoreCase = true)) {
                    mes("The chest doesn't open.") // Authored (not Wiki).
                    return
                }
                setState(PLUSHY_FOUND)
                section(null, "Unlocking Marcellus' chest", plushyHooks("You unlock the chest and find a plushy inside."))
            }
            state == PLUSHY_FOUND -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player already has the plushy:" to { carries(FrogObjs.plushy) },
                                "If the player has no inventory space:" to { inv.isFull() },
                            ),
                        boxes = mapOf("You open the chest and find a plushy inside." to { invAdd(inv, FrogObjs.plushy, 1); false }),
                    )
                section(null, "Opening the chest after unlocking it", hooks)
            }
            else -> section(null, "Opening the chest after planting the evidence")
        }
    }

    private fun ProtectedAccess.plushyHooks(box: String) =
        SimpleQuestHooks(
            conditions = mapOf("If the player has no inventory space:" to { inv.isFull() }),
            boxes = mapOf(box to { invAdd(inv, FrogObjs.plushy, 1); false }),
        )

    private suspend fun ProtectedAccess.plant() {
        when {
            state == PLUSHY_FOUND && carries(FrogObjs.plushy) -> {
                invDel(inv, FrogObjs.plushy, 1)
                setState(PLANTED)
                spawnCuthbert()
                section(null, "Planting the plushy")
            }
            carries(FrogObjs.letter) -> section(null, "Attempting to plant the letter")
            else -> section(null, "Planting without evidence")
        }
    }

    /** At 26 the dung shows Inspect: Cuthbert comes back for the player if he isn't already out. */
    private fun ProtectedAccess.inspectDung() {
        if (state != PLANTED) return
        spawnCuthbert().say(DREAD_LINE)
    }

    private fun ProtectedAccess.spawnCuthbert(): Npc = spawnCuthbert(player)

    private fun spawnCuthbert(player: Player): Npc =
        spawns.spawn(
            player,
            CUTHBERT_KEY,
            FrogNpcs.cuthbert_combat,
            CUTHBERT_SPAWN,
            lifetime = CUTHBERT_LIFETIME,
            attack = true,
            onKilled = { killer -> if (killer.questState(RIBBITING_TALE) == PLANTED) killer.setQuestState(RIBBITING_TALE, CUTHBERT_DEAD) },
        )

    companion object {
        const val STARTED = 2
        const val FROGS_MET = 4
        const val LEADER_ASKED = 6
        const val ELECTION = 8
        const val ORANGES = 10
        const val TREE_CHOPPED = 12
        const val SABOTAGED = 14
        const val HOPPED = 16
        const val TERMS = 18
        const val PROOF_ASKED = 20
        const val STEAL = 22
        const val PLUSHY_FOUND = 24
        const val PLANTED = 26
        const val CUTHBERT_DEAD = 28
        const val DEAL = 30
        const val COMPLETE = 32

        private const val WC_LEVEL = 15
        private const val WC_XP = 2_000.0
        private const val CHOP_TICKS = 3
        private const val COMBINATION = "NALIA"
        private const val CUTHBERT_KEY = "frog_quest_cuthbert"
        private const val CUTHBERT_LIFETIME = 500
        private const val CUTHBERT_RANGE = 20
        private const val DREAD_LINE = "You! Prepare to face the Lord of Dread!"

        /** FarmingData patch key of the Locus Oasis hardwood patch (farming_hardwood_tree_patch_4). */
        const val LOCUS_PATCH = "hardwood_locus_oasis"

        /** Quest Helper's Cuthbert step (1688,2977), beside the dung. */
        val CUTHBERT_SPAWN = CoordGrid(1688, 2977, 0)

        val RIBBITING_TALE =
            QuestDef(
                name = "The Ribbiting Tale of a Lily Pad Labour Dispute",
                varbit = { FrogVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "2,000 Woodcutting XP",
                        "Access to a new Hardwood Farming patch",
                    ),
                scrollObj = { FrogObjs.plushy },
                listRow = "quest_ribbitingtale",
                completionVars = listOf(CompletionVar({ FrogVarBits.patch_unlocked }, 1)),
            )
    }
}

internal object FrogNpcs : NpcReferences() {
    /** Multinpc base (on frog_quest_patch_unlocked): marcellus_normal, then the farmer. */
    val marcellus = find("frog_quest_marcellus_normal")
    val marcellus_farmer = find("frog_quest_marcellus_farmer")
    val gary_unnamed = find("frog_quest_gary_unnamed")
    val gary_named = find("frog_quest_gary_named")
    val sue_unnamed = find("frog_quest_sue_unnamed")
    val sue_named = find("frog_quest_sue_named")
    val dave_named = find("frog_quest_dave_named")
    val jane_named = find("frog_quest_jane_named")
    val cuthbert_named = find("frog_quest_cuthbert_named")
    val cuthbert_combat = find("frog_quest_cuthbert_combat")
}

internal object FrogLocs : LocReferences() {
    val tree_op = find("frog_quest_tree_op")
    val lily_pad_op = find("frog_quest_lily_pad_destroyable_op")
    val bed_op = find("frog_quest_bed_op")
    val chest = find("frog_quest_chest")
    val poo_plant = find("frog_quest_poo_plant_op")
    val poo_inspect = find("frog_quest_poo_inspect_op")
}

internal object FrogObjs : ObjReferences() {
    val letter = find("frog_quest_letter")
    val plushy = find("frog_quest_plushy")
}

internal object FrogVarBits : VarBitReferences() {
    val quest = find("frog_quest")
    val patch_unlocked = find("frog_quest_patch_unlocked")
}
