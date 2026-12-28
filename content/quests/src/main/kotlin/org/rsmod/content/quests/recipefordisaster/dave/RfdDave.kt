package org.rsmod.content.quests.recipefordisaster.dave

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.DAVE_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdRequirements
import org.rsmod.content.quests.recipefordisaster.RfdRequirements.meets
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing Evil Dave (OSRS Wiki, Transcript:Recipe for Disaster/Freeing Evil
 * Dave). Cache row `subquest_rfd_evildave`, var `hundred_dave_main`: 1 Evil Dave inspected, 2 Dave
 * told you about the stew, 3 Doris's spices (the hell-rats have them), 4 Dave confirmed the stew,
 * 5 freed. The spicy stew's doses are `hundred_dave_<colour>` (0-3), Dave's recipe
 * `hundred_dave_<colour>_target` (1-3, rolled when Doris tells you about the spices).
 *
 * The cat catches hell-rats through Pets' Chase Vermin ([PetHooks.verminFinders]): each catch
 * drops a random spice of 1-4 doses into the pack. Authored: the catch and seasoning messages; the
 * cat does not turn into a hellcat.
 */
class RfdDave
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
    private val npcRepo: NpcRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdDave::class.java, "rfd_evil_dave") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Aris" to RfdNpcs.aris, "Evil Dave" to DaveNpcs.dave, "Doris" to DaveNpcs.doris).mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_DAVE) { statAdvance(stats.cooking, COOKING_XP * xpMods.get(player, stats.cooking)) }
        statues.register(RfdLocs.statue_dave) { inspect() }
        onOpLocU(RfdLocs.statue_dave, DaveObjs.spicy_stew) { giveStew() }
        onOpLocU(RfdLocs.statue_dave, DaveObjs.stew) { section(null, "Using the wrong spicy spew on Dave") }
        with(QuestTalk) {
            default(npcTypes, DaveNpcs.doris) { talkDoris(it) }
            default(npcTypes, DaveNpcs.dave) { talkDave(it) }
        }
        onOpNpcU(DaveNpcs.dave, DaveObjs.stew) { taste(it.npc, spicy = false) }
        onOpNpcU(DaveNpcs.dave, DaveObjs.spicy_stew) { taste(it.npc, spicy = true) }
        // The cellar trapdoor is a multiloc on `hundred_dave_trapdoor` (0 shut, 1 open).
        onLocOpLabel(locTypes, DaveLocs.trapdoor_closed, "Open") { setVarbit(DaveVarBits.trapdoor, 1) }
        onLocOpLabel(locTypes, DaveLocs.trapdoor_open, "Close") { setVarbit(DaveVarBits.trapdoor, 0) }
        onLocOpLabel(locTypes, DaveLocs.trapdoor_open, "Go-down") { telejump(BASEMENT) }
        onLocOpLabel(locTypes, DaveLocs.stairs, "Climb") { telejump(HOUSE) }
        for (spice in DaveSpice.entries) {
            for (dose in 1..DOSES) {
                val obj = DaveObjs.spice(spice, dose)
                onOpHeldU(obj, DaveObjs.stew) { season(spice, dose) }
                onOpHeldU(obj, DaveObjs.spicy_stew) { season(spice, dose) }
            }
        }
        onPlayerLogin { leaveOldLanding(player) }
        PetHooks.verminFinders["rfd_evil_dave"] = { access, cat -> access.hellRat(cat) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_DAVE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_DAVE, value)

    /** The trapdoor once landed behind the cellar wall, in a closed pocket: a save made there is brought to the stairs. */
    private fun leaveOldLanding(player: Player) {
        val at = player.coords
        if (at.level != 0) return
        if (at.x in 3074..3077 && at.z in 9891..9892 || at.x in 3074..3075 && at.z == 9893) player.coords = BASEMENT
    }

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        options: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(options = options, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        when {
            state == 0 -> {
                if (!meets(RfdRequirements.DAVE)) {
                    mes("You don't have the requirements to help Evil Dave.") // Authored (not Wiki).
                    return
                }
                section(null, "Inspecting Evil Dave")
                setState(DAVE_INSPECTED)
            }
            state >= CONFIRMED -> section(null, "Inspecting Dave")
            else -> section(null, "Talking to Aris again")
        }
    }

    private suspend fun ProtectedAccess.giveStew() {
        if (state >= DAVE_FREED) {
            mes("Nothing interesting happens.")
            return
        }
        if (state < CONFIRMED) {
            section(null, "Using a spicy stew on Dave before confirming what stew is correct")
            return
        }
        if (correctCount() < DaveSpice.entries.size) {
            section(null, "Using the wrong spicy spew on Dave")
            return
        }
        invDel(inv, DaveObjs.spicy_stew, 1)
        clearStew()
        freeMember(RFD_DAVE) {
            val left = councilLeft(player)
            section(
                null,
                "Giving Dave the right stew",
                rewrites = { it.replace("[X]", left.toString()).replace("member[s]", if (left == 1) "member" else "members") },
            )
        }
    }

    /* Doris and Dave in Edgeville */

    private suspend fun ProtectedAccess.talkDoris(npc: Npc) {
        when {
            state == TOLD_STEW -> {
                for (spice in DaveSpice.entries) setVarbit(spice.target, 1 + random.of(TARGET_MAX))
                setState(SPICES)
                section(npc, "Getting the recipe from Doris")
            }
            state == SPICES -> section(npc, "Talking to Doris again")
            state >= CONFIRMED -> section(npc, "Talking to Doris again (2)")
            else -> section(npc, "Talking to Doris")
        }
    }

    private suspend fun ProtectedAccess.talkDave(npc: Npc) {
        if (state >= TOLD_STEW) {
            section(npc, "Talking to Evil Dave again after getting him to tell you what he ate")
            return
        }
        val told: suspend () -> Unit = { if (state == DAVE_INSPECTED) setState(TOLD_STEW) }
        section(npc, "Talking to Evil Dave", options = mapOf("You've got to tell me because the magic requires it!" to told))
    }

    /** Dave tastes the stew: how many of the four doses match his recipe. Wrong ones are eaten. */
    private suspend fun ProtectedAccess.taste(npc: Npc, spicy: Boolean) {
        if (state < SPICES) return
        if (!spicy) {
            section(npc, "Plain stew")
            return
        }
        val right = correctCount()
        if (right == DaveSpice.entries.size) {
            if (state == SPICES) setState(CONFIRMED)
            section(npc, "Correct spicy stew")
            return
        }
        invDel(inv, DaveObjs.spicy_stew, 1)
        invAdd(inv, DaveObjs.bowl, 1)
        clearStew()
        val title =
            when (right) {
                0 -> "Completely wrong spicy stew"
                1 -> "One spice correct"
                2 -> "Two spices correct"
                else -> "Three spices correct"
            }
        section(npc, title)
    }

    /* Spices */

    private fun ProtectedAccess.correctCount(): Int =
        DaveSpice.entries.count { varbit(it.dose) == varbit(it.target) && varbit(it.target) > 0 }

    private fun ProtectedAccess.clearStew() {
        for (spice in DaveSpice.entries) setVarbit(spice.dose, 0)
    }

    private fun ProtectedAccess.season(spice: DaveSpice, dose: Int) {
        if (invTotal(inv, DaveObjs.spicy_stew) == 0) {
            // One spicy stew at a time: its doses live in the quest's varbits. Cleared before the limit is read,
            // so a lost stew's doses don't count against a new one (rsmod-backlog#1274).
            clearStew()
            invDel(inv, DaveObjs.stew, 1)
            invAdd(inv, DaveObjs.spicy_stew, 1)
        }
        if (varbit(spice.dose) >= TARGET_MAX) {
            mes("The stew already has as much of that spice as it can take.") // Authored (not Wiki).
            return
        }
        setVarbit(spice.dose, varbit(spice.dose) + 1)
        invDel(inv, DaveObjs.spice(spice, dose), 1)
        invAdd(inv, if (dose > 1) DaveObjs.spice(spice, dose - 1) else DaveObjs.spice_empty, 1)
        mes("You add a dose of ${spice.label} spice to the stew.") // Authored (not Wiki).
    }

    /** A hell-rat near the cat (Doris's basement), once Doris has asked for her spices. */
    private fun ProtectedAccess.hellRat(cat: Npc): PetHooks.Vermin? {
        if (state < SPICES && !player.isQuestComplete(RFD_DAVE)) return null
        val rat =
            npcRepo.findAll(ZoneKey.from(cat.coords), 1)
                .filter { it.isSlotAssigned && it.hitpoints > 0 && it.type.id == DaveNpcs.hellrat.id }
                .filter { it.coords.level == cat.coords.level && it.coords.chebyshevDistance(cat.coords) <= RAT_RANGE }
                .minByOrNull { it.coords.chebyshevDistance(cat.coords) } ?: return null
        return PetHooks.Vermin(rat, { kitten -> if (kitten) KITTEN_PERCENT else CAT_PERCENT }) { access ->
            with(access) { caughtRat(rat) }
        }
    }

    private fun ProtectedAccess.caughtRat(rat: Npc) {
        rat.queueDeath()
        val caught = varbit(DaveVarBits.rats_caught)
        if (caught < RATS_MAX) setVarbit(DaveVarBits.rats_caught, caught + 1)
        if (inv.isFull()) {
            mes("You don't have room for the spice the hell-rat dropped.") // Authored (not Wiki).
            return
        }
        val spice = DaveSpice.entries[random.of(DaveSpice.entries.size)]
        val doses = 1 + random.of(DOSES)
        invAdd(inv, DaveObjs.spice(spice, doses), 1)
        mes("Your cat recovers some ${spice.label} spice from the hell-rat.") // Authored (not Wiki).
    }

    companion object {
        const val DAVE_INSPECTED = 1
        const val TOLD_STEW = 2
        const val SPICES = 3
        const val CONFIRMED = 4

        private const val DOSES = 4
        private const val TARGET_MAX = 3
        private const val RATS_MAX = 7
        private const val RAT_RANGE = 8
        private const val CAT_PERCENT = 60
        private const val KITTEN_PERCENT = 30
        private const val COOKING_XP = 7000.0

        /** At the foot of the stairs up; one tile south is behind the cellar wall. */
        private val BASEMENT = CoordGrid(3077, 9893, 0)
        private val HOUSE = CoordGrid(3078, 3493, 0)

        val RFD_DAVE =
            QuestDef(
                name = "Freeing Evil Dave",
                varbit = { DaveVarBits.quest },
                complete = DAVE_FREED,
                questPoints = 1,
                rewards = listOf("7,000 Cooking XP", "Your cat can catch hell-rats for spices"),
                scrollObj = { DaveObjs.spicy_stew },
                listRow = "subquest_rfd_evildave",
            )
    }
}

