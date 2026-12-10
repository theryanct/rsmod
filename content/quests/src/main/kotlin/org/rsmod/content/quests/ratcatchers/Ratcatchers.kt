package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetForms
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.gertrudescat.GertrudeKittens
import org.rsmod.content.quests.giantdwarf.GIANT_DWARF
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ratcatchers (OSRS Wiki, Transcript:Ratcatchers; stages from Quest Helper RatCatchers, varbit
 * `ratcatch_var`, complete 127).
 *
 * Built so far (part 1 of 5, stages 0-20): Gertrude points the player to the Ratcatchers (5);
 * Grimesquit and Phingspet in the Varrock Sewers set the task (10); the player's cat (a kitten or
 * cat; not an overgrown, lazy or wily one) catches 8 rats there with Chase Vermin (the count in
 * `ratcatch_ometer`; 15); the sisters hand over a rat pole and send the player to Jimmy Dazzler
 * (20). A carried rat pole takes each rat the cat catches (vc_rat_pole_1.._6, Wiki "Rat pole").
 *
 * Part 2 (20-40): Jimmy Dazzler hands over the directions (25); the mansion ([RatcatchersMansion]:
 * guards, the trellis (30), six party rats (35)); Jimmy gives the Rat Pits manual and sends the
 * player to Hooknosed Jack (40).
 *
 * Not built yet: parts 3-5 (Hooknosed Jack's king rat, Smokin' Joe, The Face's rat charming and
 * the ending).
 */
