package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.map.CoordGrid

/**
 * The Monkey Zombies' bones, which Zooknock turns into the zombie greegree (Recipe for Disaster:
 * King Awowogei's hot rocks need it). OSRS Wiki, Monkey Zombie: bones on every kill, small ones from
 * level 82; Remains: large ones from levels 98 and 129. Real deaths, so the real drop table; the
 * bones must be on the floor (`placeIfMissing = false`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MonkeyZombieBonesTest {
    @Test
    fun GameTestState.`a level 82 monkey zombie drops small zombie monkey bones`() =
        drops("mm_zombie_monkey_small", SMALL_AT, bones = SMALL_BONES, not = LARGE_BONES)

    @Test
    fun GameTestState.`a level 98 monkey zombie drops large zombie monkey bones`() =
        drops("mm_zombie_monkey_large", LARGE_AT, bones = LARGE_BONES, not = SMALL_BONES)

    /** The level 129 one has no world spawn yet, so it is staged where the level 98 ones stand. */
    @Test
    fun GameTestState.`a level 129 monkey zombie drops large zombie monkey bones`() =
        drops("mm_zombie_monkey_large_guard", LARGE_AT, bones = LARGE_BONES, not = SMALL_BONES, scripted = true)

    private fun GameTestState.drops(npc: String, at: CoordGrid, bones: String, not: String, scripted: Boolean = false) =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class, NpcHitScript::class, NpcDeathScript::class) {
                kill(npc, at = at, scripted = scripted)
                pickUp(bones, near = at, radius = 12, placeIfMissing = false)
                expectCarrying(bones)
                expectNotCarrying(not)
            }
        )

    private companion object {
        const val SMALL_BONES = "mm_small_zombie_monkey_bones"
        const val LARGE_BONES = "mm_large_zombie_monkey_bones"

        /** World spawns: the Temple of Marimbo Dungeon (level 82), the Ape Atoll Dungeon (level 98). */
        val SMALL_AT = coords("0_43_143_12_45")
        val LARGE_AT = coords("0_42_142_38_19")
    }
}
