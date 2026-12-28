package org.rsmod.content.areas.misc.worldspawns

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.hit.plugin.hit_queues
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.script.onEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki-aggressive npcs hunt players and their hits land (Ryan 2026-11-29: at combat ~40s the
 * level-64 wolves south of West Ardougne, by the Khazard warlord, ignored him; nothing in the
 * cache sets a hunt mode). OSRS rule: an aggressive npc attacks a player whose combat level is at
 * most twice its own. Real cache types + aggressive_npcs.tsv ([WikiAggression.apply]), the real
 * NvP combat script, the real map: each npc starts 3+ tiles from the player on open ground south
 * of Ardougne, walks up (melee) or casts from range (magic) and the hit reaches the player's hit
 * queue and lands (the real PlayerHitScript applies it).
 *
 * Each test uses its own spot in the open field between the river and the Ardougne wall (checked
 * against the map's blocked terrain and locs): the collision map is shared by every test in the
 * JVM and npcs from an earlier test stay on it (their block-walk flags).
 */
@Execution(ExecutionMode.SAME_THREAD)
class WikiAggressionTest {
    @Test
    fun GameTestState.`level 64 wolf walks up to a level 40 player and hits`() =
        runInjectedGameTest(LaneDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            val wolf = aggressiveType("wolf")
            assertTrue(wolf.vislevel * 2 >= 40, "wolf level ${wolf.vislevel}")
            val npc = huntSetup(wolf, OWNER_LANE, distance = 5, playerLevel = 40)
            try {
                assertHitLands(npc)
                // constant_melee keeps hunting after a fight (cowardly would stop until respawn).
                assertTrue(npc.huntRange > 0, "wolf stopped hunting after its first target")
            } finally {
                deps.npcs.del(npc)
            }
        }

    @Test
    fun GameTestState.`level 92 greater demon walks up to a level 45 player and hits`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val demon = aggressiveType("greater_demon")
            assertTrue(demon.vislevel in 80..120, "greater demon level ${demon.vislevel}")
            val npc = huntSetup(demon, CoordGrid(2462, 3275), distance = 5, playerLevel = 45)
            assertHitLands(npc)
        }

    @Test
    fun GameTestState.`level 25 wolf hits a player at exactly twice its level`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val wolf = aggressiveType("pack_wolf_whiter")
            assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
            val npc =
                huntSetup(wolf, CoordGrid(2475, 3268), distance = 5, playerLevel = wolf.vislevel * 2)
            assertHitLands(npc)
        }

    @Test
    fun GameTestState.`level 25 wolf ignores a player over twice its level`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val wolf = aggressiveType("pack_wolf_whiter")
            assertTrue(wolf.vislevel in 1..62, "pack wolf level ${wolf.vislevel}")
            // One over 2x: left alone (no tolerance timer; the 2x rule alone).
            val level = wolf.vislevel * 2 + 1
            val npc = huntSetup(wolf, CoordGrid(2478, 3274), distance = 5, playerLevel = level)
            advance(ticks = HUNT_TICKS)
            assertTrue(hits.isEmpty(), "hit a player over 2x its level: $hits")
            assertEquals(null, npc.interaction, "targeted a player over 2x its level")
            restoreWander()
        }

    @Test
    fun GameTestState.`monster aggression toggled off leaves the player alone`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val wolf = aggressiveType("wolf")
            // ::features "Monster aggression" (default on): off = no monster picks this player.
            player.setFeature(Feature.MonsterAggression, false)
            val npc = huntSetup(wolf, CoordGrid(2465, 3272), distance = 5, playerLevel = 40)
            advance(ticks = HUNT_TICKS)
            assertTrue(hits.isEmpty(), "hit a player with monster aggression off: $hits")
            assertEquals(null, npc.interaction, "targeted a player with monster aggression off")
            player.setFeature(Feature.MonsterAggression, true)
            restoreWander()
        }

    @Test
    fun GameTestState.`a wolf someone else owns leaves the player alone, its owner it hunts`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val wolf = aggressiveType("wolf")
            // On the tile the level case uses (2478, 3274), not 2465, 3272 (manager, 12-28, on r65). Only whom it picks is
            // asserted here: the walk east from 2478 is not proven (r3 52391045996: it stopped at 2480, 3 tiles short).
            // The owner's wolf walking up and hitting is the next case, on a lane that works.
            val npc = huntSetup(wolf, CoordGrid(2478, 3274), distance = 5, playerLevel = 40)
            // NpcOwners (the Warriors' Guild armour): owned by a player out of its hunt range.
            val owner = registerPlayer(CoordGrid(2478, 3274).translate(0, 40))
            NpcOwners.claim(npc, owner, "Not yours.")
            try {
                advance(ticks = HUNT_TICKS)
                assertTrue(hits.isEmpty(), "hit a player who doesn't own it: $hits")
                assertEquals(null, npc.interaction, "targeted a player who doesn't own it")
                // Owned by the player in reach: hunted as any wolf.
                NpcOwners.claim(npc, player, "Not yours.")
                advanceUntil({ npc.interaction != null }, timeoutTicks = HUNT_TICKS) { "never picked its owner" }
                val target = (npc.interaction as? org.rsmod.game.interact.InteractionPlayer)?.target
                assertEquals(player, target, "hunted someone other than its owner: ${npc.interaction}")
            } finally {
                NpcOwners.release(npc)
                restoreWander()
            }
        }

    @Test
    fun GameTestState.`a wolf owned by the player in reach walks up to its owner and hits`() =
        runInjectedGameTest(LaneDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { deps ->
            val wolf = aggressiveType("wolf")
            // The level 64 wolf's lane, which walks: each case on it removes its wolf at the end, so the shared
            // collision map holds no wolf from the other case beside the player's tile.
            val npc = huntSetup(wolf, OWNER_LANE, distance = 5, playerLevel = 40)
            NpcOwners.claim(npc, player, "Not yours.")
            try {
                assertHitLands(npc)
            } finally {
                NpcOwners.release(npc)
                restoreWander()
                deps.npcs.del(npc)
            }
        }

    @Test
    fun GameTestState.`aggressive dark wizard casts at a level 30 player from range`() =
        runInjectedGameTest(NoDeps::class, CombatTestModule, *COMBAT_SCRIPTS) { _ ->
            val wizard = aggressiveType("bearded_dark_wizard")
            assertTrue(wizard.vislevel * 2 >= 30, "dark wizard level ${wizard.vislevel}")
            assertTrue(wizard.attackRange > 1, "dark wizard attack range ${wizard.attackRange}")
            val start = CoordGrid(2458, 3270)
            val ranged = huntmodes.constant_ranged.id
            val npc = huntSetup(wizard, start, distance = 5, playerLevel = 30, mode = ranged)
            assertHitLands(npc)
            // A caster fights from its attack range: it never had to walk up to melee distance.
            assertTrue(
                npc.coords.chebyshevDistance(player.coords) > 1,
                "dark wizard walked into melee range (${npc.coords} vs ${player.coords})",
            )
        }

    /**
     * rsmod-backlog#1360: the list skipped every npc with "quest" (and the like) in its name, also
     * ones the world spawns: the Sand Snake (`hosidiusquest_snake`, Wiki "Sand Snake": aggressive
     * Yes) waited to be attacked. And Wiki `hist` ids (old ids, now other npcs) made the emblem
     * trader (Mr Hyde's hist308) and the Abyssal Sire's sleeping stasis aggressive.
     */
    @Test
    fun GameTestState.`world-spawned quest npcs follow the Wiki, other npcs' old ids don't count`() {
        val types = cacheTypes.npcs.values
        WikiAggression.apply(types)
        fun hunts(name: String): Boolean {
            val type = types.first { it.internalName == name }
            val mode = NpcHuntRules.huntMode(type.id, type.huntMode)
            return mode != null && NpcHuntRules.huntRange(type.id, type.huntRange) > 0
        }
        assertTrue(hunts("hosidiusquest_snake"), "the Sand Snake is aggressive on the Wiki")
        assertTrue(hunts("wbr_bear"), "the Escape Caves grizzly bear is aggressive on the Wiki")
        for (name in listOf("emblem_trader", "abyssalsire_sire_stasis_sleeping", "kourend_protester", "ram_bartender")) {
            assertTrue(!hunts(name), "$name is aggressive only through another npc's old Wiki id")
        }
    }

    private fun GameTestState.aggressiveType(name: String): UnpackedNpcType {
        val types = cacheTypes.npcs.values
        val (applied, _) = WikiAggression.apply(types)
        assertTrue(applied > 1000, "aggressive_npcs.tsv applied only $applied types")
        return types.first { it.internalName == name }
    }

    private fun GameTestScope.huntSetup(
        type: UnpackedNpcType,
        npcCoords: CoordGrid,
        distance: Int,
        playerLevel: Int,
        mode: Int = huntmodes.constant_melee.id,
    ): Npc {
        hits.clear()
        // `distance` tiles east of the npc's south-west tile, which is where the hunt measures its
        // range from (Hunt.inHuntRange): at least 2 free tiles to walk for every size here.
        val playerCoords = npcCoords.translate(distance, 0)
        assertTrue(distance - type.size >= 2, "${type.internalName} starts next to the player")
        for (dx in -8..16 step 8) for (dz in -8..8 step 8) {
            allocZoneCollision(npcCoords.translate(dx, dz))
        }
        player.placeAt(playerCoords)
        player.appearance.combatLevel = playerLevel
        // Hold the npc on its spawn tile until it hunts: a Wiki wander range (WikiWanderRanges)
        // could walk it away first. Restored by restoreWander().
        wanderBefore[type.id] = NpcWanderRules.wanderRange(type.id, type.wanderRange)
        NpcWanderRules.setWanderRange(type.id, 0)
        val npc = spawnNpc(npcCoords, type)
        // Hunt pauses while no client observes the npc; the test has no npc-info client.
        npc.infoProtocol = ObservedNpcInfo
        assertEquals(mode, npc.huntMode, "${type.internalName} hunt mode")
        assertTrue(npc.huntRange >= distance, "${type.internalName} hunt range ${npc.huntRange}")
        return npc
    }

    private fun GameTestScope.assertHitLands(npc: Npc) {
        val hpBefore = player.hitpoints
        advanceUntil({ hits.isNotEmpty() }, timeoutTicks = HUNT_TICKS) {
            "${npc.type.internalName} (level ${npc.type.vislevel}) never hit a level " +
                "${player.combatLevel} player: npc at ${npc.coords} mode=${npc.mode} " +
                "interaction=${npc.interaction} huntRange=${npc.huntRange} " +
                "size=${npc.type.size}, player at ${player.coords}"
        }
        val hit = hits.first()
        assertEquals(npc, hit.npc, "hit from another npc: $hit")
        assertEquals(player, hit.target, "hit on another player: $hit")
        // The hit sits on the player's hit queue until it lands (PlayerHitScript), then hp drops.
        advanceUntil({ hit_queues.standard !in player.queueList }, timeoutTicks = 10) {
            "the ${npc.type.internalName} hit never landed (still queued)"
        }
        val damage = minOf(hpBefore, hit.damage)
        assertEquals(hpBefore - damage, player.hitpoints, "hit $damage not applied")
        restoreWander()
    }

    private fun restoreWander() {
        for ((id, range) in wanderBefore) NpcWanderRules.setWanderRange(id, range)
        wanderBefore.clear()
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    /** Records every npc attack roll (NvPCombat's NpcAttackHitEvent); the real PlayerHitScript
     * lands the queued hit. */
    class HitRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { hits += this }
        }
    }

    class NoDeps @Inject constructor()

    /** For the cases that share [OWNER_LANE]: each removes its wolf from the shared collision map at its end. */
    class LaneDeps @Inject constructor(val npcs: NpcRegistry)

    /** One AttackStyles/AttackTypes per test, so the scripts that load them feed NvP accuracy. */
    private object CombatTestModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** Past the single-way `lastcombat` delay on a fresh map clock, the walk and the swing. */
        const val HUNT_TICKS = 60

        /** The level 64 wolf's start (its walk east to the player is proven green). */
        val OWNER_LANE: CoordGrid = CoordGrid(2465, 3272)

        /** NvPCombatScript is internal to api:combat:combat-scripts; load it by name. */
        @Suppress("UNCHECKED_CAST")
        val NVP_COMBAT =
            Class.forName("org.rsmod.api.combat.scripts.NvPCombatScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>

        /** NvP combat (+ the weapon style/type tables its accuracy rolls read), hits, recorder. */
        val COMBAT_SCRIPTS =
            arrayOf(
                NVP_COMBAT,
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                PlayerHitScript::class,
                HitRecorder::class,
            )

        val hits = mutableListOf<NpcAttackHitEvent>()
        val wanderBefore = HashMap<Int, Int>()
    }
}
