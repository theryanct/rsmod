package org.rsmod.content.generic.poison

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.poison.POISON_HIT_INTERVAL
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos

/**
 * Weapon poison (Wiki "Weapon poison"): a damaging melee hit with a poisoned dagger (1 in 4, the
 * roll seeded) poisons the npc at 4; it then takes a 4 every 30 ticks, five times, before 3s.
 */
class WeaponPoisonTest {
    @Test
    fun GameTestState.`a poisoned dagger poisons the npc, which then takes poison hits`() =
        runGameTest(NpcHitScript::class, WeaponPoison::class) {
            val dagger = objTypes.values.first { it.internalName == "bronze_dagger_p" }
            val type = npcTypes.values.first { it.internalName == "man" }
            val npc = spawnNpc(player.coords.translateX(1), type) { hitpoints = 200 }
            player.worn[Wearpos.RightHand.slot] = InvObj(dagger)
            val seen = ArrayList<String>()
            eventBus.subscribeUnbound(org.rsmod.api.npc.events.NpcHitEvents.AnyImpact::class.java) {
                seen += "player=${hit.isFromPlayer} dmg=${hit.damage} type=${hit.type} " +
                    "right=${hit.righthandType(objTypes)?.internalName} sec=${hit.secondaryType(objTypes)?.internalName}"
            }

            // The 1-in-4 melee roll (other hit rolls may come first: queue several 0s).
            repeat(16) { random.next = 0 }
            val diag = ArrayList<String>()
            diag += "spawn hp=${npc.hitpoints} base=${npc.baseHitpointsLvl} anySubs=${eventBus.unbound[org.rsmod.api.npc.events.NpcHitEvents.AnyImpact::class.java]?.size}"
            eventBus.subscribeKeyed(org.rsmod.api.npc.events.NpcHitEvents.Impact::class.java, type.id.toLong()) {
                diag += "keyed Impact dmg=${hit.damage}"
            }
            npc.queueHit(source = player, delay = 1, type = HitType.Melee, damage = 3, modifier = NpcHitModifier {})
            diag += "queued: ${npc.queueList.size}"
            repeat(4) {
                advance(ticks = 1)
                diag += "tick hp=${npc.hitpoints} queue=${npc.queueList.size} seen=${seen.size}"
            }
            for (t in 0 until 40) {
                advance(ticks = 1)
                if (t % 5 == 0) diag += "t$t hp=${npc.hitpoints} timers=${npc.timerMap.isNotEmpty} seen=${seen.size}"
            }
            error("DIAG ${diag.joinToString(" | ")} | seen=$seen")
            @Suppress("UNREACHABLE_CODE")
            val afterHit = npc.hitpoints

            // Hits land 30 ticks apart; a 5-tick margin after each can't double-count.
            advance(ticks = POISON_HIT_INTERVAL + 5)
            assertEquals(afterHit - 4, npc.hitpoints, "no 4 poison hit after one period; hits seen: $seen")
            advance(ticks = POISON_HIT_INTERVAL * 4)
            assertEquals(afterHit - 20, npc.hitpoints, "melee poison 4 should hit five times")
            advance(ticks = POISON_HIT_INTERVAL)
            assertEquals(afterHit - 23, npc.hitpoints, "after five 4s the poison drops to 3")
        }

    @Test
    fun GameTestState.`an unpoisoned dagger never poisons`() =
        runGameTest(NpcHitScript::class, WeaponPoison::class) {
            val dagger = objTypes.values.first { it.internalName == "bronze_dagger" }
            val type = npcTypes.values.first { it.internalName == "man" }
            val npc = spawnNpc(player.coords.translateX(1), type) { hitpoints = 200 }
            player.worn[Wearpos.RightHand.slot] = InvObj(dagger)
            repeat(16) { random.next = 0 }
            npc.queueHit(source = player, delay = 1, type = HitType.Melee, damage = 3, modifier = NpcHitModifier {})
            advance(ticks = 2)
            val afterHit = npc.hitpoints
            check(afterHit < 200) { "the dagger hit didn't land" }
            advance(ticks = POISON_HIT_INTERVAL * 2 + 5)
            assertEquals(afterHit, npc.hitpoints, "an unpoisoned dagger poisoned the npc")
        }
}
