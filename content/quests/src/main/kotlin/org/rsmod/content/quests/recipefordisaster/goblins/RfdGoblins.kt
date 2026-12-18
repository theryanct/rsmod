package org.rsmod.content.quests.recipefordisaster.goblins

import jakarta.inject.Inject
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.GOBLINS_FREED
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing the Goblin generals (OSRS Wiki, Transcript:Recipe for
 * Disaster/Freeing the Goblin generals). Cache row `subquest_rfd_goblins`, var `100goblin`: 5
 * inspected, 10 Mudknuckles wants charcoal, 15 the explosion (he's charred), 30 he's told you the
 * generals' wishes, 35 you have the slop of compromise, 40 freed (Quest Helper's values).
 *
 * Simplified: the explosion cutscene plays as its dialogue only (no camera, no goblin on the
 * wall); the village's other goblins keep their own chat.
 */
class RfdGoblins
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdGoblins::class.java, "rfd_goblin_generals") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
                "Aris" to RfdNpcs.aris,
                "Goblin Cook" to GoblinNpcs.mudknuckles,
                "General Wartface" to GoblinNpcs.wartface,
                "General Bentnoze" to GoblinNpcs.bentnoze,
                "Goblin 1" to GoblinNpcs.wartface,
                "Goblin 2" to GoblinNpcs.bentnoze,
            )
            .mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_GOBLINS) {
            for (stat in listOf(stats.cooking, stats.farming, stats.crafting)) {
                statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
            }
        }
        for (statue in listOf(RfdLocs.statue_bentnoze, RfdLocs.statue_wartface)) {
            statues.register(statue) { inspect() }
            onOpLocU(statue, GoblinObjs.slop) { free() }
        }
        with(QuestTalk) {
            for (cook in GoblinNpcs.cooks) {
                register(npcTypes, cook, RFD_GOBLINS, wants = { state in GOB_INSPECTED until GOB_FREED }) { talkCook(it) }
            }
            for (general in GoblinNpcs.village_generals) {
                register(npcTypes, general, RFD_GOBLINS, wants = { state in GOB_INSPECTED until GOB_FREED }) {
                    section(it, "Talking to the Generals")
                }
            }
        }
        for (cook in GoblinNpcs.cooks) {
            onOpNpcU(cook, GoblinObjs.charcoal) { useOnCook(it.npc) }
            for (obj in GoblinObjs.dish) onOpNpcU(cook, obj) { useOnCook(it.npc) }
        }
        for (dye in GoblinObjs.dyes) onOpHeldU(dye, GoblinObjs.orange_slices) { dyeOranges(dye) }
        onOpHeldU(GoblinObjs.spice, GoblinObjs.fishing_bait) { spiceMaggots() }
        onOpHeldU(GoblinObjs.bucket_water, GoblinObjs.bread) { soakBread() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_GOBLINS)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_GOBLINS, value)

    private fun ProtectedAccess.has(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(conditions = conditions, options = options, boxes = boxes, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        if (state == 0) {
            if (!player.isQuestComplete(GOBLIN_DIPLOMACY)) {
                mes("You need to have completed Goblin Diplomacy to help the generals.") // Authored (not Wiki).
                return
            }
            setState(GOB_INSPECTED)
        }
        section(null, "Inspecting the Goblin Generals")
    }

    private suspend fun ProtectedAccess.free() {
        if (state != GOB_SLOP || !has(GoblinObjs.slop)) return
        invDel(inv, GoblinObjs.slop, 1)
        freeMember(RFD_GOBLINS) {
            section(null, "Freeing the Goblin Generals", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        }
    }

    /* Mudknuckles */

    /** Using an item on him is the same as talking to him, but only during the quest (as Talk-to). */
    private suspend fun ProtectedAccess.useOnCook(npc: Npc) {
        if (state in GOB_INSPECTED until GOB_FREED) talkCook(npc) else mes("Nothing interesting happens.")
    }

    private suspend fun ProtectedAccess.talkCook(npc: Npc) {
        when {
            state == GOB_INSPECTED -> {
                section(npc, "Talking to the goblin cook")
                setState(GOB_CHARCOAL)
            }
            state == GOB_CHARCOAL && has(GoblinObjs.charcoal) ->
                section(
                    npc,
                    "Talking to the goblin cook again with charcoal in inventory",
                    // Handing it over sets off the explosion (Mudknuckles ends up charred).
                    options =
                        mapOf(
                            "I've got the charcoal you were after." to {
                                invDel(inv, GoblinObjs.charcoal, 1)
                                setState(GOB_EXPLODED)
                            }
                        ),
                )
            state == GOB_CHARCOAL -> section(npc, "Talking to the goblin cook")
            state == GOB_EXPLODED -> {
                section(npc, "Talking to the burnt goblin cook")
                setState(GOB_TOLD)
            }
            state == GOB_TOLD && GoblinObjs.dish.all { has(it) } ->
                section(
                    npc,
                    "Talking to the burnt goblin cook with all three ingredients in inventory",
                    boxes =
                        mapOf(
                            "The goblin hands you a bowl containing some kind of indescribable grey mush." to {
                                for (obj in GoblinObjs.dish) invDel(inv, obj, 1)
                                invAdd(inv, GoblinObjs.slop, 1)
                                setState(GOB_SLOP)
                                false
                            }
                        ),
                )
            state == GOB_TOLD -> section(npc, "Talking to the burnt goblin cook again")
            else ->
                section(
                    npc,
                    "Talking to the burnt goblin cook after receiving the slop of compromise",
                    conditions =
                        mapOf(
                            "If the player still has the slop of compromise" to { hasSlop() },
                            "If the player has lost the slop of compromise" to { !hasSlop() },
                        ),
                    boxes =
                        mapOf(
                            "The goblin hands you another bowl of the appealing grey mush." to {
                                invAdd(inv, GoblinObjs.slop, 1)
                                false
                            }
                        ),
                )
        }
    }

    private fun ProtectedAccess.hasSlop(): Boolean = has(GoblinObjs.slop) || invTotal(bank, GoblinObjs.slop) > 0

    /* The three ingredients */

    private fun ProtectedAccess.dyeOranges(dye: ObjType) {
        invDel(inv, dye, 1)
        invDel(inv, GoblinObjs.orange_slices, 1)
        invAdd(inv, GoblinObjs.dyed_oranges, 1)
        mes("You dye the orange slices.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.spiceMaggots() {
        invDel(inv, GoblinObjs.spice, 1)
        invDel(inv, GoblinObjs.fishing_bait, 1)
        invAdd(inv, GoblinObjs.spicy_maggots, 1)
        mes("You spice up the maggots.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.soakBread() {
        invDel(inv, GoblinObjs.bucket_water, 1)
        invDel(inv, GoblinObjs.bread, 1)
        invAdd(inv, GoblinObjs.bucket_empty, 1)
        invAdd(inv, GoblinObjs.soggy_bread, 1)
        mes("You soak the bread in the water.") // Authored (not Wiki).
    }

    companion object {
        const val GOB_INSPECTED = 5
        const val GOB_CHARCOAL = 10
        const val GOB_EXPLODED = 15
        const val GOB_TOLD = 30
        const val GOB_SLOP = 35
        const val GOB_FREED = GOBLINS_FREED

        private const val SKILL_XP = 1000.0

        val RFD_GOBLINS =
            QuestDef(
                name = "Freeing the Goblin generals",
                varbit = { GoblinVarBits.quest },
                complete = GOB_FREED,
                questPoints = 1,
                rewards = listOf("1,000 Cooking XP", "1,000 Farming XP", "1,000 Crafting XP"),
                scrollObj = { GoblinObjs.slop },
                listRow = "subquest_rfd_goblins",
            )
    }
}

internal object GoblinNpcs : NpcReferences() {
    /** Mudknuckles, before and after the explosion (both spawned under Goblin Village). */
    val mudknuckles = find("goblin_cook")
    val cooks = listOf(mudknuckles, find("goblin_cook_charred"))
    val wartface = find("general_wartface_green")
    val bentnoze = find("general_bentnoze_red")
    val village_generals = listOf(wartface, bentnoze)
}

internal object GoblinObjs : ObjReferences() {
    val charcoal = find("charcoal")
    val orange_slices = find("orange_slices")
    /** "Other than red, yellow, orange, or pink" (Wiki). */
    val dyes = listOf(find("bluedye"), find("greendye"), find("purpledye"))
    val spice = find("spicespot")
    val fishing_bait = find("fishing_bait")
    val bucket_water = find("bucket_water")
    val bucket_empty = find("bucket_empty")
    val bread = find("bread")
    val dyed_oranges = find("100goblin_dyed_oranges")
    val spicy_maggots = find("100goblin_spicey_maggots")
    val soggy_bread = find("100goblin_soggy_bread")
    val dish = listOf(dyed_oranges, spicy_maggots, soggy_bread)
    val slop = find("100goblin_compromise_mush")
}

internal object GoblinVarBits : VarBitReferences() {
    val quest = find("100goblin")
}
