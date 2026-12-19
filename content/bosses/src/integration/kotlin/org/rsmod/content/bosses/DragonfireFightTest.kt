package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.BrutalDragons
import org.rsmod.api.combat.DragonfireRules
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dragonfire and the brutal dragons' magic in real fights, read from the hits the player is sent. The
 * numbers per protection are DragonfireTableTest's. Dragonfire is the only typeless hit here.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DragonfireFightTest {
    class Deps
    @Inject
    constructor(val ai: AiPlayerInteractions, val varBits: VarBitTypeList, val collision: CollisionFlagMap)

    @Test
    fun GameTestState.`every live dragon that lacked it breathes fire next to the player, of up to 50`() {
        for (name in LIVE) {
            fight(name, gap = 0, attacks = 80) { hits ->
                val fire = hits.of(HitType.Typeless)
                check(fire.isNotEmpty() && fire.max() <= 50) { "$name: dragonfire $fire in ${hits.all.size} attacks" }
                check(hits.of(HitType.Melee).size > fire.size) { "$name: ${fire.size} breaths in ${hits.all.size} attacks" }
                check(hits.of(HitType.Magic).isEmpty()) { "$name: magic next to the player" }
            }
        }
    }

    @Test
    fun GameTestState.`without protection the fire goes over what any protection allows, and never over 50`() =
        fight("lava_dragon", gap = 0, attacks = 400) { hits ->
            val max = hits.of(HitType.Typeless).max()
            check(max in 36..50) { "the hardest breath was $max" }
        }

    @Test
    fun GameTestState.`an anti-dragon shield holds the fire at 5`() =
        fight("kourend_red_dragon", gap = 0, attacks = 200, { wearShield() }) { hits -> hits.expectFireUpTo(5) }

    @Test
    fun GameTestState.`an antifire potion holds the fire at 35`() =
        fight("kourend_steel_dragon", gap = 0, attacks = 200, { potion(it, "antifire_potion") }) { hits ->
            hits.expectFireUpTo(35)
        }

    @Test
    fun GameTestState.`protect from magic holds a chromatic dragon's fire at 10`() =
        fight("wild_cave_green_dragon", gap = 0, attacks = 200, { pray() }) { hits -> hits.expectFireUpTo(10) }

    @Test
    fun GameTestState.`a shield with an antifire potion stops the fire`() =
        fight("kourend_black_dragon", gap = 0, attacks = 200, { wearShield(); potion(it, "antifire_potion") }) { hits ->
            val fire = hits.of(HitType.Typeless)
            check(fire.isNotEmpty() && fire.all { it == 0 }) { "$fire" }
        }

    @Test
    fun GameTestState.`from a distance a brutal dragon only uses magic, up to its max hit, and stays put`() {
        for ((name, maxHit) in BrutalDragons.magicMaxHits) {
            if (name !in LIVE) continue
            fight(name, gap = 5, attacks = 100, after = { dragon, start ->
                check(dragon.coords == start) { "$name walked from $start to ${dragon.coords}" }
            }) { hits ->
                val magic = hits.of(HitType.Magic)
                check(magic.size == hits.all.size) { "$name: ${hits.all.map { it.type to it.damage }}" }
                check(magic.max() in maxHit / 2..maxHit) { "$name: the hardest spell was ${magic.max()} of $maxHit" }
            }
        }
    }

    @Test
    fun GameTestState.`a brutal dragon comes into range by itself, and attacks from there`() {
        for (name in BrutalDragons.magicMaxHits.keys) {
            if (name !in LIVE) continue
            fight(name, gap = 12, attacks = 20, engageOnce = true, after = { dragon, start ->
                val walked = dragon.coords.x - start.x
                check(walked in 1..4) { "$name walked $walked tiles; it starts 2 or 3 out of range" }
            }) { hits ->
                check(hits.of(HitType.Magic).size == hits.all.size) { "$name: ${hits.all.map { it.type to it.damage }}" }
            }
        }
    }

    /** The obstacle goes up and away again instead of the player walking: the dragon's view is the same. */
    @Test
    fun GameTestState.`behind an obstacle a brutal dragon can't hit the player, and goes on when they come out`() {
        for (name in BrutalDragons.magicMaxHits.keys) {
            if (name !in LIVE) continue
            lateinit var hits: Hits
            var tick = 0
            var before = 0
            var behind = 0
            fight(
                name,
                gap = 5,
                attacks = 30,
                engageOnce = true,
                recorder = { hits = it },
                protect = { deps ->
                    when (tick) {
                        40 -> {
                            before = hits.all.size
                            obstacle(deps.collision::add)
                        }
                        80 -> {
                            behind = hits.all.size - before
                            obstacle(deps.collision::remove)
                        }
                    }
                    tick++
                },
                minAttacks = 15,
                after = { dragon, _ -> check(dragon.interaction != null) { "$name lost its target" } },
            ) {
                // One spell may already be on its way when the obstacle goes up.
                check(before >= 8 && behind <= 1) { "$name: $before attacks before the obstacle, $behind behind it" }
                check(hits.all.size - before - behind >= 7) { "$name: ${hits.all.size} attacks, $before before, $behind behind" }
            }
        }
    }

    /** Ids whose reach is 1 tile never get to the new range check or to a chooser: nothing changed for them. */
    @Test
    fun GameTestState.`only the brutal dragons of the table attack from a distance`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val types = npcTypes.values.associateBy { it.internalName }
            val far = DragonfireRules.rows.keys.filter { types.getValue(it).attackRange > 1 }.toSet()
            check(far == BrutalDragons.magicMaxHits.keys) { "$far" }
        }

    @Test
    fun GameTestState.`protect from magic stops a brutal dragon's magic`() =
        fight("kourend_blue_dragon", gap = 5, attacks = 60, { pray() }) { hits ->
            val magic = hits.of(HitType.Magic)
            check(magic.size >= 50 && magic.all { it == 0 }) { "$magic" }
        }

    @Test
    fun GameTestState.`a frost dragon's breath freezes the player`() {
        var frozen = 0
        fight("frost_dragon", gap = 0, attacks = 100, eachTick = { if (player.isFrozen()) frozen++ }) { hits ->
            check(hits.of(HitType.Typeless).isNotEmpty() && frozen > 0) { "frozen for $frozen ticks" }
        }
    }

    @Test
    fun GameTestState.`a shield with an antifire potion stops a frost dragon's freeze`() {
        var frozen = 0
        fight(
            "frost_dragon",
            gap = 0,
            attacks = 100,
            protect = { wearShield(); potion(it, "antifire_potion") },
            eachTick = { if (player.isFrozen()) frozen++ },
        ) { hits ->
            check(hits.of(HitType.Typeless).isNotEmpty() && frozen == 0) { "frozen for $frozen ticks" }
        }
    }

    /**
     * [name] attacks the player, [gap] tiles away, about [attacks] times. [protect] runs before each tick:
     * prayer and potions run out. The player doesn't hit back, and is kept alive. With [engageOnce] the
     * dragon has to hold on to its target by itself.
     */
    private fun GameTestState.fight(
        name: String,
        gap: Int,
        attacks: Int,
        protect: GameTestScope.(Deps) -> Unit = {},
        eachTick: GameTestScope.() -> Unit = {},
        after: (Npc, CoordGrid) -> Unit = { _, _ -> },
        engageOnce: Boolean = false,
        recorder: (Hits) -> Unit = {},
        minAttacks: Int = attacks * 3 / 4,
        verify: (Hits) -> Unit,
    ) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (dx in -24..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setVarp(varps.option_nodef, 1)
            for (stat in listOf(stats.hitpoints, stats.prayer)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            advance(ticks = 10)
            val type = npcTypes.values.first { it.internalName == name }
            val start = player.coords.translate(-type.size - gap, 0)
            val dragon = spawnNpc(start, type)
            dragon.infoProtocol = ObservedNpcInfo
            val hits = Hits(dragon, player)
            recorder(hits)
            val previous = CombatHooks.listener
            CombatHooks.listener = hits
            try {
                repeat(attacks * TICKS_PER_ATTACK) { tick ->
                    if (tick == 0 || !engageOnce && tick % REENGAGE == 0) dragon.opPlayer2(player, deps.ai)
                    protect(deps)
                    advance(ticks = 1)
                    eachTick()
                    player.setCurrentLevel(stats.hitpoints, 99)
                    player.setCurrentLevel(stats.prayer, 99)
                }
            } finally {
                CombatHooks.listener = previous
            }
            check(hits.all.size >= minAttacks) { "$name attacked ${hits.all.size} times of $attacks; it is at ${dragon.coords}" }
            after(dragon, start)
            verify(hits)
        }

    /** A wall right beside the player, between them and the dragon, too long to see or cast around. */
    private fun GameTestScope.obstacle(change: (Int, Int, Int, Int) -> Unit) {
        for (dz in -8..8) {
            change(SPOT.x - 1, SPOT.z + dz, SPOT.level, CollisionFlag.LOC or CollisionFlag.LOC_PROJ_BLOCKER)
        }
    }

    private fun GameTestScope.wearShield() {
        val shield = objTypes.values.first { it.internalName == "antidragonbreathshield" }
        player.worn[SHIELD_SLOT] = InvObj(shield)
    }

    private fun GameTestScope.pray() = VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)

    private fun GameTestScope.potion(deps: Deps, varbit: String) =
        VarPlayerIntMapSetter.set(player, deps.varBits.values.first { it.internalName == varbit }, 10)

    /** Every hit [dragon] sent at [player], misses (0) included. */
    private class Hits(private val dragon: Npc, private val player: Player) : CombatListener {
        val all = ArrayList<Hit>()

        fun of(type: HitType): List<Int> = all.filter { it.type == type }.map { it.damage }

        fun expectFireUpTo(max: Int) {
            val fire = of(HitType.Typeless)
            check(fire.size >= 10 && fire.max() in 1..max) { "dragonfire $fire, not up to $max" }
        }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === player && hit.isFromNpc) all += hit
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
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
        val SPOT = CoordGrid(6400, 6400)
        val SHIELD_SLOT = Wearpos.LeftHand.slot
        const val TICKS_PER_ATTACK = 4
        const val REENGAGE = 20

        val LIVE =
            listOf(
                "brut_green_dragon",
                "kourend_blue_dragon",
                "brutal_blue_dragon_tapoyauik",
                "kourend_red_dragon",
                "kourend_black_dragon",
                "kourend_bronze_dragon",
                "kourend_iron_dragon",
                "kourend_steel_dragon",
                "blue_dragon_tapoyauik_1",
                "blue_dragon_tapoyauik_2",
                "wild_cave_black_dragon",
                "wild_cave_black_dragon2",
                "wild_cave_black_dragon3",
                "wild_cave_green_dragon",
                "wild_cave_green_dragon2",
                "wild_cave_green_dragon3",
                "lava_dragon",
                "frost_dragon",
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
            )
    }
}
