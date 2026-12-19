package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onEvent
import org.rsmod.game.interact.InteractionOp
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `combat = true` (manager 12-09): the playthrough world loads real PvN combat, weapon styles and
 * the special-attack modules ([CombatScripts]), so an Attack op swings for real (the npc's hitpoints
 * drop: only a real PvN hit does that here).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughCombatTest {
    @Test
    fun GameTestState.`combat true fights an npc for real`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 70)
                fightUntil("imp", "the imp took a real hit", at = IMP_SPAWN, maxTicks = 100) { _, npc -> npc.hitpoints < npc.type.hitpoints }
            }
        )
    }

    /**
     * The same scripts and modules with no runner (DorgeshuunSpecialFightTest's shape): a hit
     * lands. Without WeaponModule's single AttackTypes this threw "lateinit property weaponTypes
     * has not been initialized" on the first swing (CI 48426464387).
     */
    @Test
    fun GameTestState.`combat scripts outside the runner hit an imp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CombatScripts.scripts.toTypedArray()) { _ ->
            for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                player.setBaseLevel(st, 70)
                player.setCurrentLevel(st, 70)
            }
            advance(ticks = 10)
            val type = cacheTypes.npcs.values.first { it.internalName == "imp" }
            val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
            val hp = npc.hitpoints
            val trail = ArrayList<String>()
            player.opNpc2(npc)
            repeat(30) {
                if (npc.hitpoints < hp) return@runInjectedGameTest
                advance(ticks = 1)
                trail += "clock=${player.currentMapClock} hp=${npc.hitpoints} actionDelay=${player.actionDelay}"
            }
            assertTrue(npc.hitpoints < hp, "no hit in 30 ticks:\n" + trail.joinToString("\n"))
        }

    /** The chompy's Attack is option 5 in the cache; its carcass has no Attack at all, only Pluck. */
    @Test
    fun GameTestState.`an npc with its Attack on option 5 can be fought and one without Attack cannot`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CombatScripts.scripts.toTypedArray()) { deps ->
            for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                player.setBaseLevel(st, 70)
                player.setCurrentLevel(st, 70)
            }
            advance(ticks = 10)
            fun fight(name: String): Pair<Int, Set<String>> {
                val type = cacheTypes.npcs.values.first { it.internalName == name }
                val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
                val hp = npc.hitpoints
                val heard = LinkedHashSet<String>()
                deps.npcInteractions.interact(player, npc, InteractionOp.Op2)
                repeat(30) {
                    advance(ticks = 1)
                    heard += client.filterIsInstance<MessageGame>().map { it.message }
                    if (npc.hitpoints < hp) return (hp - npc.hitpoints) to heard
                }
                return 0 to heard
            }
            val (carcass, refused) = fight("chompybird_dead")
            assertTrue(carcass == 0 && "You can't attack this npc." in refused, "the carcass lost $carcass health; heard $refused")
            val (bird, heard) = fight("chompybird")
            assertTrue(bird > 0, "no hit on the chompy in 30 ticks; heard $heard")
        }

    /**
     * Manager 12-09 (world's DS2 Spawn died, the stage never moved): a real kill credits hero
     * points from the hits (NpcHitScript) and NpcDeathScript publishes NpcKilledEvent with this
     * player as the hero, the event quests and TempSpawns' onKilled hang off.
     */
    @Test
    fun GameTestState.`a real kill fires NpcKilledEvent for the player`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CombatScripts.scripts.toTypedArray()) { _ ->
            for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                player.setBaseLevel(st, 99)
                player.setCurrentLevel(st, 99)
            }
            advance(ticks = 10)
            val type = cacheTypes.npcs.values.first { it.internalName == "imp" }
            val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
            val heroes = ArrayList<org.rsmod.game.entity.Player>()
            eventBus.subscribeUnbound(org.rsmod.api.death.NpcKilledEvent::class.java) { if (this.npc === npc) heroes += hero }
            player.opNpc2(npc)
            var ticks = 0
            while (heroes.isEmpty() && ticks++ < KILL_TICKS) {
                advance(ticks = 1)
                if (player.interaction == null && npc.hitpoints > 0 && npc.isSlotAssigned) player.opNpc2(npc)
            }
            assertTrue(heroes.isNotEmpty(), "no NpcKilledEvent in $KILL_TICKS ticks (imp hp ${npc.hitpoints}, slot ${npc.isSlotAssigned})")
            assertTrue(heroes.single() === player, "NpcKilledEvent hero is not the player: ${heroes.single()}")
        }

    /** fightToDeath through the real death path, then the finale dialogue the kill opens is paged (manager 12-09: Sigmund's last blow). */
    @Test
    fun GameTestState.`fight to death then page the kill's dialogue`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, KillFinaleScript::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 99)
                fightToDeath("imp", at = IMP_SPAWN, maxTicks = KILL_TICKS, then = emptyList())
                expectHeard(KillFinaleScript.FINALE)
            }
        )
    }

    /** spawned = true fights the game's own spawn (a quest-spawned npc: the DS2 Spawn), not a staged one. */
    @Test
    fun GameTestState.`fight a game-spawned npc`() {
        var gameImp: org.rsmod.game.entity.Npc? = null
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 99)
                fightToDeath("imp", at = IMP_SPAWN, maxTicks = KILL_TICKS, spawned = true)
                server("the game's own imp died") { _ ->
                    val imp = checkNotNull(gameImp) { "setup spawned no imp" }
                    check(imp.hitpoints <= 0 || !imp.isSlotAssigned) { "the game's imp is alive (hp ${imp.hitpoints}): the fight hit another npc" }
                }
            }
        ) {
            val type = cacheTypes.npcs.values.first { it.internalName == "imp" }
            gameImp = spawnNpc(IMP_SPAWN.translate(2, 2), type)
        }
    }

    /** world 12-09 (ASoH step 80): spec energy regenerating across a relog's tick is not a loss. */
    @Test
    fun GameTestState.`spec energy regen across a relog is not a loss`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                setVarp("sa_energy", 400)
                idle(2)
                relog()
                relog()
            }
        )
    }

    /** world 12-09 (DS2 Robert the Strong): pray() turns a protection prayer on through the real prayer tab. */
    @Test
    fun GameTestState.`pray turns protect from missiles on`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                setLevel("prayer", 99)
                pray("protect_from_missiles")
                expectVarbit("prayer_protectfrommissiles", 1)
            }
        )
    }

    /** A fight's food is eaten through the real inventory click (eatBelow 101: eat on every chance). */
    @Test
    fun GameTestState.`a fight eats its food`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 99)
                give("shark")
                fightToDeath("imp", at = IMP_SPAWN, maxTicks = KILL_TICKS, food = "shark", eatBelow = 101)
                expectNotCarrying("shark")
            }
        )
    }

    @Test
    fun `combat scripts and modules all resolve`() {
        assertTrue(CombatScripts.scripts.size >= 10, CombatScripts.scripts.toString())
        for (m in CombatScripts.MODULES) Class.forName(m)
    }

    private companion object {
        /** The imp spawn south of Draynor Manor (world-spawns npcs.toml), as imp_catcher.toml's [item_sources]. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
        /** An imp (8 hp) at 99 melee: a few swings; the death sequence after the last. */
        const val KILL_TICKS = 120
    }
}

/** Test-only: a kill of an imp opens a finale mesbox, as a quest's kill hook does. */
class KillFinaleScript @Inject constructor(private val launcher: ProtectedAccessLauncher) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> {
            if (npc.type.internalName != "imp") return@onEvent
            launcher.launch(hero) { startDialogue { mesbox(FINALE) } }
        }
    }

    companion object {
        const val FINALE = "The imp's last breath fades away."
    }
}
