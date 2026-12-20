package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType

/** What is special about Agrith-Naar (Wiki, Shadow of the Storm). His whole fight is in [PersonalQuestBossTest]. */
@Execution(ExecutionMode.SAME_THREAD)
class AgrithNaarFightTest {
    /** On the live server he is in aggressive_npcs.tsv: coming near is enough, nobody has to attack him first. */
    @Test
    fun GameTestState.`he attacks by himself when the player only comes near`() =
        FinaleHits.recorded { hits ->
            withHim(distance = 14) { boss ->
                assertTrue(WikiAggression.load().any { it.first == NAAR }, "not in aggressive_npcs.tsv")
                // Shared by all tests in this JVM: a rule that is there already stays.
                val set = NpcHuntRules.huntMode(boss.type.id, null) == null
                if (set) NpcHuntRules.setHunt(boss.type.id, huntmodes.constant_melee.id, boss.type.huntRange)
                try {
                    leftToHimself(boss, ticks = 20)
                    assertEquals(0, hits.all.size, "attacks on a player 14 tiles away")
                    player.telejump(boss.coords.translate(-3, 0))
                    leftToHimself(boss, ticks = 20) { hits.all.isNotEmpty() }
                    assertTrue(hits.all.isNotEmpty(), "he doesn't attack a player 3 tiles away")
                } finally {
                    if (set) NpcHuntRules.clearHunt(boss.type.id)
                }
            }
        }

    /** Wiki: he "remains in the same position throughout the fight". */
    @Test
    fun GameTestState.`he stays where he is, however far away the player stands`() =
        withHim(distance = 6) { boss ->
            val at = boss.coords
            val seen = fightsPlayer(boss, ticks = 30) { boss.coords != at }
            assertEquals(at, boss.coords, "where he stands: $seen")
        }

    /** Wiki: "uses melee by default, but switches to Fire Blast if you activate Protect from Melee or walk out of range". */
    @Test
    fun GameTestState.`melee close by, and fire blast from afar or against Protect from Melee`() =
        FinaleHits.recorded { hits ->
            fun styles(distance: Int, prayer: VarBitType?): Set<HitType> {
                hits.all.clear()
                withHim(distance) { boss ->
                    prayer?.let { VarPlayerIntMapSetter.set(player, it, 1) }
                    val seen = fightsPlayer(boss, ticks = 60)
                    assertTrue(hits.all.size >= 10, "${hits.all.size} attacks: $seen")
                    assertTrue(hits.all.all { it.damage <= 10 }, "over his max hit: ${hits.all.map { it.damage }}")
                }
                return hits.all.map { it.type }.toSet()
            }
            assertEquals(setOf(HitType.Melee), styles(1, null), "close by")
            assertEquals(setOf(HitType.Magic), styles(1, varbits.protect_from_melee), "close by, Protect from Melee")
            assertEquals(setOf(HitType.Melee), styles(1, varbits.protect_from_magic), "close by, Protect from Magic")
            assertEquals(setOf(HitType.Magic), styles(6, null), "from afar")
            assertEquals(setOf(HitType.Magic), styles(6, varbits.protect_from_melee), "from afar, Protect from Melee")
        }

    /** Wiki: out of melee range with Protect from Magic, "he will cast Telekinetic Grab to teleport you next to him". */
    @Test
    fun GameTestState.`Protect from Magic from afar brings the player next to him`() =
        withHim(distance = 6) { boss ->
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            val at = boss.coords
            val seen = fightsPlayer(boss, ticks = 20) { away(boss) == 1 }
            assertEquals(1, away(boss), "tiles between them: $seen")
            assertEquals(at, boss.coords, "where he stands")
        }

    /** Wiki: poison kills him too "if the requirements to finish him off are met". */
    @Test
    fun GameTestState.`poison only finishes him while Silverlight is in hand`() {
        for ((weapon, left) in listOf("rune_scimitar" to BACK_TO, SILVERLIGHT to DEAD, DYED to DEAD)) {
            withHim { boss ->
                wield(weapon)
                assertEquals(left, left(boss) { boss.queueHit(1, HitType.Typeless, 10, FightWorld.modifier) }, "poison, $weapon in hand")
            }
        }
    }

    /** Wiki: "Silverlight must be equipped when the final blow is dealt, or his health will be restored to 12"; spells count. */
    @Test
    fun GameTestState.`any last blow counts while Silverlight is in hand, and no other`() {
        for (type in listOf(HitType.Melee, HitType.Ranged, HitType.Magic)) {
            for ((weapon, left) in listOf("rune_scimitar" to BACK_TO, SILVERLIGHT to DEAD, DYED to DEAD)) {
                withHim { boss ->
                    wield(weapon)
                    assertEquals(left, left(boss) { boss.queueHit(player, 1, type, 10, FightWorld.modifier) }, "$type, $weapon in hand")
                }
            }
        }
    }

    /** Wiki: "The player must remain in melee distance when finishing him off". */
    @Test
    fun GameTestState.`from afar the last blow doesn't count`() = withHim(distance = 6) { boss ->
        wield(SILVERLIGHT)
        assertEquals(BACK_TO, left(boss) { boss.queueHit(player, 1, HitType.Magic, 10, FightWorld.modifier) }, "a spell from 6 tiles away")
    }

    private fun GameTestState.withHim(distance: Int = 1, block: GameTestScope.(Npc) -> Unit) =
        onBossField(NAAR, ShadowOfTheStorm::class, distance, block)

    private fun GameTestScope.away(boss: Npc): Int =
        (0..2).minOf { dx -> (0..2).minOf { dz -> boss.coords.translate(dx, dz).chebyshevDistance(player.coords) } }

    /** His hitpoints after [blow] for more than the 5 he has; [DEAD] when it kills him. He fights the player. */
    private fun GameTestScope.left(boss: Npc, blow: () -> Unit): Int {
        fightsPlayer(boss, ticks = 2)
        boss.hitpoints = 5
        blow()
        advance(ticks = 3)
        return if (boss.isSlotAssigned) boss.hitpoints else DEAD
    }

    private fun GameTestScope.wield(name: String) {
        player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.types.getValue(PlaythroughNames.obj(name)), 1)
    }

    private companion object {
        const val NAAR = "agrith_naar"
        const val SILVERLIGHT = "silverlight"
        const val DYED = "agrith_silverlight_dyed"
        const val BACK_TO = 12
        const val DEAD = 0
    }
}
