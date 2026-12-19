package org.rsmod.content.quests.betweenarock

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid

/* State shared by BetweenARock (the conversations and items) and RockMine (inside the rock). */

internal val Player.rockState: Int
    get() = questState(BetweenARock.BETWEEN_A_ROCK)

internal fun Player.rockFlag(bit: Int): Boolean = (vars[RockVarps.progress] and bit) != 0

internal fun Player.setRockFlag(bit: Int, on: Boolean = true) {
    val now = vars[RockVarps.progress]
    VarPlayerIntMapSetter.set(this, RockVarps.progress, if (on) now or bit else now and bit.inv())
}

internal fun Player.rockBit(varbit: VarBitType): Int = vars[varbit]

internal fun Player.setRockBit(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(this, varbit, value)
}

internal object RockFlags {
    // Bits 0 and 1 were "page 1 / page 2 found" (older saves still have them); the backpack says it now.
    const val PAGE3 = 1 shl 2
    const val BOOK_READ = 1 shl 3
    const val BASE_TORN = 1 shl 4
    const val ENGINEER_GAVE = 1 shl 5
    const val KHORVAK_GAVE = 1 shl 6
    const val AVATAR_DEAD = 1 shl 7
    const val INSIDE = 1 shl 8
}

/** Dondakan's mine (the inside of the rock), the static map south-west of Keldagrim's map copy. */
internal fun CoordGrid.inRockMine(): Boolean = level == 0 && x in 2296..2431 && z in 4916..4995

/** The Dwarven Mine under Ice Mountain / Falador (the free-to-play mine, not the guild). */
internal fun CoordGrid.inDwarvenMine(): Boolean = level == 0 && x in 2980..3070 && z in 9760..9860

/** The first [Node.Cond] with [text] (depth-first), for sections run piecewise. */
internal fun List<Node>.cond(text: String): List<Node> = findNode { it is Node.Cond && it.text == text }.children

/** The first [Node.Option] labelled [label] (depth-first). */
internal fun List<Node>.option(label: String): List<Node> =
    findNode { it is Node.Option && it.label == label }.children

/** The first [Node.Line] with [text] (depth-first), with the nodes nested under it. */
internal fun List<Node>.line(text: String): Node = findNode { it is Node.Line && it.text == text }

internal fun List<Node>.findNode(predicate: (Node) -> Boolean): Node {
    fun search(nodes: List<Node>): Node? {
        for (node in nodes) {
            if (predicate(node)) return node
            search(node.children)?.let { return it }
        }
        return null
    }
    return checkNotNull(search(this)) { "Between a Rock... dialogue node not found." }
}

/** Texts of the box nodes in [nodes], in order (sections that aren't runnable as a tree). */
internal fun List<Node>.boxTexts(): List<String> = filterIsInstance<Node.Box>().map { it.text }
