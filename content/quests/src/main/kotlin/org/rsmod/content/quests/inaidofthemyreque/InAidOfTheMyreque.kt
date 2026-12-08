package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.baseCraftingLvl
import org.rsmod.api.player.stat.baseMiningLvl
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque (OSRS Wiki walkthrough and Transcript:In Aid of the Myreque; Quest Helper
 * InAidOfTheMyreque, varbit `myreque_2_quest`, stages 0-420, complete 430 (quest dbrow endstate)).
 *
 * Part 1 (this file): Veliaf, in the old Myreque hideout, sends the player to scout Burgh de Rott
 * (20). Florin keeps the town gate locked (30 once the player has tried the gate, where he shouts, or spoken to him) until the player
 * puts a piece of food in the chest outside it (40). Inside, any citizen asked about "'out of the
 * way' places" points at the inn (60; QH 40/50 is Razvan, skippable: the inn's rubble can be
 * cleared from 40). Part 2 (the inn and its cellar, 60-110) is [InAidOfTheMyrequeInn].
 *
 * Starting needs In Search of the Myreque, 25 Agility, 25 Crafting, 15 Mining and 7 Magic (Wiki;
 * Agility and Magic boostable). Authored: the gate opens for a player who has fed the town (the
 * Wiki says only that the food gets them in), and a player short of a requirement is told so
 * instead of being offered the quest.
 */
