package org.rsmod.content.quests.giantdwarf

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.varbit.VarBitType

/**
 * The Giant Dwarf (OSRS Wiki). Cache quest varbit `giantdwarf_quest` (end state 50, the dbrow);
 * only the docks boatman's multi reads it (0 vs started), so the stages are ours:
 * - 5 the boatman's ride crashed into King Alvis' statue; Commander Veldaban asks for help.
 * - 10 agreed: see Blasidar the sculptor. 20 he wants boots, clothes and a battleaxe fit for a
 *   king, for Riki his model: Vermundi's clothes (Hugi's book on costumes, coal and logs in her
 *   spinning machine, lit with 16 Firemaking, 200 coins), Dromund's boots (Saro sold them; the
 *   left one stolen with 14 Thieving, the right one Telekinetic Grabbed past his cat, 33 Magic),
 *   King Alvis' axe (Santiri; 3 cut sapphires with 12 Crafting; Thurgo sharpens it for an iron bar
 *   and, the first time, a redberry pie; Hugi and Reldo point the way without The Knight's Sword).
 * - 30 all three given to Riki. 40 Blasidar needs a head: the Consortium hasn't chosen a director.
 *   Join a company: secretary ore errands to 75 points, director bar errands to 100, then join and
 *   vouch for the director (45). 50 Veldaban takes you to the Consortium meeting (or hands you the
 *   minutes): 2 QP, 2,500 Mining, Smithing and Crafting, 1,500 Magic, Thieving and Firemaking XP,
 *   and the statue gets the chosen director's head.
 *
 * Simplified: no instanced cutscenes (the crash and the meeting play as dialogue, then a move);
 * Dromund's line of sight is a 1-in-3 roll on the left boot and isn't checked for the grab (nor is
 * standing outside his window); the library ladder doesn't check the 30 kg weight; Vermundi's,
 * Saro's and Santiri's "in stock" options don't open their shops (use Trade); an errand is kept
 * in memory (lost on logout, like the Wiki's own relog fix) and its time limit is checked when you
 * next talk to the company; only one company's score is kept (taking a task from another company
 * starts over); errands after joining pay nothing (the Wiki gives no amounts); the pre-2022
 * gender-locked company lines are left out.
 */
internal object GdStages {
    const val ARRIVED = 5
    const val STARTED = 10
    const val SCULPTOR = 20
    const val ITEMS_GIVEN = 30
    const val HEAD = 40
    const val VOUCHED = 45
    const val COMPLETE = 50
}

internal object GdFlags {
    const val VERMUNDI_TOLD = 1 shl 0
    const val HUGI_TOLD = 1 shl 1
    const val MACHINE_LOADED = 1 shl 2
    const val MACHINE_LIT = 1 shl 3
    const val SARO_TOLD = 1 shl 4
    const val DROMUND_TOLD = 1 shl 5
    const val SANTIRI_GAVE = 1 shl 6
    const val THURGO_ASKED = 1 shl 7
    const val THURGO_FIXED = 1 shl 8
    const val HAM_BONUS = 1 shl 9
    const val JOINED = 1 shl 10
    const val CLOTHES_BOUGHT = 1 shl 11

    const val SCORE_SHIFT = 16
    const val SCORE_MASK = 0xFF
}

/** Riki's `giantdwarf_model_state` bits. */
internal object GdModel {
    const val BOOTS = 1
    const val CLOTHES = 2
    const val AXE = 4
    const val ALL = BOOTS or CLOTHES or AXE
}

internal val GIANT_DWARF =
    QuestDef(
        name = "The Giant Dwarf",
        varbit = { GdVarBits.quest },
        complete = GdStages.COMPLETE,
        questPoints = 2,
        rewards =
            listOf(
                "2,500 Mining XP",
                "2,500 Smithing XP",
                "2,500 Crafting XP",
                "1,500 Magic XP",
                "1,500 Thieving XP",
                "1,500 Firemaking XP",
            ),
        scrollObj = { GdObjs.axe_new },
        listRow = "quest_giantdwarf",
    )

internal val Player.gdState: Int
    get() = questState(GIANT_DWARF)

internal fun Player.gdFlag(bit: Int): Boolean = (vars[GdVarps.progress] and bit) != 0

internal fun Player.setGdFlag(bit: Int, on: Boolean = true) {
    val now = vars[GdVarps.progress]
    VarPlayerIntMapSetter.set(this, GdVarps.progress, if (on) now or bit else now and bit.inv())
}

internal fun Player.gdBit(varbit: VarBitType): Int = vars[varbit]

internal fun Player.setGdBit(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(this, varbit, value)
}

internal var Player.gdScore: Int
    get() = (vars[GdVarps.progress] ushr GdFlags.SCORE_SHIFT) and GdFlags.SCORE_MASK
    set(value) {
        val clamped = value.coerceIn(0, GdFlags.SCORE_MASK)
        val rest = vars[GdVarps.progress] and (GdFlags.SCORE_MASK shl GdFlags.SCORE_SHIFT).inv()
        VarPlayerIntMapSetter.set(this, GdVarps.progress, rest or (clamped shl GdFlags.SCORE_SHIFT))
    }

