package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.timers
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Dream
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.events.EventBus
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The quest's boss falls while the player is dying (backlog #1270): the win counts, and the player dies
 * as usual. The scene of the win must not cut the death short, which left them standing at 0 hitpoints.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WinWhileDyingTest {
    private fun GameTestState.fight(
        quest: QuestDef,
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                quest,
                *scripts,
                TempSpawnsScript::class,
                PlayerHitScript::class,
                PlayerDeathScript::class,
                KillSight::class,
            ) {
                setLevel("hitpoints", 99)
                block()
            }
        )

    @Test
    fun GameTestState.`lunar diplomacy, me`() =
        fight(LunarDiplomacy.LUNAR_DIPLOMACY, LunarDiplomacy::class) {
            expectLoginRelocation(1720..1845, 5050..5120, LUNAR_WAKE, "Wiki: logging out wakes you", level = 2)
            forceState(LunarHooks.FIGHT_ME)
            standAt(LUNAR_ARRIVAL, teleport = true)
            talk("lunar_moon_dream_man", at = LUNAR_BEING, options = listOf("Of course. I'm ready."), scripted = true)
            bothFall("quest_lunar_mirror_of_player")
            expectState(LunarHooks.WAKE_TO_REPORT)
        }

    @Test
    fun GameTestState.`dream mentor, the illusive`() =
        fight(DREAM_MENTOR, DreamMentor::class) {
            forceState(DreamMentorHooks.POTION)
            standAt(DreamMentorHooks.ARENA_ENTRY, teleport = true)
            // A login in the arena starts the fight.
            relogHere(restart = false)
            for (fear in listOf("dream_inadequacy", "dream_everlasting", "dream_untouchable")) {
                killSpawned(fear, near = DreamMentorHooks.FEAR_POST, radius = 16)
            }
            bothFall("dream_illusive")
            expectState(DreamMentorHooks.CONQUERED)
        }

    @Test
    fun GameTestState.`death to the dorgeshuun, sigmund`() =
        fight(DTTD, DeathToTheDorgeshuun::class, FollowersScript::class) {
            forceState(DeathToTheDorgeshuun.SIGMUND)
            locOp("dttd_mill_trapdoor_open", "Go-down", near = MILL_TRAPDOOR, expectDialogue = true)
            bothFall("dttd_sigmund_melee")
            expectState(DeathToTheDorgeshuun.SMASH)
        }

    @Test
    fun GameTestState.`dragon slayer ii, robert the strong`() =
        fight(DRAGON_SLAYER_II, DragonSlayerII::class, Ds2Dream::class) {
            forceState(DragonSlayerII.ROBERT)
            standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
            locOp("ds2_dream_barrier", "Pass-through", near = DREAM_BARRIER, radius = 10)
            bothFall("dream_robert_combat")
            expectState(DragonSlayerII.ROBERT_KILLED)
        }

    /** rsmod-backlog#1288: the player's next hitpoint comes during the death, just before the boss falls. */
    @Test
    fun GameTestState.`dragon slayer ii, robert the strong, with a hitpoint regained`() =
        fight(DRAGON_SLAYER_II, DragonSlayerII::class, Ds2Dream::class, StatRegenScript::class) {
            forceState(DragonSlayerII.ROBERT)
            standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
            locOp("ds2_dream_barrier", "Pass-through", near = DREAM_BARRIER, radius = 10)
            bothFall("dream_robert_combat", regained = true)
            expectState(DragonSlayerII.ROBERT_KILLED)
        }

    /** A lethal hit on the player; once their death is running, [boss] is reported killed by them. */
    private fun PlaythroughBuilder.bothFall(boss: String, regained: Boolean = false) {
        var fell = false
        var due = false
        server("a lethal hit", keepModal = true) {
            it.setFeature(Feature.InfiniteHealth, false)
            it.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        repeat(DEATH_TICKS) {
            server("$boss falls during the death", keepModal = true) {
                if (regained && !due && it.hitpoints <= 0 && it.isDelayed) {
                    due = true
                    it.softTimer(timers.health_regen, 1)
                    return@server
                }
                val dying = if (regained) due && it.hitpoints in 1..5 else it.hitpoints <= 0
                if (!fell && dying && it.isDelayed) {
                    if (regained) it.softTimer(timers.health_regen, constants.health_regen_interval)
                    KillSight.killed(boss, it)
                    fell = true
                }
            }
        }
        server("died and came back") {
            assertTrue(fell, "$boss didn't fall during the death: this test shows nothing")
            assertEquals(99, it.hitpoints, "hitpoints")
            assertTrue(it.coords.chebyshevDistance(LUMBRIDGE) <= 2 && it.coords.level == 0, "at ${it.coords}")
            it.setFeature(Feature.InfiniteHealth, true)
        }
        expectMessage("Oh dear, you are dead!")
    }

    /** Reports a live npc's death as NpcDeath does, on the tick the test needs it. */
    class KillSight @Inject constructor(eventBus: EventBus, npcList: NpcList) : PluginScript() {
        init {
            bus = eventBus
            npcs = npcList
        }

        override fun ScriptContext.startup() {}

        companion object {
            private lateinit var bus: EventBus
            private lateinit var npcs: NpcList

            fun killed(boss: String, by: Player) {
                val npc = npcs.firstOrNull { it.type.internalName == boss && it.coords.level == by.coords.level }
                checkNotNull(npc) { "no live $boss to fall" }
                bus.publish(NpcKilledEvent(npc, by))
            }
        }
    }

    private companion object {
        /** The whole death, the player's return included. */
        const val DEATH_TICKS = 15

        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val LUMBRIDGE = CoordGrid(3221, 3218, 0)
        val LUNAR_WAKE = CoordGrid(2074, 3911, 0)
        val LUNAR_ARRIVAL = CoordGrid(1761, 5085, 2)
        val LUNAR_BEING = CoordGrid(1761, 5088, 2)
        val MILL_TRAPDOOR = CoordGrid(3230, 3286, 0)
        val DREAM_BARRIER = CoordGrid(1824, 5216, 2)
    }
}
