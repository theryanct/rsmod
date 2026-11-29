package org.rsmod.content.quests.worldcheck

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.headbar.headbarFill
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.PlaythroughNames
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Regression (2026-11-29, Ryan): the Temple guardian "reached 0 hp and did not die; it took one
 * more hit". The kill path was fine: at 1 hp the headbar showed empty, because the fill floored
 * `1 * 30 / 45` to 0 for its 45 hp on the 30-segment bar. headbarFill now keeps 1 segment while
 * the npc is alive.
 *
 * Scale-out: for a few npc types (the guardian's multinpc base and visible type, a cow, a man, a
 * lesser demon), a single hit of exactly the remaining hp must take it to 0 and queue its death on
 * the tick the hit lands, and the npc must then leave the world, for melee, ranged, magic and
 * typeless hits. Npc poison and recoil damage don't exist yet (no npc poison api; recoil is a
 * TODO in StandardNpcHitProcessor.takeHit), so they have no case here.
 *
 * Also pins the combat anims of npcs Ryan saw mangle (Temple guardian, the Observatory goblin
 * guard) to seqs on their own skeleton; the enricher used to leave them unset, so the human
 * punch / death played on a non-human rig and the bones broke.
 */
class NpcExactKillTest {
    private val types =
        listOf(
            "priestperilguarddog",
            "priestperil_guardian_model",
            "goblin_guard",
            "cow",
            "man",
            "lesser_demon",
        )
    private val hitTypes = listOf(HitType.Melee, HitType.Ranged, HitType.Magic, HitType.Typeless)

    @Test
    fun GameTestState.`an exact remaining-hp hit kills on the tick it lands`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val failures = mutableListOf<String>()
            var x = 0
            for (name in types) {
                val type = npcTypes.types[PlaythroughNames.npc(name)] ?: error("no npc type $name")
                for (hitType in hitTypes) {
                    for (remaining in listOf(1, maxOf(2, type.hitpoints / 2))) {
                        val coords = CoordGrid(0, 50, 50, 10 + (x % 40), 10 + (x / 40) * 3)
                        x++
                        allocZoneCollision(coords)
                        val npc = spawnNpc(coords, type)
                        npc.hitpoints = remaining
                        // A fresh npc's regenClock is 0, so NpcRegenProcessor would heal 1 hp on
                        // the first tick and skew the exact-hp hit (seen in CI: every case 1 hp).
                        npc.regenClock = Int.MAX_VALUE
                        val case = "$name $hitType hit=$remaining (max ${type.hitpoints})"
                        npc.queueHit(player, 1, hitType, remaining)
                        advance(ticks = 1)
                        if (npc.hitpoints != 0) {
                            failures += "$case: hp ${npc.hitpoints} after the hit landed"
                            continue
                        }
                        val gone = { !npc.isSlotAssigned || !npc.isVisible }
                        if (queues.death !in npc.queueList && !gone()) {
                            failures += "$case: hp 0 but no death queued on the hit tick"
                            continue
                        }
                        var ticks = 0
                        while (!gone() && ticks < DEATH_TICKS) {
                            advance(ticks = 1)
                            ticks++
                        }
                        if (!gone()) {
                            failures += "$case: still in the world $DEATH_TICKS ticks after 0 hp"
                        }
                    }
                }
            }
            assertTrue(failures.isEmpty(), failures.joinToString("\n", "exact-hp kills failed:\n"))
        }

    @Test
    fun `headbar is never empty while the npc is alive`() {
        val bad = mutableListOf<String>()
        for (segments in listOf(20, 30, 40, 100, 120)) {
            for (max in 1..1000) {
                for (hp in listOf(1, 2, max / 2, max).filter { it in 1..max }) {
                    val fill = headbarFill(segments, hp, max)
                    if (fill !in 1..segments) {
                        bad += "segments=$segments hp=$hp/$max fill=$fill"
                    }
                }
                if (headbarFill(segments, 0, max) != 0) {
                    bad += "segments=$segments hp=0/$max not empty"
                }
            }
        }
        assertEquals(1, headbarFill(30, 1, 45), "Temple guardian at 1 of 45 hp")
        assertTrue(bad.isEmpty(), bad.take(20).joinToString("\n"))
    }

    @Test
    fun GameTestState.`reported npcs have combat anims on their own rig`() =
        runGameTest {
            for ((name, want) in pinnedAnims) {
                val type = npcTypes.types[PlaythroughNames.npc(name)] ?: error("no npc type $name")
                val attack = type.paramOrNull(params.attack_anim)?.id
                val defend = type.paramOrNull(params.defend_anim)?.id
                val death = type.paramOrNull(params.death_anim)?.id
                assertEquals(want, listOf(attack, defend, death), "$name attack/defend/death")
            }
        }

    private companion object {
        /** attack/defend/death seq ids on each npc's own skeleton (Ryan's live reports). */
        val pinnedAnims =
            mapOf(
                // Temple guardian (dog rig 284): dm_attack, dm_block, dm_death.
                "priestperilguarddog" to listOf(18, 19, 20),
                "priestperil_guardian_model" to listOf(18, 19, 20),
                // Observatory goblin guard (goblin rig 1415, shield+spear stance):
                // slice_surface_goblin_squat_spear_attack_shield, _defend_spear, _death_spear.
                "goblin_guard" to listOf(6199, 6189, 6190),
            )

        const val DEATH_TICKS = 20
    }
}