class InAidOfTheMyreque
@Inject
constructor(private val npcTypes: NpcTypeList, private val locTypes: LocTypeList) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    private val speakers: Map<String, NpcType> by lazy { mapOf("Florin" to npcTypes[IaNpcs.florin]) }

    override fun ScriptContext.startup() {
        // Aurel (InAidOfTheMyrequeStore) talks as a citizen outside his store's part.
        citizenTalk = { npc, name -> talkCitizen(npc, name) }
        with(QuestTalk) {
            // Split so every in-progress state is statically covered (silent_progress_npcs); the start
            // needs In Search done. Before and after, In Search / his vendor talk (generic shops) run.
            register(npcTypes, IaNpcs.veliaf, IN_AID_OF_THE_MYREQUE, wants = { state in STARTED until COMPLETE }) {
                talkVeliaf(it)
            }
            register(npcTypes, IaNpcs.veliaf, IN_AID_OF_THE_MYREQUE, wants = { state < STARTED && player.isQuestComplete(IN_SEARCH_OF_THE_MYREQUE) }) {
                talkVeliaf(it)
            }
            for ((npc, name) in IaNpcs.members) {
                register(npcTypes, npc, IN_AID_OF_THE_MYREQUE, wants = { state in STARTED until MEMBERS_UNTIL }) {
                    // From Veliaf's return to the Hollows: InAidOfTheMyrequeTrek (leaving, Ivan's trek).
                    val trek = memberTalk
                    if (state >= HIDEOUT_TALKED && trek != null) trek(this, it, name) else talk(it, name)
                }
            }
            default(npcTypes, IaNpcs.florin, IN_AID_OF_THE_MYREQUE, wants = { state < COMPLETE }) { talkFlorin(it) }
            for ((npc, name) in IaNpcs.citizens) {
                default(npcTypes, npc, IN_AID_OF_THE_MYREQUE, wants = { state in FED until COMPLETE }) {
                    talkCitizen(it, name)
                }
            }
            for (child in IaNpcs.children) default(npcTypes, child) { talk(it, "Child Citizen") }
            default(npcTypes, IaNpcs.marius) { talk(it, "Marius") }
        }
        for (gate in IaLocs.gates) onLocOpLabel(locTypes, gate, "Open") { openGate(it) }
        onLocOpLabel(locTypes, IaLocs.food_chest, "Search") { talk(null, "Searching the chest") }
        onOpLocU(IaLocs.food_chest) { useOnChest(it.objType) }
        onOpLocU(IaLocs.food_table) { useOnTable(it.objType) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) = runQuestSection(npc, dialogue, section, hooks, speakers)

    /** Plays [nodes] (a re-visit branch, or two sections joined by "below") with [npc]. */
    private suspend fun ProtectedAccess.runNodes(npc: Npc, nodes: List<Node>, hooks: QuestDialogueHooks) {
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    }

    /* Veliaf and the Myreque */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(IN_SEARCH_OF_THE_MYREQUE) &&
            player.agilityLvl >= AGILITY &&
            player.baseCraftingLvl >= CRAFTING &&
            player.baseMiningLvl >= MINING &&
            player.magicLvl >= MAGIC

    private suspend fun ProtectedAccess.talkVeliaf(npc: Npc) {
        if (state == NOT_STARTED) {
            if (!meetsRequirements()) {
                // Authored (not Wiki).
                mes("You need 25 Agility, 25 Crafting, 15 Mining and 7 Magic to help Veliaf.")
                return
            }
            var accepted = false
            val hooks =
                SimpleQuestHooks(
                    conditions = mapOf("If speaking again:" to { false }),
                    options = mapOf("Yes." to { accepted = true }),
                )
            talk(npc, "Veliaf Hurtz", hooks)
            if (accepted && state == NOT_STARTED) advance(STARTED)
            return
        }
        if (state == VELIAF_RETURNING && vars[TitheVarBits.visible] >= 3) {
            talk(npc, "At the Myreque Hideout")
            advance(HIDEOUT_TALKED)
            return
        }
        if (state >= HIDEOUT_TALKED) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If speaking to again:" to { true },
                            "If the player has not spoken to Polmafi and Radigad:" to { state < MEMBERS_TOLD },
                            "If the player has spoken to Polmafi and Radigad:" to { state >= MEMBERS_TOLD },
                        )
                )
            talk(npc, "Veliaf (2)", hooks)
            return
        }
        runNodes(npc, condBranch("Veliaf Hurtz", "If speaking again:"), SimpleQuestHooks())
    }

    /** The children of [section]'s condition [text] (a re-visit branch after a start menu). */
    private fun condBranch(section: String, text: String): List<Node> {
        fun find(nodes: List<Node>): List<Node>? {
            for (node in nodes) {
                if (node is Node.Cond && node.text == text) return node.children
                find(node.children)?.let { return it }
            }
            return null
        }
        return find(dialogue.section(section)) ?: error("Section \"$section\" has no condition \"$text\".")
    }

    /* Burgh de Rott: the gate and the food chest */

    private suspend fun ProtectedAccess.openGate(gate: BoundLocInfo) {
        if (state >= FED || player.isQuestComplete(IN_AID_OF_THE_MYREQUE)) {
            passThroughWall(gate)
            return
        }
        talk(null, "Attempting to open the gate")
        // Florin answers from inside the gate (QH 20: talk to Florin at the entrance).
        if (state == STARTED) advance(AT_GATE)
    }

    private suspend fun ProtectedAccess.talkFlorin(npc: Npc) {
        if (state < FED) {
            talk(npc, "Attempting to enter")
            if (state == STARTED) advance(AT_GATE)
            return
        }
        if (state >= INN_TIP) return talkCitizen(npc, "Florin")
        // "Speaking to Florin after using food on the chest" ends on "below": the citizens' talk.
        val nodes =
            dialogue.section("Speaking to Florin after using food on the chest").filterNot {
                it is Node.Action && it.tag == "below"
            } + dialogue.section("Speaking to citizens")
        runNodes(npc, nodes, citizenHooks("Florin"))
    }

    private fun isFood(obj: UnpackedObjType): Boolean = obj.iop.any { it.equals("eat", ignoreCase = true) }

    private suspend fun ProtectedAccess.useOnChest(obj: UnpackedObjType) {
        if (!isFood(obj) || state != AT_GATE) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, obj, count = 1)
        talk(null, "Using food on the chest")
        advance(FED)
    }

    private suspend fun ProtectedAccess.useOnTable(obj: UnpackedObjType) {
        if (!isFood(obj)) {
            mes("Nothing interesting happens.")
            return
        }
        talk(null, "Trying to put food on the table")
    }

    /* The citizens */

    private suspend fun ProtectedAccess.talkCitizen(npc: Npc, name: String) {
        val section =
            when {
                state < INN_TIP -> "Speaking to citizens"
                state < CELLAR_CLEARED -> "Speaking to citizens while clearing the inn"
                state < AUREL_ASKED -> "Speaking to citizens after clearing the inn"
                state < STOCKED -> "Speaking to citizens while fixing the general store"
                state < TELLER_RECRUITED -> BANK_SECTION
                state < GADDERANKS_ARRIVED -> "Speaking to citizens while fixing the furnace"
                else -> "Speaking to citizens after fixing the furnace"
            }
        if (section == BANK_SECTION) foldBankCond(dialogue.section(BANK_SECTION))
        talk(npc, section, citizenHooks(name))
    }

    /**
     * The citizens share one conversation ("names are changed"): their name goes in for
     * "[citizen name]", and "If speaking to one of A, B, C:" picks their own job line. Asking about
     * "'out of the way' places" is the inn tip (QH 40 -> 50).
     */
    private fun ProtectedAccess.citizenHooks(name: String): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "Before fixing the roof and wall:" to { state < WALL_FIXED },
                    "After fixing the roof and wall, before offering to bring stock:" to { state == WALL_FIXED },
                    "After fixing the roof and wall:" to { state >= WALL_FIXED },
                    "After offering to fix the roof and wall:" to { state < CRATE_GIVEN },
                    "After promising to bring stock:" to { state >= CRATE_GIVEN },
                    "After fixing the bank booth:" to { state == BOOTH_FIXED },
                    "After fixing the bank booth and wall:" to { state >= BANK_WALL_FIXED },
                    "Before fixing the bank booth:" to { state < BOOTH_FIXED },
                    "Before fixing the bank wall:" to { state < BANK_WALL_FIXED },
                    "If speaking to any other citizen:" to { true },
                ),
            defaultCondition = { text -> speakingTo(text, name) },
            options =
                mapOf(
                    "Are there any 'out of the way' places here?" to { if (state < INN_TIP) advance(INN_TIP) },
                    // QH 200 -> 205: Razvan's (any citizen's) "What should I do now?" names the furnace.
                    "What should I do now?" to { if (state == TELLER_RECRUITED) advance(FURNACE_ASKED) },
                ),
            rewrites = { it.replace("[citizen name]", name).replace("[Citizen name]", name) },
        )

    private fun speakingTo(text: String, name: String): Boolean {
        val names = text.removePrefix("If speaking to one of ").removePrefix("If speaking to ").removeSuffix(":")
        if (names == text) return false
        return names.split(",").any { it.trim() == name }
    }

    companion object {
        const val BANK_SECTION = "Speaking to citizens while fixing the bank"

        /**
         * The Wiki transcript indents "After fixing the bank booth and wall:" one level too shallow,
         * between two options of [BANK_SECTION]'s menu, which closed the menu after two options
         * (Cornelius's "What should I do now?" was never offered). Folds such a cond into the
         * preceding option's branch; idempotent, so every caller can apply it.
         */
        fun foldBankCond(nodes: List<Node>) {
            val list = nodes as? MutableList<Node> ?: return
            var i = 1
            while (i < list.size - 1) {
                val prev = list[i - 1]
                val node = list[i]
                val strayCond =
                    prev is Node.Option && node is Node.Cond && list[i + 1] is Node.Option &&
                        node.children.none { it is Node.Option || it is Node.Select }
                if (strayCond) (prev as Node.Option).children += list.removeAt(i) else i++
            }
        }

        /** Polmafi, Radigad and Ivan from Veliaf's return on ([InAidOfTheMyrequeTrek]), set at startup. */
        internal var memberTalk: (suspend ProtectedAccess.(Npc, String) -> Unit)? = null

        /** A citizen's conversation for [InAidOfTheMyrequeStore] (Aurel), set at startup. */
        internal var citizenTalk: suspend ProtectedAccess.(Npc, String) -> Unit = { _, _ -> }

        const val NOT_STARTED = 0
        const val STARTED = 20
        const val AT_GATE = 30
        const val FED = 40
        /** QH 40/50: talk to Razvan (skippable); 60/70: clear the trapdoor's rubble. */
        const val INN_TIP = 60
        const val RUBBLE_CLEARED = 80
        const val TRAPDOOR_OPEN = 90
        const val IN_CELLAR = 100
        const val CELLAR_CLEARED = 110
        const val AUREL_ASKED = 120
        const val ROOF_FIXED = 150
        const val WALL_FIXED = 160
        const val CRATE_GIVEN = 165
        const val STOCKED = 170
        const val BOOTH_FIXED = 180
        const val BANK_WALL_FIXED = 190
        const val TELLER_RECRUITED = 200
        const val FURNACE_ASKED = 205
        const val CHIMNEY_FIXED = 210
        const val FURNACE_LIT = 220
        const val GADDERANKS_ARRIVED = 230
        const val FIGHT_STARTED = 240
        const val VELIAF_HELPED = 250
        const val GADDERANKS_DEFEATED = 260
        const val VELIAF_RETURNING = 280
        const val HIDEOUT_TALKED = 290
        const val MEMBERS_TOLD = 300
        const val TREKKING = 310
        const val AT_TEMPLE = 315
        const val KEY_GIVEN = 350
        const val LIBRARY_OPEN = 360
        const val BOOK_FOUND = 370
        const val BOOK_READ = 375
        const val MOULD_MADE = 380
        const val ROD_MADE = 390
        const val ROD_ENCHANTED = 400
        const val ROD_BLESSED = 420
        const val COMPLETE = 430

        /** The stage until which the old hideout's members talk about this quest. */
        const val MEMBERS_UNTIL = COMPLETE

        private const val AGILITY = 25
        private const val CRAFTING = 25
        private const val MINING = 15
        private const val MAGIC = 7

        /** Radigad, Polmafi and Ivan's "Hello again" lines while the quest is under way. */
        fun membersWanted(player: Player): Boolean =
            player.questState(IN_AID_OF_THE_MYREQUE) in STARTED until MEMBERS_UNTIL

        val IN_AID_OF_THE_MYREQUE =
            QuestDef(
                name = "In Aid of the Myreque",
                varbit = { IaVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "2,000 Attack XP",
                        "2,000 Strength XP",
                        "2,000 Crafting XP",
                        "2,000 Defence XP",
                        "Access to Burgh de Rott",
                        "The ability to make the Rod of Ivandis",
                    ),
                listRow = "quest_inaidofthemyreque",
                scrollObj = { TombObjs.rod_final },
                // The collapsed wall over the inn's trapdoor stays cleared (Pyramid Plunder's multiloc keys on it).
                completionVars = listOf(CompletionVar({ InnVarBits.collapsed_wall }, 1)),
            )
    }
}

