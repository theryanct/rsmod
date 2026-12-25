package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setBossDropMultiplier
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.FULL_MESSAGE
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.ITEMS_MESSAGE
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.LOBBY
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.OUT_MESSAGE
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.OWED_MESSAGE
import org.rsmod.content.bosses.hunllef.HunllefGauntletScript.Companion.ROOM_LAND
import org.rsmod.content.bosses.hunllef.HunllefScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Gauntlet around the Crystalline Hunllef (hunllef/HunllefGauntlet.kt; Wiki "The Gauntlet", "Reward Chest (The
 * Gauntlet)"), on an empty test map: the entry's refusals and its kit, the kit taken back on every way out (the kill,
 * death, logout and a sweep at login), the kill's reward flag (none when the player dies with him), and the chest:
 * a free slot needed, paid once, rolled again for the boss drop multiplier. The real map's route is
 * content/quests HunllefRouteTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HunllefGauntletTest {
    @Test
    fun GameTestState.`the entry refuses anything carried or worn and then gives the kit`() =
        killTest {
            setUp()
            player.inv[0] = InvObj(obj("coins"), 5)
            enter()
            assertMessageSent(ITEMS_MESSAGE)
            check(player.coords == START) { "moved in carrying coins: ${player.coords}" }
            player.clearInv()
            player.worn[Wearpos.Hat.slot] = InvObj(obj("bronze_med_helm"))
            advance()
            enter()
            assertMessageSent(ITEMS_MESSAGE)
            check(player.coords == START) { "moved in wearing a helm" }
            player.worn[Wearpos.Hat.slot] = null
            player.setCurrentLevel(stats.attack, 110)
            enter()
            advance()
            check(player.coords == ROOM_LAND) { "not in his room: ${player.coords}" }
            for ((slot, name) in WORN) check(player.worn[slot.slot]?.id == obj(name).id) { "$slot: ${player.worn[slot.slot]}" }
            check(count("gauntlet_magic_t3") == 1 && count("gauntlet_potion_3") == 2 && count("gauntlet_food") == 16) { kit() }
            check(player.inv.occupiedSpace() == 19) { "the kit's 19 slots: ${kit()}" }
            check(player.vars[varbit("gauntlet_boss_started")] == 1) { "the barriers don't show Escape" }
            check(player.stat(stats.attack) == player.statBase(stats.attack)) { "the boost wasn't taken off: ${player.stat(stats.attack)}" }
        }

    @Test
    fun GameTestState.`the kit can't be dropped or traded`() =
        runGameTest {
            for (name in WORN.map { it.second } + listOf("gauntlet_magic_t3", "gauntlet_potion_3", "gauntlet_food")) {
                val type = obj(name)
                check(type.iop.none { it.equals("Drop", ignoreCase = true) }) { "$name drops: ${type.iop.toList()}" }
            }
            // Every obj of the kit, the doses and the vial too.
            val tradeable = KIT.filter { obj(it).tradeable }
            check(tradeable.isEmpty()) { "tradeable: $tradeable" }
        }

    @Test
    fun GameTestState.`a death in his room ends in the lobby without the kit`() =
        runGameTest(HunllefGauntletScript::class, PlayerHitScript::class, PlayerDeathScript::class) {
            setUp()
            enter()
            advance()
            check(player.coords == ROOM_LAND)
            player.setFeature(Feature.InfiniteHealth, false)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            advance(ticks = 15)
            check(player.coords.chebyshevDistance(LOBBY) <= 2) { "respawned at ${player.coords}, not the lobby" }
            check(player.hitpoints == player.statBase(stats.hitpoints)) { "not respawned: ${player.hitpoints}" }
            check(noKit(player)) { "the kit is still there: ${kit()}" }
            check(player.vars[varbit("gauntlet_boss_started")] == 0)
        }

    @Test
    fun GameTestState.`a logout takes the kit and a login sweeps any kit left`() =
        killTest {
            setUp()
            enter()
            advance()
            check(player.coords == ROOM_LAND)
            val back = relog()
            check(noKit(back)) { "the kit came back from the save: ${back.inv.objs.toList()} ${back.worn.objs.toList()}" }
            check(back.vars[varbit("gauntlet_boss_started")] == 0)
            // Kit put back by hand (as a save made by an older build): the logout and the login take it, and nothing else.
            back.inv[0] = InvObj(obj("gauntlet_food"))
            back.inv[1] = InvObj(obj("coins"), 7)
            back.worn[Wearpos.Torso.slot] = InvObj(obj("gauntlet_chestplate_t1"))
            val again = relog(back)
            check(noKit(again)) { "the login left kit: ${again.inv.objs.toList()} ${again.worn.objs.toList()}" }
            check(again.inv.count(obj("coins")) == 7) { "the login took the player's own coins" }
        }

    @Test
    fun GameTestState.`a kill owes the chest once, kept over a relog, and the chest pays it once`() =
        killTest {
            setUp()
            enter()
            advance()
            kill()
            check(player.coords == LOBBY) { "not put in the lobby: ${player.coords}" }
            check(noKit(player)) { "the kit wasn't taken: ${kit()}" }
            check(owed(player) && player.vars[varbit("gauntlet_reward_available")] == 1) { "no reward owed" }
            // Owed: the entry is refused until the chest pays.
            enter()
            assertMessageSent(OWED_MESSAGE)
            check(player.coords == LOBBY)
            val back = relog()
            check(owed(back) && back.vars[varbit("gauntlet_reward_available")] == 1) { "the relog lost the reward" }
            val chest = chest()
            back.clearInv()
            repeat(back.inv.size) { back.inv[it] = InvObj(obj("bronze_med_helm")) }
            // Each tick clears the messages before it runs: read them after every tick of the open.
            check(open(back, chest, until = FULL_MESSAGE)) { "no full-inventory message" }
            check(owed(back)) { "a full inventory took the reward" }
            back.clearInv()
            open(back, chest)
            val shards = back.inv.count(obj("prif_crystal_shard"))
            check(shards in 5..9) { "shards $shards, want 5-9" }
            check(!owed(back) && back.vars[varbit("gauntlet_reward_available")] == 0) { "still owed after paying" }
            val paid = back.inv.occupiedSpace()
            check(paid >= 3) { "shards and two rolls, ${back.inv.objs.toList()}" }
            open(back, chest)
            check(back.inv.occupiedSpace() == paid && back.inv.count(obj("prif_crystal_shard")) == shards) { "paid twice" }
        }

    @Test
    fun GameTestState.`the boss drop multiplier rolls the chest that many times`() =
        killTest {
            setUp()
            player.setBossDropMultiplier(3)
            enter()
            advance()
            kill()
            open(player, chest())
            val shards = player.inv.count(obj("prif_crystal_shard"))
            check(shards in 15..27) { "three chests' shards: $shards, want 15-27" }
        }

    @Test
    fun GameTestState.`dying as he dies owes nothing`() =
        killTest {
            setUp()
            enter()
            advance()
            // The player is dead as the killing blow lands.
            player.setCurrentLevel(stats.hitpoints, 0)
            // No death script here: the dead player stays in the room, so the room never empties and his own
            // respawn keeps the slot. His death's ticks pass instead of waiting for the slot to clear.
            blow()
            advance(20)
            check(!owed(player)) { "a same-tick death was owed the chest" }
            check(player.coords == ROOM_LAND) { "the kill moved a dead player: ${player.coords}" }
        }

    /** Wiki: the barrier's Escape leaves the room; on the killing blow's own tick the reward stays owed. */
    @Test
    fun GameTestState.`an escape on the killing blow's tick keeps the reward`() =
        killTest {
            setUp()
            enter()
            advance()
            val boss = blow()
            check(owed(player)) { "not owed at the killing blow" }
            player.placeAt(LOBBY)
            finish(boss)
            check(owed(player) && player.vars[varbit("gauntlet_reward_available")] == 1) { "the escape lost the reward" }
        }

    /** Owed when the killing blow lands, not when it is fired: a shot in flight as its player escapes owes nothing. */
    @Test
    fun GameTestState.`an escape with the lethal shot still in flight owes nothing`() =
        killTest {
            setUp()
            enter()
            advance()
            val boss = checkNotNull(out()) { "the entry put no Hunllef out" }
            boss.heroPoints(player, boss.hitpoints)
            boss.queueHit(player, IN_FLIGHT, HitType.Ranged, boss.hitpoints)
            advance()
            check(boss.hitpoints > 0) { "the shot landed before the escape" }
            player.placeAt(LOBBY)
            finish(boss)
            check(!owed(player) && player.vars[varbit("gauntlet_reward_available")] == 0) {
                "owed for a shot that landed after the escape"
            }
        }

    @Test
    fun GameTestState.`an escape during his death animation keeps the reward`() =
        killTest {
            setUp()
            enter()
            advance()
            val boss = blow()
            advance()
            check(boss.isSlotAssigned) { "his death animation already ended" }
            player.placeAt(LOBBY)
            finish(boss)
            check(owed(player)) { "the escape during his death lost the reward" }
        }

    @Test
    fun GameTestState.`a logout on the killing blow's tick or during his death keeps the reward`() =
        killTest {
            setUp()
            enter()
            advance()
            var boss = blow()
            var back = relog()
            finish(boss)
            check(owed(back)) { "a logout on the killing blow's tick lost the reward" }
            // Paid, then the same during his death animation.
            open(back, chest())
            check(!owed(back)) { "the chest didn't pay" }
            back.clearInv()
            back.placeAt(START)
            advance()
            var claimed = false
            back.withProtectedAccess { claimed = BossEntryOverrides.claim(HunllefScript.KEY, this) }
            check(claimed && back.coords == ROOM_LAND) { "not back in his room: ${back.coords}" }
            boss = blow(back)
            advance()
            back = relog(back)
            finish(boss)
            check(owed(back)) { "a logout during his death lost the reward" }
        }

    @Test
    fun GameTestState.`while a Hunllef is in his room the entry refuses a second fight`() =
        killTest {
            setUp()
            val out = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == "crystal_hunllef_melee" })
            enter()
            assertMessageSent(OUT_MESSAGE)
            check(player.coords == START) { "let in beside the Hunllef out: ${player.coords}" }
            check(noKit(player)) { "the refused entry gave the kit: ${kit()}" }
            check(out.isSlotAssigned) { "the Hunllef already out went away" }
        }

    /* Helpers */

    /** The boss toolkit's script needs prayer (BossToolkit's protect checks): the game's prayer module, as the boot has it. */
    private object GauntletModule : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
        }
    }

    class Deps @Inject constructor(val npcs: NpcList)

    /** The running test's npcs (one test at a time: SAME_THREAD). */
    private var npcs: NpcList? = null

    private fun GameTestState.killTest(block: GameTestScope.() -> Unit) =
        runInjectedGameTest(Deps::class, GauntletModule, *KILL_SCRIPTS) { deps ->
            npcs = deps.npcs
            try {
                block()
            } finally {
                npcs = null
            }
        }

    private fun GameTestScope.setUp() {
        for (c in listOf(START, ROOM_LAND, LOBBY, CHEST)) for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
        player.placeAt(START)
        player.clearInv()
        for (slot in player.worn.indices) player.worn[slot] = null
        advance()
    }

    /** The entrance's Enter, as the arena hands it over. */
    private fun GameTestScope.enter() {
        var claimed = false
        player.withProtectedAccess { claimed = BossEntryOverrides.claim(HunllefScript.KEY, this) }
        check(claimed) { "the entry override didn't take the click" }
    }

    /** A real kill: the killing blow lands, his death queue runs, his death animation ends. */
    private fun GameTestScope.kill() {
        finish(blow())
    }

    /** [who]'s killing blow lands (its tick), no more, on the Hunllef the entry put out (the arena's own, as live). */
    private fun GameTestScope.blow(who: Player = player): Npc {
        val boss = checkNotNull(out()) { "the entry put no Hunllef out" }
        boss.heroPoints(who, boss.hitpoints)
        boss.queueHit(who, 1, HitType.Ranged, boss.hitpoints)
        advanceUntil({ boss.hitpoints <= 0 }, timeoutTicks = 5) { "the killing blow never landed: hp ${boss.hitpoints}" }
        return boss
    }

    /** The Hunllef out in his room, if any. */
    private fun out(): Npc? =
        checkNotNull(npcs) { "out() outside killTest" }.firstOrNull { it.isSlotAssigned && it.type.internalName in HunllefScript.FORMS.names && HunllefGauntletScript.inRoom(it.coords) }

    /** Until his death animation is over and he is gone. */
    private fun GameTestScope.finish(boss: Npc) {
        advanceUntil({ !boss.isSlotAssigned }, timeoutTicks = 20) { "he never finished dying" }
        advance()
    }

    private fun GameTestScope.chest(): BoundLocInfo =
        placeMapLoc(CHEST, locTypes.values.first { it.internalName == "gauntlet_chest_closed" })

    /** The chest's Open; with [until], true once that message was sent to [who] in one of the ticks. */
    private fun GameTestScope.open(who: Player, chest: BoundLocInfo, until: String? = null): Boolean {
        who.placeAt(CHEST.translateZ(-2))
        advance()
        who.opLoc1(chest)
        var seen = false
        repeat(6) {
            advance()
            if (until != null && !seen) seen = runCatching { assertMessageSent(until, who) }.isSuccess
        }
        return seen
    }

    private fun GameTestState.owed(p: Player): Boolean = p.vars[cacheTypes.varps.values.first { it.internalName == "hunllef_owed" }] != 0

    private fun GameTestScope.noKit(p: Player): Boolean {
        val kit = KIT.map { obj(it).id }.toSet()
        return p.inv.objs.none { it != null && it.id in kit } && p.worn.objs.none { it != null && it.id in kit }
    }

    private fun GameTestScope.count(name: String): Int = player.inv.count(obj(name))

    private fun GameTestScope.kit(): String = "inv ${player.inv.objs.mapNotNull { it?.let { o -> objTypes[o].internalName } }}"

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private fun GameTestState.varbit(name: String) = cacheTypes.varbits.values.first { it.internalName == name }

    private companion object {
        val START = CoordGrid(3032, 6120, 1)
        val SPAWN = CoordGrid(1909, 5686, 1)
        /** The lethal shot's flight: it lands this many ticks after it is fired. */
        const val IN_FLIGHT = 3
        /**
         * A real killing blow: the npc hit script lands it, and its impact reports it. The boss toolkit comes along: it
         * binds every boss's hit too, so a second binding of his would fail here as it fails the boot. The arena script
         * puts him out at the entry and resets the room when it empties, as live.
         */
        val KILL_SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(HunllefGauntletScript::class, HunllefScript::class, NpcHitScript::class, BossToolkitScript::class, BossArenaScript::class)
        /** The lobby's reward chest (map probe). */
        val CHEST = CoordGrid(3027, 6123, 1)
        val WORN =
            listOf(
                Wearpos.Hat to "gauntlet_helmet_t1",
                Wearpos.Torso to "gauntlet_chestplate_t1",
                Wearpos.Legs to "gauntlet_platelegs_t1",
                Wearpos.RightHand to "gauntlet_ranged_t3",
            )
        val KIT =
            WORN.map { it.second } + listOf("gauntlet_magic_t3", "gauntlet_food", "gauntlet_vial_empty") + (1..4).map { "gauntlet_potion_$it" }
    }
}
