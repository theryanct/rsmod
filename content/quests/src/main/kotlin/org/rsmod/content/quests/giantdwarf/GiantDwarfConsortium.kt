package org.rsmod.content.quests.giantdwarf

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Consortium's mining companies in the palace (The Giant Dwarf, see [GdStages]): each
 * secretary hands out timed ore errands (3-5 of an ore or clay, 10 minutes plus one per item; +20
 * points, -2 refused or failed); from 75 points the director hands out bar errands (2-4 bars, 10
 * minutes plus two per bar; +12); at 100 he lets you join and you can vouch for him at the next
 * Consortium meeting. Three or more H.A.M. pieces worn at the Purple Pewter secretary: +20 once.
 * The Red Axe won't talk to you.
 */
class GiantDwarfConsortium
@Inject
constructor(private val npcTypes: NpcTypeList, private val random: GameRandom) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GiantDwarf::class.java, "giant_dwarf") }

    /** An errand (or an offer before it is taken). [company] is 1-7; [item] indexes ores / bars. */
    private class Errand(
        val company: Int,
        val director: Boolean,
        val item: Int,
        val count: Int,
        val minutes: Int,
        var deadline: Int = 0,
    ) {
        val obj: ObjType
            get() = if (director) GdObjs.bars[item] else GdObjs.ores[item]
    }

    /** Per-player errand, by `player.uid.packed` (in memory only: lost on logout). */
    private val errands = HashMap<Int, Errand>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for ((index, secretary) in GdNpcs.secretaries.withIndex()) {
                register(npcTypes, secretary, GIANT_DWARF, wants = { inQuest() }) { talkSecretary(it, index + 1) }
            }
            for ((index, director) in GdNpcs.directors.withIndex()) {
                register(npcTypes, director, GIANT_DWARF, wants = { inQuest() }) { talkDirector(it, index + 1) }
            }
            forwardBase(npcTypes, GdNpcs.red_axe_secretary_multi, GdNpcs.red_axe_secretary)
            register(npcTypes, GdNpcs.red_axe_secretary, GIANT_DWARF, wants = { true }) {
                runGd(it, dialogue.section("Talking to the Red Axe Secretary"))
            }
            forwardBase(npcTypes, GdNpcs.red_axe_director_multi, GdNpcs.red_axe_director)
            register(npcTypes, GdNpcs.red_axe_director, GIANT_DWARF, wants = { true }) {
                runGd(it, dialogue.section("Talking to the Red Axe Director"))
            }
        }
    }

    private fun ProtectedAccess.inQuest(): Boolean = player.gdState in GdStages.STARTED until GdStages.COMPLETE

    private fun ProtectedAccess.company(): Int = player.gdBit(GdVarBits.current_company)

    private fun ProtectedAccess.scoreFor(company: Int): Int = if (company() == company) player.gdScore else 0

    private fun ProtectedAccess.joined(company: Int): Boolean = company() == company && player.gdFlag(GdFlags.JOINED)

    /* Errands */

    private fun ProtectedAccess.offer(company: Int, director: Boolean): Errand {
        val item = random.of(0, (if (director) GdObjs.bars.size else GdObjs.ores.size) - 1)
        val count = if (director) random.of(2, 4) else random.of(3, 5)
        val minutes = if (director) 10 + 2 * count else 10 + count
        return Errand(company, director, item, count, minutes)
    }

    private fun ProtectedAccess.accept(errand: Errand) {
        if (company() != errand.company && !player.gdFlag(GdFlags.JOINED)) {
            // Only one company's score is kept: working for another starts over.
            player.setGdBit(GdVarBits.current_company, errand.company)
            player.gdScore = 0
        }
        errand.deadline = mapClock + errand.minutes * TICKS_PER_MINUTE
        errands[player.uid.packed] = errand
    }

    private fun ProtectedAccess.penalise(company: Int) {
        if (company() == company) player.gdScore -= PENALTY
    }

    /** An errand past its time limit fails (-2) when the player next talks to a company. */
    private fun ProtectedAccess.expire() {
        val errand = errands[player.uid.packed] ?: return
        if (mapClock <= errand.deadline) return
        errands.remove(player.uid.packed)
        penalise(errand.company)
        mes("You have run out of time for your errand.") // Authored (not Wiki).
    }

    private fun rewrites(company: Int, errand: Errand): (String) -> String = { text ->
        val item = if (errand.director) BAR_NAMES[errand.item] else ORE_NAMES[errand.item]
        text.replace("[company name]", GD_COMPANIES[company - 1])
            .replace(ORE_LIST, item)
            .replace(BAR_LIST, item)
            .replaceFirst("[number]", "${errand.count}")
            .replaceFirst("[number]", "${errand.minutes}")
    }

    /**
     * The transcript's opening "few / some tasks" lines are greetings (some = 20 points or more);
     * the same conditions deeper in are bands below the director (some = 20 to 74).
     */
    private fun List<Node>.greeting(): List<Node> =
        map { node ->
            val text = (node as? Node.Cond)?.text
            if (text == FEW || text == SOME) {
                Node.Cond(if (text == FEW) GREET_FEW else GREET_SOME).also { it.children += node.children }
            } else {
                node
            }
        }

    /* Secretaries */

    private suspend fun ProtectedAccess.talkSecretary(npc: Npc, company: Int) {
        expire()
        val errand = errands[player.uid.packed]
        if (errand != null && !errand.director && errand.company == company && invTotal(inv, errand.obj) >= errand.count) {
            secretaryTurnIn(npc, company, errand)
            return
        }
        hamBonus(company)
        val ham = company == PURPLE_PEWTER && hamWorn()
        val hooks = secretaryHooks(company, errand)
        val nodes =
            ArrayList(
                dialogue
                    .section("Talking to a company secretary")
                    .prepared(random, exclude = { it is Node.Cond && it.text == HAM_COND })
                    .greeting()
            )
        if (ham) {
            val line = dialogue.section("Talking to a company secretary").first { it is Node.Cond && it.text == HAM_COND }
            nodes.addAll(nodes.indexOfFirst { it !is Node.Cond }, line.children)
        }
        runGd(npc, nodes, hooks)
    }

    private fun ProtectedAccess.hamWorn(): Boolean = GdObjs.ham.count { invTotal(worn, it) > 0 } >= HAM_PIECES

    private fun ProtectedAccess.hamBonus(company: Int) {
        if (company != PURPLE_PEWTER || player.gdFlag(GdFlags.HAM_BONUS) || !hamWorn()) return
        if (company() != PURPLE_PEWTER) {
            if (company() != 0 && player.gdFlag(GdFlags.JOINED)) return
            player.setGdBit(GdVarBits.current_company, PURPLE_PEWTER)
            player.gdScore = 0
        }
        player.gdScore += HAM_POINTS
        player.setGdFlag(GdFlags.HAM_BONUS)
    }

    private fun ProtectedAccess.secretaryHooks(company: Int, current: Errand?): SimpleQuestHooks {
        val offer = offer(company, director = false)
        val score = scoreFor(company)
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    GREET_FEW to { score < SOME_POINTS },
                    GREET_SOME to { score >= SOME_POINTS },
                    FEW to { score < SOME_POINTS },
                    SOME to { score in SOME_POINTS until DIRECTOR_POINTS },
                    "If the player was already assigned a task:" to { current != null },
                    "If the player has completed enough tasks for the secretary:" to { score >= DIRECTOR_POINTS },
                ),
            options = mapOf("I'll take it." to { accept(offer) }, "No thanks." to { penalise(company) }),
            rewrites = rewrites(company, current ?: offer),
        )
    }

    private suspend fun ProtectedAccess.secretaryTurnIn(npc: Npc, company: Int, errand: Errand) {
        invDel(inv, errand.obj, errand.count)
        errands.remove(player.uid.packed)
        if (company() == company) player.gdScore += SECRETARY_POINTS
        var next: String? = null
        val score = scoreFor(company)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf(GREET_FEW to { score < SOME_POINTS }, GREET_SOME to { score >= SOME_POINTS }),
                options = mapOf(ANOTHER to { next = ANOTHER }, TO_DIRECTOR to { next = TO_DIRECTOR }),
                rewrites = rewrites(company, errand),
            )
        val nodes =
            dialogue.section("Turning in items").prepared(random, exclude = { it is Node.Action && it.tag == "above" }).greeting()
        runGd(npc, nodes, hooks)
        val follow = next ?: return
        val branch = dialogue.branch("Talking to a company secretary", if (follow == ANOTHER) HELP else TO_DIRECTOR)
        val rest = if (follow == ANOTHER) branch.drop(1) else branch
        runGd(npc, rest.prepared(random), secretaryHooks(company, null))
    }

    /* Directors */

    private suspend fun ProtectedAccess.talkDirector(npc: Npc, company: Int) {
        expire()
        val errand = errands[player.uid.packed]
        if (errand != null && errand.director && errand.company == company && invTotal(inv, errand.obj) >= errand.count) {
            directorTurnIn(npc, company, errand)
            return
        }
        // One offer drives both the text and "I'll take it." (two draws named one errand and
        // accepted another).
        val offer = offer(company, director = true)
        val label = rewrites(company, errand ?: offer)
        runGd(npc, dialogue.section("Talking to a company director").prepared(random, label), directorHooks(company, errand, offer))
    }

    private fun ProtectedAccess.directorHooks(company: Int, current: Errand?, offer: Errand): SimpleQuestHooks {
        val score = scoreFor(company)
        val joined = joined(company)
        val vouch = "Yes! Long live the ${GD_COMPANIES[company - 1]}!"
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has not completed enough tasks to talk to the director:" to { score < DIRECTOR_POINTS },
                    "If the player has completed enough tasks to talk to the director:" to {
                        score >= DIRECTOR_POINTS && !joined
                    },
                    "If the player has joined the company:" to { joined },
                    "If the player has completed zero or few tasks for the director:" to { score < JOIN_POINTS },
                    "If the player has completed enough tasks for the director:" to { score >= JOIN_POINTS },
                    "If the player already has a task:" to { current != null },
                    "If the player doesn't have a task:" to { current == null },
                    "If the player has not joined the company:" to { !joined },
                ),
            options =
                mapOf(
                    "I'd like to officially join your company." to { join(company) },
                    "I'll take it." to { accept(offer) },
                    "No thanks." to { penalise(company) },
                    vouch to {
                        join(company)
                        if (player.gdState == GdStages.HEAD && joined(company)) {
                            player.setQuestState(GIANT_DWARF, GdStages.VOUCHED)
                        }
                    },
                ),
            rewrites = rewrites(company, current ?: offer),
        )
    }

    private fun ProtectedAccess.join(company: Int) {
        if (scoreFor(company) < JOIN_POINTS) return
        player.setGdFlag(GdFlags.JOINED)
    }

    private suspend fun ProtectedAccess.directorTurnIn(npc: Npc, company: Int, errand: Errand) {
        invDel(inv, errand.obj, errand.count)
        errands.remove(player.uid.packed)
        // After joining the errands pay nothing here (the Wiki gives no coin amounts).
        if (company() == company && !player.gdFlag(GdFlags.JOINED)) player.gdScore += DIRECTOR_TASK_POINTS
        var next: String? = null
        val hooks =
            SimpleQuestHooks(
                options = mapOf(MORE to { next = MORE }, SENT to { next = SENT }),
                rewrites = rewrites(company, errand),
            )
        val nodes =
            dialogue.section("Turning in items (2)").prepared(random, exclude = { it is Node.Action && it.tag == "above" })
        runGd(npc, nodes, hooks)
        val follow = next ?: return
        val rest = dialogue.branch("Talking to a company director", follow)
        val offer = offer(company, director = true)
        runGd(npc, rest.prepared(random, rewrites(company, offer)), directorHooks(company, null, offer))
    }

    private companion object {
        const val PURPLE_PEWTER = 1
        const val SOME_POINTS = 20
        const val DIRECTOR_POINTS = 75
        const val JOIN_POINTS = 100
        const val SECRETARY_POINTS = 20
        const val DIRECTOR_TASK_POINTS = 12
        const val PENALTY = 2
        const val HAM_POINTS = 20
        const val HAM_PIECES = 3
        const val TICKS_PER_MINUTE = 100

        const val FEW = "If the player has completed zero or few tasks for the secretary:"
        const val SOME = "If the player has completed some tasks for the secretary:"
        const val GREET_FEW = "greeting: few"
        const val GREET_SOME = "greeting: some"
        const val HAM_COND = "If the player is talking to the Purple Pewter Secretary and wearing H.A.M. robes:"
        const val HELP = "Is there anything I can help you with?"
        const val ANOTHER = "Do you have another task for me?"
        const val TO_DIRECTOR = "I need to speak to the director."
        const val MORE = "Do you have any more tasks for me?"
        const val SENT = "Blasidar the sculptor has sent me."

        const val ORE_LIST = "[copper ore/tin ore/clay/iron ore/silver ore/coal/gold ore/mithril ore]"
        const val BAR_LIST = "[bronze/iron/steel/silver/gold/mithril]"
        val ORE_NAMES = listOf("copper ore", "tin ore", "clay", "iron ore", "silver ore", "coal", "gold ore", "mithril ore")
        val BAR_NAMES = listOf("bronze", "iron", "steel", "silver", "gold", "mithril")
    }
}