internal object IaNpcs : NpcReferences() {
    val veliaf = find("route_veliaf_hurtz")
    val members =
        listOf(
            find("route_radigad_ponfit") to "Radigad Ponfit",
            find("route_polmafi_ferdygris") to "Polmafi Ferdygris",
            find("route_ivan_strom") to "Ivan Strom",
        )
    val florin = find("burgh_vilager_8")

    /** Burgh de Rott's adults (Florin has his own Talk-to), with their names for the shared talk. */
    val citizens =
        listOf(
            find("burgh_villager_0") to "Sorin",
            find("burgh_vilager_1") to "Luscion",
            find("burgh_vilager_2") to "Sergiu",
            find("burgh_vilager_3") to "Radu",
            find("burgh_vilager_4") to "Grigore",
            find("burgh_vilager_5") to "Ileana",
            find("burgh_vilager_6") to "Valeria",
            find("burgh_vilager_7") to "Emilia",
            find("burgh_vilager_leader") to "Elisabeta",
            find("burgh_farmer") to "Teodor",
            find("burgh_bed_man_wife") to "Gabriela",
            find("burgh_vilager_sit1") to "Calin",
            find("burgh_vilager_sit2") to "Mihail",
            find("burgh_vilager_sit3") to "Nicoleta",
            find("burgh_vilager_sit4") to "Simona",
            find("burgh_vilager_rat_1_vis") to "Vasile",
            find("burgh_vilager_rat_2") to "Razvan",
            find("burgh_vilager_rat_3") to "Luminata",
        )
    val children =
        listOf(
            find("burgh_villager_child1"),
            find("burgh_villager_child2"),
            find("burgh_villager_child3"),
            find("burgh_villager_child4"),
        )
    val marius = find("burgh_bed_man")
}

internal object IaLocs : LocReferences() {
    /** The town gate (QH: talk to Florin at the entrance; 3484-3485, 3244). */
    val gates = listOf(find("burgh_fencegate_l"), find("burgh_fencegate_r"))
    /** The food chest and table in front of the gate (QH 3483,3246). */
    val food_chest = find("burgh_quest_food_chest_open")
    val food_table = find("burgh_quest_food_table")
}

internal object IaVarBits : VarBitReferences() {
    val quest = find("myreque_2_quest")
}
