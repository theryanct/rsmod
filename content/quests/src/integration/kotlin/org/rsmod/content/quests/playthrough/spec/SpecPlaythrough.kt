package org.rsmod.content.quests.playthrough.spec

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.toml.TomlFactory
import kotlin.reflect.KClass
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.playthrough.CloseAt
import org.rsmod.content.quests.playthrough.Playthrough
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.playthrough.packageScripts
import org.rsmod.content.quests.playthrough.playthrough
import org.rsmod.content.quests.playthrough.runPlaythrough
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The shared harness generated spec playthroughs call (stream C, QUEST_SCHEMA.md `[test]`).
 *
 * A generated test is one call:
 * ```
 * @Test
 * fun GameTestState.`imp catcher spec playthrough`() =
 *     runSpecPlaythrough("imp_catcher", IMP_CATCHER, ImpCatcher::class) { spec ->
 *         talk("wizard_mizgog_quest", at = spec.npcAt("wizard_mizgog_quest"), options = listOf("Give me a quest please.", "Yes."))
 *         expectState(1)
 *         ...
 *     }
 * ```
 * The steps are the ordinary [PlaythroughBuilder] DSL. The harness adds what today's reds taught
 * every hand-written playthrough to add by hand:
 * - the standard runner script list ([DEFAULT_SCRIPTS]: player/npc hits, deaths, temp spawns)
 *   next to the anchor, plus the spec's `[test].scripts`, so a kill or a TempSpawns npc is never
 *   silently dropped (Troll Romance / WLB / Myreque "did not die within 50 ticks", 11-30);
 * - the player starts on `[test].start` ([SpecTest.start]);
 * - npcs are named at their REAL toml spawn ([SpecTest.npcAt], from `[test].npc_at`): the runner
 *   snaps to a spawn within 12 tiles, so a made-up tile finds the wrong npc or none (worldNpc
 *   snapping, DttD's Zanik 12-08);
 * - kills credit the player (hero points), or NpcKilledEvent never fires: use `kill(...)` /
 *   `killSpawned(...)` (credit on by default), never a bare queued hit (FC tests 12-08);
 * - two-way locs (gates, doors, boulders) name the side: `locOp(..., from = ...)` (Legends
 *   boulders, 12-07). [SpecTest.side] builds that tile.
 * - every PluginScript in the anchor's package is loaded too (its hook scripts, QuestSpecHooks
 *   registrations, helper scripts), so a `hook:` never runs against an unloaded script;
 * - quest-npc ops and kills go through [questNpcOp] / [questKill]: scripted = true by default
 *   (quests integration tests can't see main `internal` refs and look npcs up by name; npcOp
 *   needs scripted = true for quest npcs, 12-08).
 */
object SpecPlaythrough {
    /** Scripts every spec playthrough loads besides the anchor and `[test].scripts`. */
    val DEFAULT_SCRIPTS: List<KClass<out PluginScript>> =
        listOf(
            org.rsmod.api.hit.plugin.PlayerHitScript::class,
            org.rsmod.api.hit.plugin.NpcHitScript::class,
            org.rsmod.api.death.plugin.NpcDeathScript::class,
            org.rsmod.content.quests.framework.blocks.TempSpawnsScript::class,
        )

    private const val DIR = "/org/rsmod/content/quests/specs"
    private val mapper = ObjectMapper(TomlFactory())

    /** The `[test]` table of spec [key]. */
    fun test(key: String): SpecTest {
        val stream =
            SpecPlaythrough::class.java.getResourceAsStream("$DIR/$key.toml")
                ?: error("quest spec $key.toml is not on the test classpath ($DIR)")
        @Suppress("UNCHECKED_CAST")
        val data = stream.use { mapper.readValue(it, Map::class.java) as Map<String, Any?> }
        @Suppress("UNCHECKED_CAST")
        val test = data["test"] as? Map<String, Any?> ?: emptyMap()
        @Suppress("UNCHECKED_CAST")
        val npcAt = (test["npc_at"] as? Map<String, Any?>).orEmpty().mapValues { (n, v) -> tile(v, "[test].npc_at.$n") }
        @Suppress("UNCHECKED_CAST")
        val scripts = (test["scripts"] as? List<Any?>).orEmpty().map { it.toString() }
        @Suppress("UNCHECKED_CAST")
        val locAt = (test["loc_at"] as? Map<String, Any?>).orEmpty().mapValues { (n, v) -> tile(v, "[test].loc_at.$n") }
        return SpecTest(key, test["start"]?.let { tile(it, "[test].start") }, npcAt, scripts, locAt)
    }

