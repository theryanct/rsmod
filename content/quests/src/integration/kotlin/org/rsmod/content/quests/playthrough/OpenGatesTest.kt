package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The gates and doors of `loc_transports_open.tsv` (theryanct/rsmod-backlog#1313), clicked for real: every
 * live script loaded, the map's own objects. Each opens from every side it lists, and a quest door
 * stays shut until its quest is finished.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OpenGatesTest {
    private class Door(val id: Int, val op: String, val from: CoordGrid, val to: CoordGrid, val quest: String?)

    @Test
    fun GameTestState.`every listed gate and door takes the player through`() = world { bot ->
        val shut =
            doors().mapNotNull { door ->
                door.quest?.let { player.setQuestState(quest(it), quest(it).complete) }
                val at = bot.open(door)
                if (at == door.to) null else "${door.id} from ${door.from}: at $at, not ${door.to}"
            }
        check(shut.isEmpty()) { "${shut.size} stay shut:\n" + shut.joinToString("\n") }
    }

    @Test
    fun GameTestState.`a quest door stays shut until its quest is finished`() = world { bot ->
        val gated = doors().filter { it.quest != null }
        check(gated.map { it.quest }.toSet() == setOf("Biohazard", "The Grand Tree", "Desert Treasure I")) { "quest doors: ${gated.map { it.quest }}" }
        val early = ArrayList<String>()
        for (door in gated) {
            val quest = quest(checkNotNull(door.quest))
            for (state in listOf(0, quest.complete - 1)) {
                player.setQuestState(quest, state)
                val at = bot.open(door)
                if (at != door.from) early += "${door.id} at ${quest.name} $state: ${door.from} -> $at"
            }
        }
        check(early.isEmpty()) { "${early.size} open too early:\n" + early.joinToString("\n") }
    }

    /** What the shut doors blocked: a new player couldn't start The Grand Tree. */
    @Test
    fun GameTestState.`a new player walks in through the stronghold's gate to king narnode`() = world { bot ->
        bot.run("tele 2461 3382 0")
        bot.run("loc gnome_areagate Open")
        check(player.coords == CoordGrid(2461, 3385, 0)) { "the gate left the player at ${player.coords}" }
        bot.run("walk 2465 3491")
        check(player.coords == CoordGrid(2465, 3491, 0)) { "no way to the Grand Tree: ${player.coords}" }
        bot.run("loc treedoorl Open")
        check(player.coords == CoordGrid(2465, 3493, 0)) { "the tree's door left the player at ${player.coords}" }
        val talk = bot.run("npc grandtree_narnode_2ops Talk-to")
        check("King Narnode" in talk) { "no talk with King Narnode: $talk" }
    }

    @Test
    fun GameTestState.`a player put inside the stronghold or beside king narnode can go on`() = world { bot ->
        bot.run("tele 2461 3385 0")
        bot.run("walk 2465 3491")
        check(player.coords == CoordGrid(2465, 3491, 0)) { "from inside the gate: ${player.coords}" }
        bot.run("tele 2465 3493 0")
        val talk = bot.run("npc grandtree_narnode_2ops Talk-to")
        check("King Narnode" in talk) { "no talk with King Narnode: $talk" }
    }

    private class Bot(val scope: GameTestScope, val session: BotSession) {
        fun run(line: String): String = session.handle(line).also { repeat(3) { scope.advance() } }

        /** Clicks the listed op on [door]'s own object from its origin; where the player ends up. */
        fun open(door: Door): CoordGrid {
            session.handle("close")
            session.handle("tele ${door.from.x} ${door.from.z} ${door.from.level}")
            val name = checkNotNull(scope.locTypes.types[door.id]?.internalName) { "no name for ${door.id}" }
            run("loc $name ${door.op}")
            return scope.player.coords
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                for (door in doors()) {
                    val near = (-8..8 step 8).flatMap { dx -> (-8..8 step 8).map { dz -> ZoneKey.from(door.from.translate(dx, dz)) } }
                    check(near.any { zone -> real.findAll(zone).any { it.id == door.id } }) { "${door.id} isn't near ${door.from} on the map" }
                }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                body(Bot(this, session))
            }
        } finally {
            PlaythroughMode.reset()
            PlaythroughMode.strict = strict
        }
    }

    private fun quest(name: String): QuestDef = BuiltQuests.all.first { it.name == name }

    private fun doors(): List<Door> {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream(OPEN)) { "$OPEN not found" }.bufferedReader().use { it.readText() }
        val rows = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        check(rows.size >= 32) { "only ${rows.size} rows in $OPEN" }
        return rows.map { p ->
            val n = p.subList(2, 8).map { it.toInt() }
            val gate = p.getOrNull(11)?.ifBlank { null }
            check(gate == null || gate.startsWith("quest:")) { "a gate this test doesn't know: $gate" }
            Door(p[0].toInt(), p[1], CoordGrid(n[0], n[1], n[2]), CoordGrid(n[3], n[4], n[5]), gate?.removePrefix("quest:"))
        }
    }

    private companion object {
        const val OPEN = "org/rsmod/content/generic/locs/transports/loc_transports_open.tsv"
    }
}
