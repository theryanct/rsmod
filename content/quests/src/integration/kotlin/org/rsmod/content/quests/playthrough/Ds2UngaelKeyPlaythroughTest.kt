package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.playthrough.Ds2Chapters.brundtToUngael
import org.rsmod.content.quests.playthrough.Ds2Chapters.questVorkath
import org.rsmod.content.quests.playthrough.Ds2Chapters.ungaelLab

/**
 * Dragon Slayer II's Fremennik key piece, strict (every live script): its own class and sweeps row, apart from
 * DragonSlayerIIPlaythroughTest's chapters, whose helpers and tiles it uses.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2UngaelKeyPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
    }

    /**
     * The Fremennik key piece: Brundt, Torfinn's trip, the quest's Vorkath fought for real in his crater (strict: every live
     * script, the boss's crater and its fight), then the laboratory. The kit (VorkathStrictRouteTest's: Wiki
     * "Vorkath/Strategies") is packed before the chunks; inside he is on the player at once.
     */
    @Test
    fun GameTestState.`dragon slayer ii ungael key piece`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            var world: GameTestScope? = null
            val floor = VorkathStrictRouteTest.walkableFloor(checkNotNull(realCollision()) { "no real collision loaded" })
            val crumble = cacheTypes.components.values.first { it.internalName == VorkathStrictRouteTest.Dodge.CRUMBLE_UNDEAD }
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *UNGAEL_SCRIPTS, VorkathMultiwayScript::class) {
                    requirements()
                    setVarbit("ds2", DragonSlayerII.KEYS)
                    setLevel("hitpoints", 99)
                    brundtToUngael(staged = true)
                    questVorkath({ checkNotNull(world) }, floor, crumble, staged = true)
                    ungaelLab(staged = true)
                }
            ) {
                world = this
            }
        }
    }
}
