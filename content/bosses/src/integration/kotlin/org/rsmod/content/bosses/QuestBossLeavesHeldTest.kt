package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `leaves = true` (QuestBossFight.start) can't go with an `after_attacks` special, which holds the boss (rsmod-backlog#1353):
 * the bull's charge and slam. A scene with `scene_ticks` can: Legends' Quest starts Nezikchened with leaves, and his
 * free hits come as he spawns.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossLeavesHeldTest {
    /** A quest's script, starting both with leaves. */
    class Quest @Inject constructor(private val bull: QuestBossFight, private val demon: QuestBossFight) : PluginScript() {
        override fun ScriptContext.startup() {
            refused.clear()
            try {
                bull.start(this, BULL, leaves = true)
            } catch (e: BossSpecException) {
                refused += e.message.orEmpty()
            }
            try {
                demon.start(this, DEMON, leaves = true)
            } catch (e: BossSpecException) {
                refused += e.message.orEmpty()
            }
        }
    }

    @Test
    fun GameTestState.`a boss who leaves has no after_attacks special, and may have a scene`() {
        runInjectedGameTest(FightDeps::class, FightModule, Quest::class) {}
        assertEquals(
            listOf(
                "boss spec $BULL: leaves = true can't go with a special that holds him (charge, slam)",
            ),
            refused,
        )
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
        const val BULL = "bull"
        const val DEMON = "nezikchened"
        val refused = ArrayList<String>()
    }
}
