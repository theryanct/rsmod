package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/** What is special about Monkey Madness I's Jungle Demon (Wiki "Jungle Demon"). His whole fight is in [PersonalQuestBossTest]. */
@Execution(ExecutionMode.SAME_THREAD)
class JungleDemonFightTest {
    /** Wiki: he "can hit you even if you're two squares away", and casts up close too. */
    @Test
    fun GameTestState.`his melee reaches two tiles, also diagonally, and not three`() {
        val both = setOf(HitType.Melee, HitType.Magic)
        assertEquals(both, attacks(CoordGrid(1, 0)).styles(), "next to him")
        assertEquals(both, attacks(CoordGrid(2, 0)).styles(), "two tiles away")
        assertEquals(both, attacks(CoordGrid(2, 2)).styles(), "two tiles away, diagonally")
        assertEquals(setOf(HitType.Magic), attacks(CoordGrid(3, 0)).styles(), "three tiles away")
    }

    /** He sees and casts over it, as over water, but doesn't reach across. */
    @Test
    fun GameTestState.`two tiles away his melee needs open ground between them`() {
        val styles = attacks(CoordGrid(2, 0), ditch = true).styles()
        assertEquals(setOf(HitType.Magic), styles, "across a ditch")
    }

    @Test
    fun GameTestState.`each protection prayer stops its own attack, also from two tiles away`() {
        for ((prayer, stopped, other) in
            listOf(
                Triple(varbits.protect_from_melee, HitType.Melee, HitType.Magic),
                Triple(varbits.protect_from_magic, HitType.Magic, HitType.Melee),
            )) {
            val hits = attacks(CoordGrid(2, 0), prayer)
            assertTrue(hits.any { it.type == stopped } && hits.filter { it.type == stopped }.all { it.damage == 0 }, "$stopped, prayed against: ${hits.told()}")
            assertTrue(hits.any { it.type == other && it.damage > 0 }, "$other, not prayed against: ${hits.told()}")
        }
    }

    /** Wiki: the maximum is 32 with both. */
    @Test
    fun GameTestState.`he attacks every 6 ticks for 32 at most`() {
        val hits = attacks(CoordGrid(1, 0), ticks = 600)
        assertTrue(hits.size in 95..101, "attacks in 600 ticks: ${hits.size}")
        for (style in listOf(HitType.Melee, HitType.Magic)) {
            assertTrue(hits.filter { it.type == style }.maxOf { it.damage } in 24..32, "$style: ${hits.told()}")
        }
    }

    /** Wiki: he stays where he is until the player moves, but casts; then he comes. */
    @Test
    fun GameTestState.`he casts from where he stands until the player moves, and then comes`() =
        FinaleHits.recorded { hits ->
            onBossField(DEMON, SCRIPTS, distance = 6) { boss ->
                val at = boss.coords
                val still = fightsPlayer(boss, ticks = 40) { boss.coords != at }
                assertEquals(at, boss.coords, "where he is, the player hasn't moved: $still")
                assertTrue(hits.all.size >= 5 && hits.all.all { it.type == HitType.Magic }, "his attacks: ${hits.all.told()}$still")
                player.telejump(player.coords.translate(-1, 0))
                val comes = fightsPlayer(boss, ticks = 25) { NpcAttackChoosers.tilesApart(boss, player) == 1 }
                assertEquals(1, NpcAttackChoosers.tilesApart(boss, player), "tiles between them once the player has moved: $comes")
            }
        }

    /** Ours: up close he hits or casts half and half, each of the four wave spells as often. */
    @Test
    fun `half his attacks up close are melee, and each wave is as likely`() {
        val spec = BossSpecLoader.load("jungle_demon")
        fun picks(tiles: Int, of: Int) =
            (0 until of)
                .map { rolled ->
                    BossAttackRules.choose(spec.attacks, spec.singleWithoutRoll, close = tiles == 1, tiles = tiles) {
                        assertEquals(of, it, "weights, $tiles tiles away")
                        rolled
                    }!!.name
                }
                .groupingBy { it }
                .eachCount()
        val waves = listOf("wind_wave", "water_wave", "earth_wave", "fire_wave").associateWith { 1 }
        for (tiles in 1..2) assertEquals(waves + ("melee" to 4), picks(tiles, of = 8), "$tiles tiles away")
        for (tiles in listOf(3, 10)) assertEquals(waves, picks(tiles, of = 4), "$tiles tiles away")
    }

    /** He covers nine tiles: all of them free, in sight of the player, and at a distance. */
    @Test
    fun GameTestState.`the sigil puts him on free ground five tiles from the player`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class) {
                combat = true
                forceState(MonkeyMadnessI.SIGIL)
                setLevel("hitpoints", 99)
                setVarp("option_nodef", 1)
                give("mm_sigil")
                idle(20)
                timedRun("a logout takes him away") {
                    heldOp("mm_sigil", "Wear", options = listOf("Yes"), expectDialogue = true)
                    server("where he stands") { player ->
                        val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here: ${FinaleSight.look(player, DEMON)}" }
                        val blocked = boss.covered().filter { map[it.x, it.z, it.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) != 0 }
                        assertEquals(emptyList<CoordGrid>(), blocked, "he is at ${boss.coords}, the player at ${player.coords}; in something solid")
                        assertEquals(5, NpcAttackChoosers.tilesApart(boss, player), "tiles between him at ${boss.coords} and ${player.coords}")
                    }
                }
            }
        ) {
            CaveMap.load(map, 2368..2431, 9856..9919)
        }
    }

    private fun Npc.covered(): List<CoordGrid> = (0..2).flatMap { dx -> (0..2).map { dz -> coords.translate(dx, dz) } }

    private fun List<Hit>.styles(): Set<HitType> = map { it.type }.toSet()

    private fun List<Hit>.told(): String = map { it.type to it.damage }.toString()

    /**
     * What he does in [ticks] ticks to a player who stands [away] tiles west and south of him all along, so he doesn't
     * come. [ditch]: the tiles between them can be seen across, not walked.
     */
    private fun GameTestState.attacks(away: CoordGrid, prayer: VarBitType? = null, ditch: Boolean = false, ticks: Int = 240): List<Hit> {
        val seen = ArrayList<Hit>()
        val state = this
        FinaleHits.recorded { hits ->
            onBossField(DEMON, SCRIPTS, distance = away.x) { boss ->
                player.telejump(boss.coords.translate(-away.x, -away.z))
                if (ditch) for (dz in -1..3) boss.coords.translate(-1, dz).let { state.collision.add(it.x, it.z, it.level, CollisionFlag.BLOCK_WALK) }
                prayer?.let { VarPlayerIntMapSetter.set(player, it, 1) }
                val at = boss.coords
                val log = fightsPlayer(boss, ticks)
                assertEquals(at, boss.coords, "he walked: $log")
                assertTrue(hits.all.size >= 20, "${hits.all.size} attacks: $log")
                seen += hits.all
            }
        }
        return seen
    }

    private companion object {
        const val DEMON = "mm_demon"
        val SCRIPTS = listOf(MonkeyMadnessI::class)
    }
}
