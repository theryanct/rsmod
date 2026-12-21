package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.obor.OborScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.wildbears.WildBearsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The world bosses of the boss template, each won in a real fight in his own lair ([RealFight]): the player walks in by
 * the lair's own entrance, Attack is clicked, food is eaten from the inventory, a protection prayer is kept on with
 * potions, and nothing is refilled. One fight for each set of gear ([CombatGear]) the Wiki's advice allows, with where that
 * comes from. Each prints WON-FIGHT with the ticks, his attacks, the health lost and the food eaten. A lost fight is a
 * finding in the boss, not something to set aside here.
 *
 * Cook's Assistant only carries the playthrough: none of these bosses belongs to a quest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WorldBossRealFightTest {
    /* Obor (Wiki "Obor", Strategy): melee with 50 Attack, Strength and Defence and 40 Prayer for Protect from Missiles;
     * ranged with 50 Defence, 60 Ranged and 40 Prayer. The low set's 40s are under both, so no low fight. */

    @Test
    fun GameTestState.`obor is beaten in melee with the medium set`() =
        fight(OBOR, FightKit(CombatGear.MEDIUM_MELEE, "Wiki, Obor/Strategy Melee: 50 Attack, Strength, Defence and 40 Prayer; the medium set is 70", food = 16, pray = MISSILES, restores = 4))

    @Test
    fun GameTestState.`obor is beaten from range with the medium set`() =
        fight(OBOR, FightKit(CombatGear.MEDIUM_RANGED, "Wiki, Obor/Strategy Ranged: 50 Defence, 60 Ranged, 40 Prayer; the medium set is 70", food = 16, pray = MISSILES, restores = 4))

    @Test
    fun GameTestState.`obor is beaten in melee with the end game set`() =
        fight(OBOR, FightKit(CombatGear.END_GAME_MELEE, "Wiki, Obor/Strategy Melee: well above its 50s; the end game set is 99", food = 8, pray = MISSILES, restores = 2))

    /* Callisto (Wiki "Callisto/Strategies"): Ranged 75, Prayer 44 and combat 90 at least, 90+ recommended; he is weakest to
     * ranged, and Protect from Melee halves his swipe. Only the end game set reaches that. */

    @Test
    fun GameTestState.`callisto is beaten from range with the end game set`() =
        fight(CALLISTO, FightKit(CombatGear.END_GAME_RANGED, "Wiki, Callisto/Strategies: Ranged 90+, Prayer 74+ recommended; the end game set is 99", food = 20, pray = MELEE, restores = 4, arrows = 300))

    /* Artio (Wiki "Artio"): "a weaker variant of Callisto", "safer and easier", with no levels of her own; so Callisto's
     * advice, one set lower: the medium set, and the end game set. */

    @Test
    fun GameTestState.`artio is beaten from range with the medium set`() =
        fight(ARTIO, FightKit(CombatGear.MEDIUM_RANGED, "Wiki, Artio: a weaker, easier Callisto; the medium set is 70 against Callisto's Ranged 75", food = 20, pray = MELEE, restores = 4, arrows = 300))

    @Test
    fun GameTestState.`artio is beaten from range with the end game set`() =
        fight(ARTIO, FightKit(CombatGear.END_GAME_RANGED, "Wiki, Artio: a weaker, easier Callisto; the end game set is 99", food = 12, pray = MELEE, restores = 2, arrows = 200))

    /**
     * A boss's lair: [npc] spawns there when a player comes in by [entrance] ([op], clicked from [outside]) and the player
     * lands at [inside]. [xs] by [zs]: the map squares of the lair. [climb]: rocks to climb
     * from where the player lands down into the fight, and the tile below them; [above]: the tile above them. [away]: where
     * the player walks to meet him, away from the walls (his orb does 50 to a player it pushes into one: Wiki
     * "Callisto/Strategies").
     */
    private class Lair(
        val npc: String,
        val script: KClass<out PluginScript>,
        val entrance: String,
        val op: String,
        val outside: CoordGrid,
        val inside: CoordGrid,
        val xs: IntRange,
        val zs: IntRange,
        val climb: Pair<String, CoordGrid>? = null,
        val above: CoordGrid? = null,
        val away: CoordGrid? = null,
    )

    private fun GameTestState.fight(lair: Lair, kit: FightKit) {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val scripts =
            listOf(
                lair.script, BossToolkitScript::class, BossSpecEngineScript::class, BossArenaScript::class, Herblore::class,
                FinaleSight::class, FightWorld::class, CaveMap::class,
            )
        FinaleHits.recorded { hits -> play(lair, kit, map, scripts, hits) }
    }

    private fun GameTestState.play(
        lair: Lair,
        kit: FightKit,
        map: CollisionFlagMap,
        scripts: List<KClass<out PluginScript>>,
        hits: FinaleHits,
    ) {
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, *scripts.toTypedArray()) {
                combat = true
                setVarp("option_nodef", 1)
                server("the boss as the Wiki has him, and no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                with(kit) { pack() }
                standAt(lair.outside, teleport = true)
                locOp(lair.entrance, lair.op, near = lair.outside, radius = 4)
                expectNear(lair.inside, radius = 2)
                lair.away?.let { standAt(it) }
                lair.climb?.let { (rocks, down) ->
                    // The rocks are four 1x1 locs (3091-3092, 9805-9806): the top one, from the fence's gap above it, where the
                    // walk from the gate ends (the bottom one is only reached from below, and climbing it takes the player up).
                    locOp(rocks, "Climb", near = checkNotNull(lair.above), radius = 1, from = lair.above)
                    expectNear(down, radius = 1)
                }
                server("${lair.npc} is beaten with $kit") { player ->
                    for (i in 1..SPAWNS_WITHIN) if (FinaleSight.npc(lair.npc) == null) scope.advance()
                    val npc = checkNotNull(FinaleSight.npc(lair.npc)) { "${lair.npc} never came: ${FinaleSight.look(player, lair.npc)}" }
                    assertEquals(npc.baseHitpointsLvl, npc.hitpoints, "his hitpoints before the fight")
                    val fight = RealFight(scope, food = kit.gear.food)
                    try {
                        fight.fight(npc, kit.pray, maxTicks = MAX_TICKS)
                    } finally {
                        // What hit the player, in order: a lost fight's evidence (Typeless: his orb and traps).
                        println("HITS-AT-PLAYER ${lair.npc}: ${hits.all.joinToString(" ") { "${it.type}:${it.damage}" }}")
                    }
                    // He is beaten when his hitpoints reach 0 ([RealFight]); the bears come back 11 ticks later (their spec).
                    println("WON-FIGHT ${lair.npc}: ${fight.result}; $kit")
                }
            }
        ) {
            scope = this
            CaveMap.load(map, lair.xs, lair.zs, lair.inside.level)
        }
    }

    private companion object {
        const val SPAWNS_WITHIN = 20
        const val MAX_TICKS = 3000
        const val MISSILES = "protect_from_missiles"
        const val MELEE = "protect_from_melee"

        /**
         * specs/obor.toml [arena]; the gate of his lair (cache map: hillgiant_boss_entrance_l/_r at 3095,9832-9833). The
         * player lands in the safe zone behind the spiked fence and climbs down the rocks (3091,9805) to fight him (Wiki
         * "Obor"; Obor.kt puts the player on z 9804).
         */
        val OBOR =
            Lair(
                "hillgiant_boss", OborScript::class, "hillgiant_boss_entrance_r", "Open",
                outside = CoordGrid(3096, 9833, 0), inside = CoordGrid(3091, 9813, 0), xs = 3072..3135, zs = 9776..9839,
                climb = "hillgiant_boss_climbingrocks" to CoordGrid(3091, 9804, 0), above = CoordGrid(3091, 9807, 0),
            )

        /** specs/callisto.toml [arena]; the den's entrance (cache map: wild_callisto_entrance01 at 3291,3849). */
        val CALLISTO =
            Lair(
                "callisto", WildBearsScript::class, "wild_callisto_entrance01", "Enter",
                outside = CoordGrid(3293, 3848, 0), inside = CoordGrid(3359, 10336, 0), xs = 3344..3375, zs = 10304..10343,
                away = CoordGrid(3359, 10328, 0),
            )

        /** specs/artio.toml [arena]; Hunter's End's entrance (cache map: wild_callisto_singles_entrance01 at 3115,3676). */
        val ARTIO =
            Lair(
                "callisto_singles", WildBearsScript::class, "wild_callisto_singles_entrance01", "Enter",
                outside = CoordGrid(3116, 3675, 0), inside = CoordGrid(1759, 11549, 0), xs = 1744..1775, zs = 11528..11559,
            )
    }
}
