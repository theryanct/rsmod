package org.rsmod.content.areas.misc.worldspawns

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.npc.hunt.NpcPlayerHuntProcessor
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Multinpc bases in combat: the world spawns the BASE type (Elvarg is `elvarg`, op-less, on varp
 * dragonquest -> `elvarg_alive` with Attack), and every combat check must use the child the
 * player's vars resolve to (Ryan: "You can't attack this npc." at Elvarg). One npc may look
 * different to different players, so the checks are per player.
 *
 * The sweep covers the whole class: every spawned multinpc base (all npc spawn tomls) with any
 * Attack child, at every multivar value the cache's children cover. Known exceptions live in
 * `multinpc_combat_baseline.tsv` with a reason; it only shrinks (a fixed entry must be removed).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MultiNpcCombatTest {
    @Test
    fun GameTestState.`elvarg aggroes on the player who sees elvarg_alive, not after the quest`() =
        runInjectedGameTest(Deps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            val elvarg = npcType("elvarg")
            val alive = npcType("elvarg_alive")
            val varp = checkNotNull(cacheTypes.varps[elvarg.multiVarp]) { "elvarg multivar" }
            // Her fight (content/bosses SelfStartingBosses) isn't loaded here: give the child (not the base) a hunt mode.
            NpcHuntRules.setHunt(alive.id, huntmodes.constant_melee.id, HUNT_RANGE)
            try {
                setupPlayer(PLAYER_SPOT)
                val npc = spawnBeside(elvarg)
                player.vars.backing[varp.id] = 8
                assertTrue(hunts(deps, npc), "Elvarg (dragonquest 8 = elvarg_alive) never hunted")
                npc.huntPlayer = PlayerUid.NULL
                // Quest done: the child is none (elvarg is gone for this player).
                player.vars.backing[varp.id] = 10
                assertTrue(!hunts(deps, npc), "Elvarg hunted a player who no longer sees her")
                deps.npcs.del(npc)
            } finally {
                NpcHuntRules.clearHunt(alive.id)
            }
        }

    /**
     * rsmod-backlog#1378: the hunt above picks the player, but the game's own ticks must also start
     * the attack. NpcHuntProcessor read the base's hunt mode (null) and never acted on the target.
     */
    @Test
    fun GameTestState.`a multinpc whose child is aggressive attacks on sight in real ticks`() =
        runInjectedGameTest(Deps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            val elvarg = npcType("elvarg")
            val alive = npcType("elvarg_alive")
            val varp = checkNotNull(cacheTypes.varps[elvarg.multiVarp]) { "elvarg multivar" }
            NpcHuntRules.setHunt(alive.id, huntmodes.constant_melee.id, HUNT_RANGE)
            try {
                setupPlayer(PLAYER_SPOT.translate(0, 120))
                player.vars.backing[varp.id] = 8
                val npc = spawnBeside(elvarg)
                var ticks = 0
                while (npc.interaction == null && ticks++ < REAL_TICKS) advance(ticks = 1)
                assertTrue(npc.interaction != null) {
                    "Elvarg (elvarg_alive aggressive) never started an attack in $REAL_TICKS ticks " +
                        "(huntPlayer ${npc.huntPlayer}, huntClock ${npc.huntClock})"
                }
                deps.npcs.del(npc)
            } finally {
                NpcHuntRules.clearHunt(alive.id)
            }
        }

    @Test
    fun GameTestState.`sweep multinpc spawns - attack op`() =
        runInjectedGameTest(Deps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            setupPlayer(PLAYER_SPOT.translate(0, 40))
            // No aggression here: only the player's own Attack op starts combat.
            player.setFeature(Feature.MonsterAggression, false)
            val failures = sortedSetOf<String>()
            val passedYes = mutableSetOf<String>()
            for (case in sweepCases()) {
                player.setCurrentLevel(stats.hitpoints, 99)
                player.actionDelay = -1
                setMultiVar(cacheTypes, case.base, case.value)
                val npc = spawnBeside(case.base)
                player.opNpc2(npc)
                // PvN combat sets the next attack delay on the swing (canAttack passed).
                var ticks = 0
                while (player.actionDelay == -1 && ticks++ < ATTACK_TICKS) advance(ticks = 1)
                val attacked = player.actionDelay != -1
                val expected = case.child.isAttack()
                if (attacked != expected) failures += case.row("attack", expected, attacked)
                if (attacked && expected) passedYes += "${case.base.internalName}@${case.value}"
                player.clearInteraction()
                player.resetFaceEntity()
                deps.npcs.del(npc)
                advance(ticks = 1)
            }
            player.setFeature(Feature.MonsterAggression, true)
            // Positive control (never baselined): the Elvarg case Ryan hit must swing.
            assertTrue("elvarg@8" in passedYes) {
                "Elvarg at dragonquest 8 was not attacked: $failures"
            }
            assertBaseline("attack", failures)
        }

    @Test
    fun GameTestState.`sweep multinpc spawns - aggression`() =
        runInjectedGameTest(Deps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            WikiAggression.apply(cacheTypes.npcs.values)
            setupPlayer(PLAYER_SPOT.translate(0, 80))
            val failures = sortedSetOf<String>()
            var passedYes = 0
            for (case in sweepCases()) {
                setMultiVar(cacheTypes, case.base, case.value)
                val npc = spawnBeside(case.base)
                val expected = case.child.isAttack() && (case.child.isHunting() || npc.isHunting())
                val hunted = hunts(deps, npc)
                if (hunted != expected) failures += case.row("aggro", expected, hunted)
                if (hunted && expected) passedYes++
                deps.npcs.del(npc)
            }
            // Positive control (never baselined): Wiki-aggressive children (doomion_vis, ...) hunt.
            assertTrue(passedYes > 0) { "no multinpc child hunted at all: $failures" }
            assertBaseline("aggro", failures)
        }

    private data class Case(
        val base: UnpackedNpcType,
        val value: Int,
        val child: UnpackedNpcType?,
    ) {
        fun row(check: String, expected: Boolean, actual: Boolean): String =
            "${base.internalName}\t$value\t$check\t${child?.internalName ?: "none"}\t" +
                "expected=${yesNo(expected)}\tactual=${yesNo(actual)}"

        private fun yesNo(value: Boolean): String = if (value) "yes" else "no"
    }

    private fun GameTestState.sweepCases(): List<Case> {
        val byName = cacheTypes.npcs.values.associateBy { it.internalName }
        val cases = mutableListOf<Case>()
        for (name in spawnedNpcNames()) {
            val base = byName[name] ?: continue
            if (base.multiNpc.isEmpty() && base.multiNpcDefault <= 0) continue
            val values = base.multiNpc.indices.toMutableList()
            if (base.multiNpcDefault > 0) values += base.multiNpc.size
            val children = values.associateWith { child(base, it) }
            if (children.values.none { it.isAttack() }) continue
            for ((value, child) in children) {
                if (value <= maxVarValue(base)) cases += Case(base, value, child)
            }
        }
        assertTrue(cases.isNotEmpty(), "no multinpc spawns with an Attack child found")
        return cases
    }

    private fun GameTestState.child(base: UnpackedNpcType, value: Int): UnpackedNpcType? {
        val id =
            if (value in base.multiNpc.indices) base.multiNpc[value].toInt() and 0xFFFF
            else base.multiNpcDefault
        return if (id < 0) null else cacheTypes.npcs[id]
    }

    private fun GameTestState.maxVarValue(base: UnpackedNpcType): Long {
        if (base.multiVarp >= 0) return Int.MAX_VALUE.toLong()
        val varBit = cacheTypes.varbits[base.multiVarBit] ?: return -1
        return (1L shl (varBit.msb - varBit.lsb + 1)) - 1
    }

    private fun GameTestScope.setMultiVar(types: TypeListMap, base: UnpackedNpcType, value: Int) {
        if (base.multiVarp >= 0) {
            val varp = types.varps[base.multiVarp] ?: return
            player.vars.backing[varp.id] = value
            return
        }
        val varBit = types.varbits[base.multiVarBit] ?: return
        val width = varBit.msb - varBit.lsb + 1
        val mask = if (width >= 32) -1 else (1 shl width) - 1
        val baseId = varBit.baseVar.id
        val packed = player.vars.backing.getOrDefault(baseId, 0)
        player.vars.backing[baseId] =
            (packed and (mask shl varBit.lsb).inv()) or ((value and mask) shl varBit.lsb)
    }

    private fun GameTestScope.setupPlayer(coords: CoordGrid) {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) {
            allocZoneCollision(coords.translate(dx, dz))
        }
        player.placeAt(coords)
        player.appearance.combatLevel = 0
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        // Slayer monsters' level gate is a separate (correct) refusal: out of the sweep.
        player.setBaseLevel(stats.slayer, 99)
        player.setCurrentLevel(stats.slayer, 99)
        // Past the single-way `lastcombat` delay on a fresh map clock (hunt checkNotCombat).
        advance(ticks = 10)
    }

    /** [type] spawned with its east edge touching the player (melee distance). */
    private fun GameTestScope.spawnBeside(type: UnpackedNpcType): Npc {
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        // Hunt pauses while no client observes the npc; the test has no npc-info client.
        npc.infoProtocol = ObservedNpcInfo
        return npc
    }

    /** The real player hunt, run until it picks the (only) player or gives up. */
    private fun GameTestScope.hunts(deps: Deps, npc: Npc): Boolean {
        repeat(HUNT_ATTEMPTS) {
            npc.huntClock = Int.MAX_VALUE / 2
            deps.hunt.process(npc)
            if (npc.huntPlayer == player.uid) return true
        }
        return false
    }

    private fun GameTestState.npcType(name: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == name }

    private fun UnpackedNpcType?.isAttack(): Boolean =
        this?.op?.getOrNull(1)?.equals("Attack", ignoreCase = true) == true

    private fun UnpackedNpcType?.isHunting(): Boolean =
        this != null &&
            NpcHuntRules.huntMode(id, huntMode) != null &&
            NpcHuntRules.huntRange(id, huntRange) > 0

    private fun Npc.isHunting(): Boolean = huntMode != null && huntRange > 0

    private fun assertBaseline(check: String, failures: Set<String>) {
        val baseline = loadBaseline().filterKeys { it.split('\t')[2] == check }
        val keyOf = { row: String -> row.split('\t').take(3).joinToString("\t") }
        val failingKeys = failures.associateBy(keyOf)
        val newFailures = failingKeys.filterKeys { it !in baseline }.values
        val fixed = baseline.keys.filter { it !in failingKeys }
        println("MultiNpcCombatTest[$check]: ${failures.size} failures (npc, value, check, child):")
        failures.forEach { println("  $it") }
        assertTrue(newFailures.isEmpty() && fixed.isEmpty()) {
            "multinpc $check: ${newFailures.size} new failures (fix, or add to $BASELINE with a " +
                "reason):\n" +
                newFailures.joinToString("\n") +
                "\n${fixed.size} baseline rows now pass (remove them from $BASELINE):\n" +
                fixed.joinToString("\n") +
                "\nall ${failures.size} failures:\n" +
                failures.joinToString("\n")
        }
    }

    /** `npc \t value \t check \t reason` rows keyed by the first three columns. */
    private fun loadBaseline(): Map<String, String> {
        val file = File(repoRoot(), BASELINE)
        if (!file.isFile) return emptyMap()
        return file
            .readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val parts = line.split('\t')
                parts.take(3).joinToString("\t") to parts.drop(3).joinToString("\t")
            }
    }

    private fun spawnedNpcNames(): Set<String> {
        val content = File(repoRoot(), "content")
        val names = sortedSetOf<String>()
        content
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && it.name.startsWith("npcs") }
            .filter { it.invariantSeparatorsPath.contains("/src/main/resources/") }
            .forEach { file ->
                for (match in NPC_LINE.findAll(file.readText())) names += match.groupValues[1]
            }
        assertTrue(names.size > 1000, "only ${names.size} spawned npc names in $content")
        return names
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "no settings.gradle.kts above the working directory" }
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    class Deps @Inject constructor(val hunt: NpcPlayerHuntProcessor, val npcs: NpcRegistry)

    /** One AttackStyles/AttackTypes per test, so the scripts that load them feed combat. */
    private object CombatTestModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            // PvN combat reads MagicSpellRegistry (the live server's module inits it first).
            install(MagicSpellModule())
        }
    }

    private companion object {
        const val BASELINE =
            "content/areas/misc/world-spawns/src/integration/resources/multinpc_combat_baseline.tsv"
        const val HUNT_RANGE = 8
        const val HUNT_ATTEMPTS = 40
        /** Real game ticks for an aggressive npc beside the player to start its attack. */
        const val REAL_TICKS = 20
        /** The op, any walk to melee range (a Wiki wander step) and the swing. */
        const val ATTACK_TICKS = 8
        val NPC_LINE = Regex("""^\s*npc\s*=\s*['"]([^'"]+)['"]""", RegexOption.MULTILINE)

        /** Off the real map (no terrain or locs): the test allocates empty, walkable zones. */
        val PLAYER_SPOT = CoordGrid(6400, 6400)

        /** PvNCombatScript is internal to api:combat:combat-scripts; load it by name. */
        @Suppress("UNCHECKED_CAST")
        fun script(name: String): kotlin.reflect.KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin
                as kotlin.reflect.KClass<out PluginScript>

        val COMBAT_SCRIPTS =
            arrayOf(
                script("PvNCombatScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
            )
    }
}
