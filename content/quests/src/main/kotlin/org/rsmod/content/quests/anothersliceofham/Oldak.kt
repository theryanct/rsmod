package org.rsmod.content.quests.anothersliceofham

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam.Companion.ANOTHER_SLICE_OF_HAM
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam.Companion.GENERALS
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Oldak, Dorgesh-Kaan's cave goblin professor (Wiki: Oldak, Transcript:Oldak): his talk (the rune
 * lectures boost or drain Magic / Runecraft by up to two levels), Buy-sphere (two law runes and one
 * molten glass, noted or not, per moving-over-distance sphere) and breaking the spheres.
 *
 * Dorgesh-Kaan spheres need Death to the Dorgeshuun; Goblin Village spheres Another Slice of H.A.M.
 * from the stage Oldak's sphere takes you to the Goblin Village (state 5; Wiki: "During Another
 * Slice of H.A.M., he will also make players goblin village spheres"), to buy and to break; the Plain of Mud is Land of the Goblins' (not built: locked).
 * The Wiki gives no tiles for a sphere's "random location": the destinations are authored, picked
 * at random, on free tiles. "How many do you want?" is a count prompt (0 to what the materials
 * make; 0 makes none). The Wilderness level-20 limit is moot: no sphere tile is in the Wilderness and
 * breaking one there isn't refused yet (TODO: refuse above level 20 once a Wilderness-level helper
 * is shared).
 */