/** Company names in company order (index + 1 = the varbit value). */
internal val GD_COMPANIES =
    listOf("Purple Pewter", "Yellow Fortune", "Blue Opal", "Green Gemstone", "White Chisel", "Silver Cog", "Brown Engine")

/** Chatheads for transcript speakers other than the npc being talked to. */
internal val GD_SPEAKERS: Map<String, NpcType> by lazy {
    val out = HashMap<String, NpcType>()
    out["Dwarven Boatman"] = GdNpcs.boatman_prequest
    out["Both"] = GdNpcs.boatman_prequest
    out["Black Guard Berserker"] = GdNpcs.berserker
    out["Commander Veldaban"] = GdNpcs.veldaban
    out["Blasidar the sculptor"] = GdNpcs.blasidar
    out["Riki the sculptor's model"] = GdNpcs.riki
    out["Dromund"] = GdNpcs.dromund
    out["Cat"] = GdNpcs.dromunds_cat
    out["Red Axe Director"] = GdNpcs.red_axe_director
    for ((index, name) in GD_COMPANIES.withIndex()) out["$name Director"] = GdNpcs.directors[index]
    out
}

/* Transcript transforms. */

private fun Node.emptyCopy(label: (String) -> String): Node =
    when (this) {
        is Node.Line -> Node.Line(speaker, text)
        is Node.Select -> Node.Select(title)
        is Node.Option -> Node.Option(label(this.label))
        is Node.Cond -> Node.Cond(text)
        is Node.Box -> Node.Box(text)
        is Node.Action -> Node.Action(tag)
    }

/**
 * A copy of [nodes] for running:
 * - each run of Wiki "Dialogue N" options (one random line among several) becomes one of them,
 *   picked at random (its "continue" actions dropped);
 * - "initial" / "other" actions (back to the npc's first menu) become "above";
 * - option labels go through [label] (company placeholders);
 * - [exclude] removes matching nodes (with their children).
 */
internal fun List<Node>.prepared(
    random: GameRandom,
    label: (String) -> String = { it },
    exclude: (Node) -> Boolean = { false },
): List<Node> {
    val out = ArrayList<Node>()
    var index = 0
    while (index < size) {
        val node = this[index]
        if (node is Node.Option && node.label.startsWith(RANDOM_LINE)) {
            val group = drop(index).takeWhile { it is Node.Option && it.label.startsWith(RANDOM_LINE) }
            index += group.size
            val pick = group[random.of(0, group.size - 1)]
            out += pick.children.filterNot { it is Node.Action && it.tag.startsWith("continue") }.prepared(random, label, exclude)
            continue
        }
        index++
        if (exclude(node)) continue
        val copy =
            if (node is Node.Action && (node.tag == "initial" || node.tag == "other")) {
                Node.Action("above")
            } else {
                node.emptyCopy(label)
            }
        copy.children += node.children.prepared(random, label, exclude)
        out += copy
    }
    return out
}

private const val RANDOM_LINE = "Dialogue "

/** These nodes from the line reading [fromText] (inclusive) to [untilText] (exclusive). */
internal fun List<Node>.between(fromText: String?, untilText: String? = null): List<Node> {
    val start = if (fromText == null) 0 else indexOfFirst { it is Node.Line && it.text == fromText }
    val end = if (untilText == null) size else indexOfFirst { it is Node.Line && it.text == untilText }
    check(start >= 0 && end >= start) { "Giant Dwarf dialogue: no lines $fromText..$untilText" }
    return subList(start, end)
}

/** Depth-first: the first node matching [predicate] in [nodes]. */
internal fun List<Node>.findNode(predicate: (Node) -> Boolean): Node {
    fun search(nodes: List<Node>): Node? {
        for (node in nodes) {
            if (predicate(node)) return node
            search(node.children)?.let { return it }
        }
        return null
    }
    return search(this) ?: error("Giant Dwarf dialogue: node not found")
}

/** Runs transcript [nodes] with [npc] (or no npc: every speaker then needs a [GD_SPEAKERS] entry). */
internal suspend fun ProtectedAccess.runGd(
    npc: Npc?,
    nodes: List<Node>,
    hooks: QuestDialogueHooks = SimpleQuestHooks(),
) {
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, GD_SPEAKERS).run(this, nodes) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, GD_SPEAKERS).run(this, nodes) }
    }
}

/** Left and right boot held: they become the exquisite boots (Wiki: automatically). */
internal fun ProtectedAccess.pairBoots(): Boolean {
    if (invTotal(inv, GdObjs.left_boot) == 0 || invTotal(inv, GdObjs.right_boot) == 0) return false
    invDel(inv, GdObjs.right_boot)
    invReplace(inv, GdObjs.left_boot, 1, GdObjs.boots)
    player.setGdBit(GdVarBits.gotpair, 1)
    return true
}

