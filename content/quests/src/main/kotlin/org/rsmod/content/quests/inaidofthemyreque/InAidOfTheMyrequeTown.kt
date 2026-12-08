package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BANK_WALL_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BOOTH_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.CHIMNEY_FIXED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.FURNACE_ASKED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.FURNACE_LIT
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.GADDERANKS_ARRIVED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.STOCKED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.TELLER_RECRUITED
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 4: the bank and the furnace (QH 170-230).
 *
 * The bank booth (`burgh_bank_booth_open`: hammer, swamp paste, 2 planks, 8 nails; 180) and then
 * the bank's west wall (`burgh_bank_wall`: hammer, 3 planks, 12 nails; 190; it shares the store
 * wall's clickzone loc, so [InAidOfTheMyrequeStore] handles both) are repaired, and
 * Cornelius takes the banker's job when asked "What should I do now?" (`burgh_bank_teller`, 200).
 * A citizen then suggests the furnace (205). The furnace (`burgh_furnace_fix`) has its chimney
 * fixed (hammer, 2 steel bars; 1, 210), is refuelled (coal; 2) and lit (tinderbox; 3, 220): the
 * smoke draws Vanstrom's eye and Gadderanks arrives (230).
 *
 * Authored: any citizen's "What should I do now?" at 200 points at the furnace (QH: Razvan; as
 * the inn tip, manager-approved). The repaired booth banks at once (the generic "Bank" op; the
 * Wiki's "no one working behind the booth" until Cornelius isn't modelled).
 */
class InAidOfTheMyrequeTown
@Inject
constructor(private val npcTypes: NpcTypeList, private val locTypes: LocTypeList) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, TownNpcs.cornelius, IN_AID_OF_THE_MYREQUE, wants = { state == BANK_WALL_FIXED }) {
                recruitCornelius(it)
            }
            default(npcTypes, TownNpcs.cornelius) { InAidOfTheMyreque.citizenTalk(this, it, "Cornelius") }
        }
        onLocOpLabel(locTypes, TownLocs.booth_damaged, "Inspect") { fixBooth() }
        onLocOpLabel(locTypes, TownLocs.furnace_broken, "Inspect") { fixChimney() }
        onLocOpLabel(locTypes, TownLocs.furnace_repaired, "Inspect") { refuel() }
        onLocOpLabel(locTypes, TownLocs.furnace_coal_loaded, "Inspect") { light() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    /* The bank */

    private suspend fun ProtectedAccess.fixBooth() {
        if (state < STOCKED) {
            mes("This bank booth is in an awful condition.") // Authored (not Wiki).
            return
        }
        repairWith(dialogue, "Fixing the bank booth", BOOTH_PLANKS, BOOTH_NAILS, TownObjs.swamp_paste) {
            vars[TownVarBits.booth] = 1
            advance(BOOTH_FIXED)
        }
    }

    /**
     * Cornelius's citizen talk with his own "What should I do now?" (Transcript "Recruiting
     * Cornelius": the rest of his dialogue is the citizens').
     */
    private suspend fun ProtectedAccess.recruitCornelius(npc: Npc) {
        val recruit = dialogue.section("Recruiting Cornelius").first { it is Node.Option && it.label == ASK }
        val bank = dialogue.section(InAidOfTheMyreque.BANK_SECTION).also { InAidOfTheMyreque.foldBankCond(it) }
        val nodes = bank.map { node ->
            if (node is Node.Option && node.label == ASK) recruit else node
        }
        var recruited = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "After fixing the bank booth:" to { false },
                        "After fixing the bank booth and wall:" to { true },
                    ),
                options = mapOf(ASK to { recruited = true }),
                rewrites = { it.replace("Citizen", "Cornelius") },
            )
        startDialogue(npc) { QuestDialogueRunner(hooks, mapOf("Cornelius" to npcTypes[TownNpcs.cornelius])).run(this, nodes) }
        if (recruited && state == BANK_WALL_FIXED) {
            vars[TownVarBits.teller] = 1
            advance(TELLER_RECRUITED)
        }
    }

    /* The furnace */

    private suspend fun ProtectedAccess.fixChimney() {
        if (state < FURNACE_ASKED) {
            mes("There's a large hole in the chimney of the furnace.") // Authored (not Wiki).
            return
        }
        val has = player.hasAnyTool(StoreObjs.hammers) && invTotal(inv, TownObjs.steel_bar) >= STEEL_BARS
        if (!yesNo("Fixing the hole in the furnace", "If the player does not have the items to fix the hole:", has)) return
        invDel(inv, TownObjs.steel_bar, STEEL_BARS)
        vars[TownVarBits.furnace] = 1
        advance(CHIMNEY_FIXED)
    }

    private suspend fun ProtectedAccess.refuel() {
        val has = TownObjs.coal in inv
        if (!yesNo("Refuelling the furnace", "If the player does not have the items to fuel the furnace:", has)) return
        invDel(inv, TownObjs.coal, 1)
        vars[TownVarBits.furnace] = 2
    }

    private suspend fun ProtectedAccess.light() {
        val has = player.hasAnyTool(listOf(TownObjs.tinderbox))
        if (!yesNo("Lighting the furnace", "If the player does not have the items to light the furnace:", has)) return
        vars[TownVarBits.furnace] = 3
        advance(FURNACE_LIT)
        val cutscene =
            mapOf(
                "Vanstrom Klause" to npcTypes[TownNpcs.vanstrom],
                "Gadderanks" to npcTypes[TownNpcs.gadderanks],
                "Gabriela" to npcTypes[TownNpcs.gabriela],
            )
        runQuestSection(null, dialogue, "At Castle Drakan", speakers = cutscene)
        vars[TitheVarBits.visible] = 1
        advance(GADDERANKS_ARRIVED)
    }

    /**
     * A "...?" Yes/No section whose Yes branch is split by [lacking] / its "does have" twin: true
     * when Yes was picked with the items ([has]).
     */
    private suspend fun ProtectedAccess.yesNo(section: String, lacking: String, has: Boolean): Boolean {
        var yes = false
        val hooks =
            SimpleQuestHooks(
                defaultCondition = { text -> if (text == lacking) !has else text.startsWith("If the player does have") && has },
                options = mapOf("Yes." to { yes = true }),
            )
        runQuestSection(null, dialogue, section, hooks)
        return yes && has
    }

    companion object {
        const val BOOTH_PLANKS = 2
        const val BOOTH_NAILS = 8
        const val STEEL_BARS = 2
        private const val ASK = "What should I do now?"
    }
}

internal object TownNpcs : NpcReferences() {
    val cornelius = find("burgh_potential_bank_teller")
    val vanstrom = find("myq3_vanstrom_klause_human")
    val gadderanks = find("burgh_gadderanks_cutscene")
    val gabriela = find("burgh_bed_man_wife")
}

internal object TownLocs : LocReferences() {
    val booth_damaged = find("burgh_bankbooth_damaged")
    val furnace_broken = find("burgh_furnace_broken")
    val furnace_repaired = find("burgh_furnace_repaired")
    val furnace_coal_loaded = find("burgh_furnace_coal_loaded")
}

internal object TownObjs : ObjReferences() {
    val swamp_paste = find("swamppaste")
    val steel_bar = find("steel_bar")
    val coal = find("coal")
    val tinderbox = find("tinderbox")
}

internal object TownVarBits : VarBitReferences() {
    val booth = find("burgh_bank_booth_open")
    val bank_wall = find("burgh_bank_wall")
    val teller = find("burgh_bank_teller")
    val furnace = find("burgh_furnace_fix")
}