class Oldak @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Oldak::class.java, "oldak") }

    /**
     * Buy-sphere with the count prompt in place: after "How many do you want?" in each option's
     * "more than" branch, [COUNT] (the prompt) and [NONE] (0 entered: the conversation ends).
     */
    private val buyNodes: List<Node> by lazy {
        val nodes = dialogue.section("Buy-sphere")
        for (option in nodes.filterIsInstance<Node.Option>()) {
            val more = option.children.filterIsInstance<Node.Cond>().firstOrNull { it.text == MORE } ?: continue
            val ask = more.children.indexOfFirst { it is Node.Line && it.text.endsWith("How many do you want?") }
            if (ask < 0) continue
            val none = Node.Cond(NONE).also { it.children += Node.Action("end") }
            more.children.addAll(ask + 1, listOf(Node.Action(COUNT), none))
        }
        nodes
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, OldakNpcs.oldak) { talk(it) } }
        onNpcOpLabel(npcTypes, OldakNpcs.oldak, "Buy-sphere") { buySphere(it) }
        onOpHeld1(OldakObjs.dorgesh_sphere) { breakSphere(OldakObjs.dorgesh_sphere, DORGESH_KAAN) }
        onOpHeld1(OldakObjs.goblin_village_sphere) { breakSphere(OldakObjs.goblin_village_sphere, GOBLIN_VILLAGE) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        LECTURE_RUNECRAFT to { lecture(stats.runecrafting, boost = true) },
                        LECTURE_MAGIC to { lecture(stats.magic, boost = true) },
                        CONFUSED_RUNECRAFT to { lecture(stats.runecrafting, boost = false) },
                        CONFUSED_MAGIC to { lecture(stats.magic, boost = false) },
                    )
            )
        runQuestSection(npc, dialogue, "Standard dialogue", hooks)
    }

    /** Shows the lecture's box, then the boost or drain (1-2 levels, Wiki "by up to two levels"). */
    private fun ProtectedAccess.lecture(stat: org.rsmod.game.type.stat.StatType, boost: Boolean): Boolean {
        val levels = random.of(1, 2)
        if (boost) statBoost(stat, levels, 0) else statDrain(stat, levels, 0)
        return false
    }

    private fun ProtectedAccess.laws(): Int = invTotal(inv, objs.law_rune)

    private fun ProtectedAccess.glass(): Int = invTotal(inv, OldakObjs.molten_glass) + invTotal(inv, OldakObjs.molten_glass_noted)

    private fun ProtectedAccess.makeable(): Int = minOf(laws() / 2, glass())

    private suspend fun ProtectedAccess.buySphere(npc: Npc) {
        var made: ObjType? = null
        var making = false
        var chosen: Int? = null
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have at two law runes and one molten glass:" to { makeable() == 0 },
                        "If the player has exactly two law runes and one molten glass:" to {
                            makeable() == 1 && laws() == 2 && glass() == 1
                        },
                        MORE to { makeable() >= 1 },
                        NONE to { chosen == 0 },
                    ),
                options =
                    mapOf(
                        "Dorgesh-Kaan." to { made = OldakObjs.dorgesh_sphere },
                        "Goblin Village." to { made = OldakObjs.goblin_village_sphere },
                    ),
                actions = mapOf(COUNT to { chosen = countDialog().coerceIn(0, makeable()) }),
                boxes =
                    mapOf(
                        "Oldak makes you a moving-over-distance sphere." to { making = true; false },
                        "Oldak makes you [X] moving-over-distance spheres." to { making = true; false },
                    ),
                rewrites = { text -> fillCounts(text, chosen) },
                visibility =
                    mapOf(
                        "Dorgesh-Kaan." to { player.isQuestComplete(DTTD) },
                        "Goblin Village." to { player.questState(ANOTHER_SLICE_OF_HAM) >= GENERALS },
                        // TODO(Land of the Goblins): the Plain of Mud sphere once that quest is built.
                        "The Plain of Mud" to { false },
                    ),
            )
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, buyNodes) }
        // After the conversation, so its "[X]" counts read the materials before they're used.
        if (making) make(made, chosen ?: 1)
    }

    /** "[X] law runes and [X] pieces of molten glass" (what you carry), "[X] ... spheres" (made). */
    private fun ProtectedAccess.fillCounts(text: String, chosen: Int?): String {
        if (!text.contains("[X]")) return text
        if (text.contains("law runes")) {
            return text.replaceFirst("[X]", laws().toString()).replaceFirst("[X]", glass().toString())
        }
        return text.replace("[X]", (chosen ?: makeable()).toString())
    }

    private fun ProtectedAccess.make(sphere: ObjType?, wanted: Int) {
        sphere ?: return
        val count = minOf(wanted, makeable())
        if (count <= 0) return
        invDel(inv, objs.law_rune, count * 2)
        var glassLeft = count
        val plain = minOf(glassLeft, invTotal(inv, OldakObjs.molten_glass))
        if (plain > 0) invDel(inv, OldakObjs.molten_glass, plain)
        glassLeft -= plain
        if (glassLeft > 0) invDel(inv, OldakObjs.molten_glass_noted, glassLeft)
        invAdd(inv, sphere, count)
    }

    private fun ProtectedAccess.breakSphere(sphere: ObjType, to: List<CoordGrid>) {
        val unlocked =
            if (sphere == OldakObjs.dorgesh_sphere) {
                player.isQuestComplete(DTTD)
            } else {
                player.questState(ANOTHER_SLICE_OF_HAM) >= GENERALS
            }
        if (!unlocked) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, sphere, 1)
        telejumpNear(to[random.of(0, to.size - 1)])
    }

    private companion object {
        const val MORE = "If the player has more than two law runes and one molten glass:"
        /** Not Wiki text: the inserted prompt's action and its 0-entered check. */
        const val COUNT = "oldak:count"
        const val NONE = "oldak:none entered"

        const val LECTURE_RUNECRAFT =
            "Oldak lectures you on the construction of runes and you find yourself thinking about Runecrafting with greater clarity."
        const val LECTURE_MAGIC =
            "Oldak lectures you on the magical energies stored within runes and you find yourself thinking about Magic with greater clarity."
        const val CONFUSED_RUNECRAFT =
            "Oldak lectures you on the contruction of runes, but you find yourself greatly confused about Runecrafting."
        const val CONFUSED_MAGIC =
            "Oldak lectures you on the magical energies stored within runes, but you find yourself greatly confused about Magic."

        /** Authored (not Wiki): around Oldak's house and the lower level's market. */
        val DORGESH_KAAN = listOf(CoordGrid(2704, 5362, 0), CoordGrid(2720, 5350, 0), CoordGrid(2722, 5345, 0))
        /** Authored (not Wiki): around the Goblin Village's huts (Quest Helper 2955,3501). */
        val GOBLIN_VILLAGE = listOf(CoordGrid(2955, 3501, 0), CoordGrid(2958, 3496, 0), CoordGrid(2951, 3505, 0))
    }
}

internal object OldakNpcs : NpcReferences() {
    /** dorgesh_oldak's child (Talk-to, Buy-sphere). */
    val oldak = find("dorgesh_oldak_there")
}

internal object OldakObjs : ObjReferences() {
    val molten_glass = find("molten_glass")
    val molten_glass_noted = find("cert_molten_glass")
    val dorgesh_sphere = find("dorgesh_teleport_artifact")
    val goblin_village_sphere = find("slice_teleport_artifact")
}
