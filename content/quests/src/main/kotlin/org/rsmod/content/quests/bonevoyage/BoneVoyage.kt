package org.rsmod.content.quests.bonevoyage

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.teleportjewellery.JewelleryGates
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.ascentofarceuus.BelowHooks
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.takeAll
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Bone Voyage (OSRS Wiki quick guide + transcript; Quest Helper's fossilquest_progress values).
 *
 * States (varbit fossilquest_progress, cache end 50): 0; 5 see the barge foreman; 10 the Varrock
 * sawmill operator; 11 the sawmill proposal out (the Woodcutting Guild's operator, or Berry at the
 * guild's east gate without the requirements, signs it); 15 the trade agreement back to Varrock; 20
 * the barge reinforced (back to the foreman); 21 board the barge (the lead navigator); 22 the Rusty
 * Anchor (Jack Seagull); 23 back to the navigators; 25 the bone charm (fossilquest_lucky_charm 1 got,
 * 2 given) and the potion of sealegs (fossilquest_potion 1 asked, 2 made, 3 given); 30 ready to
 * sail; 35 a voyage failed or was aborted (try again); 50 arrived on Fossil Island.
 *
 * Needs 100 kudos and The Dig Site (Wiki). The barge: the barge guard's Embark puts you on its deck
 * (level 1) and his Disembark back on the quay. After the quest the guard's Quick-Travel and the
 * navigators' Travel take you to Fossil Island (shortest-path ships.tsv: 3362,3445 -> 3724,3807); the
 * Museum Camp rowboat brings you back. The voyage itself is [BoneVoyageSailing].
 */
class BoneVoyage
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val npcList: NpcList,
    private val sailing: BoneVoyageSailing,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(BoneVoyage::class.java, "bone_voyage") }

    private val speakers by lazy {
        mapOf(
            "Lead Navigator" to BvNpcs.lead_quest,
            "Junior Navigator" to BvNpcs.junior_quest,
            "Ahab" to BvNpcs.ahab,
            "Jack Seagull" to BvNpcs.jack,
            "Longbow Ben" to BvNpcs.ben,
        )
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(BONE_VOYAGE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(BONE_VOYAGE, value)

    private val ProtectedAccess.charm: Int
        get() = player.vars[BvVarbits.lucky_charm]

    private val ProtectedAccess.potion: Int
        get() = player.vars[BvVarbits.potion]

    override fun ScriptContext.startup() {
        // Wiki (Digsite pendant): Fossil Island needs Bone Voyage (+ the House on the Hill's Strange
        // Machine, not built yet: the quest alone unlocks it for now).
        JewelleryGates.register("digsite_pendant", "Fossil Island") { player ->
            if (player.isQuestComplete(BONE_VOYAGE)) null
            else "You need to complete Bone Voyage to teleport to Fossil Island." // Authored (not Wiki).
        }
        // Wiki (Digsite pendant): "Once Dragon Slayer II has been completed, a teleport to Lithkren can
        // be unlocked" (+ the Strange Machine north of the rune dragons, not built: the quest alone for
        // now). The message is the Wiki's locked-destination line (jewellery.tsv).
        JewelleryGates.register("digsite_pendant", "Lithkren Dungeon") { player ->
            if (player.isQuestComplete(DragonSlayerII.DRAGON_SLAYER_II)) null
            else "You have not yet unlocked that destination."
        }
        QuestRewards.register(BONE_VOYAGE) { invAddOrDrop(objRepo, BvObjs.note_book) }
        JournalStages.register(BONE_VOYAGE) { journalStep(it) }
        with(QuestTalk) {
            register(npcTypes, BvNpcs.curator, BONE_VOYAGE, wants = { wantsCurator() }) { talkCurator(it) }
            default(npcTypes, BvNpcs.foreman, BONE_VOYAGE, wants = { state in FOREMAN until COMPLETE }) {
                talkForeman(it)
            }
            // One npc (Wiki: Sawmill operator, id 3101) at both the Varrock Lumber Yard and the
            // Woodcutting Guild (construction's spawns), talked to across the counter: which one
            // you're at picks the conversation; the Guild's before the proposal is his usual talk.
            overBarrier(npcTypes, BvNpcs.sawmill)
            register(npcTypes, BvNpcs.sawmill, BONE_VOYAGE, wants = { state in SAWMILL..AGREEMENT }) {
                when {
                    !atGuild(it) -> talkSawmill(it)
                    state in PROPOSAL..AGREEMENT -> talkGuildSawmill(it)
                    else -> with(QuestTalk) { talkDefault(it, BvNpcs.sawmill) }
                }
            }
            register(npcTypes, BvNpcs.berry, BONE_VOYAGE, wants = { state in PROPOSAL..AGREEMENT }) { talkBerry(it) }
            for (guard in BvNpcs.port_guards) {
                default(npcTypes, guard) { runQuestSection(it, dialogue, "Talking to the barge guard", guardHooks(), speakers) }
            }
            default(npcTypes, BvNpcs.barge_guard) {
                runQuestSection(it, dialogue, "Talking to the barge guard", speakers = speakers)
            }
            // Their bases are multinpcs with no ops: Talk-to is on the visible forms.
            default(npcTypes, BvNpcs.david_vis) { runQuestSection(it, dialogue, "Talking to David", speakers = speakers) }
            default(npcTypes, BvNpcs.john_vis) { runQuestSection(it, dialogue, "Talking to John", speakers = speakers) }
            default(npcTypes, BvNpcs.lead_quest, BONE_VOYAGE, wants = { state in BARGE until COMPLETE }) { talkLead(it) }
            default(npcTypes, BvNpcs.junior_quest, BONE_VOYAGE, wants = { state in BARGE until COMPLETE }) {
                talkJunior(it)
            }
            register(npcTypes, BvNpcs.jack, BONE_VOYAGE, wants = { state == JACK }) {
                runQuestSection(it, dialogue, "Talking to Jack Seagull", jackHooks(), speakers)
            }
            // Longbow Ben, beside Jack at the Rusty Anchor: his "Ever made any cursed voyages?"
            // continues as Jack Seagull's (Wiki transcript); otherwise his "Arrr, matey!".
            register(npcTypes, BvNpcs.ben, BONE_VOYAGE, wants = { state == JACK }) { talkBen(it) }
            default(npcTypes, BvNpcs.ben) { npc ->
                startDialogue(npc) { chatNpc(neutral, "Arrr, matey!") }
            }
            register(npcTypes, BvNpcs.apothecary, BONE_VOYAGE, wants = { wantsApothecary() }) { talkApothecary(it) }
            register(npcTypes, BvNpcs.odd_old_man, BONE_VOYAGE, wants = { wantsOddOldMan() }) { talkOddOldMan(it) }
        }

        for (guard in BvNpcs.port_guards) onOpNpc3(guard) { embark() }
        onOpNpc3(BvNpcs.barge_guard) { disembark() }
        onOpNpc4(BvNpcs.port_guard_postquest) { travelToIsland() }
        onOpNpc3(BvNpcs.lead_postquest) { travelToIsland() }
        onOpNpc3(BvNpcs.junior_postquest) { travelToIsland() }
        onOpLoc1(BvLocs.camp_rowboat) { telejump(DIGSITE_QUAY) }

        WoodcuttingGuildGate.onRefused = { berryAtGate() }
        sailing.onArrive = { arrive() }
        sailing.onFail = { failed() }
    }

    /* Curator Haig Halen */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(DIG_SITE) && player.vars[BvVarbits.kudos] >= REQUIRED_KUDOS

    private fun ProtectedAccess.wantsCurator(): Boolean =
        state in FOREMAN until COMPLETE || (state == 0 && player.isQuestComplete(DIG_SITE))

    private suspend fun ProtectedAccess.talkCurator(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not completed The Dig Site:" to { !player.isQuestComplete(DIG_SITE) },
                        "If the player has completed The Dig Site but doesn't have enough Kudos:" to {
                            player.isQuestComplete(DIG_SITE) && !meetsRequirements()
                        },
                    ),
                options = mapOf("Yes." to { if (state == 0 && meetsRequirements()) setState(FOREMAN) }),
            )
        val section = if (state == 0) "Talking to Curator Haig Halen" else "Talking to Haig Halen again"
        runQuestSection(npc, dialogue, section, hooks, speakers)
    }

    /* The barge foreman */

    private suspend fun ProtectedAccess.talkForeman(npc: Npc) {
        when (state) {
            FOREMAN -> {
                commitOnClose({ if (state == FOREMAN) setState(SAWMILL) }) {
                    runQuestSection(npc, dialogue, "Talking to the barge foreman", speakers = speakers)
                }
            }
            in SAWMILL until REINFORCED -> runQuestSection(npc, dialogue, "Talking to barge foreman again", speakers = speakers)
            REINFORCED -> {
                commitOnClose({ if (state == REINFORCED) setState(BARGE) }) {
                    runQuestSection(npc, dialogue, "Talking to the barge foreman (2)", speakers = speakers)
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to the barge foreman again", speakers = speakers)
        }
    }

    /* The sawmill operators and Berry */

    /** The plank options belong to the sawmill's own conversation: the quest's talk offers its topic. */
    private val plankOptions =
        listOf("Planks please!", "What kind of planks can you make?", "Can I buy some housing supplies?")

    private fun sawmillHooks(options: Map<String, suspend () -> Unit>, conditions: Map<String, () -> Boolean>) =
        SimpleQuestHooks(
            conditions = conditions,
            options = options,
            visibility = plankOptions.associateWith { { false } },
        )

    private suspend fun ProtectedAccess.talkSawmill(npc: Npc) {
        val hooks =
            sawmillHooks(
                options =
                    mapOf(
                        MUSEUM to {
                            when (state) {
                                SAWMILL -> {
                                    invAddOrDrop(objRepo, BvObjs.proposal)
                                    setState(PROPOSAL)
                                }
                                PROPOSAL -> if (!owns(BvObjs.proposal)) invAddOrDrop(objRepo, BvObjs.proposal)
                            }
                        },
                    ),
                conditions =
                    mapOf(
                        "If the player doesn't have the trade agreement:" to { !carries(BvObjs.agreement) },
                        "If the player has the trade agreement with them:" to { carries(BvObjs.agreement) },
                    ),
            )
        val section =
            when {
                state == SAWMILL -> "Talking to the sawmill operator"
                state == PROPOSAL && !owns(BvObjs.proposal) -> "Claiming another trade proposal"
                state == PROPOSAL -> "Talking to the sawmill operator again"
                else -> "Returning to the Varrock sawmill operator"
            }
        runQuestSection(npc, dialogue, section, returnHooks(hooks), speakers)
    }

    /** The Varrock operator takes the signed agreement (transcript box "You hand over the signed documents."). */
    private fun ProtectedAccess.returnHooks(base: SimpleQuestHooks): QuestDialogueHooks =
        object : QuestDialogueHooks by base {
            override suspend fun Dialogue.onBox(text: String): Boolean {
                if (text == "You hand over the signed documents." && state == AGREEMENT && carries(BvObjs.agreement)) {
                    takeAll(BvObjs.agreement to 1)
                    setState(REINFORCED)
                }
                return with(base) { onBox(text) }
            }
        }

    /** The Woodcutting Guild's operator (Great Kourend), not the Varrock Lumber Yard's. */
    private fun atGuild(npc: Npc): Boolean = npc.coords.x < GUILD_X_MAX

    private suspend fun ProtectedAccess.talkGuildSawmill(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the sawmill proposal:" to { !carries(BvObjs.proposal) },
                        "If the player has the the sawmill proposal:" to { carries(BvObjs.proposal) },
                    ),
                options =
                    mapOf(
                        MUSEUM to {
                            if (state == AGREEMENT && !owns(BvObjs.agreement)) invAddOrDrop(objRepo, BvObjs.agreement)
                        },
                    ),
                boxes =
                    mapOf(
                        "You hand over the proposal, the sawmill operator glances over it before signing and returning the document." to {
                            sign()
                            false
                        },
                    ),
                visibility = plankOptions.associateWith { { false } },
            )
        val section =
            when {
                state == PROPOSAL -> "Talking to the Hosidius sawmill operator"
                !owns(BvObjs.agreement) -> "Claiming another trade agreement from the operator"
                else -> "Talking to Hosidius sawmill operator again"
            }
        runQuestSection(npc, dialogue, section, hooks, speakers)
    }

    /** The proposal becomes the signed trade agreement. */
    private fun ProtectedAccess.sign() {
        if (state != PROPOSAL || !carries(BvObjs.proposal)) return
        takeAll(BvObjs.proposal to 1)
        invAddOrDrop(objRepo, BvObjs.agreement)
        setState(AGREEMENT)
    }

    /** Wiki: without the requirements, opening the guild's eastern gate brings Berry, who signs. */
    private fun ProtectedAccess.canEnterGuild(): Boolean = player.woodcuttingLvl >= GUILD_WOODCUTTING

    private suspend fun ProtectedAccess.talkBerry(npc: Npc?) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the requirements to enter the Woodcutting Guild:" to { !canEnterGuild() },
                        "If the player has the requirements to enter the Woodcutting Guild:" to { canEnterGuild() },
                    ),
                boxes =
                    mapOf(
                        "You hand the proposal to Berry, he glances over it before signing and returning the document." to {
                            sign()
                            false
                        },
                    ),
            )
        val section =
            when {
                state == PROPOSAL && carries(BvObjs.proposal) -> "Talking to Berry"
                state == PROPOSAL -> return
                !owns(BvObjs.agreement) && !canEnterGuild() -> "Reclaiming the trade agreement from Berry"
                else -> "Talking to Berry again"
            }
        if (section == "Reclaiming the trade agreement from Berry") invAddOrDrop(objRepo, BvObjs.agreement)
        val berry = npc ?: findBerry() ?: return
        runQuestSection(berry, dialogue, section, hooks, speakers)
    }

    /** The gate's refusal: Berry comes instead (true = the quest handled it). */
    private suspend fun ProtectedAccess.berryAtGate(): Boolean {
        if (state !in PROPOSAL..AGREEMENT || canEnterGuild()) return false
        val berry = findBerry() ?: return false
        talkBerry(berry)
        return true
    }

    private fun ProtectedAccess.findBerry(): Npc? =
        npcList.firstOrNull { it.type.id == BvNpcs.berry.id && it.coords.chebyshevDistance(player.coords) <= BERRY_RANGE }

    /* The barge */

    /** "Can I go onto the barge?" "Absolutely, ..." then he helps you aboard. */
    private fun ProtectedAccess.guardHooks(): SimpleQuestHooks =
        SimpleQuestHooks(options = mapOf("Can I go onto the barge?" to { embark() }))

    private fun ProtectedAccess.embark() {
        if (state < BARGE && !player.isQuestComplete(BONE_VOYAGE)) {
            // Authored (not Wiki): the barge isn't ready before the foreman's go-ahead.
            mes("The barge isn't ready to board yet.")
            return
        }
        mes("The barge guard helps you board the ship.")
        telejump(BARGE_DECK)
    }

    private fun ProtectedAccess.disembark() {
        mes("The barge guard helps you off the ship.")
        telejump(DIGSITE_QUAY)
    }

    private fun ProtectedAccess.travelToIsland() {
        if (!player.isQuestComplete(BONE_VOYAGE)) return
        telejump(ISLAND_LANDING)
    }

    /**
     * The journal's quick-guide step (1-based) for each stage: the charm and potion errands of stage
     * 25 by their own varbits, in the guide's order (odd old man, apothecary twice, potion, charm).
     */
    private fun journalStep(player: Player): Int? {
        val charm = player.vars[BvVarbits.lucky_charm]
        val potion = player.vars[BvVarbits.potion]
        return when (player.questState(BONE_VOYAGE)) {
            in 1 until FOREMAN -> 1
            in FOREMAN until SAWMILL -> 2
            SAWMILL -> 3
            in PROPOSAL until AGREEMENT -> 4
            in AGREEMENT until REINFORCED -> 5
            REINFORCED -> 6
            BARGE -> 7
            JACK -> 9
            NAVIGATORS -> 10
            ITEMS ->
                when {
                    charm < CHARM_GOT -> 12
                    potion < POTION_ASKED -> 13
                    potion < POTION_MADE -> 14
                    potion < POTION_GIVEN -> 15
                    else -> 16
                }
            in READY until COMPLETE -> 17
            else -> null
        }
    }

    /* The Rusty Anchor */

    private suspend fun ProtectedAccess.talkBen(npc: Npc) {
        var cursed = false
        val hooks = SimpleQuestHooks(options = mapOf(CURSED to { cursed = true }))
        runQuestSection(npc, dialogue, "Talking to Longbow Ben", hooks, speakers)
        if (!cursed) return
        val jack = npc.coords.let { c -> npcList.firstOrNull { it.type.id == BvNpcs.jack.id && it.coords.chebyshevDistance(c) <= 6 } }
        // The branch starts past the option itself, so its hook doesn't run: the stage moves here.
        if (state == JACK) setState(NAVIGATORS)
        runQuestBranch(jack ?: npc, dialogue, "Talking to Jack Seagull", CURSED, speakers = speakers)
    }

    private fun ProtectedAccess.jackHooks(): SimpleQuestHooks =
        SimpleQuestHooks(options = mapOf(CURSED to { if (state == JACK) setState(NAVIGATORS) }))

    /* The navigators */

    private suspend fun ProtectedAccess.talkLead(npc: Npc) {
        var go = false
        val ready = readyHooks { go = true }
        when {
            state == BARGE -> {
                val base = SimpleQuestHooks(options = mapOf(AWARE to { if (state == BARGE) setState(JACK) }))
                val root = dialogue.section("Talking to the Lead Navigator")
                runQuestSection(npc, dialogue, "Talking to the Lead Navigator", BelowHooks(base, root, speakers), speakers)
            }
            state == JACK -> runQuestSection(npc, dialogue, "Talking to the Lead Navigator again", speakers = speakers)
            state == NAVIGATORS -> {
                commitOnClose({ if (state == NAVIGATORS) setState(ITEMS) }) {
                    runQuestSection(npc, dialogue, "Returning to the navigators", speakers = speakers)
                }
            }
            state == ITEMS && potion < POTION_MADE ->
                runQuestSection(npc, dialogue, "Talking to Lead Navigator before getting the potion", speakers = speakers)
            state == ITEMS && potion == POTION_MADE && carries(BvObjs.potion) -> givePotion(npc, ready)
            state == ITEMS && potion == POTION_MADE ->
                runQuestSection(npc, dialogue, "Talking to Lead Navigator before getting the potion", speakers = speakers)
            state == ITEMS -> runFrom(npc, GIVE_POTION, READY_LINE, ready)
            state == READY -> runFrom(npc, GIVE_POTION, READY_LINE, ready)
            state == FAILED -> runQuestSection(npc, dialogue, "Talking to the Lead Navigator to try again", ready, speakers)
            else -> runQuestSection(npc, dialogue, "Talking to the Lead Navigator again", speakers = speakers)
        }
        // "I'm ready, let's go.": the voyage opens once the conversation closes.
        if (go) {
            if (state == FAILED) setState(READY)
            // Unsourced choice: the potion stays in the pack until here (a closed chat never loses it).
            // No carry gate: the relog-in-READY path has no re-issue (BoneVoyageSailing.kt:123), a gate would soft-lock.
            if (carries(BvObjs.potion)) takeAll(BvObjs.potion to 1)
            sailing.start(this)
        }
    }

    private fun ProtectedAccess.readyHooks(onReady: () -> Unit): QuestDialogueHooks {
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't completed Pandemonium:" to { true },
                        "If the player has completed Pandemonium:" to { false },
                    ),
                options = mapOf(READY_OPTION to { if (state in READY..FAILED) onReady() }),
            )
        return object : QuestDialogueHooks by base {
            // "Talking to the Lead Navigator to try again": "above" (play the start again) is the voyage.
            override fun takesOver(tag: String): Boolean = tag == "above" || base.takesOver(tag)
        }
    }

    private suspend fun ProtectedAccess.givePotion(npc: Npc, ready: QuestDialogueHooks) {
        // Wiki "Giving Lead Navigator the sealegs potion": the hand-over has no item box; the crew
        // drink it at "I'm ready, let's go." So the potion is taken when the voyage starts.
        VarPlayerIntMapSetter.set(player, BvVarbits.potion, POTION_GIVEN)
        if (charm == CHARM_GIVEN) {
            setState(READY)
            runQuestSection(npc, dialogue, GIVE_POTION, ready, speakers)
        } else {
            // The crew still waits on the junior navigator's charm: the hand-over lines only.
            runUntil(npc, GIVE_POTION, READY_LINE)
        }
    }

    private suspend fun ProtectedAccess.talkJunior(npc: Npc) {
        when {
            state < ITEMS -> runQuestSection(npc, dialogue, "Talking to the Junior Navigator", speakers = speakers)
            state == FAILED -> runQuestSection(npc, dialogue, "Talking to Junior Navigator after failing a voyage", speakers = speakers)
            charm < CHARM_GIVEN && carries(BvObjs.bone_charm) -> {
                takeAll(BvObjs.bone_charm to 1)
                VarPlayerIntMapSetter.set(player, BvVarbits.lucky_charm, CHARM_GIVEN)
                if (potion == POTION_GIVEN && state == ITEMS) setState(READY)
                runQuestSection(npc, dialogue, "Giving Junior Navigator the Bone charm", speakers = speakers)
            }
            charm < CHARM_GIVEN ->
                runQuestSection(npc, dialogue, "Talking to Junior Navigator before getting the lucky charm", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Junior Navigator again", speakers = speakers)
        }
    }

    /** Runs [section] from its line [text] on (the Wiki's "Same as above from ..."). */
    private suspend fun ProtectedAccess.runFrom(npc: Npc, section: String, text: String, hooks: QuestDialogueHooks) {
        val nodes = dialogue.section(section)
        val from = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(text) }.coerceAtLeast(0)
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes.drop(from)) }
    }

    /** Runs [section] up to (not including) its line [text]. */
    private suspend fun ProtectedAccess.runUntil(npc: Npc, section: String, text: String) {
        val nodes = dialogue.section(section)
        val until = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(text) }.let { if (it < 0) nodes.size else it }
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, nodes.take(until)) }
    }

    /* The potion of sealegs and the bone charm */

    private fun ProtectedAccess.wantsApothecary(): Boolean =
        state == ITEMS && (potion < POTION_MADE || (potion == POTION_MADE && !owns(BvObjs.potion)))

    private suspend fun ProtectedAccess.talkApothecary(npc: Npc) {
        val hasIngredients = { carries(BvObjs.vodka, 2) && carries(BvObjs.marrentill_unf) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the ingredients:" to { !hasIngredients() },
                        "If the player has the ingredients:" to { hasIngredients() },
                    ),
                options =
                    mapOf("Talk about Bone Voyage." to { if (potion == 0) VarPlayerIntMapSetter.set(player, BvVarbits.potion, POTION_ASKED) }),
                boxes =
                    mapOf(
                        "You hand the apothecary the ingredients. He adds a few herbs of his own before handing back the foul-smelling concoction." to {
                            if (potion == POTION_ASKED && hasIngredients()) {
                                takeAll(BvObjs.vodka to 2, BvObjs.marrentill_unf to 1)
                                invAddOrDrop(objRepo, BvObjs.potion)
                                VarPlayerIntMapSetter.set(player, BvVarbits.potion, POTION_MADE)
                            }
                            false
                        },
                        "The apothecary hands you another potion of sealegs." to {
                            if (!owns(BvObjs.potion)) invAddOrDrop(objRepo, BvObjs.potion)
                            false
                        },
                    ),
            )
        val section =
            when (potion) {
                0 -> "Talking to the Apothecary"
                POTION_ASKED -> "Talking to the Apothecary again"
                else -> if (owns(BvObjs.potion)) "Talking to Apothecary after getting the potion" else "Claiming another potion of sealegs"
            }
        runQuestSection(npc, dialogue, section, hooks, speakers)
    }

    private fun ProtectedAccess.wantsOddOldMan(): Boolean =
        state == ITEMS && (charm == 0 || (charm == CHARM_GOT && !owns(BvObjs.bone_charm)))

    private suspend fun ProtectedAccess.talkOddOldMan(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "The Odd Old Man hands you a small object made out of bone." to {
                            if (charm < CHARM_GIVEN && !owns(BvObjs.bone_charm)) invAddOrDrop(objRepo, BvObjs.bone_charm)
                            if (charm == 0) VarPlayerIntMapSetter.set(player, BvVarbits.lucky_charm, CHARM_GOT)
                            false
                        },
                    ),
            )
        val section =
            when {
                charm == 0 -> "Talking to the Odd Old Man"
                !owns(BvObjs.bone_charm) -> "Claiming another Bone charm"
                else -> "Talking to Odd Old Man after getting the Bone charm"
            }
        runQuestSection(npc, dialogue, section, hooks, speakers)
    }

    /* The voyage's end */

    /** Completion first: an interrupted closing talk never leaves the quest unfinished. */
    private suspend fun ProtectedAccess.arrive() {
        val junior = nearJunior()
        telejump(ISLAND_LANDING)
        completeQuest(BONE_VOYAGE)
        if (junior != null) runQuestSection(junior, dialogue, "Finishing up", speakers = speakers)
    }

    private suspend fun ProtectedAccess.failed() {
        if (state == READY) setState(FAILED)
        telejump(BARGE_DECK)
        nearJunior()?.let { runQuestSection(it, dialogue, "If the player fails the voyage", speakers = speakers) }
    }

    private fun ProtectedAccess.nearJunior(): Npc? =
        npcList.firstOrNull { it.type.id == BvNpcs.junior_base.id && it.coords.chebyshevDistance(player.coords) <= BERRY_RANGE }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) + invTotal(bank, obj) > 0

    public companion object {
        public const val FOREMAN: Int = 5
        public const val SAWMILL: Int = 10
        public const val PROPOSAL: Int = 11
        public const val AGREEMENT: Int = 15
        public const val REINFORCED: Int = 20
        public const val BARGE: Int = 21
        public const val JACK: Int = 22
        public const val NAVIGATORS: Int = 23
        public const val ITEMS: Int = 25
        public const val READY: Int = 30
        public const val FAILED: Int = 35
        public const val COMPLETE: Int = 50

        public const val CHARM_GOT: Int = 1
        public const val CHARM_GIVEN: Int = 2
        public const val POTION_ASKED: Int = 1
        public const val POTION_MADE: Int = 2
        public const val POTION_GIVEN: Int = 3

        public const val REQUIRED_KUDOS: Int = 100
        /** The guild's own entry level (KourendHardScript's gate). */
        private const val GUILD_WOODCUTTING = 60
        private const val BERRY_RANGE = 16
        private const val GUILD_X_MAX = 2000
        private const val CURSED = "Ever made any cursed voyages?"

        private const val MUSEUM = "I'm here on behalf of the museum archaeological team."
        /** "Yep, that would be me.": either branch after it (the story or not) sends you to Jack. */
        private const val AWARE = "Yep, that would be me."
        private const val GIVE_POTION = "Giving Lead Navigator the sealegs potion"
        private const val READY_LINE = "Looks like we've got everything we need to set off!"
        private const val READY_OPTION = "I'm ready, let's go."

        /** The Digsite canal quay by the barge guard (shortest-path ships.tsv). */
        public val DIGSITE_QUAY: CoordGrid = CoordGrid(3362, 3445, 0)
        /** The barge's deck, by the lead navigator. */
        public val BARGE_DECK: CoordGrid = CoordGrid(3364, 3454, 1)
        /** Fossil Island's Museum Camp shore (shortest-path ships.tsv). */
        public val ISLAND_LANDING: CoordGrid = CoordGrid(3724, 3807, 0)

        public val BONE_VOYAGE: QuestDef =
            QuestDef(
                name = "Bone Voyage",
                varbit = { BvVarbits.progress },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("Access to Fossil Island", "Fossil island note book"),
                scrollObj = { BvObjs.bone_charm },
                listRow = "quest_bonevoyage",
            )
    }
}

