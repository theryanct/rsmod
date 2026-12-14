package org.rsmod.content.areas.misc.tarswamp

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.types.AttackType
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onOpNpc3
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hoop Snakes (OSRS Wiki "Hoop Snake", "Hoop snake (item)"):
 * - Stun needs the player unarmed or on a crush attack style, else "You need to use a blunt attack
 *   to stun the snake."; it can fail with "The movement of the snake causes you to miss."; a stun
 *   lasts about 10 ticks as the Stunned Hoop Snake (npc 7803).
 * - Pick-up (on the stunned snake) gives the hoop snake item. "The snake will respawn if the player
 *   has not picked it up when the stun wears off."
 *
 * Unsourced, tagged: the stun fail chance (Authored: 1 in [STUN_FAIL_ONE_IN]; the Wiki says only
 * that it can fail and crush bonus doesn't seem to matter); an unpicked snake's "respawn" is read as
 * the transmog ending where it lies, so it is a plain Hoop Snake again (Authored reading: the Wiki
 * gives no place or delay); a picked-up snake comes back after the infobox respawn time, 17 ticks
 * (Authored reuse); the full-inventory line is the engine's usual one.
 */
class HoopSnakes
@Inject
constructor(
    private val attackTypes: AttackTypes,
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc3(TarSwampNpcs.hoop_snake) { stun(it.npc) }
        onOpNpc3(TarSwampNpcs.hoop_snake_stunned) { pickUp(it.npc) }
    }

    private fun ProtectedAccess.stun(npc: Npc) {
        if (attackTypes.get(player) != AttackType.Crush) {
            mes("You need to use a blunt attack to stun the snake.")
            return
        }
        if (random.of(STUN_FAIL_ONE_IN) == 0) {
            mes("The movement of the snake causes you to miss.")
            return
        }
        npc.transmog(npcTypes[TarSwampNpcs.hoop_snake_stunned], STUN_TICKS)
    }

    private fun ProtectedAccess.pickUp(npc: Npc) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, TarSwampObjs.hoop_snake)
        npc.resetTransmog()
        npcRepo.despawn(npc, RESPAWN_TICKS)
    }

    companion object {
        /** Wiki "Hoop Snake": "stunned ... for about 10 ticks". */
        const val STUN_TICKS = 10
        /** Authored (not Wiki): the stun fail chance. */
        const val STUN_FAIL_ONE_IN = 4
        /** Wiki "Hoop Snake" infobox respawn (Authored reuse for a picked-up snake). */
        const val RESPAWN_TICKS = 17
    }
}
