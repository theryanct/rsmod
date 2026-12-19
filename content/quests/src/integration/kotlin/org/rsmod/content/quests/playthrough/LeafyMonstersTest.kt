package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.slayer.LeafyMonsters
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kurask and turoth (Wiki "Kurask", "Turoth", "Leaf-bladed weapons"; backlog #1073): only
 * leaf-bladed weapons, broad ammunition and Magic Dart damage them; any other attack does 0. Each
 * test lands a qualifying hit (hp drops) and a non-qualifying hit of the same style (hp unchanged).
 * Hits are queued with fixed damage, so no RNG is involved. The xp tests (#1226) fight for real
 * (PvN combat) and read each swing through [CombatHooks].
 */
@Execution(ExecutionMode.SAME_THREAD)
class LeafyMonstersTest {
    class Deps @Inject constructor(val modifier: NpcHitModifier)

    @Test
    fun GameTestState.`a leaf-bladed sword damages a kurask and a bronze sword does not`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val kurask = spawn("slayer_kursk_1")
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("leafbladed_sword"), 1)
            assertEquals(HIT, landed(kurask) { kurask.queueHit(player, 1, HitType.Melee, HIT, deps.modifier) }, "leaf-bladed sword")
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("bronze_sword"), 1)
            assertEquals(0, landed(kurask) { kurask.queueHit(player, 1, HitType.Melee, HIT, deps.modifier) }, "bronze sword")
        }

    @Test
    fun GameTestState.`broad arrows damage a turoth and bronze arrows do not`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val turoth = spawn("slayer_turoth_dad")
            val broad = obj("slayer_broad_arrows")
            val bronze = obj("bronze_arrow")
            assertEquals(HIT, landed(turoth) { turoth.queueHit(player, 1, HitType.Ranged, HIT, deps.modifier, sourceSecondary = broad) }, "broad arrows")
            assertEquals(0, landed(turoth) { turoth.queueHit(player, 1, HitType.Ranged, HIT, deps.modifier, sourceSecondary = bronze) }, "bronze arrows")
        }

    @Test
    fun GameTestState.`Magic Dart damages a kurask and Wind Strike does not`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val kurask = spawn("slayer_kursk_1")
            val dart = obj("50_magic_dart")
            val wind = obj("01_wind_strike")
            assertEquals(HIT, landed(kurask) { kurask.queueHit(player, 1, HitType.Magic, HIT, deps.modifier, sourceSecondary = dart) }, "Magic Dart")
            assertEquals(0, landed(kurask) { kurask.queueHit(player, 1, HitType.Magic, HIT, deps.modifier, sourceSecondary = wind) }, "Wind Strike")
        }

    /**
     * Wiki (Kurask/Turoth `immunethrall = yes`; 11 June 2025: "Thralls will no longer deal damage to
     * kurasks"): a thrall hit (ThrallScript's shape: typeless, the resurrect spell as secondary)
     * does 0, while another typeless hit (burn, venom) still lands.
     */
    @Test
    fun GameTestState.`a thrall hit does nothing to a kurask but other typeless damage lands`() =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            val kurask = spawn("slayer_kursk_1")
            val thrall = obj("osb8_monkey_trap") // objs.spell_resurrect_greater_ghost
            assertEquals(0, landed(kurask) { kurask.queueHit(player, 1, HitType.Typeless, HIT, deps.modifier, sourceSecondary = thrall) }, "thrall")
            assertEquals(HIT, landed(kurask) { kurask.queueHit(player, 1, HitType.Typeless, HIT, deps.modifier) }, "typeless")
        }

    /**
     * Backlog #1226 (Wiki "Combat": "Players gain combat skill experience from dealing damage";
     * "Hitpoints": xp "whenever damage is dealt"): a real bronze-sword fight with a kurask (PvN
     * combat, not a queued hit) gives no xp, though swings land their accuracy roll (each such roll
     * deals at least 1 before the leafy hook zeroes it; xp used to be paid on that roll).
     */
    @Test
    fun GameTestState.`a bronze sword fight with a kurask gives no xp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *FIGHT_SCRIPTS) { _ ->
            val kurask = fightReady("slayer_kursk_1", "bronze_sword")
            val before = COMBAT_STATS.map { player.statMap.getFineXP(it) }
            val seen = fight(kurask) { it.landedRolls >= 3 }
            assertTrue(seen.landedRolls > 0, "no swing landed its accuracy roll: the test proves nothing (${seen.landedRolls} rolls, queued ${seen.queued})")
            assertEquals(List(seen.queued.size) { 0 }, seen.queued, "every bronze hit is zeroed")
            assertEquals(before, COMBAT_STATS.map { player.statMap.getFineXP(it) }, "Attack/Strength/Defence/Hitpoints fine xp")
        }

    /** The same fight with a leaf-bladed sword: the hit lands and pays Hitpoints xp on that damage. */
    @Test
    fun GameTestState.`a leaf-bladed sword hit on a kurask gives xp for its damage`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *FIGHT_SCRIPTS) { _ ->
            val kurask = fightReady("slayer_kursk_1", "leafbladed_sword")
            assertHitpointsXpMatchesDamage(kurask)
        }

    /** Regression guard: a bronze sword on an npc without a hit hook still pays xp on its damage. */
    @Test
    fun GameTestState.`a bronze sword hit on a man still gives xp for its damage`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *FIGHT_SCRIPTS) { _ ->
            val man = fightReady("man", "bronze_sword")
            assertHitpointsXpMatchesDamage(man)
        }

    /**
     * Fights until the first hit lands, then checks the Hitpoints xp it paid equals what the same
     * `statAdvance` call (damage * 1.33 at the npc's pinned 1.0 multiplier) pays for that damage.
     */
    private fun GameTestScope.assertHitpointsXpMatchesDamage(npc: Npc) {
        val hp = npc.hitpoints
        val xpBefore = player.statMap.getFineXP(stats.hitpoints)
        val seen = fight(npc) { npc.hitpoints < hp }
        val damage = hp - npc.hitpoints
        assertTrue(damage > 0, "no hit landed (${seen.landedRolls} rolls, queued ${seen.queued})")
        assertEquals(damage, seen.queued.sum(), "one swing's queued damage landed")
        val gained = player.statMap.getFineXP(stats.hitpoints) - xpBefore
        val twinBefore = player.statMap.getFineXP(stats.hitpoints)
        player.statAdvance(stats.hitpoints, damage * 1.33 * 1.0)
        val twin = player.statMap.getFineXP(stats.hitpoints) - twinBefore
        assertTrue(twin > 0, "the twin advance paid nothing")
        assertEquals(twin, gained, "Hitpoints fine xp for $damage damage")
    }

    /** An npc to fight next to the player, with [weapon] wielded; npc hp high and fixed, xp multiplier 1.0. */
    private fun GameTestScope.fightReady(npcName: String, weapon: String): Npc {
        for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.slayer)) {
            player.setBaseLevel(st, 99)
            player.setCurrentLevel(st, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(weapon), 1)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == npcName }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.baseHitpointsLvl = NPC_HP
        npc.hitpoints = NPC_HP
        npc.regenClock = Int.MAX_VALUE
        // AiSpawnScript (not loaded here) sets this at spawn; pinned so xp is damage-only.
        npc.combatXpMultiplier = 1000
        return npc
    }

    /** Attacks [npc] tick by tick (healing the player) until [done], recording the combat hooks. */
    private fun GameTestScope.fight(npc: Npc, done: (FightLog) -> Boolean): FightLog {
        val log = FightLog(npc)
        val previous = CombatHooks.listener
        CombatHooks.listener = log
        try {
            player.opNpc2(npc)
            var ticks = 0
            while (!done(log) && ticks++ < FIGHT_TICKS) {
                advance(ticks = 1)
                player.setCurrentLevel(stats.hitpoints, 99)
            }
        } finally {
            CombatHooks.listener = previous
        }
        return log
    }

    /** The player's swings at [target]: accuracy rolls that landed, and each queued hit's damage. */
    private class FightLog(private val target: Npc) : CombatListener {
        var landedRolls = 0
        val queued = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === this.target) queued += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            if (target === this.target && success) landedRolls++
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    /** Hp the npc lost to the hit [queue] sends, once it lands. */
    private fun GameTestScope.landed(npc: Npc, queue: () -> Unit): Int {
        val before = npc.hitpoints
        queue()
        advance(ticks = 2)
        return before - npc.hitpoints
    }

    private fun GameTestScope.spawn(name: String): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(4, 0))
        val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == name })
        // A fresh npc's regenClock is 0 (NpcExactKillTest): stop regen healing between hits.
        npc.regenClock = Int.MAX_VALUE
        return npc
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private companion object {
        val SPOT = CoordGrid(0, 50, 50, 10, 10)
        const val HIT = 5
        val SCRIPTS: Array<KClass<out PluginScript>> = arrayOf(NpcHitScript::class, LeafyMonsters::class)

        /** Real PvN combat ([CombatScripts], as `combat = true` loads it) plus the leafy hook. */
        val FIGHT_SCRIPTS: Array<KClass<out PluginScript>>
            get() = (CombatScripts.scripts + LeafyMonsters::class).toTypedArray()
        val COMBAT_STATS
            get() = listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)
        const val NPC_HP = 500
        const val FIGHT_TICKS = 100
    }
}
