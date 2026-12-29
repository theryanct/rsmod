package org.rsmod.content.areas.misc.warriorsguild

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.queueDeath
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The animation room's set (rsmod-backlog#1455 part A). While the armour is not killed, Shanomi
 * holds the set and it comes back exactly once whatever ends the fight: a logout, a crash (the save
 * taken mid-fight, loaded with no logout event), a death, or the 5 minutes running out. After a kill
 * the set is the drop's, never also Shanomi's. The npc fights only its maker (NpcOwners).
 */
@Execution(ExecutionMode.SAME_THREAD)
class AnimationRoomTest {
    class Deps @Inject constructor(val npcs: NpcRegistry, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`handing in takes the set and holds it, a second set is refused`() =
        roomTest(SPOTS[0]) { _ ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            assertEquals(set.npc.id, armour.id)
            assertPieces(set, 0, "after the hand-in")
            assertEquals(BRONZE, player.vars[WarriorsGuildVarBits.armourType])
            assertTrue(NpcOwners.isOwnedBy(armour, player))
            // A second full set while the first is held: refused, nothing taken.
            givePieces(set)
            player.opLoc1(animator)
            advance(ticks = 4)
            assertPieces(set, 1, "the second set")
            assertEquals(listOf(armour), NpcOwners.ownedBy(player))
        }

    @Test
    fun GameTestState.`a logout mid-fight removes the armour and Shanomi gives the set back once`() =
        roomTest(SPOTS[1]) { _ ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            relog()
            assertTrue(!armour.isSlotAssigned) { "the armour outlived its maker's logout" }
            assertReturnedOnce(set)
        }

    @Test
    fun GameTestState.`a crash right after the hand-in keeps the set in the save and Shanomi gives it back once`() =
        roomTest(SPOTS[2]) { deps ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            // The world the crash took down: the armour with it. No logout event runs.
            crashLogin { deps.npcs.del(armour) }
            assertEquals(BRONZE, player.vars[WarriorsGuildVarBits.armourType], "the hold was not saved")
            assertPieces(set, 0, "after the crash")
            assertReturnedOnce(set)
        }

    @Test
    fun GameTestState.`a death mid-fight removes the armour and Shanomi gives the set back once`() =
        roomTest(SPOTS[3]) { _ ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            player.setCurrentLevel(stats.hitpoints, 0)
            player.queueDeath()
            advanceUntil({ !armour.isSlotAssigned }, timeoutTicks = 20) { "the armour outlived its maker's death" }
            advance(ticks = 5)
            assertReturnedOnce(set)
        }

    @Test
    fun GameTestState.`the armour not killed in 5 minutes goes and Shanomi gives the set back once`() =
        roomTest(SPOTS[4]) { _ ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            // Out of its reach (a level up, where it can't follow): no fight, the lifetime runs out.
            val away = CoordGrid(player.coords.x, player.coords.z, 1)
            allocZoneCollision(away)
            player.teleport(away)
            advanceUntil({ !armour.isSlotAssigned }, timeoutTicks = AnimationRoom.LIFETIME_TICKS + 20) {
                "the armour never left"
            }
            assertReturnedOnce(set)
        }

    @Test
    fun GameTestState.`a killed armour drops its tokens and Shanomi holds nothing`() =
        roomTest(SPOTS[5]) { deps ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            armour.infoProtocol = ObservedNpcInfo
            // handIn returns once the armour is owned, inside animate() (spawn, delay(1), ifClose): an opNpc while the
            // player is still delayed is not taken as an attack (OpNpcHandler), so wait for the script to end first.
            advanceUntil({ !player.isDelayed }, timeoutTicks = 10) { "the hand-in never finished" }
            advance(ticks = 1)
            player.opNpc2(armour)
            advanceUntil({ !armour.isSlotAssigned }, timeoutTicks = 200) {
                "the armour never died: interaction=${player.interaction}, delayed=${player.isDelayed}, " +
                    "actionDelay=${player.actionDelay}, armour hp=${armour.hitpoints} at ${armour.coords}, " +
                    "player at ${player.coords}"
            }
            advance(ticks = 2)
            // The table's certain part: bronze drops 5 tokens (its pieces are 9/10 each).
            val dropped =
                (-1..1).flatMap { dx -> (-1..1).flatMap { dz -> deps.objRepo.findAll(armour.coords.translate(dx, dz)).toList() } }
            val tokens = dropped.filter { it.type == WarriorsGuildObjs.tokens.id }.sumOf { it.count }
            assertEquals(5, tokens, "the bronze armour's tokens on the ground: $dropped")
            assertEquals(0, player.vars[WarriorsGuildVarBits.armourType], "the hold outlived the kill")
            assertEquals(AnimatorSets.Return.NothingHeld, AnimatorSets.returnHeld(player))
            assertPieces(set, 0, "Shanomi gave pieces after a kill")
            assertTrue(NpcOwners.ownedBy(player).isEmpty())
        }

    @Test
    fun GameTestState.`someone else's armour can't be fought`() =
        roomTest(SPOTS[6]) { _ ->
            val set = AnimatorSets.byIndex(BRONZE)!!
            val armour = handIn(set)
            val other = registerPlayer(player.coords.translate(1, 1))
            other.setBaseLevel(stats.hitpoints, 99)
            other.setCurrentLevel(stats.hitpoints, 99)
            val hp = armour.hitpoints
            other.actionDelay = -1
            other.opNpc2(armour)
            advance(ticks = 6)
            assertEquals(-1, other.actionDelay, "someone else swung at the armour")
            assertEquals(hp, armour.hitpoints)
        }

    // --- helpers ---

    private lateinit var animator: org.rsmod.game.loc.BoundLocInfo

    /** The set into the animator: the armour comes alive and attacks. */
    private fun GameTestScope.handIn(set: AnimatorSets.Set): Npc {
        givePieces(set)
        client.clearOutgoing()
        player.opLoc1(animator)
        advanceUntil({ NpcOwners.ownedBy(player).isNotEmpty() }, timeoutTicks = 10) {
            "no armour came alive: player at ${player.coords}, held=${AnimatorSets.held(player)}, " +
                "animator at ${animator.coords} (found: ${findLoc(animator.coords, WarriorsGuildLocs.animator) != null}), " +
                "pieces=${set.pieces.map { held(player, it) }}, interaction=${player.interaction}, " +
                "delayed=${player.isDelayed}, shown=${client.mapOf<IfSetText, String> { it.text }}, " +
                "messages=${client.mapOf(MessageGame::message)}"
        }
        return NpcOwners.ownedBy(player).single()
    }

    /** Shanomi's "My armour disappeared!": the set once, then nothing more. */
    private fun GameTestScope.assertReturnedOnce(set: AnimatorSets.Set) {
        assertPieces(set, 0, "before Shanomi")
        assertEquals(AnimatorSets.Return.Returned, AnimatorSets.returnHeld(player))
        assertPieces(set, 1, "Shanomi's return")
        assertEquals(AnimatorSets.Return.NothingHeld, AnimatorSets.returnHeld(player))
        assertPieces(set, 1, "a second return")
        relog()
        assertPieces(set, 1, "after a relog")
        assertEquals(AnimatorSets.Return.NothingHeld, AnimatorSets.returnHeld(player))
    }

    private fun GameTestScope.givePieces(set: AnimatorSets.Set) {
        for ((i, piece) in set.pieces.withIndex()) player.inv[i] = InvObj(piece)
    }

    private fun GameTestScope.assertPieces(set: AnimatorSets.Set, count: Int, moment: String) {
        for (piece in set.pieces) assertEquals(count, held(player, piece), "${piece.internalName}: $moment")
    }

    /** Over every inventory (inv, worn, bank). */
    private fun GameTestScope.held(of: Player, piece: ObjType): Int =
        of.invMap.values.sumOf { inv -> inv.objs.sumOf { if (it?.id == piece.id) it.count else 0 } }

    private fun GameTestState.roomTest(spot: CoordGrid, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, CombatModule, *SCRIPTS) { deps ->
            // The real animator on the real map: the test world has the map's collision but not its locs, so the
            // animator is placed on its own tile with the cache's shape (10) and angle (West), GameTestScope's defaults.
            animator = placeMapLoc(spot, WarriorsGuildLocs.animator)
            player.placeAt(spot.translateZ(1))
            player.clearInv()
            for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            advance(ticks = 10)
            try {
                body(deps)
            } finally {
                // The collision map is shared by every test world: an armour left standing would block the next
                // case's animator tile.
                for (npc in NpcOwners.ownedBy(player)) deps.npcs.del(npc)
            }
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
        const val BRONZE = 1

        /**
         * The guild's two magical animators as the cache map places them (warguild_animator_cent 23955, shape 10,
         * angle 0), taken in turn. Off-map spots at x 6464 and up never reached the hand-in (r3 52391045996: six
         * of seven red, only x 6400 green), so the cases stand where a player does.
         */
        val ANIMATORS: List<CoordGrid> = listOf(CoordGrid(2851, 3536, 0), CoordGrid(2857, 3536, 0))
        val SPOTS: List<CoordGrid> = (0 until 8).map { ANIMATORS[it % ANIMATORS.size] }

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                AnimationRoom::class,
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NvPCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PlayerDeathScript::class,
            )
    }
}
