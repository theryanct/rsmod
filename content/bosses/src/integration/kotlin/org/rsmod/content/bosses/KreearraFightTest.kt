@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Kree'arra (specs/kreearra.toml) in his chamber's coordinates on an empty test map, with the real combat scripts and
 * the boss engine. Wiki "Kree'arra/Strategies":
 * - "Both of these attacks hit all players in the room, and can knock the player back a tile unless they are standing
 *   in the corners of the chamber": each tornado reaches every player in the chamber (x 2824-2842, z 5296-5308) and
 *   none outside it, and pushes each a tile straight away from him; a wall, a corner, the door or a blocked tile stops
 *   the push, and two players may end on one tile.
 * - "Kree's magic attack rolls its MAGIC accuracy against your RANGED defence" (Mod Ash).
 * - "Should Kree'arra not be targeted, he will go up to his target and swipe his talons at them": while a player
 *   attacks him he throws only ranged and magic; with nobody attacking he swipes.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KreearraFightTest {
    class Deps
    @Inject
    constructor(
        val index: AreaIndex,
        val npcRepo: NpcRepository,
        val attacks: BossSpecAttacks,
        val collision: CollisionFlagMap,
        val objRepo: ObjRepository,
    )

    /**
     * Wiki "Kree'arra": "he and his bodyguards cannot be attacked with Melee, except when using Halberds or Salamanders"
     * (FlyingMelee, his `flying` row in npc_attributes.tsv): a player with a whip attacking him for [WHIP_TICKS] ticks
     * never takes a hitpoint off him.
     */
    @Test
    fun GameTestState.`a whip never hurts him, only a halberd reaches him in melee`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = true)
            player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "abyssal_whip" })
            for (tick in 0 until WHIP_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (tick % 4 == 0) player.opNpc2(boss)
                advance(ticks = 1)
                check(boss.hitpoints == boss.baseHitpointsLvl) { "tick $tick: a whip took him to ${boss.hitpoints}" }
            }
        }

    /**
     * Three players with halberds (the only melee that reaches him, Wiki) kill him three times: his always-drop each time
     * (Wiki "Kree'arra" drops: Big bones, "Always"), and he is back on his pin after his respawn (infobox 150).
     */
    @Test
    fun GameTestState.`three players kill him three times, and each time he drops big bones and comes back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = true)
            val others = listOf(EAST_OPEN, NORTH_OPEN).map { at -> registerPlayer(at).also { ready(it, at) } }
            val fighters = listOf(player) + others
            for (p in fighters) p.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_halberd" })
            advance(ticks = CLOCK_WARMUP)
            repeat(KILLS) { kill ->
                println("KREEARRA-" + with(GodWarsKills) { killOnce(deps.objRepo, boss, fighters, kill + 1, SPAWN, ROOM_X, ROOM_Z, "big_bones", RESPAWN) })
            }
        }

    /**
     * Each tornado once, from the same start: everyone in the chamber is hit, the player outside the door is not, and
     * each is pushed as [PUSHES] says. The walls of the empty map are open ground: only the chamber's edge stops them.
     */
    @Test
    fun GameTestState.`each tornado hits everyone in his chamber and pushes each a tile, never out of it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = false)
            // His wall on that tile for this case only (the map is shared by every world in the JVM, rsmod-backlog#1637).
            val added = (deps.collision[BLOCKED.x, BLOCKED.z, BLOCKED.level] and CollisionFlag.BLOCK_WALK) == 0
            if (added) deps.collision.add(BLOCKED.x, BLOCKED.z, BLOCKED.level, CollisionFlag.BLOCK_WALK)
            try {
                val inside = PUSHES.keys.toList()
                val fighters = listOf(player) + (inside.drop(1) + OUTSIDE).map { registerPlayer(it) }
                val spec = BossSpecLoader.load(KEY)
                for (name in listOf("ranged", "magic")) {
                    for ((p, at) in fighters.zip(inside + OUTSIDE)) ready(p, at)
                    val attack = spec.attacks.single { it.name == name }
                    val heard = Heard()
                    listening(heard) {
                        // The whole special, as his fight runs it: the hits and the knockback.
                        deps.attacks.runImmediate(spec, boss, player, attack)
                        advance(ticks = 3)
                    }
                    val outside = fighters.last()
                    check(heard.of(outside).isEmpty() && outside.coords == OUTSIDE) {
                        "$name: outside the door ${heard.of(outside)} at ${outside.coords}"
                    }
                    for ((p, from) in fighters.zip(inside)) {
                        check(heard.of(p) == listOf(attack.style.toHitType())) { "$name: $from was hit ${heard.of(p)}" }
                        check(p.coords == PUSHES.getValue(from)) { "$name: $from went to ${p.coords}, not ${PUSHES.getValue(from)}" }
                        check(p.coords.x in ROOM_X && p.coords.z in ROOM_Z && p.coords.level == SPAWN.level) {
                            "$name: $from was pushed out of the chamber to ${p.coords}"
                        }
                    }
                    val shared = fighters.count { it.coords == WEST_WALL }
                    check(shared == 2) { "$name: $shared players on the west wall's tile, not 2" }
                }
            } finally {
                if (added) deps.collision.remove(BLOCKED.x, BLOCKED.z, BLOCKED.level, CollisionFlag.BLOCK_WALK)
            }
        }

    /**
     * His magic tornado's real hit, rolled [ROLLS] times in robes (magic defence, no ranged defence) and in rune plate
     * (ranged defence, magic -6): against ranged defence the robes let more through. The same hit without
     * `against_ranged_defence` does the opposite, so this goes red without the key.
     */
    @Test
    fun GameTestState.`his magic rolls against ranged defence`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = false)
            ready(player, SOUTH_OPEN)
            val spec = BossSpecLoader.load(KEY)
            val attack = spec.attacks.single { it.name == "magic" }
            val effect = spec.specials.single { it.name == attack.special }.effects.single { it.effect == "hits" }
            val hit = BossAttackRules.hits(attack, effect.params).single()
            check(hit.againstRangedDefence) { "the spec's magic hit doesn't roll against ranged defence: $hit" }
            val plain = hit.copy(againstRangedDefence = false)
            fun landed(body: String, legs: String, h: BossAttackRules.Hit): Int {
                player.worn[Wearpos.Torso.slot] = InvObj(objTypes.values.first { it.internalName == body })
                player.worn[Wearpos.Legs.slot] = InvObj(objTypes.values.first { it.internalName == legs })
                return (1..ROLLS).count { deps.attacks.rollsIn(boss, player, h) }
            }
            val robes = landed("barrows_ahrim_body", "barrows_ahrim_legs", hit)
            val plate = landed("rune_platebody", "rune_platelegs", hit)
            check(robes - plate >= ROLLS / 20) { "of $ROLLS against ranged defence: $robes landed in robes, $plate in rune plate" }
            val plainRobes = landed("barrows_ahrim_body", "barrows_ahrim_legs", plain)
            val plainPlate = landed("rune_platebody", "rune_platelegs", plain)
            check(plainPlate - plainRobes >= ROLLS / 20) {
                "of $ROLLS as plain magic: $plainRobes landed in robes, $plainPlate in rune plate (the control)"
            }
        }

    /**
     * Three players in the chamber, one with a halberd (the only melee that reaches him, Wiki). While she attacks
     * him (one click: his throws push her a tile but don't end her attack) every hit he throws is ranged or magic, at
     * all three. She stops, and nobody fights back (auto-retaliate off):
     * he goes up to his target and swipes (melee) and throws no more tornadoes. She attacks again: tornadoes again. His
     * target is whoever he holds (his own aggression may have picked another of the three), so it isn't named.
     */
    @Test
    fun GameTestState.`he swipes only while nobody attacks him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = true)
            val others = listOf(EAST_OPEN, NORTH_OPEN).map { registerPlayer(it) }
            ready(player, SOUTH_OPEN)
            for ((p, at) in others.zip(listOf(EAST_OPEN, NORTH_OPEN))) ready(p, at)
            val everyone = listOf(player) + others
            player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_halberd" })
            for (p in everyone) p.setVarp(varps.option_nodef, 1)
            swipesOnlyUntargeted(boss, everyone)
        }


    /**
     * The same as [he swipes only while nobody attacks him], after a kill: three players with halberds kill him, he
     * respawns on his pin (infobox 150), and then the same three phases run on the respawned boss in the same world.
     * After the whip and kill cases, the swipe case once saw no attack at all (focused 52392387943), and in r5 it was
     * green when it ran first (52386206269). This case tells a live respawn fault (a player meets it after every kill)
     * from something an earlier test world leaves behind.
     */
    @Test
    fun GameTestState.`after a kill and his respawn he still swipes while nobody attacks him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = chamber(deps, world = true)
            val others = listOf(EAST_OPEN, NORTH_OPEN).map { at -> registerPlayer(at).also { ready(it, at) } }
            val everyone = listOf(player) + others
            for (p in everyone) p.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_halberd" })
            advance(ticks = CLOCK_WARMUP)
            println("KREEARRA-respawn " + with(GodWarsKills) { killOnce(deps.objRepo, boss, everyone, 1, SPAWN, ROOM_X, ROOM_Z, "big_bones", RESPAWN) })
            // As the swipe case: back on their tiles, only she has a halberd, nobody fights back.
            for ((p, at) in everyone.zip(listOf(SOUTH_OPEN, EAST_OPEN, NORTH_OPEN))) {
                p.clearInteraction()
                ready(p, at)
                if (p !== player) p.worn[Wearpos.RightHand.slot] = null
            }
            for (p in everyone) p.setVarp(varps.option_nodef, 1)
            advance(ticks = 1)
            swipesOnlyUntargeted(boss, everyone)
        }

    /**
     * The three keys he brings (SCHEMA.md), each refused where it would do nothing, on his own spec text: his clean spec
     * has no problem, and each change below gets its own refusal.
     */
    @Test
    fun `the room-wide knockback, ranged magic and when_targeted are refused where they could never work`() {
        val good = kreeText()
        check(problems(good).isEmpty()) { "his own spec: ${problems(good)}" }
        val knockback = "params = { everyone_in_arena = true, tiles = 1 }"
        val rangedMagic = "accuracy = true, against_ranged_defence = true"
        val bad =
            listOf(
                "when_targeted needs an [arena] area (not a quest_boss)" to
                    good.substring(0, good.indexOf("\n[arena]\n")) + good.substring(good.indexOf("\n[drops]\n")),
                "no attack while he is not targeted" to good.replace("when_targeted = false", "when_targeted = true"),
                "no attack while he is targeted" to good.replace("when_targeted = true", "when_targeted = false"),
                "special tornado: everyone_in_arena is true, or left out" to
                    good.replaceFirst(knockback, "params = { everyone_in_arena = false, tiles = 1 }"),
                "special tornado: a knockback with everyone_in_arena needs immediate = true" to
                    good.replaceFirst("immediate = true", "immediate = false"),
                "a hit's against_ranged_defence is true or false" to good.replace(rangedMagic, "accuracy = true, against_ranged_defence = 1"),
                "against_ranged_defence is for a magic hit with accuracy" to good.replace(rangedMagic, "accuracy = false, against_ranged_defence = true"),
            )
        for ((expected, text) in bad) {
            check(text != good) { "$expected: the change didn't apply (his spec changed: read the test again)" }
            check(expected in problems(text)) { "$expected: ${problems(text)}" }
        }
    }

    /** His spec's problems, or the loader's refusal. */
    private fun problems(text: String): String =
        try {
            BossAttackRules.problems(BossSpecLoader.parseText(KEY, text)).joinToString("; ")
        } catch (e: BossSpecException) {
            e.message.orEmpty()
        }

    private fun kreeText(): String =
        checkNotNull(BossSpecLoader::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/$KEY.toml")) { "no $KEY.toml" }
            .use { it.reader().readText() }
            .replace("\r\n", "\n")

    /** Her attack (tornadoes only), her stop (only his swipe), her attack again (tornadoes only), as the swipe case. */
    private fun GameTestScope.swipesOnlyUntargeted(boss: Npc, everyone: List<Player>) {
        val heard = Heard()
        listening(heard) {
            // Targeted: she attacks him the whole time, from one click: his throws push her but never end it.
            player.opNpc2(boss)
            fight(boss, everyone, PHASE_TICKS) { tick ->
                check(attacking(boss)) { "tick $tick: she no longer attacks him (${player.interaction}), at ${player.coords}" }
            }
            val targeted = heard.all()
            check(targeted.isNotEmpty()) { "he threw nothing while she attacked him" }
            check(HitType.Melee !in targeted) { "he swiped while she attacked him: $targeted" }
            for (p in everyone) check(heard.of(p).isNotEmpty()) { "${p.coords} was never hit while she attacked" }
            // Untargeted: she stops. Tornadoes already thrown still land in the next [LANDING] ticks.
            player.clearInteraction()
            fight(boss, everyone, LANDING) {}
            heard.clear()
            fight(boss, everyone, PHASE_TICKS) {}
            val untargeted = heard.all()
            check(HitType.Melee in untargeted) { "no swipe with nobody attacking: $untargeted; he is at ${boss.coords}" }
            check(untargeted.all { it == HitType.Melee }) { "a tornado with nobody attacking: $untargeted" }
            // Targeted again.
            player.opNpc2(boss)
            fight(boss, everyone, LANDING) {}
            heard.clear()
            fight(boss, everyone, PHASE_TICKS) { tick ->
                check(attacking(boss)) { "tick $tick: she no longer attacks him (${player.interaction}), at ${player.coords}" }
            }
            val again = heard.all()
            check(again.isNotEmpty() && HitType.Melee !in again) { "attacked again: $again" }
        }
    }

    /** The player's interaction is still her attack on [boss] (nothing clicked it again). */
    private fun GameTestScope.attacking(boss: Npc): Boolean = (player.interaction as? InteractionNpc)?.target === boss

    /** [ticks] ticks of [each], everyone kept at full hitpoints (food), and he too (no kill in the test). */
    private fun GameTestScope.fight(boss: Npc, everyone: List<Player>, ticks: Int, each: (Int) -> Unit) {
        for (tick in 0 until ticks) {
            for (p in everyone) p.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            boss.hitpoints = boss.baseHitpointsLvl
            advance(ticks = 1)
            // After the tick: a click made before the first one is only taken in by it (focused 52382779477, tick 0).
            each(tick)
        }
    }

    private inline fun listening(heard: Heard, block: () -> Unit) {
        val previous = CombatHooks.listener
        CombatHooks.listener = heard
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
    }

    /**
     * His chamber's ground, multi-combat as on the live map, and him on his Wiki pin: [world], a world spawn the boss
     * engine fights with (as he is live); else a plain npc for the tests that run his hits by hand (no fight of his own).
     */
    private fun GameTestScope.chamber(deps: Deps, world: Boolean): Npc {
        for (dx in -16..24 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // The collision map is one per JVM (GameTestScope binds the state's, with the whole map decoded at boot), and no
        // case removes its boss or players: an earlier world's 5 by 5 boss and players stayed on his floor, so in the next
        // world he threw but couldn't walk up to swipe (rsmod-backlog#1637: the swipe case run second was red in every
        // order). Only the npc and player block bits go; the map's own walls stay.
        for (x in (SPAWN.x - 16 and 7.inv()) until (SPAWN.x + 32 and 7.inv())) {
            for (z in (SPAWN.z - 16 and 7.inv()) until (SPAWN.z + 24 and 7.inv())) {
                deps.collision.remove(x, z, SPAWN.level, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
            }
        }
        val zones = HashSet<ZoneKey>()
        for (x in ROOM_X) for (z in ROOM_Z) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        ready(player, SOUTH_OPEN)
        // Past the fresh clock's 8 ticks in which a player counts as in combat (as the other boss fight tests wait).
        advance(ticks = CLOCK_WARMUP)
        val type = npcTypes.values.first { it.internalName == KREE }
        val boss = if (world) Npc(type, SPAWN).also { deps.npcRepo.add(it, Int.MAX_VALUE) } else spawnNpc(SPAWN, type)
        advance(ticks = 1)
        return boss
    }

    private fun GameTestScope.ready(p: Player, at: CoordGrid) {
        p.placeAt(at)
        p.setBossDifficulty(BossDifficulty.Normal)
        p.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.magic, stats.ranged)) {
            p.setBaseLevel(stat, PLAYER_HP)
            p.setCurrentLevel(stat, PLAYER_HP)
        }
    }

    private fun String.toHitType(): HitType =
        when {
            this == "ranged" -> HitType.Ranged
            this == "magic" -> HitType.Magic
            else -> HitType.Melee
        }

    /** Every npc hit queued at a player: its type, by player. */
    private class Heard : CombatListener {
        private val hits = LinkedHashMap<Player, MutableList<HitType>>()

        fun of(p: Player): List<HitType> = hits[p].orEmpty()

        fun all(): List<HitType> = hits.values.flatten()

        fun clear() = hits.clear()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target is Player && hit.isFromNpc) hits.getOrPut(target) { ArrayList() } += hit.type
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val KEY = "kreearra"
        const val KREE = "godwars_armadyl_avatar"
        const val PLAYER_HP = 99
        const val ROLLS = 4000
        const val CLOCK_WARMUP = 10
        /** Ticks per phase: many of his 3-tick attacks, and his walk up to her (well within). */
        const val PHASE_TICKS = 40
        const val KILLS = 3
        /** Many of a whip's 4-tick attacks. */
        const val WHIP_TICKS = 40
        /** Wiki infobox "respawn = 150", from his death's end (spec respawn_ticks). */
        const val RESPAWN = 150
        /** His tornadoes land 2 ticks after the throw (spec delay, authored): past them before the next phase counts. */
        const val LANDING = 4

        /** His Wiki pin, his south-west tile (spec arena.spawn); he is 5 by 5: x 2832-2836, z 5302-5306. */
        val SPAWN = CoordGrid(2832, 5302, 2)
        val ROOM_X = 2824..2842
        val ROOM_Z = 5296..5308
        val WEST_WALL = CoordGrid(2824, 5304, 2)
        /** A tile the test blocks, right behind the player at 2829,5300 (south-west of him). */
        val BLOCKED = CoordGrid(2828, 5299, 2)
        /** Outside his door (GodWarsDungeon.Chamber.Armadyl): not in the chamber. */
        val OUTSIDE = CoordGrid(2839, 5294, 2)
        val SOUTH_OPEN = CoordGrid(2834, 5299, 2)
        val EAST_OPEN = CoordGrid(2839, 5304, 2)
        val NORTH_OPEN = CoordGrid(2834, 5307, 2)

        /** Where each player in the chamber starts, and where a tornado leaves them. */
        val PUSHES: Map<CoordGrid, CoordGrid> =
            linkedMapOf(
                // The west wall: the edge stops the push.
                WEST_WALL to WEST_WALL,
                // A tile in from the west wall: pushed onto the wall's tile, where a player already stands.
                CoordGrid(2825, 5304, 2) to WEST_WALL,
                // The east, north and south walls (the south one at his door's inside tile: never through the door).
                CoordGrid(2842, 5304, 2) to CoordGrid(2842, 5304, 2),
                CoordGrid(2834, 5308, 2) to CoordGrid(2834, 5308, 2),
                CoordGrid(2839, 5296, 2) to CoordGrid(2839, 5296, 2),
                // The south-west corner: Strategies "unless they are standing in the corners of the chamber".
                CoordGrid(2824, 5296, 2) to CoordGrid(2824, 5296, 2),
                // Open ground north-east of him: a diagonal tile away.
                CoordGrid(2839, 5307, 2) to CoordGrid(2840, 5308, 2),
                // Open ground south of him: a tile south.
                SOUTH_OPEN to SOUTH_OPEN.translate(0, -1),
                // South-west of him with the tile behind blocked: no push.
                CoordGrid(2829, 5300, 2) to CoordGrid(2829, 5300, 2),
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
            )
    }
}
