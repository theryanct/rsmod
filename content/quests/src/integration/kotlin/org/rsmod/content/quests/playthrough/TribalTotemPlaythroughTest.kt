package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.tribaltotem.TribalTotem
import org.rsmod.content.quests.tribaltotem.TribalTotem.Companion.TRIBAL_TOTEM
import org.rsmod.map.CoordGrid

/**
 * Tribal Totem, one step per Quick guide step.
 *
 * Not covered: Horacio, the mansion's front door, the
 * trap on the stairs when they aren't investigated first, and the boat to Brimhaven (the runner
 * teleports next to each target). The combination door only shows its four dials when the runner
 * places the player outside it (east of the door); from inside it just opens.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TribalTotemPlaythroughTest {
    @Test
    fun GameTestState.`tribal totem playthrough`() =
        runPlaythrough(
            playthrough(TRIBAL_TOTEM, TribalTotem::class) {
                val kangai = coords("0_43_49_39_47") // 2791,3183
                val depot = CoordGrid(2650, 3271, 0)
                // Quick guide 1: Kangai Mau, Brimhaven.
                talk(
                    "kangai_mau",
                    at = kangai,
                    options = listOf("And what are you doing in Brimhaven?", "Yes."),
                )
                expectState(1)
                // 2: the Handelmorts' crate at the G.P.D.T. depot, Ardougne: its address label.
                locOp("horncrate", "Investigate", near = depot)
                expectCarrying("tribal_totem_label")
                // 3: the label on Wizard Cromperty's teleport crate.
                useOnLoc("tribal_totem_label", "teleportcrate", near = depot)
                expectState(2)
                expectNotCarrying("tribal_totem_label")
                // The G.P.D.T. employee sends the crate on (Wiki transcript; QH 2 -> 3).
                talk("rpdt_employee", at = coords("0_41_51_23_7"), options = listOf("So, when are you going to deliver this crate?"))
                expectState(3)
                // 4: Cromperty (north-east Ardougne) teleports you, crate and all, to the mansion.
                talk(
                    "cromperty_pre_diary",
                    at = coords("0_41_51_60_61"), // 2684,3325
                    options =
                        listOf(
                            "So what have you invented?",
                            "Can I be teleported please?",
                            "Yes, that sounds good. Teleport me!",
                        ),
                )
                expectState(4) // QH 4: the mansion
                // 5: the combination door: K U R T.
                locOp(
                    "combodoor",
                    "Open",
                    near = CoordGrid(2634, 3323, 0),
                    options = listOf("K", "U", "R", "T"),
                )
                expectVarbit("totemquest_combodoor_code1", 1)
                expectVarbit("totemquest_combodoor_code4", 2)
                // 6: investigate the trapped stairs, then climb them.
                val stairs = CoordGrid(2632, 3321, 0)
                locOp("totemtrapstairs", "Investigate", near = stairs)
                locOp("totemtrapstairs", "Climb-up", near = stairs)
                // 7: the totem from the chest upstairs.
                locOp("totemshutchest", "Open", near = CoordGrid(2632, 3322, 1))
                expectState(4)
                expectCarrying("tribal_totem")
                // 8: the totem back to Kangai Mau.
                talk("kangai_mau", at = kangai)
                expectComplete()
                expectNotCarrying("tribal_totem")
                expectCarrying("swordfish", 5)
            }
        )
}
