package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dragon Slayer II's wreck and the battle past it (180 on), strict (every live script), on the real map: the way back
 * to land (Brundt's Escape on the wreck) and the squares the battle uses, static and used by nothing else.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WreckPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
    }

    /**
     * Brundt's Escape on the wreck: "No" and a confirmation closed early leave the player on the wreck; "Yes" puts
     * them at Torfinn's dock with the stage kept, and Torfinn takes them back to the wreck. A relog on the wreck keeps
     * Brundt there.
     */
    @Test
    fun GameTestState.`dragon slayer ii brundt's escape takes the player from the wreck to rellekka (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2VoyagePlaythroughTest.VOYAGE_SCRIPTS) {
                onTheWreck()
                // His real world spawn (the quests' npcs.toml): staged, as playthroughs load no world spawns.
                worldNpc(BRUNDT, Ds2VoyageHooks.WRECK_BRUNDT)
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_NO), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                npcOp(BRUNDT, "Escape", at = Ds2VoyageHooks.WRECK_BRUNDT, closeAt = CloseAt.AfterPages(0))
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                relogHere()
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Voyage.WRECKED)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Voyage.WRECKED)
            }
        )
    }

    /**
     * The battle's squares (the wrecks, Varrock's grand ship and Galvek's, x 1600-1727, z 5632-5759) are the map's own
     * and used by nothing else: no spawn file of any module puts an npc in them but the quest's Brundt, and his tile and
     * the wreck's are loaded and walkable on the server's collision.
     */
    @Test
    fun GameTestState.`dragon slayer ii the battle's squares are static and used by nothing else`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val content = File(repoRoot, "content")
        val spawns =
            content.walkTopDown()
                .filter { it.isFile && it.extension == "toml" && "${File.separator}src${File.separator}main${File.separator}" in it.path }
                .flatMap { file -> spawnsIn(file).map { it to file.name } }
                .toList()
        check(spawns.isNotEmpty()) { "no spawn files read under $content" }
        val inside = spawns.filter { (s, _) -> s.second.x in SQUARES_X && s.second.z in SQUARES_Z }
        val others = inside.filter { (s, _) -> s.first != BRUNDT || s.second != Ds2VoyageHooks.WRECK_BRUNDT }
        assertTrue(others.isEmpty()) { "spawns in the battle's squares: ${others.map { (s, f) -> "${s.first}@${s.second} ($f)" }}" }
        assertTrue(inside.size == 1) { "Brundt's wreck spawn: ${inside.size} rows" }
        for (tile in listOf(Ds2VoyageHooks.WRECK, Ds2VoyageHooks.WRECK_BRUNDT)) {
            assertTrue(real.isZoneAllocated(tile.x, tile.z, tile.level)) { "no map at $tile" }
            assertTrue(real[tile.x, tile.z, tile.level] and BLOCKED == 0) { "$tile is blocked" }
        }
    }

    /** (npc, tile) of each `[[spawn]]` row of a spawn file (npc then coords 'level_mx_mz_lx_lz'). */
    private fun spawnsIn(file: File): List<Pair<String, CoordGrid>> {
        val out = ArrayList<Pair<String, CoordGrid>>()
        var npc: String? = null
        for (line in file.readLines()) {
            NPC.find(line)?.let { npc = it.groupValues[1] }
            val c = COORDS.find(line) ?: continue
            val name = npc ?: continue
            val (level, mx, mz, lx, lz) = c.destructured
            out += name to CoordGrid(mx.toInt() * 64 + lx.toInt(), mz.toInt() * 64 + lz.toInt(), level.toInt())
            npc = null
        }
        return out
    }

    private fun PlaythroughBuilder.onTheWreck() {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2", Ds2Voyage.WRECKED)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        standAt(Ds2VoyageHooks.WRECK, teleport = true)
        expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
    }

    companion object {
        const val BRUNDT = "ds2_fleet_brundt"
        /** The player walks up to Brundt for his op, so stays this close to the wreck's tile. */
        const val NEAR_BRUNDT = 4
        val SQUARES_X = 1600..1727
        val SQUARES_Z = 5632..5759
        const val BLOCKED = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        const val QUEST_RES = "content/quests/src/main/resources/org/rsmod/content/quests"
        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        val COORDS = Regex("""^coords\s*=\s*'(\d+)_(\d+)_(\d+)_(\d+)_(\d+)'""")

        /** The checkout root (the test's working dir is the module dir or the root). */
        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, QUEST_RES).isDirectory }
                ?: error("No $QUEST_RES above ${System.getProperty("user.dir")}")
    }
}
