package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Deranged archaeologist's lair on the real map with every live script (bosses specs/deranged_archaeologist.toml
 * [arena]). From where the Sticky Swamp mushtree lands (travel/mushtrees MyceliumNetwork) the player walks south through
 * the Tar Swamp. The Wiki: "An axe is required to chop a swamp vine in order to reach him". The thick vine at 3678,3743
 * is chopped with a bronze axe and carries the player across (tar-swamp TarSwamp.CROSSINGS). The decaying trunk's Climb
 * lands inside his lair. The world's own Deranged archaeologist (the boss module's spawns.toml) is beaten in a real fight
 * ([RealFight]: Attack clicked, food eaten, Protect from Missiles kept on, nothing refilled), running from his "Learn to
 * Read!" as the Wiki's Strategies page says ([Dodge]). Then the trunk's Climb
 * leads back out, the same vine, grown back by then, is chopped from the other side, and the player walks to the
 * mushtree and uses it. Every move is a real click or a strict walk: no teleport, no opened wall.
 *
 * Also, from the real map's collision: every tile a player can walk to from his spawn without the trunk is in the
 * spec's arena box, and the outside landing is not one of them (the lair is closed but for the trunk). Prints
 * DERANGED-LAIR: the walkable tiles' box as found.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class DerangedArchaeologistRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - over the vine and the trunk, a real fight with the world's archaeologist, and back to the mushtree`() {
        PlaythroughMode.strict = true
        assertTrue(WorldNpcSpawns.all.any { it.npc == BOSS && it.coords == SPAWN }, "no world spawn of $BOSS at $SPAWN")
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                combat = true
                setVarp("option_nodef", 1)
                server("the boss as the Wiki has him, and no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                with(KIT) { pack() }
                give(AXE)
                standAt(MUSHTREE_LAND, teleport = true)
                // The way in: the thick vine, from its east side (the mushtree's part of the swamp).
                locOp(VINE, "Chop", near = VINE_AT, radius = 0)
                expectNear(WEST_OF_VINE, radius = 0, walkable = true)
                locOp(TRUNK, "Climb", near = TRUNK_AT, radius = 0)
                expectNear(LAIR_LAND, radius = 0, walkable = true)
                worldNpc(BOSS, SPAWN)
                expectNpc(BOSS, near = SPAWN, radius = 0)
                server("the Deranged archaeologist is beaten with $KIT") { _ ->
                    val scope = checkNotNull(world)
                    val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.type.internalName == BOSS }.toList()
                    check(found.size == 1 && found[0].coords == SPAWN) { "want one archaeologist at $SPAWN, found ${found.map { it.coords }}" }
                    val dodge = Dodge(scope, found[0], collision)
                    val fight = RealFight(scope, food = KIT.gear.food, react = dodge::react, eatBelow = EAT_BELOW)
                    val previous = CombatHooks.listener
                    CombatHooks.listener = dodge
                    try {
                        fight.fight(found[0], KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        CombatHooks.listener = previous
                        println("DERANGED-DODGES ${dodge.runs} runs from \"Learn to Read!\"; hits taken by kind ${dodge.taken}")
                    }
                    check(dodge.runs > 0) { "he never used \"Learn to Read!\" in the fight: nothing was dodged" }
                    println("WON-FIGHT $BOSS: ${fight.result}; $KIT")
                }
                // The way out: the trunk, then the vine from its west side (grown back by now: the fight outlasts its
                // 49 ticks), and on foot to the mushtree.
                locOp(TRUNK, "Climb", near = TRUNK_AT, radius = 0)
                expectNear(OUT_LAND, radius = 0, walkable = true)
                locOp(VINE, "Chop", near = VINE_AT, radius = 0)
                expectNear(EAST_OF_VINE, radius = 0, walkable = true)
                // The tree's Use opens the network (MyceliumNetwork); "3. Sticky Swamp", this tree, is the one found.
                locOp(MUSHTREE, "Use", near = MUSHTREE_AT, radius = 0, settle = false)
                pauseButton("fossil_mushtrees:button3", -1)
                idle(TRIP_TICKS)
                expectNear(MUSHTREE_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`the lair is closed but for the trunk, and inside the spec's arena box`() {
        runBotScope { _, _, real ->
            val flags = checkNotNull(real) { "no real collision loaded" }
            val steps = StepValidator(flags)
            val seen = hashSetOf(SPAWN)
            val queue = ArrayDeque(listOf(SPAWN))
            while (queue.isNotEmpty() && seen.size < MAX_TILES) {
                val at = queue.removeFirst()
                for ((dx, dz) in CARDINALS) {
                    val next = at.translate(dx, dz)
                    if (next in seen || !flags.isZoneAllocated(next.x, next.z, next.level)) continue
                    if (!steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                    seen += next
                    queue += next
                }
            }
            val xs = seen.map { it.x }
            val zs = seen.map { it.z }
            println(
                "DERANGED-LAIR ${seen.size} tiles, x ${xs.min()}..${xs.max()}, z ${zs.min()}..${zs.max()}; " +
                    "in it: lair land ${LAIR_LAND in seen}, out land ${OUT_LAND in seen}"
            )
            assertTrue(seen.size < MAX_TILES) { "${seen.size} tiles walkable from his spawn: the lair is open to the swamp" }
            assertTrue(LAIR_LAND in seen) { "the trunk's inside landing $LAIR_LAND isn't walkable from his spawn" }
            assertTrue(OUT_LAND !in seen) { "the trunk's outside landing $OUT_LAND is walkable from his spawn without the trunk" }
            val outside = seen.filter { it.x !in AREA_X || it.z !in AREA_Z }
            assertTrue(outside.isEmpty()) { "${outside.size} walkable tiles outside the arena box $AREA_X x $AREA_Z: ${outside.take(10)}" }
        }
    }

    /**
     * Wiki "Deranged archaeologist/Strategies": "It can be easily dodged by reacting to his overhead text", and "If the
     * player begins moving on the first tick after the text appears, running in a straight line will take the player 8
     * tiles away from the centre book's target by the time the books detonate, which avoids all damage". So on his
     * "Learn to Read!" the player runs (a ctrl-click, by the client's own run toggle) up to [RUN_TILES] along the open
     * straight line with the most room ([runTo]), and stays off him until the two
     * further books have landed too ([AWAY_TICKS]); then RealFight clicks Attack on him again. His numbers are
     * untouched. Prints DERANGED-RUN for each run and DERANGED-HIT for each hit on the player.
     */
    private class Dodge(private val scope: GameTestScope, private val boss: Npc, collision: CollisionFlagMap) :
        CombatListener {
        private val steps = StepValidator(collision)
        private var shoutAt = -1
        private var awayUntil = -1
        var runs = 0
            private set
        val taken = sortedMapOf<String, Int>()

        private fun now(): Int = scope.mapClock.cycle

        fun react(npc: Npc): Boolean {
            if (npc !== boss) return false
            val p = scope.player
            if (shoutAt >= 0) {
                shoutAt = -1
                val to = runTo(p.coords)
                // Ctrl flips the walk to a run for this click (MoveGameClickHandler, ctrlMoveSpeed).
                val key = if (p.varMoveSpeed == MoveSpeed.Run) 0 else 1
                with(scope) { p.moveGameClick(to, key) }
                awayUntil = now() + AWAY_TICKS
                runs++
                println("DERANGED-RUN ${now()}: from ${p.coords} (he at ${boss.coords}) to $to")
                return true
            }
            return now() < awayUntil
        }

        /**
         * The end of the longest open straight line, up to [RUN_TILES], inside his lair box (each step open by the real
         * map's collision): near a wall that is the direction with the most room, not one into it. Of equal lines, the
         * one most directly away from him.
         */
        private fun runTo(from: CoordGrid): CoordGrid {
            val awayX = Integer.signum(from.x - boss.coords.x)
            val awayZ = Integer.signum(from.z - boss.coords.z)
            val dirs = DIRECTIONS.sortedByDescending { (dx, dz) -> dx * awayX + dz * awayZ }
            var best = from
            for ((dx, dz) in dirs) {
                var at = from
                while (at.chebyshevDistance(from) < RUN_TILES) {
                    val next = at.translate(dx, dz)
                    if (next.x !in AREA_X || next.z !in AREA_Z) break
                    if (!steps.canTravel(at.level, at.x, at.z, dx, dz)) break
                    at = next
                }
                // Strictly longer only: the first (most away) of equal lines stays.
                if (at.chebyshevDistance(from) > best.chebyshevDistance(from)) best = at
            }
            check(best != from) { "no open tile to run to from $from (he at ${boss.coords})" }
            return best
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            if (source === boss && name.endsWith(LEARN_TO_READ)) {
                shoutAt = now()
                println("DERANGED-SHOUT ${now()}: player at ${scope.player.coords}, he at ${boss.coords}")
            }
        }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== scope.player) return
            val kind = if (hit.isFromNpc) "${hit.type}" else "other"
            taken.merge(kind, hit.damage, Int::plus)
            println("DERANGED-HIT ${now()}: ${hit.type} ${hit.damage} in $delay at ${scope.player.coords}, he at ${boss.coords}")
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}
    }

    private companion object {
        /** specs/deranged_archaeologist.toml: the special's name (CombatHooks names it "<spec key>:<name>"). */
        const val LEARN_TO_READ = ":learn_to_read"
        /** Strategies: 8 tiles in a straight line by the time the books land. */
        const val RUN_TILES = 8
        /** The first books land 4 ticks after the throw, the two more 4 after that (the spec's land_ticks): and 2 more. */
        const val AWAY_TICKS = 10
        /**
         * Eats below 50 of 70 hitpoints, not below half: beside him he punches up to 25 (Crush, unprayed) and throws up
         * to 25, so a pair of them lands at once; at half health that left as little as 15 (an earlier run).
         */
        const val EAT_BELOW = 50
        val DIRECTIONS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
        const val TRUNK = "fossil_flora_swamp_fallen_trunk"
        const val BOSS = "fossil_crazy_archaeologist"
        const val VINE = "fossil_flora_swamp_tarpit_obstacle_03_active"
        const val MUSHTREE = "fossil_magic_mushtree_trunk3"
        const val AXE = "bronze_axe"
        /** The trunk's one placement (cache: 1x2, rotation 3). */
        val TRUNK_AT = CoordGrid(3682, 3716, 0)
        /** The thick vine (cache: 2x1, rotation 2) and the tiles its chop carries the player between (TarSwamp.CROSSINGS). */
        val VINE_AT = CoordGrid(3678, 3743, 0)
        val EAST_OF_VINE = CoordGrid(3680, 3743, 0)
        val WEST_OF_VINE = CoordGrid(3677, 3743, 0)
        /** travel/mushtrees MyceliumNetwork: the Sticky Swamp tree's placement and where "3. Sticky Swamp" lands. */
        val MUSHTREE_AT = CoordGrid(3677, 3755, 0)
        val MUSHTREE_LAND = CoordGrid(3676, 3755, 0)
        /** specs/deranged_archaeologist.toml [arena]: entry land, exit land (also safe_logout), his spawn, the box. */
        val LAIR_LAND = CoordGrid(3682, 3715, 0)
        val OUT_LAND = CoordGrid(3682, 3717, 0)
        val SPAWN = CoordGrid(3683, 3706, 0)
        val AREA_X = 3670..3696
        val AREA_Z = 3694..3715
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        /** Far more than the arena box holds (27 x 22): reaching it means the lair is open. */
        const val MAX_TILES = 2000
        const val MAX_TICKS = 3000
        /** MyceliumNetwork.TRAVEL_TICKS (6) and a little. */
        const val TRIP_TICKS = 8

        /**
         * Wiki "Deranged archaeologist/Strategies": Protect from Missiles (40 Prayer), a few pieces of food and prayer
         * potions; Magic from afar is the advice, but these fights are fought with Attack, so melee against his Stab
         * and Slash defence of 20. Next to him he punches too (Crush, up to 25): the food is for that and his special.
         */
        val KIT =
            FightKit(
                CombatGear.MEDIUM_MELEE,
                "Wiki, Deranged archaeologist/Strategies: Protect from Missiles, food and prayer potions; melee, his Stab and Slash defence 20",
                food = 16,
                pray = "protect_from_missiles",
                restores = 4,
            )
    }
}
