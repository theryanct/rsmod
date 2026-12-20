package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.KaruulmElevator
import org.rsmod.content.quests.ascentofarceuus.ArcTracking
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus.Companion.ASCENT_OF_ARCEUUS
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.map.CoordGrid

/**
 * The Ascent of Arceuus, one step per OSRS Wiki Quick guide step through the real ops: Mori,
 * Councillor Andrews, Mori, the Tower Mage at the doors (he lets you in), the five Tormented
 * Souls, the stairs, Asteros, the Karuulm elevator, Kaal-Xil-Dar, the Ancient Grave and the six
 * stretches of tracks (the bush, bush, plant, tree stump and bush ending each stretch, then the
 * last plant), the Trapped Soul, Kaal-Xil-Dar again, the rocks by the Dark Altar (the device's rock
 * pinned: the roll is random) and Lord Trobin. Interruptions: closed dialogues at Asteros, the
 * Tasakaal and Lord Trobin (nothing is handed over before their last page); the device's state is
 * committed before its page (the InterruptionTest sweep closes there), plus the runner's relog
 * after every state change.
 * Requirements: Client of Kourend and 12 Hunter to start.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AscentOfArceuusPlaythroughTest {
    @Test
    fun GameTestState.`ascent of arceuus playthrough`() =
        runPlaythrough(
            playthrough(ASCENT_OF_ARCEUUS, *SCRIPTS) {
                completeOtherQuest(CLIENT_OF_KOUREND)
                setLevel("hunter", 12)
                // A Death!: Mori by Thana's body; Councillor Andrews; Mori again.
                talk(
                    "arcquest_mori",
                    at = MORI,
                    options = listOf("What can I do to help?", "We should let someone know about this.", "Yes."),
                )
                expectState(1)
                talk("zeah_head_councillor", at = ANDREWS, options = listOf("There's been a death in Arceuus."))
                expectState(2)
                talk("arcquest_mori", options = listOf("What should we do now?"))
                expectState(3)

                // Tower of Magic: the Tower Mage at the doors, the five souls, upstairs, Asteros.
                talk("arceuus_towerguardian", at = TOWER_GUARD, options = listOf("Yes."))
                expectState(4)
                expectNear(AscentOfArceuus.TOWER_INSIDE)
                repeat(5) { kill("arcquest_ghost1", at = SOUL, scripted = true) }
                expectState(5)
                locOp("arcquest_stairs_lower_right", "Climb", near = LOWER_STAIRS, radius = 1)
                expectNear(CoordGrid(1580, 3818, 1))
                talkAndClose("asteros_arceuus", closeAfter = 4, at = ASTEROS)
                expectState(5)
                talk("asteros_arceuus")
                expectState(7)

                // The Tasakaal: the elevator down, Kaal-Xil-Dar.
                locOp("brimstone_elevator_central_tile", "Activate", near = ELEVATOR, radius = 0)
                expectNear(CoordGrid(1311, 10188, 0))
                talkAndClose("tasakaal_xil", closeAfter = 6, at = KAAL_XIL)
                expectState(7)
                talk("tasakaal_xil")
                expectState(8)
                locOp("brimstone_dungeon_exit", "Exit", near = CAVE_EXIT, radius = 0)
                expectNear(CoordGrid(1311, 3807, 0))

                // The Ancient Grave and the tracks.
                locOp("arcquest_grave", "Inspect", near = GRAVE, radius = 0)
                expectState(9)
                expectVarbit("arcquest_hunting_trail_1", 1)
                // A decoy along the first stretch gives nothing.
                locOp("arcquest_hunting_plant", "Inspect", near = CoordGrid(1337, 3748, 0), radius = 0)
                expectVarbit("arcquest_hunting_trail_2", 0)
                for ((index, hideout) in HIDEOUTS.withIndex()) {
                    locOp(hideout.first, "Inspect", near = hideout.second, radius = 0)
                    expectVarbit("arcquest_hunting_trail_${index + 2}", 1)
                }
                locOp("arcquest_hunting_end", "Inspect", near = ArcTracking.TRAIL_END, radius = 0)
                expectState(10)
                killSpawned("arcquest_soul", near = ArcTracking.SOUL_TILE)
                expectState(11)

                // Back to the Tasakaal: the device by the Dark Altar.
                talk("tasakaal_xil", at = KAAL_XIL)
                expectState(12)
                setVarbit("arcquest_device_location", 1)
                locOp("arcquest_rocks_2", "Inspect", near = AscentOfArceuus.DEVICE_ROCKS[2], radius = 0)
                expectState(12)
                // The device's state is committed before its page (InterruptionTest closes there).
                locOp("arcquest_rocks_1", "Inspect", near = AscentOfArceuus.DEVICE_ROCKS[0], radius = 0)
                expectState(13)
                expectVarbit("trobin_arceuus_tower_vis", 1)

                // Lord Trobin, out of his trance.
                talkAndClose("trobin_arceuus", closeAfter = 3, at = TROBIN)
                expectState(13)
                talk("trobin_arceuus")
                expectComplete()
                expectCarrying("veos_memoirs_arc_page")
                expectCarrying("coins", 2_000)
            }
        )

    private companion object {
        val SCRIPTS =
            arrayOf(
                AscentOfArceuus::class,
                ArcTracking::class,
                TempSpawnsScript::class,
                KaruulmElevator::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        val MORI = coords("0_26_58_35_31")
        val ANDREWS = coords("1_25_57_21_26")
        val TOWER_GUARD = coords("0_24_59_61_45")
        val SOUL = CoordGrid(1590, 3817, 0)
        val LOWER_STAIRS = CoordGrid(1584, 3818, 0)
        val ASTEROS = coords("1_24_59_43_43")
        val TROBIN = coords("1_24_59_40_44")
        val ELEVATOR = CoordGrid(1311, 3807, 0)
        val CAVE_EXIT = CoordGrid(1311, 10185, 0)
        val KAAL_XIL = coords("0_20_159_36_30")
        val GRAVE = CoordGrid(1347, 3736, 0)

        /** The loc ending each of stretches 1..5 (ArcTracking.HIDEOUTS), by map name. */
        val HIDEOUTS: List<Pair<String, CoordGrid>> =
            listOf("arcquest_hunting_bush", "arcquest_hunting_bush", "arcquest_hunting_plant", "arcquest_hunting_tree_stump", "arcquest_hunting_bush")
                .zip(ArcTracking.HIDEOUTS)
    }
}