/**
 * The Woodcutting Guild's east gate refusal (KourendHardScript): Bone Voyage's Berry signs the
 * proposal there. Returns true when the quest handled the click.
 */
public object WoodcuttingGuildGate {
    @Volatile public var onRefused: (suspend ProtectedAccess.() -> Boolean)? = null
}

public object BvNpcs : NpcReferences() {
    public val curator: NpcType = find("curator")
    public val foreman: NpcType = find("vm_canal_barge_foremen_talking")
    public val sawmill: NpcType = find("poh_sawmill_opp")
    public val berry: NpcType = find("wcguild_guard")
    public val port_guard_prequest: NpcType = find("fossilquest_barge_guard_port_prequest")
    public val port_guard_postquest: NpcType = find("fossilquest_barge_guard_port_postquest")
    public val port_guards: List<NpcType> = listOf(port_guard_prequest, port_guard_postquest)
    public val barge_guard: NpcType = find("fossilquest_barge_guard_barge")
    public val lead_quest: NpcType = find("fossilquest_lead_navigator_quest")
    public val lead_postquest: NpcType = find("fossilquest_lead_navigator_postquest")
    public val junior_quest: NpcType = find("fossilquest_jr_navigator_quest")
    public val junior_postquest: NpcType = find("fossilquest_jr_navigator_postquest")
    public val junior_base: NpcType = find("fossilquest_jr_navigator")
    public val john: NpcType = find("fossilquest_john")
    public val david: NpcType = find("fossilquest_david")
    public val john_vis: NpcType = find("fossilquest_john_vis")
    public val david_vis: NpcType = find("fossilquest_david_vis")
    public val jack: NpcType = find("sarim_pub_drinker_1")
    public val ben: NpcType = find("sarim_pub_drinker_2")
    public val ahab: NpcType = find("sarim_pub_sitting_patron")
    public val apothecary: NpcType = find("apothecary")
    public val odd_old_man: NpcType = find("rag_odd_old_man")
}

public object BvLocs : LocReferences() {
    public val camp_rowboat = find("fossil_rowboat_camp")
}

public object BvObjs : ObjReferences() {
    public val proposal = find("fossilquest_sawmill_proposal")
    public val agreement = find("fossilquest_sawmill_agreement")
    public val bone_charm = find("fossilquest_bone_charm")
    public val potion = find("fossilquest_potion")
    public val vodka = find("vodka")
    public val marrentill_unf = find("marrentillvial")
    public val note_book = find("fossil_note_book")
}

public object BvVarbits : VarBitReferences() {
    public val progress = find("fossilquest_progress")
    public val lucky_charm = find("fossilquest_lucky_charm")
    public val potion = find("fossilquest_potion")
    public val sailing_progress = find("fossilquest_sailing_progress")
    public val arrowspeed = find("fossilquest_sailing_arrowspeed")
    public val kudos = find("vm_kudos")
}