/** The four spices: their dose (in the stew) and target (Dave's recipe) varbits. */
internal enum class DaveSpice(val label: String) {
    Red("red"),
    Yellow("yellow"),
    Brown("brown"),
    Orange("orange");

    val dose: VarBitType
        get() = DaveVarBits.doses.getValue(this)

    val target: VarBitType
        get() = DaveVarBits.targets.getValue(this)
}

internal object DaveNpcs : NpcReferences() {
    val dave = find("hundred_evil_dave")
    val doris = find("hundred_dave_mum")
    val hellrat = find("hundred_dave_hellrat")
}

internal object DaveLocs : LocReferences() {
    val trapdoor_closed = find("100_dave_celler_trapdoor_closed")
    val trapdoor_open = find("100_dave_celler_trapdoor_open")
    val stairs = find("100_dave_celler_stairs")
}

internal object DaveObjs : ObjReferences() {
    val stew = find("stew")
    val spicy_stew = find("hundred_dave_stew")
    val bowl = find("bowl_empty")
    val spice_empty = find("hundred_dave_spice_empty")
    private val red = listOf(find("hundred_dave_spice_red_1"), find("hundred_dave_spice_red_2"), find("hundred_dave_spice_red_3"), find("hundred_dave_spice_red_4"))
    private val yellow =
        listOf(find("hundred_dave_spice_yellow_1"), find("hundred_dave_spice_yellow_2"), find("hundred_dave_spice_yellow_3"), find("hundred_dave_spice_yellow_4"))
    private val brown =
        listOf(find("hundred_dave_spice_brown_1"), find("hundred_dave_spice_brown_2"), find("hundred_dave_spice_brown_3"), find("hundred_dave_spice_brown_4"))
    private val orange =
        listOf(find("hundred_dave_spice_orange_1"), find("hundred_dave_spice_orange_2"), find("hundred_dave_spice_orange_3"), find("hundred_dave_spice_orange_4"))

