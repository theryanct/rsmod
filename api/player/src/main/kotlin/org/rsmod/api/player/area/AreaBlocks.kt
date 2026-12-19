package org.rsmod.api.player.area

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.output.mes
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Areas where teleports or prayers don't work (Dream Mentor's dream arena: "You cannot use Prayer.
 * You cannot use emergency teleports"; later boss rooms and minigames). Default allow: with no
 * matching block everything works. Content registers its block at startup; every teleport and
 * prayer entry point asks [teleportBlocked] / [prayerBlocked] first.
 */
public object AreaBlocks {
    /**
     * [owner] names the registrant (a second register by the same owner replaces it, so a test
     * world's startup can run again). [message] is the game's own text for the area, or null
     * where the Wiki records none (the action simply does nothing). [npcHitsStayIn]: the tiles whose
     * npcs' hits never land on a player who has got out of them ([hitLeftBehind]); null: no such rule.
     */
    public class Block(
        public val owner: String,
        public val teleport: Boolean,
        public val prayer: Boolean,
        public val message: String? = null,
        public val npcHitsStayIn: ((CoordGrid) -> Boolean)? = null,
        public val applies: (Player) -> Boolean,
    )

    private val blocks = CopyOnWriteArrayList<Block>()

    public fun register(block: Block) {
        blocks.removeIf { it.owner == block.owner }
        blocks += block
    }

    /** True (after the block's message, if any) when [player] stands where teleports are blocked. */
    public fun teleportBlocked(player: Player): Boolean = blocked(player) { it.teleport }

    /** True (after the block's message, if any) when [player] stands where prayers are blocked. */
    public fun prayerBlocked(player: Player): Boolean = blocked(player) { it.prayer }

    /**
     * True when a hit of [npc]'s stays in the area [target] has left. Hits that come due while a player is
     * delayed wait for the delay to end, so a teleport spell's would otherwise land at its destination.
     */
    public fun hitLeftBehind(npc: Npc, target: Player): Boolean =
        blocks.any { block ->
            val area = block.npcHitsStayIn
            area != null && area(npc.coords) && !area(target.coords)
        }

    private inline fun blocked(player: Player, kind: (Block) -> Boolean): Boolean {
        val block = blocks.firstOrNull { kind(it) && it.applies(player) } ?: return false
        block.message?.let { player.mes(it) }
        return true
    }
}