    /** `[test].scripts` names (simple or qualified class names) resolved against the classpath. */
    @Suppress("UNCHECKED_CAST")
    fun resolveScripts(names: List<String>): List<KClass<out PluginScript>> =
        names.map { name ->
            val cls =
                runCatching { Class.forName(name) }.getOrNull()
                    ?: DEFAULT_SCRIPTS.firstOrNull { it.simpleName == name }?.java
                    ?: error("[test].scripts: '$name' is not a class on the test classpath (give the qualified name)")
            require(PluginScript::class.java.isAssignableFrom(cls)) { "[test].scripts: '$name' is not a PluginScript" }
            (cls as Class<out PluginScript>).kotlin
        }

    private fun tile(v: Any?, where: String): CoordGrid {
        val xs = (v as? List<*>)?.map { (it as Number).toInt() } ?: error("$where must be [x, z, level]")
        require(xs.size == 3) { "$where must be [x, z, level], got $xs" }
        return CoordGrid(xs[0], xs[1], xs[2])
    }
}

/** A spec's `[test]` table: where the playthrough starts and where its npcs really stand. */
class SpecTest(
    val key: String,
    /** `[test].start`; null when the spec has none (speclint warns). */
    val start: CoordGrid?,
    val npcAt: Map<String, CoordGrid>,
    val scripts: List<String>,
    /** `[test].loc_at` (v5 extension 4): where a loc the spec interacts with stands, for SpecPlayer. */
    val locAt: Map<String, CoordGrid> = emptyMap(),
) {
    /** The real spawn tile of [npc] from `[test].npc_at` (fails loudly when the spec doesn't list it). */
    fun npcAt(npc: String): CoordGrid =
        npcAt[npc] ?: throw AssertionError("$key: [test].npc_at has no '$npc'; add its real npcs.toml tile")

    /** The tile [dx], [dz] from [at]: the side to stand on for a two-way loc (`locOp(from = ...)`). */
    fun side(at: CoordGrid, dx: Int, dz: Int): CoordGrid = at.translate(dx, dz)
}

/**
 * Builds the [Playthrough] for spec [key]: [quest] and [anchor] are the spec's Kotlin anchor
 * (its `QuestDef` and script), [extra] any scripts beyond [SpecPlaythrough.DEFAULT_SCRIPTS] and
 * `[test].scripts`. [steps] gets the spec's [SpecTest].
 */
fun specPlaythrough(
    key: String,
    quest: QuestDef,
    anchor: KClass<out PluginScript>,
    vararg extra: KClass<out PluginScript>,
    steps: PlaythroughBuilder.(spec: SpecTest) -> Unit,
): Playthrough {
    val spec = SpecPlaythrough.test(key)
    val scripts =
        (listOf(anchor) + extra + SpecPlaythrough.DEFAULT_SCRIPTS + SpecPlaythrough.resolveScripts(spec.scripts) +
                packageScripts(anchor.java.packageName))
            .distinct()
            .toTypedArray()
    return playthrough(quest, *scripts) {
        spec.start?.let { standAt(it, teleport = true) }
        steps(spec)
    }
}

/** Runs [specPlaythrough] (the entry point generated tests call). */
fun GameTestState.runSpecPlaythrough(
    key: String,
    quest: QuestDef,
    anchor: KClass<out PluginScript>,
    vararg extra: KClass<out PluginScript>,
    steps: PlaythroughBuilder.(spec: SpecTest) -> Unit,
) = runPlaythrough(specPlaythrough(key, quest, anchor, *extra, steps = steps))

/** [PlaythroughBuilder.npcOp] on a quest npc: scripted = true unless told otherwise. */
fun PlaythroughBuilder.questNpcOp(
    npc: String,
    op: String,
    options: List<String> = emptyList(),
    at: CoordGrid? = null,
    expectDialogue: Boolean = true,
    closeAt: CloseAt? = null,
    from: CoordGrid? = null,
    scripted: Boolean = true,
) = npcOp(npc, op, options = options, at = at, expectDialogue = expectDialogue, closeAt = closeAt, from = from, scripted = scripted)

/** [PlaythroughBuilder.kill] of a quest npc: credited (hero points, so NpcKilledEvent fires) and scripted. */
fun PlaythroughBuilder.questKill(npc: String, at: CoordGrid? = null, scripted: Boolean = true) = kill(npc, at = at, scripted = scripted)
