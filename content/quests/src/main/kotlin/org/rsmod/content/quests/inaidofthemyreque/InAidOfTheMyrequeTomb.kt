package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseCraftingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.AT_TEMPLE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BOOK_READ
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.COMPLETE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.MOULD_MADE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.ROD_BLESSED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.ROD_ENCHANTED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.ROD_MADE
import org.rsmod.content.skills.crafting.FurnaceHooks
import org.rsmod.content.skills.magic.utility.EnchantHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 8: Ivandis' tomb and the Rod of Ivandis (QH 375-430).
 *
 * In the caves under Canifis a hammer breaks the boards over the tomb's cave (`ivandis_tomb_boards`
 * 1); soft clay on the ancient coffin makes a rod mould (380). With 25 Crafting, a silver bar used
 * on any furnace with the mould, a mithril bar and a sapphire casts a silvthrill rod (390); Lvl-1
 * Enchant enchants it (400) and, with a rope, it is lowered into the Salve by the well under
 * Paterdomus (the Rod of Ivandis, 420). Veliaf, in the new hideout under Burgh de Rott's inn, takes
 * a look and the quest is complete (430; the rod is kept).
 *
 * Authored: the QH stages are 375-410 for the whole of making the rod: here 380 / 390 / 400 mark
 * the mould, the rod and its enchantment. Veliaf stands in the new hideout from the start (a fixed
 * spawn; OSRS moves him there with the quest). Rod making takes no animation or xp.
 */
