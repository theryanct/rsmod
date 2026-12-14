package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.enakhraslament.ElTemple
import org.rsmod.content.quests.enakhraslament.EnakhrasLament
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.ENAKHRAS_LAMENT
import org.rsmod.plugin.scripts.PluginScript

/**
 * Enakhra's Lament, one step per OSRS Wiki Quick guide step: building the statue for Lazim, the
 * temple's bottom floor (limbs, sigils), the middle floor (pedestal head, the four rooms, the
 * barrier) and the top floor (the Boneguards and the wall). The full route plus segments seeded
 * at the start of each floor, so a failure on one floor still runs the others.
 *
 * Not driven: Fire bolt on the crust of ice and Wind bolt on the furnace (their room varbits are
 * set). Crumble undead on the first Boneguard is cast. The ladders between floors aren't the
 * quest's script (the steps just go on).
 * Mining the sandstone and granite isn't under test (given).
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnakhrasLamentPlaythroughTest {
    @Test
    fun GameTestState.`enakhras lament playthrough`() =
        runPlaythrough(
            playthrough(ENAKHRAS_LAMENT, *SCRIPTS) {
                buildStatue()
                bottomFloor()
                middleFloor()
                topFloor()
            }
        )

    /** From the fall into the temple (stage 10, the camel head chosen and used). */
    @Test
    fun GameTestState.`enakhras lament from the bottom floor`() =
        runPlaythrough(
            playthrough(ENAKHRAS_LAMENT, *SCRIPTS) {
                forceState(EnakhrasLament.real(EnakhrasLament.FALLEN))
                setVarbit("enakh_where_is_lazim", 1)
                setVarbit("enakh_choose_statue_head", CAMEL)
                give("chisel")
                give("enakh_granite_medium")
                bottomFloor()
                middleFloor()
                topFloor()
            }
        )

    /** From the middle floor (stage 20, every limb and sigil door open). */
    @Test
    fun GameTestState.`enakhras lament from the middle floor`() =
        runPlaythrough(
            playthrough(ENAKHRAS_LAMENT, *SCRIPTS) {
                forceState(EnakhrasLament.real(EnakhrasLament.IN_TEMPLE))
                setVarbit("enakh_lazim_reallyamage", 1)
                setVarbit("enakh_where_is_lazim", 1)
                setVarbit("enakh_choose_statue_head", CAMEL)
                setVarbit("enakh_lazim_handedoverhead", 1)
                for (limb in listOf("left_arm", "right_arm", "left_leg", "right_leg")) {
                    setVarbit("enakh_${limb}_taken", 1)
                }
                for (lock in DOOR_LOCKS) setVarbit(lock, 1)
                give("chisel")
                give("enakh_granite_medium")
                middleFloor()
                topFloor()
            }
        )

    /** From the top floor (stage 40, the pedestal head in, all four rooms solved). */
    @Test
    fun GameTestState.`enakhras lament from the top floor`() =
        runPlaythrough(
            playthrough(ENAKHRAS_LAMENT, *SCRIPTS) {
                forceState(EnakhrasLament.real(EnakhrasLament.HEAD_PLACED))
                setVarbit("enakh_where_is_lazim", 2)
                setVarbit("enakh_pedestal_head", 1)
                for (room in ROOMS) setVarbit(room, 1)
                give("chisel")
                passBarrier()
                topFloor()
            }
        )

    /**
     * From the second Boneguard's help accepted (stage 60): the wall and Akthanakos freed. Runs the
     * end of the quest while the routes above stop at his menu.
     */
    @Test
    fun GameTestState.`enakhras lament from the wall`() =
        runPlaythrough(
            playthrough(ENAKHRAS_LAMENT, *SCRIPTS) {
                forceState(EnakhrasLament.real(EnakhrasLament.HELPING))
                setVarbit("enakh_player_seen_larger_boneguard", 1)
                setVarbit("enakh_player_helps_akthanakos", 1)
                give("chisel")
                buildWall()
            }
        )

    private companion object {
        val SCRIPTS = arrayOf<KClass<out PluginScript>>(EnakhrasLament::class, ElTemple::class)

        /** `enakh_choose_statue_head`: 3 is the camel. */
        const val CAMEL = 3

        /** Lazim on the surface (the multinpc base the world spawns), by the statue. */
        val LAZIM = coords("0_49_45_55_46")
        /** Lazim by the fallen statue (FALL_LANDING 3127,9326). */
        val LAZIM_TEMPLE = coords("0_48_145_55_47")
        /** The bottom floor's centre (sigil doors), searched with a wide radius. */
        val BOTTOM_CENTRE = coords("0_48_145_32_32")
        /** Lazim by the pedestal on the middle floor (3104,9312). */
        val LAZIM_PEDESTAL = coords("1_48_145_34_34")
        val PENTYN = coords("1_48_145_19_44")
        /** The middle floor's south-east room (braziers). */
        val MIDDLE_CENTRE = coords("1_48_145_32_32")
        /** The magic barrier (x 3103-3105, y 9319). */
        val BARRIER = coords("1_48_145_32_39")
        /** The second Boneguard (Akthanakos), by the wall and the rubble. */
        val AKTHANAKOS = coords("1_48_145_33_17")

        const val WIDE = 40

        val DOOR_LOCKS =
            listOf(
                "enakh_right_armlock",
                "enakh_left_leglock",
                "enakh_left_armlock",
                "enakh_right_leglock",
                "enakh_z_door",
                "enakh_m_door",
                "enakh_r_door",
                "enakh_k_door",
            )

        val ROOMS =
            listOf("enakh_blood_room", "enakh_ice_room", "enakh_smoke_room", "enakh_shadow_room")

        /** Building the statue (stages 0-10). */
        fun PlaythroughBuilder.buildStatue() {
            // Talk to Lazim north-east of the quarry.
            talk(
                "enakh_lazim_statue_east_multinpc",
                at = LAZIM,
                options = listOf("Of course!", "Okay, I'll get on with it."),
            )
            expectState(EnakhrasLament.real(EnakhrasLament.STARTED))
            // Bring him 32 kg of sandstone; big pieces can be broken down with a chisel.
            give("chisel")
            // Four mined 10 kg blocks: one is chiselled into two 5 kg blocks, and each of those into
            // two 2 kg and a 1 kg block (no 5 kg block is left over for the temple's wall).
            give("enakh_sandstone_large", 4)
            useOnHeld("chisel", "enakh_sandstone_large")
            expectCarrying("enakh_sandstone_large", 3)
            expectCarrying("enakh_sandstone_medium", 2)
            useOnHeld("chisel", "enakh_sandstone_medium")
            useOnHeld("chisel", "enakh_sandstone_medium")
            expectNotCarrying("enakh_sandstone_medium")
            expectCarrying("enakh_sandstone_small", 4)
            expectCarrying("enakh_sandstone_tiny", 2)
            talk(
                "enakh_lazim_statue_east_multinpc",
                options =
                    listOf(
                        "Yes, I have more stone.",
                        "Here's a large 10 kg block.",
                        "Yes, I have more stone.",
                        "Here's a large 10 kg block.",
                        "Yes, I have more stone.",
                        "Here's a large 10 kg block.",
                        "Yes, I have more stone.",
                        "Here's a small 2 kg block.",
                    ),
            )
            expectState(EnakhrasLament.real(EnakhrasLament.BASE_BLOCK))
            expectNotCarrying("enakh_sandstone_large")
            expectCarrying("enakh_sandstone_huge_base+legs")
            // Use your chisel on the sandstone (32 kg).
            useOnHeld("chisel", "enakh_sandstone_huge_base+legs", expectDialogue = true)
            expectCarrying("enakh_sandstone_crafted_base+legs")
            // Place the base on the flat ground.
            useOnLoc(
                "enakh_sandstone_crafted_base+legs",
                "enakh_statue_east_multiloc",
                near = LAZIM,
            )
            expectState(EnakhrasLament.real(EnakhrasLament.BASE_PLACED))
            expectVarbit("enakh_statue_multivar", EnakhrasLament.STATUE_BASE)
            // Repeat the process for a 20 kg body.
            give("enakh_sandstone_large", 2)
            talk(
                "enakh_lazim_statue_east_multinpc",
                options =
                    listOf(
                        "Yes, I have more stone.",
                        "Here's a large 10 kg block.",
                        "Yes, I have more stone.",
                        "Here's a large 10 kg block.",
                    ),
            )
            expectState(EnakhrasLament.real(EnakhrasLament.BODY_BLOCK))
            useOnHeld("chisel", "enakh_sandstone_huge_body", expectDialogue = true)
            expectCarrying("enakh_sandstone_crafted_body")
            useOnLoc("enakh_sandstone_crafted_body", "enakh_statue_east_multiloc", near = LAZIM)
            expectState(EnakhrasLament.real(EnakhrasLament.BODY_PLACED))
            expectVarbit("enakh_statue_multivar", EnakhrasLament.STATUE_BODY)
            // Use your chisel on the statue.
            useOnLoc("chisel", "enakh_statue_east_multiloc", near = LAZIM)
            expectState(EnakhrasLament.real(EnakhrasLament.CHISELLED))
            // Talk to Lazim and pick any head (the camel).
            talk(
                "enakh_lazim_statue_east_multinpc",
                options = listOf("I think it should have a camel's head."),
            )
            expectState(EnakhrasLament.real(EnakhrasLament.HEAD_CHOSEN))
            expectVarbit("enakh_choose_statue_head", CAMEL)
            // Two 5 kg pieces of granite; make the head you chose (the other is used later).
            give("enakh_granite_medium", 2)
            useOnHeld(
                "chisel",
                "enakh_granite_medium",
                options = listOf("The head of a camel"),
                expectDialogue = true,
            )
            expectCarrying("enakh_statue_head_camel")
            expectCarrying("enakh_granite_medium")
            // Talk to him (he approves the head), then the head goes on and you fall in.
            talk("enakh_lazim_statue_east_multinpc")
            expectState(EnakhrasLament.real(EnakhrasLament.HEAD_CONFIRMED))
            useOnLoc(
                "enakh_statue_head_camel",
                "enakh_statue_east_multiloc",
                near = LAZIM,
                expectDialogue = true,
            )
            expectState(EnakhrasLament.real(EnakhrasLament.FALLEN))
            expectVarbit("enakh_where_is_lazim", 1)
            expectNotCarrying("enakh_statue_head_camel")
        }

        /** Exploring the temple, bottom floor (stages 10-20; the sigil doors). */
        fun PlaythroughBuilder.bottomFloor() {
            // Talk to Lazim.
            talk("enakh_lazim_fallen_statue_east_multinpc", at = LAZIM_TEMPLE)
            expectState(EnakhrasLament.real(EnakhrasLament.IN_TEMPLE))
            // Use your chisel on the fallen statue four times to get all its limbs.
            useOnLoc(
                "chisel",
                "enakh_fallen_statue_east_multiloc",
                near = LAZIM_TEMPLE,
                options = listOf("Remove the statue's left arm"),
                expectDialogue = true,
            )
            expectVarbit("enakh_left_arm_taken", 1)
            useOnLoc(
                "chisel",
                "enakh_fallen_statue_east_multiloc",
                near = LAZIM_TEMPLE,
                options = listOf("Remove the statue's right arm"),
                expectDialogue = true,
            )
            expectVarbit("enakh_right_arm_taken", 1)
            useOnLoc(
                "chisel",
                "enakh_fallen_statue_east_multiloc",
                near = LAZIM_TEMPLE,
                options = listOf("Remove the statue's left leg"),
                expectDialogue = true,
            )
            expectVarbit("enakh_left_leg_taken", 1)
            // The last limb: no menu.
            useOnLoc("chisel", "enakh_fallen_statue_east_multiloc", near = LAZIM_TEMPLE)
            expectVarbit("enakh_right_leg_taken", 1)
            for (limb in listOf("arm_left", "arm_right", "leg_left", "leg_right")) {
                expectCarrying("enakh_$limb")
            }
            // Talk to Lazim again to retrieve the statue head.
            talk(
                "enakh_lazim_fallen_statue_east_multinpc",
                options = listOf("Do you know where the statue's head is?"),
            )
            expectVarbit("enakh_lazim_handedoverhead", 1)
            expectCarrying("enakh_statue_head_camel")
            // Take-sigil from the pedestal south of Lazim (the M sigil).
            locOp("enakh_pedestal_sigil_m", "Take-sigil", near = LAZIM_TEMPLE, radius = WIDE)
            expectCarrying("enakh_sigil_m")
            // The outer rooms: the matching limbs open the doors; the R, K and Z sigils.
            openDoor("enakh_door_right_arm", "enakh_arm_right", "enakh_right_armlock")
            openDoor("enakh_door_left_leg", "enakh_leg_left", "enakh_left_leglock")
            openDoor("enakh_door_left_arm", "enakh_arm_left", "enakh_left_armlock")
            openDoor("enakh_door_right_leg", "enakh_leg_right", "enakh_right_leglock")
            for (sigil in listOf("r", "k", "z")) {
                locOp(
                    "enakh_pedestal_sigil_$sigil",
                    "Take-sigil",
                    near = BOTTOM_CENTRE,
                    radius = WIDE,
                )
                expectCarrying("enakh_sigil_$sigil")
            }
            // The centre room: place the four sigils in their doors.
            for (sigil in listOf("m", "r", "k", "z")) {
                openDoor("enakh_door_${sigil}_sigil", "enakh_sigil_$sigil", "enakh_${sigil}_door")
            }
            expectState(EnakhrasLament.real(EnakhrasLament.IN_TEMPLE))
        }

        fun PlaythroughBuilder.openDoor(door: String, key: String, lock: String) {
            locOp(door, "Open", near = BOTTOM_CENTRE, radius = WIDE, expectDialogue = true)
            expectVarbit(lock, 1)
            expectNotCarrying(key)
        }

        /** The middle floor (stages 20-40; the four rooms and the barrier). */
        fun PlaythroughBuilder.middleFloor() {
            // Use soft clay on the pedestal.
            give("softclay")
            useOnLoc(
                "softclay",
                "enakh_pedestal_multiloc",
                near = LAZIM_PEDESTAL,
                expectDialogue = true,
            )
            expectVarbit("enakh_seen_pedestal", 1)
            expectCarrying("enakh_camel_mould_positive")
            // Use a chisel on the 5 kg granite.
            useOnHeld("chisel", "enakh_granite_medium", expectDialogue = true)
            expectCarrying("enakh_stone_head_akthanakos")
            // Place the new stone head in the pedestal (the vision).
            useOnLoc(
                "enakh_stone_head_akthanakos",
                "enakh_pedestal_multiloc",
                near = LAZIM_PEDESTAL,
                expectDialogue = true,
            )
            expectState(EnakhrasLament.real(EnakhrasLament.HEAD_PLACED))
            expectVarbit("enakh_pedestal_head", 1)
            expectVarbit("enakh_where_is_lazim", 2)
            // North-west: bread for Pentyn.
            give("bread")
            useOnNpc(
                "bread",
                "enakh_pentyn",
                at = PENTYN,
                options = listOf("It's okay, I don't need any help."),
            )
            expectVarbit("enakh_blood_room", 1)
            expectNotCarrying("bread")
            // North-east: Wind bolt on the furnace; south-west: Fire bolt on the fountain.
            // Harness: no spell-cast step (onOpNpcT with a spellbook button); their room bits.
            setVarbit("enakh_smoke_room", 1)
            setVarbit("enakh_ice_room", 1)
            // South-east: light the six braziers with the appropriate fuels.
            give("tinderbox")
            val fuels =
                listOf("logs", "oak_logs", "willow_logs", "maple_logs", "lit_candle", "coal")
            for ((index, fuel) in fuels.withIndex()) {
                give(fuel)
                useOnLoc(
                    fuel,
                    "enakh_brazier_${index + 1}_multiloc",
                    near = MIDDLE_CENTRE,
                    radius = WIDE,
                    expectDialogue = true,
                )
                expectVarbit("enakh_brazier_${index + 1}_multivar", 1)
                expectNotCarrying(fuel)
            }
            expectVarbit("enakh_shadow_room", 1)
            // Pass through the magic barrier.
            passBarrier()
        }

        fun PlaythroughBuilder.passBarrier() {
            locOp("enakh_magic_wall", "Pass-through", near = BARRIER, expectDialogue = true)
            expectLevel(1)
        }

        /** The top floor (stages 40-70). */
        fun PlaythroughBuilder.topFloor() {
            // Cast crumble undead on the Boneguard (Magic 39: 2 air, 2 earth, 1 chaos).
            setLevel("magic", 39)
            give("airrune", 2)
            give("earthrune", 2)
            give("chaosrune", 1)
            castOnNpcFrom("magic_spellbook:crumble_undead", "enakh_boneguard_multinpc", dx = 0, dz = -3, expectDialogue = true)
            expectState(EnakhrasLament.real(EnakhrasLament.BONEGUARD_FREED))
            expectCarrying("big_bones", 5)
            // Climb down the stone ladder; Protect from Melee on, talk to the new Boneguard.
            setVarbit("prayer_protectfrommelee", 1)
            talk(
                "enakh_akthanakos_boneguard_multinpc",
                at = AKTHANAKOS,
                options = listOf("Of course, I'll help you out.", "Okay, I'll start building."),
            )
            expectState(EnakhrasLament.real(EnakhrasLament.HELPING))
            expectVarbit("enakh_player_helps_akthanakos", 1)
            setVarbit("prayer_protectfrommelee", 0)
            buildWall()
        }

        /** The wall for Akthanakos (stages 60-70). */
        fun PlaythroughBuilder.buildWall() {
            // Three sandstones from the rubble: each on the southern wall, then the chisel.
            for (load in 1..ElTemple.WALL_LOADS) {
                locOp("enakh_rubblepile_3bricks", "Take-rock", near = AKTHANAKOS, radius = 16)
                expectCarrying("enakh_sandstone_medium")
                useOnLoc(
                    "enakh_sandstone_medium",
                    "enakh_largewall_r_multiloc",
                    near = AKTHANAKOS,
                    radius = 16,
                    expectDialogue = true,
                )
                expectVarbit("enakh_largewall_needs_trimming", 1)
                useOnLoc(
                    "chisel",
                    "enakh_largewall_r_multiloc",
                    near = AKTHANAKOS,
                    radius = 16,
                    expectDialogue = true,
                )
                expectVarbit("enakh_largewall_needs_trimming", 0)
                expectVarbit("enakh_largewall_multivar", load)
            }
            expectState(EnakhrasLament.real(EnakhrasLament.WALL_BUILT))
            // Talk to the Boneguard again: Akthanakos is freed, the Camulet, the cutscene.
            talk(
                "enakh_akthanakos_boneguard_multinpc",
                at = AKTHANAKOS,
                // A chat closed after he turns back: the freed Akthanakos carries on.
                resumeNpc = "enakh_akthanakos_multinpc" to coords("1_48_145_33_17"),
            )
            expectComplete()
            expectCarrying("camulet")
        }
    }
}
