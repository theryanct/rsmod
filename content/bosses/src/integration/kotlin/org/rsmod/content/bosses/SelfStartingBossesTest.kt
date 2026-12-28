package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** `starts_itself` and `sight` are for the spec that asks for them; every other quest's boss stays as it was. */
@Execution(ExecutionMode.SAME_THREAD)
class SelfStartingBossesTest {
    /** A quest's script, as it starts a boss that doesn't start itself, and one that does. */
    class Quest @Inject constructor(private val plain: QuestBossFight, private val own: QuestBossFight) : PluginScript() {
        override fun ScriptContext.startup() {
            plain.start(this, PLAIN)
            try {
                own.start(this, ELVARG)
            } catch (e: BossSpecException) {
                refused = e.message
            }
        }
    }

    @Test
    fun `only Elvarg and the grand ship's dragons ask for it`() {
        val quests = BossSpecLoader.loadQuestBosses()
        assertEquals(STARTS_ITSELF, quests.filter { it.startsItself }.map { it.key }.toSet())
        assertEquals(listOf(ELVARG to 10), quests.filter { it.npc.sight != null }.map { it.key to it.npc.sight })
        assertTrue(BossSpecLoader.loadAll().none { it.startsItself || it.npc.sight != null })
    }

    @Test
    fun GameTestState.`no other boss attacks on sight because of it, and quests start theirs as before`() {
        val others =
            BossSpecLoader.loadQuestBosses().filter { it.key != ELVARG }.flatMap { listOf(it.npc.main) + it.npc.variants }.toSet()
        refused = null
        val before =
            cacheTypes.npcs.values.filter { it.internalName in others }
                .associate { it.internalName to (NpcHuntRules.huntMode(it.id, null) to NpcHuntRules.huntRange(it.id, 0)) }
        runInjectedGameTest(FightDeps::class, FightModule, SelfStartingBosses::class, Quest::class) {
            val types = npcTypes.values.filter { it.internalName in others }
            assertEquals(others, types.map { it.internalName }.toSet())
            // The rules are shared by every test in the process: another one may have set the Wiki's list of aggressive npcs.
            val after = types.associate { it.internalName to (NpcHuntRules.huntMode(it.id, null) to NpcHuntRules.huntRange(it.id, 0)) }
            assertEquals(before, after)
            for (name in listOf(ELVARG, "elvarg_alive")) {
                assertEquals(10, NpcHuntRules.huntRange(npcTypes.values.first { it.internalName == name }.id, 0), name)
            }
        }
        assertEquals("boss spec $ELVARG: starts_itself, so no quest starts it", refused)
    }

    class FightDeps

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val ELVARG = "elvarg"
        val STARTS_ITSELF = setOf(ELVARG, "ds2_steel_dragon", "ds2_brutal_red_dragon", "ds2_mithril_dragon", "ds2_adamant_dragon", "ds2_rune_dragon", "melzar_the_mad")
        const val PLAIN = "ithoi"
        var refused: String? = null
    }
}
