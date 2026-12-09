package org.rsmod.api.player.area

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.output.mes
import org.rsmod.game.entity.Player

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
     * where the Wiki records none (the action simply does nothing).
     */
    public class Block(
        public val owner: String,
        public val teleport: Boolean,
        public val prayer: Boolean,
        public val message: String? = null,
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

    private inline fun blocked(player: Player, kind: (Block) -> Boolean): Boolean {
        val block = blocks.firstOrNull { kind(it) && it.applies(player) } ?: return false
        block.message?.let { player.mes(it) }
        return true
    }
}
