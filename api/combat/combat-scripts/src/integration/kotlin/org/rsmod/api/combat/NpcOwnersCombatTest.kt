package org.rsmod.api.combat

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * NpcOwners in player-vs-npc combat (PvNCombat.canAttack): opt-in, so an unclaimed npc is fought
 * as before; a claimed one only by its owner, anyone else gets the claim's message and no swing.
 * A claim belongs to the npc object: deleted, it leaves nothing behind, also not for the next npc
 * given the same index. The attacks that pick extra targets themselves (cannon, sweeping specials,
 * area spells, the granite maul) have their own cases in their modules' tests.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NpcOwnersCombatTest {
    class Deps @Inject constructor(val npcs: NpcRegistry)

    @Test
    fun GameTestState.`an unclaimed npc is attacked as before`() =
        runInjectedGameTest(Deps::class, CombatModule, *SCRIPTS) { deps ->
            val npc = setUp(SPOT)
            assertNull(NpcOwners.claimOf(npc))
            assertTrue(swings(npc)) { "no swing at an unclaimed npc" }
            deps.npcs.del(npc)
        }

    @Test
    fun GameTestState.`someone else's npc is refused with the claim's message, the owner's is not`() =
        runInjectedGameTest(Deps::class, CombatModule, *SCRIPTS) { deps ->
            val npc = setUp(SPOT.translateZ(16))
            val owner = registerPlayer(player.coords.translate(4, 4))
            NpcOwners.claim(npc, owner, REFUSAL)
            try {
                player.opNpc2(npc)
                val heard = ArrayList<String>()
                repeat(SWING_TICKS) {
                    advance(ticks = 1)
                    heard += client.mapOf(MessageGame::message)
                }
                assertEquals(-1, player.actionDelay, "a swing at someone else's npc")
                assertTrue(REFUSAL in heard) { "no refusal; heard $heard" }
                player.clearInteraction()
                advance(ticks = 1)
                // The same npc claimed by this player: fought as normal.
                NpcOwners.claim(npc, player, REFUSAL)
                assertTrue(swings(npc)) { "the owner can't fight their own npc" }
            } finally {
                NpcOwners.release(npc)
                deps.npcs.del(npc)
            }
        }

    @Test
    fun GameTestState.`a deleted npc's claim goes with it and its index is free of it`() =
        runInjectedGameTest(Deps::class, CombatModule, *SCRIPTS) { deps ->
            val npc = setUp(SPOT.translateZ(32))
            val owner = registerPlayer(player.coords.translate(4, 4))
            NpcOwners.claim(npc, owner, REFUSAL)
            assertEquals(listOf(npc), NpcOwners.ownedBy(owner))
            // The owner logs out: content removes the npc (the Warriors' Guild armour does).
            deps.npcs.del(npc)
            assertTrue(NpcOwners.ownedBy(owner).isEmpty()) { "a deleted npc is still owned" }
            val next = spawnNpc(npc.coords, npc.type)
            // Claims are keyed by the Npc object, not its index (the list need not hand the old index out
            // again at once): a new npc, on whatever index, starts unclaimed.
            assertTrue(next !== npc)
            assertNull(NpcOwners.claimOf(next), "the new npc carries the old claim")
            assertTrue(NpcOwners.mayAttack(next, player))
            next.infoProtocol = ObservedNpcInfo
            next.baseHitpointsLvl = 200
            next.hitpoints = 200
            assertTrue(swings(next)) { "no swing at the npc on the reused index" }
            NpcOwners.release(npc)
            deps.npcs.del(next)
        }

    private fun GameTestScope.setUp(at: CoordGrid): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(at.translate(dx, dz))
        player.placeAt(at)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        return npc
    }

    /** The player's Attack on [npc] swings (PvN combat sets the next attack delay). */
    private fun GameTestScope.swings(npc: Npc): Boolean {
        player.actionDelay = -1
        player.opNpc2(npc)
        var ticks = 0
        while (player.actionDelay == -1 && ticks++ < SWING_TICKS) advance(ticks = 1)
        val swung = player.actionDelay != -1
        player.clearInteraction()
        player.resetFaceEntity()
        return swung
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object CombatModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
        }
    }

    private companion object {
        const val REFUSAL = "That's not yours to fight."
        const val SWING_TICKS = 8

        /** Off the real map: empty, walkable zones. */
        val SPOT = CoordGrid(6400, 6400)

        /** PvNCombatScript is internal: load it by name (as the content modules' tests do). */
        @Suppress("UNCHECKED_CAST")
        val PVN_SCRIPT: kotlin.reflect.KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.PvNCombatScript").kotlin as kotlin.reflect.KClass<out PluginScript>

        val SCRIPTS = arrayOf(PVN_SCRIPT, WeaponAttackStylesScript::class, WeaponAttackTypesScript::class)
    }
}
