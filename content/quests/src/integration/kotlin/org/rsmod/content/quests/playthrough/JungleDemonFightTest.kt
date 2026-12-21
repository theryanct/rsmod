package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.hit.queueHit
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
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.flag.CollisionFlag

/** What is special about Monkey Madness I's Jungle Demon (Wiki "Jungle Demon"). His whole fight is in [PersonalQuestBossTest]. */
@Execution(ExecutionMode.SAME_THREAD)
class JungleDemonFightTest {
    private lateinit var scope: GameTestScope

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

    /** He covers nine tiles: all of them free, and at a distance. The arena is the Wiki's, with room all around him. */
    @Test
    fun GameTestState.`the sigil brings them onto the platform, five tiles apart, with room to walk away and to reach him`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val routes = routeFactory
        onPlatform {
            wearSigil()
            server("where they are") { player ->
                val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here: ${FinaleSight.look(player, DEMON)}" }
                assertTrue(player.coords.level == 1 && player.coords.x in PLATFORM_X && player.coords.z in PLATFORM_Z, "player at ${player.coords}")
                val blocked = boss.covered().filter { map[it.x, it.z, it.level] and SOLID != 0 }
                assertEquals(emptyList<CoordGrid>(), blocked, "he is at ${boss.coords}; in something solid")
                assertEquals(5, NpcAttackChoosers.tilesApart(boss, player), "tiles between him at ${boss.coords} and ${player.coords}")
                assertTrue(routes.create(player.avatar, boss.avatar).success, "no way from ${player.coords} to him at ${boss.coords}")
                for (corner in CORNERS) {
                    assertTrue(routes.create(player.avatar, corner).success, "no way from ${player.coords} to $corner")
                    assertTrue(corner.chebyshevDistance(boss.coords) >= 6, "$corner is no distance from ${boss.coords}")
                }
            }
        }
    }

    /** Wiki: only a bridge is safe from him. Round the edge, so that the statue is never between them; nobody tells him again. */
    @Test
    fun GameTestState.`he comes after the player into every corner of the platform, and attacks there`() =
        FinaleHits.recorded { hits ->
            onPlatform {
                wearSigil()
                server("round the platform") {
                    val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }
                    for (corner in ROUND) {
                        val from = boss.coords
                        with(scope) {
                            player.telejump(corner)
                            val before = hits.all.size
                            leftToHimself(boss, ticks = 80) { hits.all.size >= before + 2 && NpcAttackChoosers.tilesApart(boss, player) <= 2 }
                            val told = "at $corner; he went from $from to ${boss.coords}, his order: ${boss.mode}"
                            assertTrue(hits.all.size >= before + 2, "${hits.all.size - before} attacks on the player $told")
                            assertTrue(NpcAttackChoosers.tilesApart(boss, player) <= 2, "he didn't come to the player $told")
                        }
                    }
                }
            }
        }

    /** Wiki: the player can cross a bridge to safety, "he will make his way to the bridge, but won't be able to fit over it". */
    @Test
    fun GameTestState.`the bridges are for the player only`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        for ((bridge, besides) in BRIDGES) {
            assertEquals(0, map[bridge.x, bridge.z, bridge.level] and SOLID, "$bridge is free")
            for (beside in besides) assertTrue(map[beside.x, beside.z, beside.level] and SOLID != 0, "$beside, next to the bridge, is solid")
        }
    }

    @Test
    fun GameTestState.`beaten, the gnomes take the player to ape atoll`() = onPlatform {
        wearSigil()
        killSpawned(DEMON, near = ARRIVES, radius = 16)
        idle(10)
        expectState(MonkeyMadnessI.DEMON_SLAIN)
        expectNear(APE_ATOLL, radius = 3)
    }

    /**
     * rsmod-backlog#1383: a player who is busy as he dies (here: delayed, as by an animation of their own) still gets the
     * gnomes' scene and goes to Ape Atoll; it used to be dropped, leaving them on the platform.
     */
    @Test
    fun GameTestState.`beaten while the player is busy, the gnomes still take them to ape atoll`() = onPlatform {
        wearSigil()
        server("he dies while the player is delayed") { player ->
            val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }
            boss.heroPoints(player, boss.hitpoints)
            player.delay(BUSY_TICKS)
            with(scope) { boss.queueHit(player, 1, HitType.Typeless, boss.hitpoints) }
            var ticks = 0
            while (boss.isSlotAssigned) {
                check(++ticks <= DEATH_TICKS) { "he isn't gone $ticks ticks after the hit (${boss.hitpoints} hitpoints)" }
                check(player.isDelayed) { "the player was no longer busy when he died" }
                scope.advance()
            }
        }
        idle(BUSY_TICKS)
        // The gnomes' talk, closed as a player may close it: that too takes them to Ape Atoll (commitOnClose).
        server("the player closes what the gnomes say") {}
        idle(5)
        expectState(MonkeyMadnessI.DEMON_SLAIN)
        expectNear(APE_ATOLL, radius = 3)
    }

    /** The sigil does nothing any more once he is dead, so nobody may be left there. */
    @Test
    fun GameTestState.`a save on the platform from after the win is taken to ape atoll`() = onPlatform {
        forceState(MonkeyMadnessI.DEMON_SLAIN)
        standAt(ARRIVES, teleport = true)
        expectLoginRelocation(2689..2745, 9157..9213, APE_ATOLL, "the fight is over", level = 1)
        relog()
        expectNear(APE_ATOLL, radius = 0)
    }

    @Test
    fun GameTestState.`who dies there comes back to lumbridge, and the sigil brings them to him again`() = onPlatform {
        wearSigil()
        wounded()
        server("a lethal hit") { it.queueHit(delay = 1, type = HitType.Typeless, damage = 200) }
        idle(15)
        expectNear(LUMBRIDGE, radius = 2)
        expectState(MonkeyMadnessI.SIGIL)
        give("mm_sigil") // The Wiki: from Death's Office.
        wearSigil()
        startsAnew()
    }

    @Test
    fun GameTestState.`who teleports out of the fight meets him unhurt with the sigil`() = onPlatform {
        wearSigil()
        wounded()
        standAt(COURTYARD, teleport = true)
        // Worn in the very tick after the test's jump, the sigil's question was closed by the fight still winding
        // down (trace 50676285424: the talk was cancelled); no teleport of the game is that quick.
        fightOver()
        wearSigil()
        startsAnew()
    }

    /** As a player leaves: a teleport tablet in the middle of the fight, and the sigil as soon as they are out. */
    @Test
    fun GameTestState.`who breaks a teleport tablet in the fight meets him unhurt with the sigil at once`() = onPlatform {
        give(TABLET)
        wearSigil()
        wounded()
        heldOp(TABLET, "Break")
        server("out of the fight") { player ->
            var ticks = 0
            while (player.coords.level != 0 || player.isDelayed) {
                check(++ticks <= TABLET_TICKS) { "still at ${player.coords} (delayed ${player.isDelayed}) $ticks ticks after the tablet" }
                scope.advance()
            }
        }
        wearSigil()
        startsAnew()
    }

    /** The wounded demon has let go of the player, and nothing of his fight is still on its way to them. */
    private fun PlaythroughBuilder.fightOver() = server("his fight with the player has ended") { player ->
        val boss = checkNotNull(hurt) { "no wounded demon" }
        var ticks = 0
        while (boss.interaction != null || player.queueList.strongQueues > 0) {
            check(++ticks <= WIND_DOWN) {
                "his fight hasn't ended $ticks ticks after the player left: his interaction ${boss.interaction}, " +
                    "${player.queueList.strongQueues} strong queue(s) on the player"
            }
            scope.advance()
        }
    }

    /** The demon that was wounded, whose fight [fightOver] waits out. */
    private var hurt: Npc? = null

    private fun PlaythroughBuilder.wounded() = server("he has lost most of his health") {
        val boss = checkNotNull(FinaleSight.npc(DEMON)) { "he isn't here" }
        boss.hitpoints = 40
        hurt = boss
    }

    /** One of him, unhurt, where a fight begins. */
    private fun PlaythroughBuilder.startsAnew() = server("the fight starts anew") { player ->
        assertEquals(1, FinaleSight.count(DEMON), "of him in the world")
        val boss = checkNotNull(FinaleSight.npc(DEMON))
        assertEquals(boss.baseHitpointsLvl, boss.hitpoints, "his health")
        assertEquals(5, NpcAttackChoosers.tilesApart(boss, player), "tiles between him at ${boss.coords} and ${player.coords}")
    }

    /** Logged out in the fight: he is gone, and the way home is open, or the sigil brings him again. */
    @Test
    fun GameTestState.`who logs out there can teleport home, or fight him again`() = onPlatform {
        wearSigil()
        relogHere(restart = false)
        idle(20)
        server("he is gone") { assertEquals(0, FinaleSight.count(DEMON), "of him in the world") }
        wearSigil()
        server("he is there again") { assertEquals(1, FinaleSight.count(DEMON), "of him in the world") }
        relogHere(restart = false)
        idle(20)
        ifButton("magic_spellbook:teleport_home_standard")
        idle(30)
        expectNear(LUMBRIDGE, radius = 2)
    }

    /** Until this change he was fought in a closed cave under the Grand Tree. */
    @Test
    fun GameTestState.`a save in the old arena is taken out of it`() = onPlatform {
        expectLoginRelocation(2413..2420, 9907..9914, COURTYARD, "a save in the closed cave", level = 0)
        for (tile in listOf(CoordGrid(2414, 9908, 0), CoordGrid(2416, 9911, 0), CoordGrid(2419, 9910, 0))) {
            standAt(tile, teleport = true)
            relog()
            expectNear(COURTYARD, radius = 0)
        }
    }

    private fun PlaythroughBuilder.wearSigil() {
        heldOp("mm_sigil", "Wear", options = listOf("Yes"), expectDialogue = true)
    }

    /** At the final battle, with the sigil and the real map of the arena. */
    private fun GameTestState.onPlatform(block: PlaythroughBuilder.() -> Unit) {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(
                MONKEY_MADNESS_I, MonkeyMadnessI::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class,
                PlayerDeathScript::class, homeTeleport(), teleportTablets(),
            ) {
                combat = true
                forceState(MonkeyMadnessI.SIGIL)
                setLevel("hitpoints", 99)
                setVarp("option_nodef", 1)
                give("mm_sigil")
                idle(20)
                timedRun("a logout takes him away") { block() }
            }
        ) {
            scope = this
            CaveMap.load(map, 2688..2751, 9152..9215, level = 1)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun homeTeleport(): KClass<out PluginScript> =
        (Class.forName("org.rsmod.content.skills.magic.teleports.HomeTeleportScript") as Class<out PluginScript>).kotlin

    @Suppress("UNCHECKED_CAST")
    private fun teleportTablets(): KClass<out PluginScript> =
        (Class.forName("org.rsmod.content.skills.magic.teleports.TeletabScript") as Class<out PluginScript>).kotlin

    private fun Npc.covered(): List<CoordGrid> = (0..2).flatMap { dx -> (0..2).map { dz -> coords.translate(dx, dz) } }

    private fun List<Hit>.styles(): Set<HitType> = map { it.type }.toSet()

    private fun List<Hit>.told(): String = map { it.type to it.damage }.toString()

    /**
     * What he does in [ticks] ticks to a player who stands [away] tiles west and south of him all along, so he doesn't
     * come. [ditch]: the tiles between them can be seen across, not walked.
     */
    private fun GameTestState.attacks(away: CoordGrid, prayer: VarBitType? = null, ditch: Boolean = false, ticks: Int = 240): List<Hit> {
        val seen = ArrayList<Hit>()
        FinaleHits.recorded { hits ->
            onBossField(DEMON, SCRIPTS, distance = away.x) { boss ->
                player.telejump(boss.coords.translate(-away.x, -away.z))
                if (ditch) FieldMap.ditch((-1..3).map { boss.coords.translate(-1, it) })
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
        const val SOLID = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        /** Inside its railing; the statue stands in the middle. */
        val PLATFORM_X = 2697..2734
        val PLATFORM_Z = 9168..9205
        val CORNERS = listOf(PLATFORM_X.first, PLATFORM_X.last).flatMap { x -> listOf(PLATFORM_Z.first, PLATFORM_Z.last).map { CoordGrid(x, it, 1) } }

        /** [CORNERS], one after the other along the railing. */
        val ROUND = listOf(0, 1, 3, 2).map { CORNERS[it] }

        /** The gap in the railing on each side, and the tiles next to it. */
        val BRIDGES =
            listOf(CoordGrid(2715, 9167, 1), CoordGrid(2715, 9206, 1)).map { it to listOf(it.translate(-1, 0), it.translate(1, 0)) } +
                listOf(CoordGrid(2696, 9186, 1), CoordGrid(2735, 9187, 1)).map { it to listOf(it.translate(0, -1), it.translate(0, 1)) }
        val ARRIVES = CoordGrid(2715, 9172, 1)
        val APE_ATOLL = CoordGrid(2801, 2706, 0)
        val COURTYARD = CoordGrid(2465, 3484, 0)
        val LUMBRIDGE = CoordGrid(3221, 3218, 0)

        const val TABLET = "poh_tablet_varrockteleport"

        /** A tablet's delay and more; the player is out of the cave by then. */
        const val TABLET_TICKS = 10

        /** From the killing hit until he is gone: the hit, his death animation, his despawn. */
        const val DEATH_TICKS = 50

        /** The player's delay while he dies: longer than [DEATH_TICKS]. */
        const val BUSY_TICKS = 60

        /** Longer than any of his attacks takes to land. */
        const val WIND_DOWN = 20
    }
}
