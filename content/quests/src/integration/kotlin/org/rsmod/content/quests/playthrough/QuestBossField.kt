package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * For the tests of one rule of a quest boss: a player with 99 health and no Auto Retaliate on an empty field, and [boss],
 * [distance] tiles to the east. He does nothing until [fightsPlayer]. [quest]: the script with his rules.
 */
internal fun GameTestState.onBossField(
    boss: String,
    quest: KClass<out PluginScript>,
    distance: Int = 1,
    block: GameTestScope.(Npc) -> Unit,
) = onBossField(boss, listOf(quest), distance, block)

/**
 * The same, for a test that needs more than one script. Something in the way goes into this test's own map with
 * [FieldMap.ditch]. The map of the booted server is every test's: what a test changes there on the field is taken out
 * again, also when it fails, and fails it.
 */
internal fun GameTestState.onBossField(
    boss: String,
    quest: List<KClass<out PluginScript>>,
    distance: Int = 1,
    block: GameTestScope.(Npc) -> Unit,
) {
    val field = CoordGrid(6400, 6400)
    val shared = collision
    val zones = (-16..16 step 8).flatMap { dx -> (-16..16 step 8).map { dz -> field.translate(dx, dz) } }
    fun leftBehind() = zones.filter { shared.isZoneAllocated(it.x, it.z, it.level) }
    val scripts = CombatScripts.scripts + listOf(FightWorld::class, TempSpawnsScript::class, FieldMap::class) + quest
    val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
    try {
        runInjectedGameTest(PlainQuestBossBaselineTest.Deps::class, modules, *scripts.toTypedArray()) {
            for (zone in zones) allocZoneCollision(zone)
            player.placeAt(field)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            player.setVarp(varps.option_nodef, 1)
            // In a new test world's first ticks everyone counts as just out of a fight, and an order to attack is dropped.
            advance(ticks = 20)
            block(spawnNpc(field.translate(distance, 0), npcTypes.values.first { it.internalName == boss }))
        }
        check(leftBehind().isEmpty()) { "the test changed the booted server's map on the field: use FieldMap.ditch" }
    } finally {
        for (zone in leftBehind()) shared.deallocateIfPresent(zone.x, zone.z, zone.level)
    }
}

/**
 * [boss] attacks the player, who stands there and can't die, for [ticks] ticks or until [done]. Returns what there was to
 * see in each tick, for the message of a failed check.
 */
internal fun GameTestScope.fightsPlayer(boss: Npc, ticks: Int, done: () -> Boolean = { false }): String {
    boss.infoProtocol = ShownNpcInfo
    val seen = ArrayList<String>()
    for (tick in 1..ticks) {
        if (boss.interaction == null) {
            boss.opPlayer2(player)
            seen += "$tick: told to attack"
        }
        player.setCurrentLevel(stats.hitpoints, 99)
        advance()
        seen += "$tick: he is ${boss.coords.chebyshevDistance(player.coords)} tiles away, the player has ${player.hitpoints} health"
        if (done()) break
    }
    return seen.joinToString("\n", prefix = "\n", postfix = "\n")
}

/** [boss] is left to himself for [ticks] ticks or until [done]: nobody tells him to attack and nobody hurts him. */
internal fun GameTestScope.leftToHimself(boss: Npc, ticks: Int, done: () -> Boolean = { false }) {
    boss.infoProtocol = ShownNpcInfo
    for (tick in 1..ticks) {
        player.setCurrentLevel(stats.hitpoints, 99)
        advance()
        if (done()) break
    }
}

/** An npc only acts on its own while somebody's client shows it; the test world has no clients. */
private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
    override fun isActive(): Boolean = true
}

/** The map of the test that is running: gone with its world. */
internal class FieldMap @Inject constructor(private val collision: CollisionFlagMap) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@FieldMap
    }

    companion object {
        private lateinit var current: FieldMap

        /** Nobody can walk on [tiles], but everybody sees over them, as over water. */
        fun ditch(tiles: List<CoordGrid>) {
            for (tile in tiles) current.collision.add(tile.x, tile.z, tile.level, CollisionFlag.BLOCK_WALK)
        }
    }
}
