package org.rsmod.content.quests.clientofkourend

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Client of Kourend (OSRS Wiki). Cache quest varbit `veos_progress` (varp `veos_quest` bits 0-5;
 * cache db end state 7; X Marks the Spot to start). No cache multis key on it, so the stages are
 * ours:
 * - 0 not started; 1 Veos gave the enchanted scroll (a feather used on it makes the enchanted
 *   quill, the scroll is kept);
 * - each general store owner, asked "What is there to do in <city>?" with scroll and quill in the
 *   backpack, sets their cache house varbit (`veos_piscarilius` Leenz, `veos_hosidius` Horace,
 *   `veos_shayzien` Jennifer, `veos_lovakengj` Munty, `veos_arceuus` Regath);
 * - 2 all five done (the whisper); Veos takes scroll and quill; 3 he gives the mysterious orb;
 * - 4 the orb activated near the Dark Altar (it shatters into broken glass);
 * - 7 complete (Veos possessed by his client): 1 QP, two antique lamps (500 XP each, rubbed via
 *   content/other/xp-lamps) and Kharedst's memoirs.
 *
 * Veos: the Port Sarim one (`veos_sarim` -> `veos_visible`, shared with X Marks the Spot) and the
 * Piscarilius one (`veos` -> `veos_vis`, spawned by this module, shown on login) both run the quest;
 * their bases have no ops, so Talk-to is forwarded from the base (QuestTalk.forwardBase).
 *
 * Simplified: the Dark Altar scene is "near the Wiki's altar pin" (no loc op); the "Let's trade" /
 * "Who are you?" / travel menu options in the transcript do nothing (the Trade op still works);
 * the memoirs are only handed over (their ops aren't built); no Kourend Castle Teleport unlock.
 */
class ClientOfKourend
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(ClientOfKourend::class.java, "client_of_kourend")
    }

    private val speakers by lazy { mapOf("Veos' Client" to CokNpcs.veos_controlled) }

    private val houses by lazy {
        listOf(
            House(
                keeper = CokNpcs.leenz,
                name = "Leenz",
                visited = CokVarBits.piscarilius,
                section = "Leenz, the Port Piscarilius General Store Owner",
                doOption = "What is there to do in Port Piscarilius?",
            ),
            House(
                keeper = CokNpcs.horace,
                name = "Horace",
                visited = CokVarBits.hosidius,
                section = "Horace, the Hosidius General Store Owner",
                doOption = "What is there to do in Hosidius?",
            ),
            House(
                keeper = CokNpcs.jennifer,
                name = "Jennifer",
                visited = CokVarBits.shayzien,
                section = "Jennifer, the Shayzien General Store Owner",
                doOption = "What is there to do in Shayzien?",
            ),
            House(
                keeper = CokNpcs.munty,
                name = "Munty",
                visited = CokVarBits.lovakengj,
                section = "Munty, the Lovakengj General Store Owner",
                doOption = "What is there to do in Lovakenj?",
            ),
            House(
                keeper = CokNpcs.regath,
                name = "Regath",
                visited = CokVarBits.arceuus,
                section = "Regath, the Arceuus General Store Owner",
                doOption = "What is there to do in Arceuus?",
            ),
        )
    }

    override fun ScriptContext.startup() {
        JournalStages.register(CLIENT_OF_KOUREND) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(CLIENT_OF_KOUREND) {
            repeat(REWARD_LAMPS) { invAddOrDrop(objRepo, CokObjs.lamp) }
            invAddOrDrop(objRepo, CokObjs.memoirs)
        }
        with(QuestTalk) {
            forwardBase(npcTypes, CokNpcs.veos_sarim, CokNpcs.veos_visible)
            forwardBase(npcTypes, CokNpcs.veos_pisc, CokNpcs.veos_vis)
            for (veos in listOf(CokNpcs.veos_visible, CokNpcs.veos_vis)) {
                register(npcTypes, veos, CLIENT_OF_KOUREND, wants = { wantsVeos() }) { talkVeos(it) }
                // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
                for (handIn in listOf(CokObjs.quill, CokObjs.scroll)) {
                    onOpNpcU(veos, handIn) { questTalk(it.npc, veos) }
                }
            }
            default(npcTypes, CokNpcs.veos_vis) { greetVeos(it) }
            for (house in houses) {
                register(npcTypes, house.keeper, CLIENT_OF_KOUREND, wants = { wantsKeeper(house) }) {
                    talkKeeper(it, house)
                }
                default(npcTypes, house.keeper) { greetKeeper(it, house) }
            }
        }
        onPlayerLogin { VarPlayerIntMapSetter.set(player, CokVarBits.pisc_vis, PISC_SHOWN) }

        for (feather in CokObjs.feathers) onOpHeldU(feather, CokObjs.scroll) { attune() }
        onOpHeldU(CokObjs.quill, CokObjs.scroll) {
            runQuestSection(null, dialogue, "Trying to create another enchanted quill with an enchanted quill")
        }
        if (!onHeldOpLabel(objTypes, CokObjs.orb, "Activate") { activateOrb() }) {
            logger.warn { "Client of Kourend: the mysterious orb's Activate op is missing or taken." }
        }
    }

    /* Vars */

    /**
     * Journal: STARTED covers the scroll (step 4) and the quill (5); ORB the trip (7) and arriving at
     * the Dark Altar (8, the orb's own activation range). `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? {
        val here = player.coords
        return when (player.questState(CLIENT_OF_KOUREND)) {
            STARTED -> if (CokObjs.quill in player.inv) 5 else 4
            ORB -> {
                val nearAltar = here.level == DARK_ALTAR.level && here.chebyshevDistance(DARK_ALTAR) <= ALTAR_RADIUS
                if (nearAltar) 8 else 7
            }
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(CLIENT_OF_KOUREND)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(CLIENT_OF_KOUREND, value)
    }

    private fun ProtectedAccess.visited(house: House): Boolean = player.vars[house.visited] != 0

    private fun ProtectedAccess.hasKit(): Boolean = carries(CokObjs.scroll) && carries(CokObjs.quill)

    private fun ProtectedAccess.deleteAll(obj: ObjType) {
        val count = invTotal(inv, obj)
        if (count > 0) invDel(inv, obj, count)
    }

    /* Veos */

    private fun ProtectedAccess.wantsVeos(): Boolean =
        player.isQuestComplete(X_MARKS_THE_SPOT) && state < COMPLETE

    private suspend fun ProtectedAccess.greetVeos(npc: Npc) {
        startDialogue(npc) { chatNpc(happy, "Hello again, ${player.displayName}! What can I do for you?") }
    }

    private suspend fun ProtectedAccess.talkVeos(npc: Npc) {
        when {
            state == 0 -> offerQuest(npc)
            state == STARTED -> runQuestSection(npc, dialogue, "Talking to Veos again", lostScrollHooks())
            state == ALL_INFO -> handInInfo(npc)
            state == ORB -> runQuestSection(npc, dialogue, "Talking to Veos again after receiving the orb", lostOrbHooks())
            else -> finish(npc)
        }
    }

    private suspend fun ProtectedAccess.offerQuest(npc: Npc) {
        var travel = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf(TRAVEL_OPTION to { travel = true }),
                boxes =
                    mapOf(
                        "Veos hands you an enchanted scroll." to {
                            invAddOrDrop(objRepo, CokObjs.scroll)
                            setState(STARTED)
                            false
                        }
                    )
            )
        runQuestSection(npc, dialogue, "Starting off", hooks)
        if (travel) with(VeosTravel) { askAndSail() }
    }

    private fun ProtectedAccess.lostScrollHooks(): SimpleQuestHooks {
        val has = carries(CokObjs.scroll)
        val full = inv.isFull()
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has lost/banked the scroll but doesn't have inventory space:" to { !has && full },
                    "If the player has lost/banked the scroll:" to { !has },
                    "If the player has the scroll in their backpack:" to { has },
                ),
            boxes =
                mapOf(
                    "Veos hands you back an enchanted scroll." to {
                        invAddOrDrop(objRepo, CokObjs.scroll)
                        false
                    }
                ),
        )
    }

    private suspend fun ProtectedAccess.handInInfo(npc: Npc) {
        val kit = hasKit()
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player still has the enchanted scroll and quill:" to { kit }),
                boxes =
                    mapOf(
                        "Veos removes the items he gave you from your backpack." to {
                            deleteAll(CokObjs.scroll)
                            deleteAll(CokObjs.quill)
                            false
                        }
                    ),
                actions =
                    mapOf(
                        ORB_ACTION to {
                            invAddOrDrop(objRepo, CokObjs.orb)
                            setState(ORB)
                        }
                    ),
            )
        runQuestSection(npc, dialogue, "Returning to Veos", hooks)
    }

    private fun ProtectedAccess.lostOrbHooks(): SimpleQuestHooks {
        val has = carries(CokObjs.orb)
        val full = inv.isFull()
        val giveOrb: suspend () -> Boolean = {
            invAddOrDrop(objRepo, CokObjs.orb)
            false
        }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has lost the mysterious orb:" to { !has },
                    "If the player has the orb in their backpack:" to { has },
                    "If the player has lost/banked the orb but doesn't have inventory space:" to { !has && full },
                    "If the player has lost/banked the orb:" to { !has },
                ),
            boxes =
                mapOf(
                    "Veos hands you an enchanted orb." to giveOrb,
                    "Veos hands you another mysterious orb." to giveOrb,
                ),
        )
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        var talked = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf(CLIENT_OPTION to { talked = true }),
                rewrites = { text ->
                    if (text.startsWith(CLIENT_COLOUR)) {
                        "<col=000080>" + text.removePrefix(CLIENT_COLOUR) + "</col>"
                    } else {
                        text
                    }
                },
            )
        runQuestSection(npc, dialogue, "Finishing up", hooks, speakers)
        if (!talked || state >= COMPLETE) return
        completeQuest(CLIENT_OF_KOUREND) // Rewards come from the reward hook.
    }

    /* The general store owners */

    private fun ProtectedAccess.wantsKeeper(house: House): Boolean = state == STARTED && !visited(house)

    private suspend fun ProtectedAccess.greetKeeper(npc: Npc, house: House) {
        val greeting = dialogue.section(house.section).first() as Node.Line
        startDialogue(npc) { chatNpc(neutral, greeting.text) }
    }

    private suspend fun ProtectedAccess.talkKeeper(npc: Npc, house: House) {
        val kit = hasKit()
        val last = houses.filter { it !== house }.all { visited(it) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have an enchanted quill:" to { !kit },
                        "If the player has an enchanted quill:" to { kit },
                        "If ${house.name} was not the last general store owner you talked to:" to { !last },
                        "If ${house.name} was the last general store owner you talked to:" to { last },
                    ),
                options =
                    mapOf(
                        house.doOption to {
                            if (kit && state == STARTED) {
                                VarPlayerIntMapSetter.set(player, house.visited, 1)
                                if (last) setState(ALL_INFO)
                            }
                        }
                    ),
            )
        runQuestSection(npc, dialogue, house.section, hooks)
    }

    /* Scroll, quill and orb */

    private suspend fun ProtectedAccess.attune() {
        if (carries(CokObjs.quill)) {
            runQuestSection(null, dialogue, "Trying to create another enchanted quill with a feather")
            return
        }
        val feather = CokObjs.feathers.firstOrNull { carries(it) } ?: return
        // Feathers stack: with a full backpack and more than one, there's no slot for the quill.
        if (inv.isFull() && invTotal(inv, feather) > 1) {
            mes("You don't have enough inventory space to do that.") // Authored (not Wiki).
            return
        }
        invReplace(inv, feather, 1, CokObjs.quill)
        runQuestSection(null, dialogue, "Using a feather on enchanted scroll")
    }

    private suspend fun ProtectedAccess.activateOrb() {
        val here = player.coords
        val nearAltar = here.level == DARK_ALTAR.level && here.chebyshevDistance(DARK_ALTAR) <= ALTAR_RADIUS
        if (state != ORB || !nearAltar) {
            runQuestSection(null, dialogue, "Trying to activate the orb in a different location")
            return
        }
        invReplace(inv, CokObjs.orb, 1, CokObjs.broken_glass)
        setState(ORB_USED)
        runQuestSection(null, dialogue, "Using the \"Activate\" option on the mysterious orb by the Dark Altar")
    }

    /** A general store owner and the cache house varbit their information sets. */
    private class House(
        val keeper: NpcType,
        val name: String,
        val visited: VarBitType,
        val section: String,
        val doOption: String,
    )

    companion object {
        /* Quest Helper sync: 5 and 6 are never written: Quest Helper's 5 and 6 are one finishQuest step (return to
         * Veos) and nothing in it, the Wiki or the cache says what writes either. */
        private val logger = InlineLogger()

        const val STARTED = 1
        const val ALL_INFO = 2
        const val ORB = 3
        const val ORB_USED = 4
        const val COMPLETE = 7

        /** `veos_pisc_vis` 2: the Piscarilius multinpc shows `veos_vis`. */
        private const val PISC_SHOWN = 2
        /** The transcript's empty travel option: Veos's boat (VeosTravel). */
        private const val TRAVEL_OPTION = "Can you take me somewhere?"
        private const val REWARD_LAMPS = 2
        private const val ALTAR_RADIUS = 10

        /** OSRS Wiki quest map pin for the Dark Altar, north of Arceuus. */
        private val DARK_ALTAR = CoordGrid(1716, 3883, 0)

        private const val CLIENT_OPTION = "Let's talk about your client..."
        private const val CLIENT_COLOUR = "#000080|"
        private const val ORB_ACTION = "give orb"

        val CLIENT_OF_KOUREND =
            QuestDef(
                name = "Client of Kourend",
                varbit = { CokVarBits.progress },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("Two antique lamps (500 XP each)", "Kharedst's memoirs"),
                scrollObj = { CokObjs.orb },
                listRow = "quest_clientofkourend",
                completionVars =
                    listOf(
                        // Veos at Port Piscarilius.
                        CompletionVar({ CokVarBits.pisc_vis }, PISC_SHOWN),
                    ),
            )
    }
}

