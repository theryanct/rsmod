package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.grimtales.GrimTales
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.grimtales.GrimTalesBeanstalk
import org.rsmod.content.quests.grimtales.GrimTalesPendant
import org.rsmod.content.quests.grimtales.GrimTalesTower
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Grim Tales (OSRS Wiki walkthrough; Quest Helper GrimTales). Part 1: Sylas, Grimgnash's bedtime
 * story (the Wiki's winning story) and the feather.
 */
class GrimTalesPlaythroughTest {
    @Test
    fun GameTestState.`part 1 sylas and grimgnash's feather`() {
        runPlaythrough(
            playthrough(GRIM_TALES, GrimTales::class) {
                setOtherQuestState(WITCHS_HOUSE, WITCHS_HOUSE.complete)
                setLevel("farming", 45)
                setLevel("herblore", 52)
                setLevel("thieving", 58)
                setLevel("agility", 59)
                setLevel("woodcutting", 71)
                talk("grim_sylas", at = SYLAS, options = listOf("I should be off, I think."))
                expectState(GrimTales.ITEMS)

                standAt(GRIMGNASH.translate(2, 0), teleport = true)
                talk(
                    "grim_grimgnash",
                    at = GRIMGNASH,
                    options =
                        listOf(
                            "I heard you were a great and mighty Griffin!",
                            "There once was a graveyard filled with undead.",
                            "There lived a skeleton named Skullrot.",
                            "Skullrot was insane!",
                            "Skullrot hungrily grabbed the gnome's hair.",
                            "Started to strangle the poor gnome.",
                            "He saw a hole he could just fit through.",
                        ),
                )
                expectVarbit("grim_griffin_asleep", 1)
                locOp("grim_feather_pile", "Take", near = FEATHERS, radius = 2)
                expectCarrying("grim_griffin_feather")

                standAt(SYLAS.translate(0, -1), teleport = true)
                talk("grim_sylas", at = SYLAS, options = listOf("I should be off, I think."))
                expectVarbit("grim_given_feather", 1)
            }
        )
    }

    @Test
    fun GameTestState.`part 2 the tower, the drain pipe and rupert's beard`() {
        runPlaythrough(
            playthrough(GRIM_TALES, GrimTales::class, GrimTalesTower::class) {
                setVarbit("grim_quest", GrimTales.ITEMS)
                setLevel("thieving", 58)
                standAt(GrimTalesTower.WALL_OUTSIDE, teleport = true)
                locOp("grim_watchtower_courtyard_wall_jump", "Climb-over", near = WALL, radius = 1, from = GrimTalesTower.WALL_OUTSIDE)
                idle(2)
                expectNear(GrimTalesTower.WALL_INSIDE, radius = 0)

                locOp("grim_watchtower_03_pipe", "Talk-into", near = PIPE, radius = 1)
                expectVarbit("grim_dwarfquest", GrimTalesTower.PIPE_TALKED)
                locOp(
                    "grim_watchtower_03_pipe",
                    "Talk-into",
                    near = PIPE,
                    radius = 1,
                    options = listOf("I could try and climb up.", "Is there anything up there that can help?"),
                )
                expectVarbit("grim_dwarfquest", GrimTalesTower.BEARD_DOWN)

                locOp("grim_watchtower_beard_bottom_multi", "Climb up", near = BEARD, radius = 1)
                idle(1)
                expectNear(GrimTalesTower.TOWER_TOP, radius = 1)
                locOp("grim_watchtower_south_window_multi", "Talk-to", near = WINDOW, radius = 1)
                expectVarbit("grim_dwarfquest", GrimTalesTower.TOLD)
                locOp("grim_watchtower_south_window_multi", "Climb-down", near = WINDOW, radius = 1)
                idle(1)
                expectNear(GrimTalesTower.BEARD_FOOT, radius = 1)
            }
        )
    }

    @Test
    fun GameTestState.`parts 3 and 4 the pendant, the helmet, the beans, glod and the stalk`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(GRIM_TALES, GrimTales::class, GrimTalesTower::class, GrimTalesPendant::class, GrimTalesBeanstalk::class) {
                setVarbit("grim_quest", GrimTales.ITEMS)
                setVarbit("grim_given_feather", 1)
                setVarbit("grim_dwarfquest", GrimTalesTower.TOLD)
                setLevel("agility", 59)
                setLevel("woodcutting", 71)
                setLevel("hitpoints", 99)
                setLevel("defence", 99)
                standAt(MIAZRQA.translate(0, -2), teleport = true)
                talk(
                    "grim_miazrqa",
                    at = MIAZRQA,
                    options =
                        listOf(
                            "I see there is an embarrassed-looking dwarf...",
                            // A wrong guess: Miazrqa corrects it and still makes the request.
                            "Your first-cousin, once removed?",
                            "I need a key for the house.",
                            "I should be off, I think.",
                        ),
                )
                expectVarbit("grim_dwarfquest", GrimTalesPendant.ASKED)
                expectCarrying("witches_doorkey")

                standAt(PIANO.translate(0, 2), teleport = true)
                locOp("grim_grandpiano", "Play", near = PIANO, radius = 2)
                for (key in listOf("ue", "uf", "ue", "ud", "uc", "la", "le", "lg", "la")) ifButton("grim_piano:$key")
                expectVarbit("grim_piano_used", 1)
                locOp("grim_grandpiano", "Search", near = PIANO, radius = 2)
                expectCarrying("grim_turnip", GrimTalesPendant.OGLEROOTS)
                give("tarrominvial", 2)
                useOnHeld("grim_turnip", "tarrominvial")
                useOnHeld("grim_turnip", "tarrominvial")
                expectCarrying("grim_shrinking_potion", 2)

                standAt(GrimTalesPendant.SOUTH_ROOM, teleport = true)
                heldOp("grim_shrinking_potion", "Drink")
                expectNear(GrimTalesPendant.MAZE_START, radius = 2)
                expectCarrying("grim_shrinking_potion", 1)
                locOp("grim_mouse_hole_wall_climb_up", "Climb-up", near = NAILS[0], radius = 1)
                locOp("grim_mouse_hole_wall_climb_up", "Climb-up", near = NAILS[1], radius = 1)
                locOp("grim_mouse_hole_wall_climb_up", "Climb-up", near = NAILS[2], radius = 1)
                locOp("grim_mouse_hole_wall_climb_down", "Climb-down", near = NAILS[3], radius = 1)
                locOp("grim_mouse_hole_wall_climb_up", "Climb-up", near = NAILS[4], radius = 1)
                locOp("grim_pendant_multi", "Take", near = PENDANT, radius = 3)
                expectCarrying("grim_pendant")
                expectNear(GrimTalesPendant.SOUTH_ROOM, radius = 1)

                standAt(MIAZRQA.translate(0, -2), teleport = true)
                talk("grim_miazrqa", at = MIAZRQA)
                expectVarbit("grim_dwarfquest", GrimTalesPendant.PENDANT_GIVEN)
                expectVarbit("grim_dwarf_vis", 1)
                talk("grim_rupert", at = RUPERT)
                expectCarrying("grim_helmet")

                standAt(SYLAS.translate(0, -1), teleport = true)
                talk("grim_sylas", at = SYLAS)
                expectVarbit("grim_given_helmet", 1)
                expectState(GrimTalesBeanstalk.BEANS)
                expectCarrying("grim_beans")

                give("dibber")
                give("watering_can_8")
                standAt(MOUND.translate(0, -2), teleport = true)
                useOnLoc("grim_beans", "grim_beanstalk_multi", near = MOUND, radius = 2)
                expectVarbit("grim_stalk_state", GrimTalesBeanstalk.PLANTED)
                useOnLoc("watering_can_8", "grim_beanstalk_multi", near = MOUND, radius = 2)
                expectState(GrimTalesBeanstalk.STALK)

                locOp("grim_beanstalk_multi", "Climb", near = MOUND, radius = 2)
                expectNear(GrimTalesBeanstalk.CLOUD_LANDING, radius = 3)
                expectNpc("grim_glod", near = GrimTalesBeanstalk.GLOD_SPAWN, radius = 10)
                // His first swing calls on the gods for Attack and Strength (Transcript). Playthroughs
                // load no npc combat, so the swing's hit event (NvPCombat's) is published here.
                server("glod swings at the player") { player ->
                    val scope = world!!
                    val glod =
                        scope.npcRepo.findAll(ZoneKey.from(GrimTalesBeanstalk.GLOD_SPAWN), 2).first {
                            it.type.internalName == "grim_glod"
                        }
                    val before = glod.attackLvl
                    val handled = scope.eventBus.publish(NpcAttackHitEvent(glod, player, HitType.Melee, 0))
                    check(handled) { "no NpcAttackHitEvent subscriber" }
                    check(glod.attackLvl > before) {
                        "glod ${glod.id}/${glod.coords} not boosted (attack $before -> ${glod.attackLvl}); player ${player.coords}"
                    }
                    // Sent between ticks: the next advance clears the capture client, so read it here.
                    val text = "Glod appears to have more Strength and Attack power than before!"
                    check(scope.client.filterIsInstance<MessageGame>().any { text in it.message }) { "no message: $text" }
                }
                killSpawned("grim_glod", near = GrimTalesBeanstalk.GLOD_SPAWN, radius = 10)
                expectVarbit("grim_giant_dead", 1)
                pickUp("grim_golden_goblin", near = GrimTalesBeanstalk.GLOD_SPAWN, radius = 10)
                expectCarrying("grim_golden_goblin")
                locOp("grim_beanstalk_top_top", "Climb-down", near = STALK_TOP, radius = 6)
                standAt(SYLAS.translate(0, -1), teleport = true)
                talk("grim_sylas", at = SYLAS)
                expectState(GrimTalesBeanstalk.CHOP)

                give("bronze_axe")
                standAt(MOUND.translate(0, -2), teleport = true)
                useOnLoc("grim_shrinking_potion", "grim_beanstalk_multi", near = MOUND, radius = 2)
                expectVarbit("grim_stalk_state", GrimTalesBeanstalk.SHRUNK)
                locOp("grim_beanstalk_multi", "Chop", near = MOUND, radius = 2)
                expectState(GrimTalesBeanstalk.CHOPPED)

                standAt(SYLAS.translate(0, -1), teleport = true)
                talk("grim_sylas", at = SYLAS)
                expectState(GrimTales.COMPLETE)
                expectCarrying("grim_wear_helmet")
            }
        ) {
            world = this
        }
    }

    private companion object {
        /** grim_sylas spawn, world-spawns 0_45_53_11_62. */
        val SYLAS = CoordGrid(2891, 3454, 0)
        /** grim_grimgnash spawn, world-spawns 0_44_54_49_54; his feather pile (QH 2864,3510). */
        val GRIMGNASH = CoordGrid(2865, 3510, 0)
        val FEATHERS = CoordGrid(2864, 3510, 0)
        /** Rupert's tower (cache map): the crumbling wall, drain pipe, beard foot and window. */
        val WALL = CoordGrid(2971, 3462, 0)
        val PIPE = CoordGrid(2966, 3465, 0)
        val BEARD = CoordGrid(2968, 3464, 0)
        val WINDOW = CoordGrid(2968, 3467, 2)
        /** Miazrqa (QH 2968,3473); the witch's basement piano (QH 2908,9870). */
        val MIAZRQA = CoordGrid(2968, 3473, 0)
        val PIANO = CoordGrid(2908, 9870, 0)
        /** QH's five sets of nails and the pendant (2279,5555,3). */
        val NAILS =
            listOf(
                CoordGrid(2282, 5543, 0),
                CoordGrid(2268, 5520, 1),
                CoordGrid(2270, 5515, 2),
                CoordGrid(2283, 5530, 3),
                CoordGrid(2284, 5542, 2),
            )
        val PENDANT = CoordGrid(2279, 5555, 3)
        /** The Earth Mound south-east of Taverley (QH 2922,3425). */
        val MOUND = CoordGrid(2922, 3425, 0)
        /** The top of the beanstalk on the cloud (cache map). */
        val STALK_TOP = CoordGrid(2139, 5518, 3)
        /** Rupert once freed, outside his tower (world spawn 0_46_54_26_17). */
        val RUPERT = CoordGrid(2970, 3473, 0)
    }
}
