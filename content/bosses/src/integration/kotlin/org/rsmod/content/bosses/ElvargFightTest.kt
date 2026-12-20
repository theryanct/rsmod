package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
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

/**
 * Elvarg's attacks in real fights on an empty field, read from the hits she sends (OSRS Wiki "Elvarg"). Her fire is the only
 * typeless hit here. The highest hit for each protection is DragonfireTableTest's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ElvargFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val varBits: VarBitTypeList)

    /** "Unlike other chromatic dragons, Elvarg has a ranged dragonfire attack." */
    @Test
    fun GameTestState.`from a distance she breathes fire, and nothing else`() =
        fight(ELVARG, gap = 6, attacks = 100) { hits, elvarg, start ->
            val fire = hits.of(HitType.Typeless)
            check(fire.size >= 90 && fire.size == hits.all.size) { "${fire.size} breaths of ${hits.all.size} attacks" }
            check(fire.max() in 56..70) { "the hardest breath was ${fire.max()}" }
            check(elvarg.coords == start) { "she walked from $start to ${elvarg.coords}" }
        }

    /** Her one attack path: the general rule for dragons must not breathe beside her own choice. */
    @Test
    fun GameTestState.`next to the player she bites or breathes, one of them every four ticks`() =
        fight(ELVARG, gap = 0, attacks = 300) { hits, _, _ ->
            val fire = hits.of(HitType.Typeless)
            val bites = hits.of(HitType.Melee)
            check(fire.size + bites.size == hits.all.size) { "${hits.all.map { it.type }.toSet()}" }
            check(fire.size in 70..130) { "${fire.size} breaths of ${hits.all.size} attacks: one in three expected" }
            check(bites.max() in 5..8) { "the hardest bite was ${bites.max()}" }
            val early = hits.ticks.zipWithNext { a, b -> b - a }.filter { it < 4 }
            check(early.isEmpty()) { "attacks with less than 4 ticks between them: $early" }
        }

    /** "Every dragonfire attack will deduct 10% of the Player's remaining Prayer points, rounded down." */
    @Test
    fun GameTestState.`each breath takes a tenth of the prayer that is left, and a bite takes none`() {
        for (npc in listOf(ELVARG, NIGHTMARE_ZONE)) {
            for ((before, after) in listOf(99 to 90, 57 to 52, 19 to 18, 9 to 9)) drain(npc, before, after)
        }
    }

    /** "The super antifire potion by itself is enough to prevent all damage .. except for Prayer points". */
    @Test
    fun GameTestState.`a super antifire stops the damage, and not the drain`() = drain(ELVARG, 57, 52, superAntifire = true)

    @Test
    fun GameTestState.`a shield with an antifire lets up to 7 through, also from a distance`() =
        fight(ELVARG, gap = 6, attacks = 150, protect = { wearShield(); potion(it, "antifire_potion") }) { hits, _, _ ->
            val fire = hits.of(HitType.Typeless)
            check(fire.size >= 130 && fire.max() == 7) { "$fire" }
        }

    @Test
    fun GameTestState.`she comes within reach by herself, and breathes from there`() =
        fight(ELVARG, gap = 13, attacks = 20, minAttacks = 15) { hits, elvarg, start ->
            check(elvarg.coords.x - start.x in 1..5) { "she walked from $start to ${elvarg.coords}" }
            check(hits.all.all { it.type == HitType.Typeless }) { "${hits.all.map { it.type }.toSet()}" }
        }

    /** Nobody orders her to: the hunt does. */
    @Test
    fun GameTestState.`she attacks on sight`() =
        fight(ELVARG, gap = 6, attacks = 20, minAttacks = 15, ordered = false) { hits, _, _ ->
            check(hits.all.all { it.type == HitType.Typeless }) { "${hits.all.map { it.type }.toSet()}" }
        }

    /**
     * The Nightmare Zone's copies keep the general rule: fire only next to the player. They go after nobody further than 8 tiles
     * from their spawn.
     */
    @Test
    fun GameTestState.`the nightmare zone's elvarg walks up before she breathes`() =
        fight(NIGHTMARE_ZONE, gap = 3, attacks = 100, minAttacks = 70) { hits, elvarg, start ->
            check(elvarg.coords.x > start.x) { "she attacked from $start" }
            check(hits.of(HitType.Typeless).isNotEmpty() && hits.of(HitType.Melee).isNotEmpty()) { "${hits.all.map { it.type }}" }
        }

    private fun GameTestState.drain(npc: String, before: Int, after: Int, superAntifire: Boolean = false) {
        val seen = ArrayList<String>()
        var breaths = 0
        fight(
            npc,
            gap = 0,
            attacks = 40,
            protect = { if (superAntifire) potion(it, "super_antifire_potion") },
            eachTick = { hits ->
                val left = player.stat(stats.prayer)
                val now = hits.now.map { it.type }
                val expected = if (HitType.Typeless in now) after else before
                if (left != expected) seen += "$now: $before to $left"
                breaths += now.count { it == HitType.Typeless }
            },
            prayer = before,
        ) { hits, _, _ ->
            check(breaths >= 4) { "$npc breathed $breaths times" }
            check(seen.isEmpty()) { "$npc, expected $after after a breath and $before after a bite: $seen" }
            if (superAntifire) check(hits.of(HitType.Typeless).all { it == 0 }) { "${hits.of(HitType.Typeless)}" }
        }
    }

    /**
     * [name] attacks the player, with [gap] tiles between them, about [attacks] times. [protect] runs before each tick: potions
     * run out. The player doesn't hit back, and hitpoints and prayer are filled up again every tick.
     */
    private fun GameTestState.fight(
        name: String,
        gap: Int,
        attacks: Int,
        protect: GameTestScope.(Deps) -> Unit = {},
        eachTick: GameTestScope.(Hits) -> Unit = {},
        prayer: Int = 99,
        minAttacks: Int = attacks * 3 / 4,
        ordered: Boolean = true,
        verify: (Hits, Npc, CoordGrid) -> Unit,
    ) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (dx in -32..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setVarp(varps.option_nodef, 1)
            // Only who has sailed to Crandor sees her.
            val quest = checkNotNull(cacheTypes.varps.values.firstOrNull { it.internalName == "dragonquest" })
            player.setVarp(quest, CRANDOR)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.prayer, prayer)
            advance(ticks = 10)
            val type = npcTypes.values.first { it.internalName == name }
            val start = player.coords.translate(-type.size - gap, 0)
            val elvarg = spawnNpc(start, type)
            elvarg.infoProtocol = ObservedNpcInfo
            val hits = Hits(player)
            val previous = CombatHooks.listener
            CombatHooks.listener = hits
            try {
                repeat(attacks * TICKS_PER_ATTACK) { tick ->
                    if (ordered && tick % REENGAGE == 0) elvarg.opPlayer2(player, deps.ai)
                    protect(deps)
                    hits.nextTick()
                    advance(ticks = 1)
                    eachTick(hits)
                    player.setCurrentLevel(stats.hitpoints, 99)
                    player.setCurrentLevel(stats.prayer, prayer)
                }
            } finally {
                CombatHooks.listener = previous
            }
            check(hits.all.size >= minAttacks) { "$name attacked ${hits.all.size} times of $attacks; she is at ${elvarg.coords}" }
            verify(hits, elvarg, start)
        }

    private fun GameTestScope.wearShield() {
        val shield = objTypes.values.first { it.internalName == "antidragonbreathshield" }
        player.worn[Wearpos.LeftHand.slot] = InvObj(shield)
    }

    private fun GameTestScope.potion(deps: Deps, varbit: String) =
        VarPlayerIntMapSetter.set(player, deps.varBits.values.first { it.internalName == varbit }, 10)

    /** Every hit an npc sent at [player], misses (0) included. */
    private class Hits(private val player: Player) : CombatListener {
        val all = ArrayList<Hit>()
        val now = ArrayList<Hit>()
        /** The tick of each of [all]. */
        val ticks = ArrayList<Int>()
        private var tick = 0

        fun of(type: HitType): List<Int> = all.filter { it.type == type }.map { it.damage }

        fun nextTick() {
            tick++
            now.clear()
        }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player || !hit.isFromNpc) return
            all += hit
            now += hit
            ticks += tick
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
        const val ELVARG = "elvarg"
        const val NIGHTMARE_ZONE = "nzone_elvarg_normal"
        const val CRANDOR = 8
        const val TICKS_PER_ATTACK = 4
        const val REENGAGE = 20
        val SPOT = CoordGrid(6400, 6400)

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
                SelfStartingBosses::class,
            )
    }
}
