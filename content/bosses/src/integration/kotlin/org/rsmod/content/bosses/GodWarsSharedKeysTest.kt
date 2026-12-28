package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The two keys the God Wars generals share, each opt-in: a special's hits at `everyone_in_arena` (General Graardor's slam,
 * Kree'arra's tornadoes, Wiki: "hitting all players in the room") and `[arena] guards`, the bodyguards that reset with
 * him. Each on General Graardor's own draft spec, in an empty field: what it does, what happens without it, and what is
 * refused. That no other boss changes is the EVERY_SPEC_TESTS classes'.
 *
 * Wiki "General Graardor": melee crush up to 60 and a ranged slam up to 35, "a third of the time", at all players in the
 * room, 15 to 35; both at his speed of 6 (3.6 seconds).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GodWarsSharedKeysTest {
    class Deps @Inject constructor(val attacks: BossSpecAttacks, val arena: BossArenaScript, val collision: CollisionFlagMap)

    @Test
    fun `the slam is a third of his attacks at his own speed`() {
        val spec = graardor(everyone = true)
        val weights = spec.attacks.groupBy { it.style }.mapValues { (_, a) -> a.sumOf { it.weight } }
        check(weights == mapOf("melee_crush" to 2, "ranged" to 1)) { "weights: $weights" }
        check(spec.attacks.all { it.speed == 6 }) { "speeds: ${spec.attacks.map { it.speed }}" }
        check(spec.attacks.single { it.style == "ranged" }.special == SLAM) { "the ranged attack is not the slam" }
    }

    /**
     * Three players in his room and one outside it, [THROWS] slams. Each player in the room is rolled on their own: a
     * miss is 0, a hit 15 to 35, and the two without prayer don't get the same numbers. Protect from Missiles takes all
     * of it, as it takes a plain ranged attack's. The player outside gets nothing.
     */
    @Test
    fun GameTestState.`the slam rolls each player in his room on their own, 15 to 35, and can miss`() =
        runInjectedGameTest(Deps::class, Module, *ROLLS) { deps ->
            val boss = field()
            val spec = graardor(everyone = true)
            val second = inRoom(SPOT.translate(2, 0))
            val prayed = inRoom(SPOT.translate(0, 2))
            VarPlayerIntMapSetter.set(prayed, varbits.protect_from_missiles, 1)
            val outside = inRoom(OUTSIDE)
            val heard = slams(deps, boss, spec, listOf(player, second, prayed, outside))
            check(heard.of(outside).isEmpty()) { "the player outside was hit: ${heard.of(outside)}" }
            for (p in listOf(player, second, prayed)) check(heard.of(p).size == THROWS) { "${p.coords}: ${heard.of(p).size} hits of $THROWS" }
            for (p in listOf(player, second)) {
                val hits = heard.of(p)
                check(hits.all { it == 0 || it in 15..35 }) { "${p.coords}: outside 15-35: ${hits.filter { it != 0 && it !in 15..35 }}" }
                val landed = hits.filter { it > 0 }
                check(landed.size in 1 until THROWS) { "${p.coords}: ${THROWS - landed.size} misses of $THROWS" }
                check(landed.min() <= 20 && landed.max() >= 30) { "${p.coords}: landed only ${landed.min()}-${landed.max()}" }
            }
            check(heard.of(player) != heard.of(second)) { "two players got the same rolls: one roll for the room" }
            check(heard.lowest(prayed) == 99) { "through Protect from Missiles: down to ${heard.lowest(prayed)}" }
        }

    @Test
    fun GameTestState.`without everyone_in_arena only his target is hit`() =
        runInjectedGameTest(Deps::class, Module, *ROLLS) { deps ->
            val boss = field()
            val second = inRoom(SPOT.translate(2, 0))
            val heard = slams(deps, boss, graardor(everyone = false), listOf(player, second), throws = 10)
            check(heard.of(player).size == 10 && heard.of(second).isEmpty()) { "target ${heard.of(player).size}, the other ${heard.of(second).size}" }
        }

    @Test
    fun `everyone_in_arena that could never work is refused`() {
        val good = graardorText(everyone = true)
        check(problems(good).isEmpty()) { "Graardor: ${problems(good)}" }
        val noBox = good.substringBefore("\n[arena]\n")
        val bad =
            listOf(
                "everyone_in_arena needs an [arena] area (not a quest_boss)" to noBox,
                "everyone_in_arena is true, or left out" to good.replace("everyone_in_arena = true", "everyone_in_arena = false"),
                "special slam: everyone_in_arena can't go with heal_by_damage" to good + "\n[[specials.effects]]\neffect = \"heal_by_damage\"\n",
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /**
     * His room emptied (the reset): a hurt sergeant still up is healed and back on its spawn tile with him. Without
     * `guards` the sergeant keeps its hitpoints and tile: only he resets.
     */
    @Test
    fun GameTestState.`a reset heals his guards and puts them back, and without the key leaves them`() =
        runInjectedGameTest(Deps::class, Module) { deps ->
            val boss = field()
            val sergeant = spawnNpc(SERGEANT_SPOT, npcTypes.values.first { it.internalName == SERGEANTS.first() })
            val base = sergeant.baseHitpointsLvl
            // A new npc's first tick restores a point of each stat below its base (NpcRegenProcessor): past it, at full.
            advance(ticks = 1)
            // Telejumps and the reset act at once: no tick between them and the checks (none to regenerate or wander).
            fun hurtAndMove() {
                boss.hitpoints = 100
                sergeant.hitpoints = base / 2
                sergeant.telejump(deps.collision, SERGEANT_SPOT.translate(3, 0))
            }
            hurtAndMove()
            deps.arena.resetArena(graardor(everyone = true))
            check(boss.hitpoints == boss.baseHitpointsLvl) { "without guards he still resets: ${boss.hitpoints}" }
            check(sergeant.hitpoints == base / 2 && sergeant.coords == SERGEANT_SPOT.translate(3, 0)) {
                "without the key the sergeant reset: ${sergeant.hitpoints} at ${sergeant.coords}"
            }
            hurtAndMove()
            deps.arena.resetArena(graardor(everyone = true, guards = true))
            check(sergeant.hitpoints == base && sergeant.coords == SERGEANT_SPOT) { "the sergeant: ${sergeant.hitpoints} at ${sergeant.coords}" }
            check(boss.hitpoints == boss.baseHitpointsLvl) { "he: ${boss.hitpoints}" }
        }

    @Test
    fun `guards that could never work are refused`() {
        val good = graardorText(everyone = true, guards = true)
        BossSpecLoader.parseText(GRAARDOR, good)
        val list = "guards = ${SERGEANTS.joinToString(", ", "[", "]") { "\"$it\"" }}"
        val bad =
            listOf(
                "arena.guards is a list of npc names" to good.replace(list, "guards = []"),
                "arena.guards names an npc twice" to good.replace(list, "guards = [\"${SERGEANTS[0]}\", \"${SERGEANTS[0]}\"]"),
                "arena.guards names the boss himself" to good.replace(list, "guards = [\"godwars_bandos_avatar\"]"),
                "arena.guards needs the arena's area" to good.replace(AREA, ""),
                "arena.guards: an on_entry boss's arena spawns only him" to good.replace("spawn_mode = \"world\"", "spawn_mode = \"on_entry\""),
            )
        for ((expected, text) in bad) {
            val error = assertThrows<BossSpecException> { BossSpecLoader.parseText(GRAARDOR, text) }
            check(expected in error.message.orEmpty()) { "$expected: ${error.message}" }
        }
    }

    /** An empty field with him in it, the player in his room at [SPOT] (hitpoints and Defence 99). */
    private fun GameTestScope.field(): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        ready(player, SPOT)
        advance(ticks = 2)
        val boss = spawnNpc(BOSS_SPOT, npcTypes.values.first { it.internalName == "godwars_bandos_avatar" })
        advance(ticks = 1)
        return boss
    }

    private fun GameTestScope.inRoom(at: CoordGrid): Player = registerPlayer(at).also { ready(it, at) }

    private fun GameTestScope.ready(p: Player, at: CoordGrid) {
        p.placeAt(at)
        p.setBaseLevel(stats.hitpoints, 99)
        p.setCurrentLevel(stats.hitpoints, 99)
        // About one slam in sixteen misses against Defence 99 and no armour (his Ranged 350, +100).
        p.setBaseLevel(stats.defence, 99)
        p.setCurrentLevel(stats.defence, 99)
    }

    /** [throws] slams at the player, each landing (2 ticks) before the next, hitpoints filled before each. */
    private fun GameTestScope.slams(deps: Deps, boss: Npc, spec: BossSpec, players: List<Player>, throws: Int = THROWS): Heard {
        val attack = spec.attacks.single { it.special == SLAM }
        val special = spec.specials.single { it.name == SLAM }
        val heard = Heard()
        val previous = CombatHooks.listener
        CombatHooks.listener = heard
        try {
            repeat(throws) {
                for (p in players) p.setCurrentLevel(stats.hitpoints, 99)
                deps.attacks.runHits(spec, boss, player, attack, special)
                advance(ticks = 3)
                for (p in players) heard.lows[p] = minOf(heard.lowest(p), p.hitpoints)
            }
        } finally {
            CombatHooks.listener = previous
        }
        return heard
    }

    private fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText(GRAARDOR, text)).joinToString("; ")

    /** Every npc hit queued at a player, by player, and each player's lowest hitpoints seen. */
    private class Heard : CombatListener {
        val hits = HashMap<Player, MutableList<Int>>()
        val lows = HashMap<Player, Int>()

        fun of(p: Player): List<Int> = hits[p].orEmpty()

        fun lowest(p: Player): Int = lows[p] ?: 99

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target is Player && hit.isFromNpc) hits.getOrPut(target) { ArrayList() } += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private object Module : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** The slam's hits roll accuracy against the player's defence, which reads the weapon styles these two fill. */
        val ROLLS: Array<KClass<out PluginScript>> =
            arrayOf(PlayerHitScript::class, WeaponAttackStylesScript::class, WeaponAttackTypesScript::class)

        const val GRAARDOR = "general_graardor"
        const val SLAM = "slam"
        const val THROWS = 200
        val SPOT = CoordGrid(6400, 6400)
        val BOSS_SPOT = CoordGrid(6394, 6400)
        val SERGEANT_SPOT = CoordGrid(6404, 6406)
        val OUTSIDE = CoordGrid(6400, 6418)

        /** His three sergeants (npc 2216-2218): Strongstack, Steelwill, Grimspike. */
        val SERGEANTS = listOf("godwars_sergeant_goblin1", "godwars_sergeant_goblin2", "godwars_sergeant_goblin3")

        /** His room: a box round the field's middle, [OUTSIDE] beyond its north side. */
        const val AREA = "area = [[6385, 6385], [6415, 6415], 0]\n"

        /**
         * His draft spec (not loaded) with the Wiki's weights and speed, the slam (`min_hit` 15, the hit's own accuracy,
         * so it can miss as a plain ranged attack does) and his room; [everyone] and [guards] add the two keys.
         */
        fun graardorText(everyone: Boolean, guards: Boolean = false): String {
            val draft =
                checkNotNull(BossSpecLoader::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/$GRAARDOR.toml")) { "no $GRAARDOR.toml" }
                    .use { it.reader().readText() }
                    .replace("\r\n", "\n")
            val melee = "max_hit = 60\nrange = 1\nspeed = 6\n"
            val ranged = "max_hit = 35\nrange = 10\nspeed = 0\n"
            check(melee in draft && ranged in draft) { "the draft's attacks changed: read the test again" }
            val everyoneKey = if (everyone) "everyone_in_arena = true, " else ""
            val slam =
                "\n[[specials]]\nname = \"$SLAM\"\ntrigger = { passive = true }\nimmediate = true\n\n[[specials.effects]]\neffect = \"hits\"\n" +
                    "params = { ${everyoneKey}hits = [{ style = \"ranged\", min_hit = 15, max_hit = 35, delay = 2, accuracy = true }] }\n"
            val guardLine = if (guards) "guards = ${SERGEANTS.joinToString(", ", "[", "]") { "\"$it\"" }}\n" else ""
            val arena = "\n[arena]\n${AREA}spawn = [${BOSS_SPOT.x}, ${BOSS_SPOT.z}, 0]\nspawn_mode = \"world\"\n$guardLine"
            return draft
                .replace(melee, "${melee}weight = 2\n")
                .replace(ranged, "max_hit = 35\nrange = 10\nspeed = 6\nweight = 1\nspecial = \"$SLAM\"\n") + slam + arena
        }

        fun graardor(everyone: Boolean, guards: Boolean = false): BossSpec = BossSpecLoader.parseText(GRAARDOR, graardorText(everyone, guards))
    }
}