class Ratcatchers @Inject constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) :
    PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ratcatchers::class.java, "ratcatchers") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // Wiki requirements (B2-14): Icthlarin's Little Helper + The Giant Dwarf; until then
            // Ratcatchers doesn't claim Gertrude and her other talk (Gertrude's Cat, kittens) runs.
            register(
                npcTypes,
                RcNpcs.gertrude,
                RATCATCHERS,
                wants = { state < TASK_SET && (state > 0 || canStart()) },
            ) {
                talkGertrude(it)
            }
            for (sister in RcNpcs.sisters) {
                default(npcTypes, sister, RATCATCHERS, wants = { state in TOLD until COMPLETE }) { talkSisters(it) }
            }
            register(npcTypes, RcNpcs.jimmy, RATCATCHERS, wants = { state in SENT_TO_JIMMY..MANOR_CLEARED }) {
                talkJimmy(it)
            }
        }
        PetHooks.ratCaught["ratcatchers"] = { access, _ -> with(access) { ratCaught() } }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RATCATCHERS)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(RATCATCHERS, value)
    }

    /* Gertrude */

    private fun ProtectedAccess.canStart(): Boolean =
        player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && player.isQuestComplete(GIANT_DWARF)

    private suspend fun ProtectedAccess.talkGertrude(npc: Npc) {
        var kittens = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes." to { if (state == 0) setState(TOLD) },
                        "Do you have any more kittens?" to { kittens = true },
                    )
            )
        val section = if (state == 0) "Talking to Gertrude" else "Talking to Gertrude again after starting the quest"
        runQuestSection(npc, dialogue, section, hooks)
        if (kittens) with(GertrudeKittens) { sell(npc) }
    }

    /* Grimesquit and Phingspet */

    private suspend fun ProtectedAccess.talkSisters(npc: Npc) {
        when (state) {
            0 -> mes("They don't seem interested in talking to you.") // Authored (not Wiki).
            TOLD -> {
                if (!hasQuestCat(player)) return noCat(npc)
                runQuestSection(npc, dialogue, "After speaking with Gertrude", hooks(), speakers())
                vars[RcVarBits.rats] = 0
                setState(TASK_SET)
            }
            TASK_SET -> runQuestSection(npc, dialogue, "Before catching 8 rats", hooks(), speakers())
            RATS_CAUGHT -> {
                if (!hasQuestCat(player)) return noCat(npc)
                runQuestSection(npc, dialogue, "Talking to the sisters after completing their task", hooks(), speakers())
                if (state != RATS_CAUGHT) return
                invAdd(inv, RcObjs.rat_pole, 1)
                setState(SENT_TO_JIMMY)
            }
            else -> {
                runQuestSection(npc, dialogue, "Talking to the sisters again", hooks(), speakers())
                if (RcObjs.rat_poles.none { it in inv }) invAdd(inv, RcObjs.rat_pole, 1)
            }
        }
    }

    private suspend fun ProtectedAccess.noCat(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to the sisters without your cat with you")
    }

    /* Jimmy Dazzler (part 2; the mansion itself is RatcatchersMansion) */

    private suspend fun ProtectedAccess.talkJimmy(npc: Npc) {
        when (state) {
            SENT_TO_JIMMY -> {
                val full = inv.isFull()
                runQuestSection(npc, dialogue, "After helping Grimesquit and Phingspet", jimmyHooks(full))
                if (full || state != SENT_TO_JIMMY) return
                invAdd(inv, RcObjs.directions, 1)
                setState(RatcatchersMansion.DIRECTED)
            }
            RatcatchersMansion.DIRECTED,
            RatcatchersMansion.CATCHING -> {
                val lost = RcObjs.directions !in inv && RcObjs.directions !in bank
                runQuestSection(npc, dialogue, "Before following the map", jimmyHooks(inv.isFull()))
                if (lost && !inv.isFull()) invAdd(inv, RcObjs.directions, 1)
            }
            MANOR_CLEARED -> {
                runQuestSection(npc, dialogue, "Returning to Jimmy", jimmyHooks(false), mapOf("Bones" to npcTypes[RcNpcs.bones]))
                if (state != MANOR_CLEARED) return
                invAddOrDrop(objRepo, RcObjs.manual)
                setState(SENT_TO_JACK)
            }
        }
    }

    private fun ProtectedAccess.jimmyHooks(full: Boolean): SimpleQuestHooks {
        val carried = RcObjs.directions in inv
        val banked = RcObjs.directions in bank
        val catspeak = RcObjs.catspeak.any { it in worn }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player's inventory is full:" to { full },
                    "If you lost the directions:" to { !carried && !banked },
                    "If you have the directions stored somewhere:" to { !carried && banked },
                    "If the player has a catspeak amulet equipped:" to { catspeak },
                    "If the player doesn't have a catspeak amulet equipped:" to { !catspeak },
                ),
            defaultCondition = { it.startsWith("With a full inventory") && full },
        )
    }

    /* The cat's rats */

    private suspend fun ProtectedAccess.ratCaught() {
        poleTakesRat()
        if (state != TASK_SET || !hasQuestCat(player) || !inVarrockSewer(player)) return
        val caught = vars[RcVarBits.rats] + 1
        vars[RcVarBits.rats] = caught
        if (caught < RATS_NEEDED) return
        setState(RATS_CAUGHT)
        runQuestSection(null, dialogue, "Upon catching the 8th rat", hooks(), speakers())
    }

    /** Wiki "Rat pole": each rat the cat catches goes on a carried pole, up to six. */
    private fun ProtectedAccess.poleTakesRat() {
        val poles = RcObjs.rat_poles
        val index = (0 until poles.size - 1).firstOrNull { poles[it] in inv } ?: return
        invDel(inv, poles[index], 1)
        invAdd(inv, poles[index + 1], 1)
    }

    private fun ProtectedAccess.hooks(): SimpleQuestHooks {
        val caught = vars[RcVarBits.rats]
        val catspeak = RcObjs.catspeak.any { it in worn }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has a cat training medal:" to { RcObjs.medal in inv },
                    "If the player is wearing a catspeak amulet:" to { catspeak },
                    "If the player is not wearing a catspeak amulet:" to { !catspeak },
                    "If you've caught at least 1 rat:" to { caught >= 1 },
                    "If you haven't caught any rats:" to { caught == 0 },
                ),
            rewrites = { it.replace("[amount]", (RATS_NEEDED - caught).coerceAtLeast(0).toString()) },
        )
    }

    private fun ProtectedAccess.speakers(): Map<String, NpcType> {
        val map = mutableMapOf("Grimesquit" to npcTypes[RcNpcs.grimesquit], "Phingspet" to npcTypes[RcNpcs.phingspet])
        PetHooks.follower(player)?.let { map["Cat"] = it.type }
        return map
    }

    companion object {
        const val TOLD = 5
        const val TASK_SET = 10
        const val RATS_CAUGHT = 15
        const val SENT_TO_JIMMY = 20
        const val MANOR_CLEARED = 35
        const val SENT_TO_JACK = 40
        const val COMPLETE = 127

        const val RATS_NEEDED = 8

        /** Quest Helper RatCatchers' varrockSewer zone. */
        fun inVarrockSewer(player: Player): Boolean {
            val c = player.coords
            return c.level == 0 && c.x in 3151..3290 && c.z in 9855..9919
        }

        /** Quest Helper: "A non-overgrown cat" (a kitten or a grown cat) following the player. */
        fun hasQuestCat(player: Player): Boolean =
            PetHooks.catKind(player).let { it == PetForms.CatKind.Kitten || it == PetForms.CatKind.Cat }

        val RATCATCHERS =
            QuestDef(
                name = "Ratcatchers",
                varbit = { RcVarBits.stage },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "4,500 Thieving XP",
                        "A rat pole",
                        "Access to the Rat Pits",
                        "Overgrown cats can be trained into wily and lazy cats",
                    ),
                scrollObj = { RcObjs.rat_pole },
            )
    }
}

// Every cache ref Ratcatchers uses (re-check after cache updates).

internal object RcNpcs : NpcReferences() {
    val gertrude = find("gertrude_post")
    val grimesquit = find("vc_grimesquit")
    val phingspet = find("vc_phingspet")
    val sisters = listOf(grimesquit, phingspet)
    val jimmy = find("vc_jimmy_dazzler")
    val bones = find("vc_bones")
}

internal object RcObjs : ObjReferences() {
    val rat_pole = find("vc_rat_pole")
    /** The rat pole with 0..6 rats on it. */
    val rat_poles: List<ObjType> = listOf(rat_pole) + (1..6).map { find("vc_rat_pole_$it") }
    val medal = find("felinemedal")
    val directions = find("ratcatchers_party_directions")
    val manual = find("ratpits_manual")
    val catspeak = listOf(find("ics_little_amulet_of_catspeak"), find("twocats_amuletofcatspeak"))
}

internal object RcVarBits : VarBitReferences() {
    val stage = find("ratcatch_var")
    /** The sewer task's count (QH's 8 rats; Ratcatchers' own multi varp). */
    val rats = find("ratcatch_ometer")
}
