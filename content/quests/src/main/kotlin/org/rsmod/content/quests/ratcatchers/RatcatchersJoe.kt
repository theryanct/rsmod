package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ratcatchers part 4: Smokin' Joe in Keldagrim (OSRS Wiki walkthrough, Transcript:Ratcatchers;
 * Quest Helper RatCatchers stages 90-105).
 *
 * Joe sets the job (95). Garden weeds in a pot make a pot of weeds; a tinderbox lights it. The
 * smouldering pot on the rat hole east of Joe (2933,10212) fails the first time
 * (ratcatch_catknowsdrill); the second time, with the cat following and a catspeak amulet worn,
 * the cat ambushes the rats (100). The hole's other side (2932,10207) only has a draught. Joe opens
 * the Keldagrim Rat Pits and sends you to The Face (105). The pot isn't used up (the Wiki uses the
 * same pot twice).
 */
class RatcatchersJoe @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ratcatchers::class.java, "ratcatchers") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, RjoNpcs.joe, RATCATCHERS, wants = { state in SENT_TO_JOE..RATS_SMOKED }) { talkJoe(it) }
        }
        onOpHeldU(RjoObjs.weeds, RjoObjs.pot) { fillPot() }
        onOpHeldU(RjoObjs.tinderbox, RjoObjs.weed_pot) { lightPot() }
        onOpLocU(RjoLocs.hole) { if (it.objType.id == smokeyId) smokeHole(it.loc.coords.x, it.loc.coords.z) }
    }

    private val smokeyId: Int by lazy { RjoObjs.smokey_pot.id }

    private val ProtectedAccess.state: Int
        get() = player.questState(RATCATCHERS)

    private suspend fun ProtectedAccess.talkJoe(npc: Npc) {
        when (state) {
            SENT_TO_JOE -> {
                runQuestSection(npc, dialogue, "Meeting Joe")
                if (state == SENT_TO_JOE) player.setQuestState(RATCATCHERS, SMOKING)
            }
            SMOKING -> runQuestSection(npc, dialogue, "Talking to Joe again before smoking out the rats")
            RATS_SMOKED -> {
                runQuestSection(npc, dialogue, "Returning to Smokin' Joe")
                if (state == RATS_SMOKED) player.setQuestState(RATCATCHERS, SENT_TO_FACE)
            }
        }
    }

    private suspend fun ProtectedAccess.fillPot() {
        if (RjoObjs.weeds !in inv || RjoObjs.pot !in inv) return
        invDel(inv, RjoObjs.weeds, 1)
        invDel(inv, RjoObjs.pot, 1)
        invAdd(inv, RjoObjs.weed_pot, 1)
        runQuestSection(null, dialogue, "Placing weeds into a pot")
    }

    private fun ProtectedAccess.lightPot() {
        if (RjoObjs.weed_pot !in inv) return
        invDel(inv, RjoObjs.weed_pot, 1)
        invAdd(inv, RjoObjs.smokey_pot, 1)
    }

    private suspend fun ProtectedAccess.smokeHole(x: Int, z: Int) {
        if (x != HOLE_X || z != HOLE_Z) {
            runQuestSection(null, dialogue, "Using a smouldering pot on the other side of the rat hole")
            return
        }
        if (state != SMOKING) return
        if (vars[RjoVarBits.cat_knows_drill] == 0) {
            runQuestSection(null, dialogue, "Using a smouldering pot on the rat hole")
            vars[RjoVarBits.cat_knows_drill] = 1
            return
        }
        val cat = PetHooks.follower(player)
        val catspeak = RcObjs.catspeak.any { it in worn }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have a catspeak amulet equipped" to { !catspeak || cat == null },
                        "If the player has a catspeak amulet equipped" to { catspeak && cat != null },
                    )
            )
        val speakers = buildMap<String, NpcType> { cat?.let { put("Cat", it.type) } }
        runQuestSection(null, dialogue, "Smoking out the rat hole again", hooks, speakers)
        if (catspeak && cat != null && state == SMOKING) player.setQuestState(RATCATCHERS, RATS_SMOKED)
    }

    companion object {
        const val SENT_TO_JOE = 90
        const val SMOKING = 95
        const val RATS_SMOKED = 100
        const val SENT_TO_FACE = 105

        /** The rat hole east of Joe (cache map ratcatchers_rathole5; QH usePotOnHole). */
        const val HOLE_X = 2933
        const val HOLE_Z = 10212
    }
}

internal object RjoNpcs : NpcReferences() {
    val joe = find("vc_smokin_joe")
}

internal object RjoObjs : ObjReferences() {
    val weeds = find("weeds")
    val pot = find("pot_empty")
    val tinderbox = find("tinderbox")
    val weed_pot = find("ratcatchers_weedpot")
    val smokey_pot = find("ratcatchers_smokey_weedpot")
}

internal object RjoLocs : LocReferences() {
    /** Both sides of Joe's rat hole (2933,10212 and 2932,10207). */
    val hole = find("ratcatchers_rathole5")
}

internal object RjoVarBits : VarBitReferences() {
    /** Quest Helper catSeenFailure: the first smoking failed. */
    val cat_knows_drill = find("ratcatch_catknowsdrill")
}
