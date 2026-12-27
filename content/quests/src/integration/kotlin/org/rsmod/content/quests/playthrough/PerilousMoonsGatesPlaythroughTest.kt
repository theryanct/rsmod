package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons at the gates of Cam Torum (0 -> 5), strict (every live script), on the real map, no stage set: the
 * builders' chat, Attala and Zuma's refusal without the requirements and the start with them, the reminder at 2, the
 * quest's Sulphur Nagua fought to death at 2, and the return to Attala. A start chat closed before "Yes." stays 0;
 * a return closed before the builder's line on Jess stays 4 and plays again; a relog keeps each stage.
 * The cast's world spawns (the quests' npcs.toml) are staged, as playthroughs load no world spawns.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsGatesPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the gates played from the start to cam torum`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                combat = true
                atTheGates()
                meetRequirements()
                talk(BUILDERS_VIS, at = BUILDERS, options = listOf("Goodbye."))
                expectState(0)
                // "Talking to Zuma or Attala": the scene's opening, then closed before "Yes.".
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(0)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
                expectState(PerilousMoons.STARTED)
                relogHere()
                expectState(PerilousMoons.STARTED)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.STARTED)
                worldNpc(NAGUA, NAGUA_SPAWN)
                standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
                fightToDeath(NAGUA, CombatStats.END_GAME, at = NAGUA_SPAWN)
                expectState(PerilousMoons.NAGUA_DEAD)
                relogHere()
                expectState(PerilousMoons.NAGUA_DEAD)
                standAt(ATTALA.translate(0, -1), teleport = true)
                // "Returning to Attala" closed before the builder's line on Jess: still 4, and it plays again.
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(PerilousMoons.NAGUA_DEAD)
                talk(ATTALA_VIS, at = ATTALA)
                expectState(PerilousMoons.CAM_TORUM)
                relogHere()
                expectState(PerilousMoons.CAM_TORUM)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.CAM_TORUM)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons attala refuses a player without the requirements`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                atTheGates()
                // "If the player does not meet the quest requirements:" (Twilight's Promise not done).
                talk(ATTALA_VIS, at = ATTALA)
                expectState(0)
            }
        )
    }

    /**
     * A second player, at stage 0, is shown no nagua (its multinpc child is none for them) but the server falls back
     * to the base, which has Attack: nothing of theirs lands, whatever kind of hit (melee, ranged, magic, typeless: a
     * cannon's or a multi-target attack's splash is one of these, from the player), a real swing of theirs neither,
     * and it doesn't go after them. The first player's hits, at stage 2, land.
     */
    @Test
    fun GameTestState.`perilous moons the quest nagua is only for players at stage 2`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                atTheGates()
                meetRequirements()
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
                expectState(PerilousMoons.STARTED)
                worldNpc(NAGUA, NAGUA_SPAWN)
                standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
                server("a second player at stage 0 can't hurt the nagua; the first player at 2 can") { player ->
                    val scope = checkNotNull(world)
                    val nagua = NaguaProbe.nagua()
                    val other = stageZero(scope)
                    val full = nagua.hitpoints
                    for (type in HitType.entries) {
                        nagua.queueHit(other, 1, type, HIT, NaguaProbe.modifier())
                        scope.advance(ticks = 2)
                        check(nagua.hitpoints == full) { "a $type hit from a player at 0 landed: ${nagua.hitpoints}/$full" }
                    }
                    var t = 0
                    while (t++ < SWING_TICKS) {
                        if (other.interaction == null) with(scope) { other.opNpc2(nagua) }
                        scope.advance(ticks = 1)
                    }
                    check(nagua.hitpoints == full) { "a real swing from a player at 0 landed: ${nagua.hitpoints}/$full" }
                    check(other.hitpoints == OTHER_HP) { "the nagua went after the player at 0: ${other.hitpoints}/$OTHER_HP" }
                    scope.unregisterPlayer(other)
                    nagua.queueHit(player, 1, HitType.Melee, HIT, NaguaProbe.modifier())
                    scope.advance(ticks = 2)
                    check(nagua.hitpoints == full - HIT) { "the stage 2 player's hit: ${nagua.hitpoints}/$full" }
                }
                expectState(PerilousMoons.STARTED)
            }
        ) {
            world = this
        }
    }

    /** A second player next to the nagua at stage 0, with the stats to hit it. */
    private fun stageZero(scope: GameTestScope): Player {
        val quest = scope.cacheTypes.varbits.values.first { it.internalName == "pmoon_quest" }
        val other = scope.registerPlayer(NAGUA_SPAWN.translate(1, -1), uuid = OTHER_UUID)
        VarPlayerIntMapSetter.set(other, quest, 0)
        with(scope) {
            for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.slayer)) {
                other.setBaseLevel(stat, 99)
                other.setCurrentLevel(stat, 99)
            }
            other.setBaseLevel(stats.hitpoints, OTHER_HP)
            other.setCurrentLevel(stats.hitpoints, OTHER_HP)
        }
        return other
    }

    private fun PlaythroughBuilder.atTheGates() {
        worldNpc(ATTALA_BASE, ATTALA)
        worldNpc(ZUMA_BASE, ZUMA)
        worldNpc(BUILDERS_BASE, BUILDERS)
        standAt(ATTALA.translate(0, -1), teleport = true)
    }

    private fun PlaythroughBuilder.meetRequirements() {
        completeOtherQuest(TWILIGHTS_PROMISE)
        setLevel("slayer", 48)
        setLevel("hunter", 20)
        setLevel("fishing", 20)
        setLevel("runecrafting", 20)
        setLevel("construction", 10)
    }

    private companion object {
        const val ATTALA_BASE = "pmoon_attala_gates"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_BASE = "pmoon_zuma_gates"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val BUILDERS_BASE = "pmoon_digsite_workers_plank"
        const val BUILDERS_VIS = "pmoon_digsite_workers_plank_vis"
        const val NAGUA = "pmoon_quest_nagua"

        /** The quests' npcs.toml spawns. */
        val ATTALA = CoordGrid(1435, 3124, 0)
        val ZUMA = CoordGrid(1434, 3124, 0)
        val BUILDERS = CoordGrid(1436, 3122, 0)
        val NAGUA_SPAWN = CoordGrid(1453, 3129, 0)

        const val HIT = 10
        const val SWING_TICKS = 12
        const val OTHER_HP = 99
        val OTHER_UUID: UUID = UUID.fromString("5a1f0e2c-7d3b-4c19-9e64-2b8a0c6d4f31")
    }
}

/** The live quest nagua and the hit modifier, for the second-player case. */
internal class NaguaProbe @Inject constructor(private val npcs: NpcList, private val hitModifier: NpcHitModifier) :
    PluginScript() {
    override fun ScriptContext.startup() {
        current = this@NaguaProbe
    }

    companion object {
        private lateinit var current: NaguaProbe

        fun nagua(): Npc = checkNotNull(current.npcs.firstOrNull { it.type.internalName == "pmoon_quest_nagua" }) { "no quest nagua" }

        fun modifier(): NpcHitModifier = current.hitModifier
    }
}
