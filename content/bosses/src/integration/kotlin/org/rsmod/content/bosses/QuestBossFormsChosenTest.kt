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
 * `forms_chosen_by = "quest"` and the quest's formFor and toForm (QuestBossFight.start) need each other: a quest that
 * starts the avatar without them, or a boss without the key with them, is refused at boot.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossFormsChosenTest {
    /** A quest's script, starting both ways wrong. */
    class Quest @Inject constructor(private val avatar: QuestBossFight, private val plain: QuestBossFight) : PluginScript() {
        override fun ScriptContext.startup() {
            refused.clear()
            try {
                avatar.start(this, AVATAR)
            } catch (e: BossSpecException) {
                refused += e.message.orEmpty()
            }
            try {
                plain.start(this, PLAIN, formFor = { 0 }, toForm = { _, _ -> })
            } catch (e: BossSpecException) {
                refused += e.message.orEmpty()
            }
        }
    }

    @Test
    fun GameTestState.`formFor and toForm come with forms_chosen_by and only with it`() {
        runInjectedGameTest(FightDeps::class, FightModule, Quest::class) {}
        assertEquals(
            listOf(
                "boss spec $AVATAR: forms_chosen_by and the quest's formFor and toForm need each other",
                "boss spec $PLAIN: forms_chosen_by and the quest's formFor and toForm need each other",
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
        const val AVATAR = "arzinian_avatar_magic"
        const val PLAIN = "ithoi"
        val refused = ArrayList<String>()
    }
}
