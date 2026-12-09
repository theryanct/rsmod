package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.seaslug.SeaSlug
import org.rsmod.content.quests.seaslug.SeaSlug.Companion.SEA_SLUG
import org.rsmod.map.CoordGrid

/**
 * Sea Slug, one step per OSRS Wiki Quick guide step: Caroline, Holgart's swamp paste, the fishing
 * platform (Bailey, Kennith), Kent's island, Bailey's torch lit with the dried sticks, the badly
 * repaired wall, the crane and Caroline's reward. Needs 30 Firemaking (the torch).
 *
 * Npcs stand at their quests npcs.toml spawns (platform lower deck level 1, Kennith's cabin level
 * 2); the loc pins are the Wiki's (crane and wall plane 1, the ladder by the damp sticks plane 0),
 * which disagree with those levels: whichever is wrong, the runner names the real loc.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SeaSlugPlaythroughTest {
    @Test
    fun GameTestState.`sea slug playthrough`() =
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                toRescued()
                // Finishing up 2: Caroline's reward.
                talk("caroline")
                expectComplete()
                expectCarrying("bigoysterpearls")
            }
        )

    /** Interruption: walking off from Caroline's reward chat pays nothing; talking again does. */
    @Test
    fun GameTestState.`sea slug close the reward then talk again`() =
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                toRescued()
                talkAndClose("caroline", closeAfter = 1)
                expectState(SeaSlug.RESCUED)
                expectNotCarrying("bigoysterpearls")
                talk("caroline")
                expectComplete()
                expectCarrying("bigoysterpearls")
            }
        )

    /** Quick guide: the platform, the upper platform, the island and saving Kennith. */
    private fun PlaythroughBuilder.toRescued() {
        setLevel("firemaking", 30)
        // The platform 1: Caroline in Witchaven.
        talk("caroline", at = CAROLINE, options = listOf("Yes."))
        expectState(SeaSlug.STARTED)
        // 2: Holgart asks for swamp paste first (Quest Helper 2: give him some), then takes it
        // and fixes his boat.
        talk("holgartland", at = HOLGART)
        expectState(SeaSlug.ASKED_PASTE)
        give("swamppaste")
        talk("holgartland")
        expectState(SeaSlug.BOAT_FIXED)
        expectNotCarrying("swamppaste")
        // 3: to the platform. The Quick guide right-clicks Travel; only Talk-to is bound on land
        // (SeaSlug.kt binds Travel on the platform Holgart only), so ask him instead.
        talk("holgartland", options = listOf("Will you take me there?"))
        // 4-5: the broken glass (hut to the west, given) and the damp sticks (north-east corner).
        give("broken_glass")
        // Ground take isn't loaded (no quest handler for damp sticks); gathering isn't tested.
        give("damp_sticks")
        // Not in the Quick guide: SeaSlug.kt only lets Kennith talk once Bailey has (3 -> 4);
        // the transcript has Bailey's first chat under "At the Fishing Platform".
        talk("bailey", at = BAILEY)
        expectState(SeaSlug.BOAT_FIXED) // Quest Helper 3: Bailey doesn't advance
        // 6 + Upper platform: up the ladder, Kennith in the west cabin.
        locOp("seaslug_ladder", "Climb-up", near = DAMP_STICKS, radius = 6)
        talk("kennith", at = KENNITH)
        expectState(SeaSlug.KENNITH)
        // Remote island: Holgart sails there, Kent, Holgart back.
        talk("holgartplatform", at = HOLGART_PLATFORM)
        expectState(SeaSlug.SAILED)
        talk("kent", at = KENT)
        expectState(SeaSlug.KENT)
        talk("holgartoutwater", at = HOLGART_ISLAND)
        // Saving Kennith 1: Bailey's unlit torch.
        talk("bailey")
        expectState(SeaSlug.TORCH)
        expectCarrying("torch_unlit")
        // 2-3: the glass dries the sticks, rubbing them lights the torch.
        useOnHeld("broken_glass", "damp_sticks")
        expectCarrying("dry_sticks")
        heldOp("dry_sticks", "Rub-together")
        expectCarrying("torch_lit")
        expectNotCarrying("torch_unlit")
        // 4-5: up the ladder with the lit torch, Kennith again.
        locOp("seaslug_ladder", "Climb-up", near = DAMP_STICKS, radius = 6)
        talk("kennith")
        expectState(SeaSlug.KENNITH_ASKED) // Quest Helper 8: kick the wall
        // 6: kick the badly repaired wall.
        // The wall is on the platform's upper level (Quest Helper 2768,3289,1).
        locOp("seaslug_wall_closed", "Kick", near = WALL, radius = 4)
        expectState(SeaSlug.WALL_BROKEN)
        // 7: Kennith again.
        talk("kennith")
        expectState(SeaSlug.TOLD_KENNITH)
        // 8: the crane lowers him to Holgart's boat.
        locOp("seaslug_crane", "Rotate", near = CRANE, radius = 4)
        expectState(SeaSlug.RESCUED)
        // Finishing up 1: Holgart back to Witchaven.
        talk("holgartplatform")
    }

    private companion object {
        val CAROLINE = coords("0_42_51_28_38")
        /** The world spawns the holgartland multinpc (the quest binds its children). */
        val HOLGART = coords("0_42_51_35_40")
        // Platform levels as the world spawns them (the map's bridge tiles shift down a level:
        // lower deck 0, upper 1); the runner now spawns the real spawn, so these must match.
        val BAILEY = coords("0_43_51_12_11")
        /** The world spawns the kennith multinpc (the quest binds kennith_platform). */
        val KENNITH = coords("1_43_51_13_22")
        val HOLGART_PLATFORM = coords("0_43_51_29_20")
        val KENT = coords("0_43_51_45_55")
        val HOLGART_ISLAND = coords("0_43_51_47_53")
        /** Damp sticks item spawn (Wiki, lower deck level 0); the ladder is right next to them. */
        val DAMP_STICKS = CoordGrid(2784, 3289, 0)
        /** Badly repaired wall (Wiki map, plane 1). */
        val WALL = CoordGrid(2768, 3289, 1)
        /** Crane (Sea Slug) (Wiki map, plane 1). */
        /** The crane, upstairs with the wall (real map L2). */
        val CRANE = CoordGrid(2770, 3287, 1) // Wiki: Crane (Sea Slug) 2772,3290 plane 1
    }
}