    fun spice(spice: DaveSpice, dose: Int): ObjType =
        when (spice) {
            DaveSpice.Red -> red
            DaveSpice.Yellow -> yellow
            DaveSpice.Brown -> brown
            DaveSpice.Orange -> orange
        }[dose - 1]
}

internal object DaveVarBits : VarBitReferences() {
    val quest = find("hundred_dave_main")
    val rats_caught = find("hundred_dave_hellrats_caught")
    val trapdoor = find("hundred_dave_trapdoor")
    private val red = find("hundred_dave_red")
    private val yellow = find("hundred_dave_yellow")
    private val brown = find("hundred_dave_brown")
    private val orange = find("hundred_dave_orange")
    private val red_target = find("hundred_dave_red_target")
    private val yellow_target = find("hundred_dave_yellow_target")
    private val brown_target = find("hundred_dave_brown_target")
    private val orange_target = find("hundred_dave_orange_target")
    val doses by lazy { mapOf(DaveSpice.Red to red, DaveSpice.Yellow to yellow, DaveSpice.Brown to brown, DaveSpice.Orange to orange) }
    val targets by lazy {
        mapOf(DaveSpice.Red to red_target, DaveSpice.Yellow to yellow_target, DaveSpice.Brown to brown_target, DaveSpice.Orange to orange_target)
    }
}
