package org.rsmod.content.minigames.nmz

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.InputLog
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid

/**
 * Nightmare Zone, the Ardougne Elite path: an Endurance dream scores the Wiki's points for a kill
 * and banks them on every way out; the reward chest imbues a salve amulet for 800k points.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NightmareZoneTest {
    class Deps @Inject constructor(val npcs: NpcList, val varps: VarpTypeList, val varbits: VarBitTypeList)

    @Test
    fun GameTestState.`an endurance kill scores the Wiki points and leaving the arena banks them`() =
        runInjectedGameTest(Deps::class, null, NmzScript::class) { deps ->
            val boss = startEndurance(deps)
            assertEquals("nzone_count_draynor_normal", boss.type.internalName)
            eventBus.publish(NpcKilledEvent(boss, player))
            advance()
            assertEquals(COUNT_DRAYNOR_POINTS, player.vars[varbit("nzone_currentpoints")])

            allocZoneCollision(OUTSIDE)
            player.teleport(OUTSIDE)
            advance(ticks = 3)
            assertEquals(COUNT_DRAYNOR_POINTS, player.vars[varp("nzone_rewardpoints")])
            assertEquals(0, player.vars[varbit("nzone_currentpoints")])
            assertEquals(0, player.vars[varp("nzone_in_dream")])
        }

    @Test
    fun GameTestState.`logging out mid-dream banks the points once and returns to the lobby`() =
        runInjectedGameTest(Deps::class, null, NmzScript::class) { deps ->
            val boss = startEndurance(deps)
            eventBus.publish(NpcKilledEvent(boss, player))
            advance()
            relog()
            advance(ticks = 2)
            assertEquals(COUNT_DRAYNOR_POINTS, player.vars[varp("nzone_rewardpoints")])
            assertEquals(0, player.vars[varp("nzone_in_dream")])
            assertTrue(!RegionRegistry.inWorkingArea(player.coords)) { "still in the instance: ${player.coords}" }
        }

    /** rsmod-backlog#1284. Wiki "Death mechanics": the dream ends and the player keeps all of their items. */
    @Test
    fun GameTestState.`dying as the last boss falls is a whole death, and the points and items are kept`() =
        runInjectedGameTest(Deps::class, null, NmzScript::class, PlayerHitScript::class, PlayerDeathScript::class) { deps ->
            fallWithTheLastBoss(deps)
            advance(ticks = 20)
            assertEquals(99, player.hitpoints)
            assertEquals(LOBBY, player.coords)
            assertEquals(DREAM_POINTS, player.vars[varp("nzone_rewardpoints")])
            assertEquals(0, player.vars[varbit("nzone_currentpoints")])
            assertEquals(0, player.vars[varp("nzone_in_dream")])
            assertEquals(obj("shark").id, player.inv[0]?.id)
            // Over for good: nothing banks a second time or moves them again.
            advance(ticks = 20)
            assertEquals(DREAM_POINTS, player.vars[varp("nzone_rewardpoints")])
            assertEquals(LOBBY, player.coords)
        }

    @Test
    fun GameTestState.`logging out while dying as the last boss falls saves the points once, outside the dream`() =
        leaveWhileDying { it.manualLogout = true }

    @Test
    fun GameTestState.`a lost connection while dying as the last boss falls saves the points once, outside the dream`() =
        leaveWhileDying { it.clientDisconnected.set(true) }

    private fun GameTestState.leaveWhileDying(how: (Player) -> Unit) =
        runInjectedGameTest(Deps::class, null, NmzScript::class, PlayerHitScript::class, PlayerDeathScript::class) { deps ->
            fallWithTheLastBoss(deps)
            val leaving = player
            // Every tick: a press within 16 ticks of a hit is refused, not remembered.
            advanceUntil({ leaving.loggingOut.also { if (!it) how(leaving) } }, timeoutTicks = 130) { "never logged out" }
            // This test's own save and load: the logout handlers have all run by now.
            characterDatabase.save(leaving)
            val saved = characterDatabase.load()
            assertEquals(DREAM_POINTS, saved.vars[varp("nzone_rewardpoints")])
            assertEquals(0, saved.vars[varbit("nzone_currentpoints")])
            assertEquals(0, saved.vars[varp("nzone_in_dream")])
            assertEquals(99, saved.hitpoints)
            assertEquals(LOBBY, saved.coords)
        }

    /** Beats the whole dream; the player's death is already running when the last boss falls. */
    private fun GameTestScope.fallWithTheLastBoss(deps: Deps) {
        allocZoneCollision(LUMBRIDGE)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        var boss = startEndurance(deps)
        player.clearInv()
        player.inv[0] = InvObj(firstObjType { it.internalName == "shark" }, 1)
        val fallen = HashSet<Npc>()
        repeat(DREAM_KILLS - 1) {
            fallen += boss
            eventBus.publish(NpcKilledEvent(boss, player))
            boss = nextBoss(deps, fallen)
        }
        player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        advanceUntil({ player.hitpoints == 0 }, timeoutTicks = 5) { "the hit didn't land" }
        eventBus.publish(NpcKilledEvent(boss, player))
        assertEquals(DREAM_POINTS, player.vars[deps.varbits.values.first { it.internalName == "nzone_currentpoints" }])
    }

    @Test
    fun GameTestState.`the chest imbues a salve amulet for 800k points`() =
        runGameTest(NmzRewards::class) {
            val chest = placeLoc("nzone_lobby_chest", CHEST, LocAngle.East)
            // South of it: its forced approach side (cache opcode 69, rotated by the map angle East).
            player.teleport(CHEST.translateZ(-1))
            advance()
            player.setVarp(varp("nzone_rewardpoints"), 800_000)
            player.inv[0] = InvObj(obj("crystalshard_necklace"), 1)
            openChest(chest)
            advance()
            player.ifButton(component("nzone_rewards:upgrades"), comsub = 0)
            advance()
            assertEquals(obj("nzone_salve_amulet").id, player.inv[0]?.id) { "inv: ${player.inv.objs.toList()}" }
            assertEquals(0, player.vars[varp("nzone_rewardpoints")])
        }

    @Test
    fun GameTestState.`resources cost their Wiki price`() =
        runGameTest(NmzRewards::class) {
            val chest = placeLoc("nzone_lobby_chest", CHEST, LocAngle.East)
            // South of it: its forced approach side (cache opcode 69, rotated by the map angle East).
            player.teleport(CHEST.translateZ(-1))
            advance()
            player.setVarp(varp("nzone_rewardpoints"), 1_000)
            openChest(chest)
            advance()
            // Flax (enum 709 index 0, noted), Buy-10 at 75 points each.
            player.ifButton(component("nzone_rewards:resources"), comsub = 0, op = org.rsmod.game.type.interf.IfButtonOp.Op3)
            advance()
            assertEquals(250, player.vars[varp("nzone_rewardpoints")])
            assertEquals(10, player.inv.objs.filterNotNull().filter { it.id == 1780 }.sumOf { it.count })
        }

    private fun GameTestScope.startEndurance(deps: Deps): Npc {
        for (name in QUESTS) {
            val quest = BuiltQuests.all.first { it.name == name }
            player.setQuestState(quest, quest.complete)
        }
        val vial = placeLoc("nzone_lobby_vial_full", VIAL)
        allocZoneCollision(LOBBY)
        player.teleport(VIAL.translateZ(-1))
        // Endurance, normal (NmzScript.Dream code 3).
        player.setVarBit(deps.varbits.values.first { it.internalName == "nzone_purchaseddream" }, 3)
        player.opLoc1(vial)
        advanceUntil({ RegionRegistry.inWorkingArea(player.coords) }, timeoutTicks = 10) {
            "the vial did not move the player into the dream: ${player.coords}"
        }
        assertEquals(1, player.vars[deps.varps.values.first { it.internalName == "nzone_in_dream" }])
        return nextBoss(deps)
    }

    /** The dream's next live boss; [fallen] ones stay in the world here, since only their kill is reported. */
    private fun GameTestScope.nextBoss(deps: Deps, fallen: Set<Npc> = emptySet()): Npc {
        var boss: Npc? = null
        advanceUntil({ deps.npcs.firstOrNull { it !in fallen && it.type.internalName?.endsWith("_normal") == true && RegionRegistry.inWorkingArea(it.coords) }.also { boss = it } != null }, timeoutTicks = 20) {
            "no boss spawned in the dream after ${fallen.map { it.type.internalName }}"
        }
        return checkNotNull(boss)
    }

    // The map's chest is rot 2 (East) at 2609,3119; its approach side follows the angle.
    /** Search the chest from where the player stands; a failure says why (bound op, messages, coords). */
    private fun GameTestScope.openChest(chest: BoundLocInfo) {
        val bound = eventBus.contains(LocEvents.Op1::class.java, chest.id.toLong())
        val inputLog = mutableListOf<String>()
        InputLog.sink = { inputLog += it }
        player.opLoc1(chest)
        val messages = mutableListOf<String>()
        repeat(15) {
            if (player.ui.modals.isNotEmpty()) {
                InputLog.sink = null
                return
            }
            advance()
            messages += client.mapOf<MessageGame, String> { it.message }
        }
        InputLog.sink = null
        error(
            "the chest opened no modal: op1 bound=$bound, at ${player.coords}, chest ${chest.coords} " +
                "angle ${chest.angleId}, interaction ${player.interaction}, messages $messages, input log $inputLog"
        )
    }

    private fun GameTestScope.placeLoc(name: String, at: CoordGrid, angle: LocAngle = LocAngle.West) =
        run {
            allocZoneCollision(at)
            allocZoneCollision(at.translateZ(-1))
            allocZoneCollision(at.translateZ(1))
            allocZoneCollision(at.translate(-2, -2))
            placeMapLoc(at, findLocTypes { it.internalName == name }.first(), angle = angle)
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.varp(name: String) = cacheTypes.varps.values.first { it.internalName == name }

    private fun GameTestState.varbit(name: String) = cacheTypes.varbits.values.first { it.internalName == name }

    private fun GameTestState.component(name: String) = cacheTypes.components.values.first { it.internalName == name }

    private companion object {
        val QUESTS = listOf("Vampyre Slayer", "Witch's House", "Dragon Slayer I", "Lost City", "Holy Grail")
        const val COUNT_DRAYNOR_POINTS = 224

        /** The bosses of [QUESTS] (Wiki table): the Witch's experiment falls four times, the others once. */
        const val DREAM_KILLS = 8
        const val DREAM_POINTS = 224 + 570 + 1385 + 2078 + 2934
        val VIAL = CoordGrid(2605, 3117, 0)
        val CHEST = CoordGrid(2609, 3119, 0)
        val OUTSIDE = CoordGrid(2600, 3110, 0)
        val LOBBY = CoordGrid(2608, 3113, 0)
        val LUMBRIDGE = CoordGrid(3221, 3218, 0)
    }
}
