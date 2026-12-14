package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.slayer.LeafyMonsters
import org.rsmod.game.entity.Npc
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
 * Hits are queued with fixed damage, so no RNG is involved.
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
    }
}
