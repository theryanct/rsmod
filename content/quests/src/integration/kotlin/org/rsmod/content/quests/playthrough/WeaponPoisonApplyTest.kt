package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.poison.WeaponPoison
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT

/**
 * Applying weapon poison (Wiki "Weapon poison"): a vial on a melee weapon poisons that weapon; on
 * ammo it poisons 5 of the stack. Each use leaves an empty vial.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WeaponPoisonApplyTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, WeaponPoison::class, block = block))

    @Test
    fun GameTestState.`weapon poison on a dagger poisons it`() = run {
        give("weapon_poison")
        give("bronze_dagger")
        useOnHeld("weapon_poison", "bronze_dagger")
        expectCarrying("bronze_dagger_p")
        expectNotCarrying("bronze_dagger")
        expectCarrying("vial_empty")
    }

    @Test
    fun GameTestState.`weapon poison(++) on arrows poisons five of the stack`() = run {
        give("weapon_poison++")
        give("iron_arrow", 12)
        useOnHeld("weapon_poison++", "iron_arrow")
        expectCarrying("iron_arrow_p++", 5)
        expectCarrying("iron_arrow", 7)
        expectNotCarrying("weapon_poison++")
    }
}
