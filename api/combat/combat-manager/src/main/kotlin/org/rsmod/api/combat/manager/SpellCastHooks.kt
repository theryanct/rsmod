package org.rsmod.api.combat.manager

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.game.entity.Player

/**
 * Content hooks run after [MagicRuneManager.attemptCast] succeeds (runes paid or unlimited), e.g.
 * Spellbook Swap returning the player to the Lunar book after one spell. Register from a plugin's
 * `startup()`.
 */
public object SpellCastHooks {
    private val hooks = CopyOnWriteArrayList<(Player, MagicSpell, Spellbook) -> Unit>()

    public fun register(hook: (player: Player, spell: MagicSpell, book: Spellbook) -> Unit) {
        hooks += hook
    }

    internal fun afterCast(player: Player, spell: MagicSpell, book: Spellbook) {
        for (hook in hooks) hook(player, spell, book)
    }
}
