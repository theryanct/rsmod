package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.game.hit.HitType

/**
 * The Slug Prince's own spec (specs/slug_prince.toml): Wiki "can only be fought with melee; he is immune [to] Ranged
 * and Magic attacks, as they bounce harmlessly off", and "immune to recoil damage". A hit of each kind on him: melee
 * does all its damage, ranged, magic and typeless (recoil, poison) none. This is the spec's rule as the hit code asks it
 * (BossAttackRules.damage); the quest's playthrough kills him by script, so no test lands a real ranged or magic hit.
 */
class SlugPrinceHurtByTest {
    @Test
    fun `only melee hurts the slug prince`() {
        val npc = BossSpecLoader.load("slug_prince").npc
        check(BossAttackRules.damage(npc, HitType.Melee, null, HIT) == HIT) { "melee does ${BossAttackRules.damage(npc, HitType.Melee, null, HIT)}" }
        for (type in listOf(HitType.Ranged, HitType.Magic, HitType.Typeless)) {
            val done = BossAttackRules.damage(npc, type, null, HIT)
            check(done == 0) { "$type does $done of $HIT to him" }
        }
    }

    private companion object {
        const val HIT = 12
    }
}