class InAidOfTheMyrequeTomb
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    private val speakers by lazy { mapOf("Veliaf Hurtz" to npcTypes[TombNpcs.veliaf]) }

    override fun ScriptContext.startup() {
        // The Wiki's rewards (2,000 xp each); completeQuest and ::questcomplete both grant it.
        QuestRewards.register(IN_AID_OF_THE_MYREQUE) {
            for (stat in listOf(stats.attack, stats.strength, stats.crafting, stats.defence)) {
                statAdvance(stat, REWARD_XP * xpMods.get(player, stat))
            }
        }
        with(QuestTalk) {
            register(npcTypes, TombNpcs.veliaf, IN_AID_OF_THE_MYREQUE, wants = { state in AT_TEMPLE until COMPLETE }) { talkHideoutVeliaf(it) }
            default(npcTypes, TombNpcs.veliaf) { mes("Veliaf is busy planning.") } // Authored (not Wiki).
        }
        onOpNpcU(TombNpcs.veliaf, TombObjs.rod_final) { talkHideoutVeliaf(it.npc) }
        for (hammer in StoreObjs.hammers) onOpLocU(TombLocs.boards, hammer) { removeBoards() }
        onLocOpLabel(locTypes, TombLocs.entrance, "Enter") { enterTomb() }
        onLocOpLabel(locTypes, TombLocs.exit, "Enter") { telejump(OUTSIDE_TOMB) }
        onLocOpLabel(locTypes, TombLocs.coffin, "Inspect") { runQuestSection(null, dialogue, "Inspecting the coffin") }
        onOpLocU(TombLocs.coffin, TombObjs.soft_clay) { makeMould() }
        onOpLocU(TombLocs.well, TombObjs.rod_enchanted) { blessRod() }
        onOpLocU(TombLocs.well, TombObjs.rod) { blessRod() }
        onHeldOpLabel(objTypes, TombObjs.rod, "Inspect") { inspectRod(enchanted = false) }
        onHeldOpLabel(objTypes, TombObjs.rod_enchanted, "Inspect") { inspectRod(enchanted = true) }
        FurnaceHooks.register { access, used -> used.id == TombObjs.silver_bar.id && access.makeRod() }
        EnchantHooks.override { access, obj, level ->
            if (obj.id == TombObjs.rod.id && level == 1) {
                EnchantHooks.Answer.Convert(objTypes[TombObjs.rod_enchanted]) { it.rodEnchanted() }
            } else {
                null
            }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    /* The tomb */

    private suspend fun ProtectedAccess.removeBoards() {
        if (state < BOOK_READ || vars[TombVarBits.boards] == 1) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        var yes = false
        runQuestSection(null, dialogue, "Removing the boards", SimpleQuestHooks(options = mapOf("Yes." to { yes = true })))
        if (yes) vars[TombVarBits.boards] = 1
    }

    private fun ProtectedAccess.enterTomb() {
        if (vars[TombVarBits.boards] == 0) {
            mes("There's some boards blocking the cave entrance.")
            return
        }
        telejump(COFFIN_ROOM)
    }

    private suspend fun ProtectedAccess.makeMould() {
        if (state < BOOK_READ) return
        runQuestSection(null, dialogue, "Using soft clay on the coffin")
        invDel(inv, TombObjs.soft_clay, 1)
        invAddOrDrop(objRepo, TombObjs.mould, 1)
        advance(MOULD_MADE)
    }

    /* The rod */

    /** A silver bar on a furnace: true when it made the rod (or refused it), so crafting is skipped. */
    private fun ProtectedAccess.makeRod(): Boolean {
        if (state < MOULD_MADE || TombObjs.mould !in inv) return false
        if (player.baseCraftingLvl < CRAFTING) {
            mes("You need a Crafting level of $CRAFTING to make the rod.") // Authored (not Wiki).
            return true
        }
        if (TombObjs.mithril_bar !in inv || TombObjs.sapphire !in inv) {
            mes("You need a silver bar, a mithril bar and a sapphire to make the rod.") // Authored (not Wiki).
            return true
        }
        invDel(inv, TombObjs.silver_bar, 1)
        invDel(inv, TombObjs.mithril_bar, 1)
        invDel(inv, TombObjs.sapphire, 1)
        invAddOrDrop(objRepo, TombObjs.rod, 1)
        mes("You make a silvthrill rod.") // Authored (not Wiki).
        advance(ROD_MADE)
        return true
    }

    private fun ProtectedAccess.rodEnchanted() {
        advance(ROD_ENCHANTED)
    }

    private suspend fun ProtectedAccess.blessRod() {
        val enchanted = TombObjs.rod_enchanted in inv
        val rope = TombObjs.rope in inv
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the rod is enchanted:" to { enchanted },
                        "If the rod is not enchanted:" to { !enchanted },
                        "Carrying a rope:" to { rope },
                        "Not carrying a rope:" to { !rope },
                    )
            )
        runQuestSection(null, dialogue, "Blessing the rod", hooks)
        if (!enchanted || !rope) return
        invDel(inv, TombObjs.rod_enchanted, 1)
        invAddOrDrop(objRepo, TombObjs.rod_final, 1)
        advance(ROD_BLESSED)
    }

    private suspend fun ProtectedAccess.inspectRod(enchanted: Boolean) {
        val hooks = SimpleQuestHooks(conditions = mapOf("Before enchanting it:" to { !enchanted }, "Before blessing it:" to { enchanted }))
        runQuestSection(null, dialogue, "Inspecting the rod", hooks)
    }

    /* Veliaf in the new hideout */

    private suspend fun ProtectedAccess.talkHideoutVeliaf(npc: Npc) {
        when {
            state >= ROD_BLESSED && TombObjs.rod_final in inv -> finish(npc)
            state >= ROD_MADE -> {
                val enchanted = TombObjs.rod_enchanted in inv
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "Talking to Veliaf:" to { true },
                                "Using the rod on Veliaf:" to { false },
                                "Before enchanting or blessing the rod:" to { !enchanted },
                                "After enchanting the rod:" to { enchanted },
                            )
                    )
                runQuestSection(npc, dialogue, "After making a silvthrill rod", hooks, speakers)
            }
            state >= MOULD_MADE -> runQuestSection(npc, dialogue, "After making a mould", speakers = speakers)
            vars[TombVarBits.boards] == 1 -> runQuestSection(npc, dialogue, "After finding the tomb", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Before finding the tomb", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        val wielding = TombObjs.rod_final in worn
        val hooks = SimpleQuestHooks(conditions = mapOf("If wielding the rod:" to { wielding }, "If not wielding the rod:" to { !wielding }))
        runQuestSection(npc, dialogue, "Talking to Veliaf with the finalized rod", hooks, speakers)
        if (wielding) return
        // Authored: the rod is shown, not kept (OSRS: Veliaf hands it back for Darkness of Hallowvale).
        completeQuest(IN_AID_OF_THE_MYREQUE)
    }

    companion object {
        private const val REWARD_XP = 2_000.0
        const val CRAFTING = 25
        /** Inside the boarded cave (exit 3491,9877) and back out by the boards (3484,9832). */
        val COFFIN_ROOM = CoordGrid(3492, 9876, 0)
        val OUTSIDE_TOMB = CoordGrid(3485, 9832, 0)
        val BOARDS = CoordGrid(3483, 9832, 0)
        val ENTRANCE = CoordGrid(3484, 9832, 0)
        val COFFIN = CoordGrid(3511, 9863, 0)
        val WELL = CoordGrid(3423, 9890, 0)
    }
}

internal object TombNpcs : NpcReferences() {
    val veliaf = find("myq5_veliaf_child")
}

internal object TombLocs : LocReferences() {
    /** The boards shown by `burgh_ivandis_tombdoor_board_multiloc` (gone at `ivandis_tomb_boards` 1). */
    val boards = find("burgh_ivandis_boardedupdoor")
    val entrance = find("burgh_ivandis_tomb_entrance")
    val exit = find("burgh_ivandis_tomb_exit")
    val coffin = find("burgh_ancient_coffin")
    val well = find("priestperil_well")
}

internal object TombObjs : ObjReferences() {
    val soft_clay = find("softclay")
    val mould = find("burgh_rod_clay")
    val silver_bar = find("silver_bar")
    val mithril_bar = find("mithril_bar")
    val sapphire = find("sapphire")
    val rod = find("burgh_rod_command1")
    val rod_enchanted = find("burgh_rod_command2")
    val rod_final = find("burgh_rod_command_final_10")
    val rope = find("rope")
}

internal object TombVarBits : VarBitReferences() {
    val boards = find("ivandis_tomb_boards")
}