// Every cache ref Client of Kourend uses.

internal object CokNpcs : NpcReferences() {
    /* Port Sarim: base multinpc (no ops) and the child shown at veos_sarim_vis 3. */
    val veos_sarim = find("veos_sarim")
    val veos_visible = find("veos_visible")

    /* Port Piscarilius: base multinpc (no ops) and the child shown at veos_pisc_vis 2. */
    val veos_pisc = find("veos")
    val veos_vis = find("veos_vis")

    /** Veos possessed by his client (chathead for "Veos' Client"). */
    val veos_controlled = find("veos_controlled")

    val leenz = find("piscarilius_generalstore_keeper")
    val horace = find("hosidius_generalstore")
    val jennifer = find("shayzien_generalstore")
    val munty = find("lovakengj_generalstore")
    val regath = find("arceuus_generalstore")
}

internal object CokObjs : ObjReferences() {
    val scroll = find("veos_scroll")
    val quill = find("veos_quill")
    val orb = find("veos_orb")
    val lamp = find("veos_lamp")
    val memoirs = find("veos_kharedsts_memoirs")
    val broken_glass = find("broken_glass")

    /* Feather, stripy and the coloured feathers (not the magic golden feather). */
    val feathers: List<ObjType> =
        listOf(
            find("feather"),
            find("hunting_stripy_bird_feather"),
            find("hunting_jungle_feather"),
            find("hunting_polar_feather"),
            find("hunting_desert_feather"),
            find("hunting_woodland_feather"),
        )
}

internal object CokVarBits : VarBitReferences() {
    val progress = find("veos_progress")
    val piscarilius = find("veos_piscarilius")
    val hosidius = find("veos_hosidius")
    val shayzien = find("veos_shayzien")
    val lovakengj = find("veos_lovakengj")
    val arceuus = find("veos_arceuus")
    val pisc_vis = find("veos_pisc_vis")
}
