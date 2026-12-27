package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import java.io.File
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.interact.InteractionOp
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 8, the end (28 -> 36), strict, on the real map: while the Moons are out Jessamine, Attala and
 * the builders say their piece and nothing moves; once all three are subdued Jessamine's "Did you do it?" is 30, Zuma's
 * (or the builders') "Finishing up" talk is 31 and Eyatlalli's thanks complete the quest. A chat closed part-way and a
 * relog keep the stage reached; after the quest Jessamine and the builders have their post-quest lines.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsFinishPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons from the moons subdued to the quest's end and after`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheMonolith(PerilousMoons.TO_MOONS)
                // The Moons still out: their lines, no stage.
                talk(JESS_VIS, at = JESS)
                talk(ATTALA_VIS, at = ATTALA)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.TO_MOONS)
                // All three subdued: Jessamine, then Zuma, then Eyatlalli.
                for (dead in MOONS_DEAD) setVarbit(dead, 1)
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.MOONS_DONE)
                talk(ATTALA_VIS, at = ATTALA)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.ZUMA_DONE)
                talk(ZUMA_VIS, at = ZUMA)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.ZUMA_DONE)
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectComplete()
                // After the quest the antechamber shows Jessamine and the builders only: the cache's Attala, Zuma
                // and Eyatlalli forms there end at 31 and 35 (they move to Cam Torum, the Teomat and the shrine).
                standAt(JESS.translate(0, -2))
                talk(JESS_VIS, at = JESS)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectComplete()
                // Their post-quest places (the quests' npcs.toml), shown by the ending's completion vars.
                for ((base, at) in POST_SPAWNS) worldNpc(base, at)
                standAt(ATTALA_POST.translate(0, -2), teleport = true)
                talk(ATTALA_POST_VIS, at = ATTALA_POST, options = ATTALA_POST_OPTIONS)
                standAt(ZUMA_POST.translate(-1, 0), teleport = true)
                talk(ZUMA_POST_VIS, at = ZUMA_POST)
                standAt(EYATLALLI_POST.translate(-2, 0), teleport = true)
                talk(EYATLALLI_POST_VIS, at = EYATLALLI_POST, options = EYATLALLI_POST_OPTIONS)
                expectComplete()
            }
        )
    }

    /**
     * Every stage 0..36 as a player sees it: the post-quest Attala, Zuma and Eyatlalli nowhere before 36, each there with
     * Talk-to at 36 (the completion vars applied as every ending applies them), and then none of their quest forms, so
     * never two of one person.
     */
    @Test
    fun GameTestState.`perilous moons attala, zuma and eyatlalli show at their post-quest places only once it is done`() =
        runInjectedGameTest(Deps::class, null, PerilousMoons::class) { deps ->
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "pmoon_quest" }
            fun shown(name: String): String? {
                val base = cacheTypes.npcs.values.first { it.internalName == name }
                val child = deps.npcs.multiNpc(base, player.vars) ?: return null
                return child.internalName.takeIf { child.op.any { it.equals("Talk-to", ignoreCase = true) } }
            }
            val failures = mutableListOf<String>()
            for (state in 0..PerilousMoons.COMPLETE) {
                VarPlayerIntMapSetter.set(player, quest, state)
                if (state == PerilousMoons.COMPLETE) player.applyCompletionVars(PERILOUS_MOONS)
                for ((base, vis) in POST_FORMS) {
                    val seen = shown(base)
                    if (state < PerilousMoons.COMPLETE && seen != null) failures += "$base shows $seen at $state"
                    if (state == PerilousMoons.COMPLETE && seen != vis) failures += "$base shows $seen at 36, not $vis with Talk-to"
                }
                if (state == PerilousMoons.COMPLETE) {
                    for (base in QUEST_FORMS) shown(base)?.let { failures += "$base still shows $it at 36" }
                }
            }
            assertTrue(failures.isEmpty()) { failures.joinToString("\n") }
        }

    /**
     * Jessamine in the ruins, from every `[[spawn]]` file of the repo: at 0 none shows there, at 8 and at 36 (the quest
     * done) exactly one, and the one shown answers Talk-to. Before, the world spawns had a second, plain Jessamine on
     * the quest's tile, shown at every stage and silent.
     */
    @Test
    fun GameTestState.`perilous moons one jessamine in the ruins, and she answers, before during and after`() =
        runInjectedGameTest(Deps::class, null, PerilousMoons::class) { deps ->
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "pmoon_quest" }
            val here = ruinsJessamines()
            check(here.isNotEmpty()) { "no Jessamine spawn in the ruins in any spawn file" }
            val spawned = here.map { (name, at) -> spawnNpc(at, cacheTypes.npcs.values.first { it.internalName == name }) }
            val failures = mutableListOf<String>()
            for ((state, wanted) in listOf(0 to 0, PerilousMoons.MURALS to 1, PerilousMoons.COMPLETE to 1)) {
                VarPlayerIntMapSetter.set(player, quest, state)
                if (state == PerilousMoons.COMPLETE) player.applyCompletionVars(PERILOUS_MOONS)
                val shown =
                    spawned.mapNotNull { npc ->
                        val base = npc.type
                        val form = if (base.multiNpc.isEmpty() && base.multiNpcDefault <= 0) base else deps.npcs.multiNpc(base, player.vars)
                        form?.let { npc to it }
                    }
                if (shown.size != wanted) failures += "at $state: ${shown.size} shown, wanted $wanted: ${shown.map { "${it.second.internalName}@${it.first.coords}" }}"
                for ((npc, form) in shown) {
                    val slot = form.op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) }
                    if (slot != 0) failures += "at $state: ${form.internalName} has no Talk-to in op1: ${form.op.toList()}"
                    else if (!deps.npcs.hasOpTrigger(player, npc, InteractionOp.Op1)) failures += "at $state: ${form.internalName} at ${npc.coords} doesn't answer Talk-to"
                }
            }
            assertTrue(failures.isEmpty()) { failures.joinToString("\n") }
        }

    class Deps @Inject constructor(val npcs: NpcInteractions)

    @Test
    fun GameTestState.`perilous moons the end's talks closed part-way keep their stage`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheMonolith(PerilousMoons.TO_MOONS_2)
                for (dead in MOONS_DEAD) setVarbit(dead, 1)
                // Closed on Jessamine's first line: 30 already.
                talkAndClose(JESS_VIS, closeAfter = 1, at = JESS)
                expectState(PerilousMoons.MOONS_DONE)
                relogHere()
                expectState(PerilousMoons.MOONS_DONE)
                // The builders' "Finishing up" closed early: still 30, then Zuma's whole talk is 31.
                talkAndClose(BUILDERS_VIS, closeAfter = 2, at = BUILDERS)
                expectState(PerilousMoons.MOONS_DONE)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.ZUMA_DONE)
                // Eyatlalli closed part-way: not complete, and her next talk completes it.
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talkAndClose(EYATLALLI_VIS, closeAfter = 2, at = EYATLALLI)
                expectState(PerilousMoons.ZUMA_DONE)
                relogHere()
                expectState(PerilousMoons.ZUMA_DONE)
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectComplete()
            }
        )
    }

    /** [state] with the camps built and Attala's return var set, the antechamber's npcs out, by Jessamine. */
    private fun PlaythroughBuilder.atTheMonolith(state: Int) {
        forceState(state)
        for (camp in listOf("pmoon_camp_1", "pmoon_camp_2", "pmoon_camp_3")) setVarbit(camp, 1)
        setVarbit("pmoon_talisman_return_dialogue", 1)
        worldNpc("pmoon_jessica_dungeon", JESS)
        worldNpc("pmoon_attala_dungeon", ATTALA)
        worldNpc("pmoon_zuma_dungeon", ZUMA)
        worldNpc("pmoon_digsite_workers_noplank", BUILDERS)
        standAt(JESS.translate(0, -2), teleport = true)
    }

    private companion object {
        /** Every `[[spawn]]` of a Jessamine type (pmoon_jessica*) within [RUINS_RADIUS] of [JESS], from the content tomls. */
        fun ruinsJessamines(): List<Pair<String, CoordGrid>> {
            val world = "content/areas/misc/world-spawns/src/main/resources"
            val root =
                generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { File(it, world).isDirectory }
                    ?: error("No $world above ${System.getProperty("user.dir")}")
            return File(root, "content")
                .walkTopDown()
                .filter { it.isFile && it.extension == "toml" && "src${File.separator}main${File.separator}resources" in it.path }
                .flatMap { file -> SPAWN.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] } }
                .filter { (name, _) -> name.startsWith("pmoon_jessica") }
                .map { (name, coords) ->
                    val (level, mx, mz, lx, lz) = coords.split('_').map { it.toInt() }
                    name to CoordGrid(mx * 64 + lx, mz * 64 + lz, level)
                }
                .filter { (_, at) -> at.level == JESS.level && at.x in JESS.x - RUINS_RADIUS..JESS.x + RUINS_RADIUS && at.z in JESS.z - RUINS_RADIUS..JESS.z + RUINS_RADIUS }
                .toList()
        }

        val SPAWN = Regex("""npc\s*=\s*'([^']+)'\s*\r?\ncoords\s*=\s*'([^']+)'""")
        const val RUINS_RADIUS = 16

        const val JESS_VIS = "pmoon_jessica_vis"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val EYATLALLI_VIS = "pmoon_eyatlalli_vis"
        const val BUILDERS_VIS = "pmoon_digsite_workers_noplank_vis"
        val MOONS_DEAD = listOf("pmoon_boss_blue_dead", "pmoon_boss_blood_dead", "pmoon_boss_eclipse_dead")

        /** The quests' npcs.toml spawns (dungeon forms). */
        val JESS = CoordGrid(1440, 9639, 1)
        val ATTALA = CoordGrid(1433, 9632, 1)
        val ZUMA = CoordGrid(1447, 9632, 1)
        val EYATLALLI = CoordGrid(1445, 9639, 1)
        val BUILDERS = CoordGrid(1433, 9637, 1)

        /** After the quest (the quests' npcs.toml; Wiki maps): Attala's house, the Teomat upstairs, the shrine's east. */
        val ATTALA_POST = CoordGrid(1440, 9549, 1)
        val ZUMA_POST = CoordGrid(1458, 3193, 1)
        val EYATLALLI_POST = CoordGrid(1525, 9580, 0)
        const val ATTALA_POST_VIS = "cam_torum_attala_vis"
        const val ZUMA_POST_VIS = "zuma_teomat_vis"
        const val EYATLALLI_POST_VIS = "pmoon_eyatlalli_vis_postquest"
        val POST_SPAWNS =
            listOf("cam_torum_attala" to ATTALA_POST, "zuma_teomat" to ZUMA_POST, "pmoon_eyatlalli_postquest" to EYATLALLI_POST)
        val POST_FORMS =
            listOf(
                "cam_torum_attala" to ATTALA_POST_VIS,
                "zuma_teomat" to ZUMA_POST_VIS,
                "pmoon_eyatlalli_postquest" to EYATLALLI_POST_VIS,
            )
        /** Their quest forms (spawned in the quests' npcs.toml), gone by 36. */
        val QUEST_FORMS =
            listOf(
                "pmoon_attala_gates",
                "pmoon_attala_camtorum",
                "pmoon_attala_dungeon",
                "pmoon_zuma_gates",
                "pmoon_zuma_camtorum",
                "pmoon_zuma_dungeon",
                "pmoon_eyatlalli",
            )
        /** "Talking to Attalla" ends at "I'd better get going." (the menu comes back after each answer). */
        val ATTALA_POST_OPTIONS = listOf("How are things?", "So how long has Cam Torum been around?", "I'd better get going.")
        val EYATLALLI_POST_OPTIONS =
            listOf(
                "Do you ever get tired of guarding this place?",
                "This place is beautiful. I thought it was supposed to be a prison?",
                "Goodbye.",
            )
    }
}
