package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.content.quests.seaslug.SeaSlug
import org.rsmod.content.quests.seaslug.SeaSlug.Companion.SEA_SLUG
import org.rsmod.content.quests.slugmenace.SlugMenace
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Holgart's and Jeb's boat trips (rsmod-backlog#1302): the fishing platform's landing was in the water inside it, the
 * island's in a closed-in rock. Each test takes the real trip and then routes, on the real map, from where the player
 * landed to everything they need there. The other Sea Slug tests stage the npcs, so they can't see a bad landing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SeaSlugPlatformTest {
    @Test
    fun GameTestState.`holgart's boat leads to bailey, the ladder and back to holgart`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                forceState(SeaSlug.BOAT_FIXED)
                npcOp("holgartland", "Travel", at = HOLGART_LAND, expectDialogue = false)
                platform(real)
            }
        )
    }

    @Test
    fun GameTestState.`asking holgart for the trip lands on the same deck`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                forceState(SeaSlug.BOAT_FIXED)
                talk("holgartland", at = HOLGART_LAND, options = listOf("Will you take me there?"))
                platform(real)
            }
        )
    }

    @Test
    fun GameTestState.`jeb's boat in the slug menace leads to bailey and the way back`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SLUG_MENACE, SlugMenace::class, SeaSlug::class) {
                completeOtherQuest(SEA_SLUG)
                forceState(SlugMenace.GLUE_KNOWN)
                setVarbit("slug2_npc_track1", 1)
                npcOp("slug2_jeb", "Travel", at = JEB, expectDialogue = true)
                platform(real)
            }
        )
    }

    @Test
    fun GameTestState.`holgart's boat to the island leads to kent and back to the platform`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                forceState(SeaSlug.KENNITH)
                talk("holgartplatform", at = HOLGART_PLATFORM)
                expectState(SeaSlug.SAILED)
                island(real)
                talk("kent", at = KENT)
                expectState(SeaSlug.KENT)
                talk("holgartoutwater", at = HOLGART_ISLAND)
                platform(real)
            }
        )
    }

    /** The stage is saved when the boat leaves: a player who teleports off the island first must be able to sail again. */
    @Test
    fun GameTestState.`a player who left the island before finding kent can sail back`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                forceState(SeaSlug.SAILED)
                npcOp("holgartland", "Travel", at = HOLGART_LAND, expectDialogue = false)
                island(real)
            }
        )
    }

    /** On the platform before finding Kent: Holgart rows back to Witchaven, and from there to the island, Kent and back. */
    @Test
    fun GameTestState.`a player on the platform before finding kent can get to him and back`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                forceState(SeaSlug.SAILED)
                standAt(CoordGrid(2782, 3274, 0), teleport = true)
                talk("holgartplatform", at = HOLGART_PLATFORM, options = listOf("Okay, let's go back."))
                expectState(SeaSlug.SAILED)
                server("back in Witchaven") { check(it.coords == WITCHAVEN) { "at ${it.coords}, not $WITCHAVEN" } }
                npcOp("holgartland", "Travel", at = HOLGART_LAND, expectDialogue = false)
                island(real)
                talk("kent", at = KENT)
                expectState(SeaSlug.KENT)
                talk("holgartoutwater", at = HOLGART_ISLAND)
                platform(real)
            }
        )
    }

    /** The old ruin's stairs put the player in the rock outside the dungeon, with the false wall out of reach. */
    @Test
    fun GameTestState.`witchaven's ruin leads to the false wall and back up`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SLUG_MENACE, SlugMenace::class, FamilyCrest::class) {
                completeOtherQuest(SEA_SLUG)
                forceState(SlugMenace.SHRINE)
                locOp("slug2_ruin_entrance", "Climb-down", near = CoordGrid(2696, 3283, 0))
                walksTo(real, CoordGrid(2700, 9688, 0), "the false wall")
                // Family Crest's part of the same dungeon.
                walksTo(real, CoordGrid(2721, 9700, 0), "the rest of the dungeon")
                walksTo(real, CoordGrid(2696, 9683, 0), "the stairs up")
                locOp("slug2_dongeon_ruin_exit", "Climb-up", near = CoordGrid(2696, 9682, 0))
                walksTo(real, CoordGrid(2705, 3285, 0), "Witchaven")
                // Saves from the old landing and the closed rock round it.
                val inside = CoordGrid(2696, 9683, 0)
                expectLoginRelocation(2693..2700, 9681..9683, inside, "a save from when the ruin's stairs landed here", level = 0)
                for (at in listOf(CoordGrid(2698, 9682, 0), CoordGrid(2693, 9683, 0), CoordGrid(2700, 9683, 0))) {
                    standAt(at, teleport = true)
                    relog()
                    walksTo(real, CoordGrid(2700, 9688, 0), "the false wall")
                }
            }
        )
    }

    /** Saves from before the landings moved: Holgart no longer stands beside them, so a login must bring the player out. */
    @Test
    fun GameTestState.`a player who logs in on an old landing can go on`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SEA_SLUG, SeaSlug::class) {
                val old = "a save from when Holgart's boat landed here"
                val platform = CoordGrid(2782, 3274, 0)
                val island = CoordGrid(2800, 3320, 0)
                expectLoginRelocation(2778..2787, 3280..3283, platform, old, level = 0)
                expectLoginRelocation(2782..2787, 3284..3284, platform, old, level = 0)
                expectLoginRelocation(2798..2798, 3317..3317, island, old, level = 0)
                forceState(SeaSlug.BOAT_FIXED)
                for (at in listOf(CoordGrid(2782, 3284, 0), CoordGrid(2778, 3281, 0), CoordGrid(2787, 3280, 0))) {
                    standAt(at, teleport = true)
                    relog()
                    platform(real)
                }
                forceState(SeaSlug.SAILED)
                standAt(CoordGrid(2798, 3317, 0), teleport = true)
                relog()
                island(real)
                // A login on the deck itself stays where it was.
                val deck = CoordGrid(2780, 3284, 0)
                standAt(deck, teleport = true)
                relog()
                server("still on the deck") { check(it.coords == deck) { "at ${it.coords}, not $deck" } }
            }
        )
    }

    private fun GameTestState.realMap(): CollisionFlagMap = checkNotNull(realCollision()) { "no real map loaded" }

    private fun PlaythroughBuilder.platform(real: CollisionFlagMap) {
        walksTo(real, CoordGrid(2769, 3276, 0), "the door of Bailey's hut")
        walksTo(real, CoordGrid(2784, 3285, 0), "the ladder")
        walksTo(real, CoordGrid(2780, 3274, 0), "Holgart")
        walksTo(real, CoordGrid(2784, 3288, 0), "the damp sticks")
    }

    private fun PlaythroughBuilder.island(real: CollisionFlagMap) {
        walksTo(real, CoordGrid(2794, 3321, 0), "Kent")
        walksTo(real, CoordGrid(2801, 3321, 0), "Holgart on the island")
    }

    /** The player can walk, from where they stand, exactly onto [to]. */
    private fun PlaythroughBuilder.walksTo(real: CollisionFlagMap, to: CoordGrid, what: String) {
        server("walks on to $what") { player ->
            val at = player.coords
            check(at.level == to.level) { "landed on $at: $what is on level ${to.level}" }
            val route =
                RouteFinding(real).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
            check(route.success && !route.alternative) { "landed on $at: no way on foot to $what ($to)" }
        }
    }

    private companion object {
        val HOLGART_LAND = coords("0_42_51_35_40")
        val WITCHAVEN = CoordGrid(2722, 3302, 0)
        val JEB = CoordGrid(2721, 3304, 0)
        val HOLGART_PLATFORM = CoordGrid(2781, 3274, 0)
        val HOLGART_ISLAND = CoordGrid(2801, 3320, 0)
        val KENT = CoordGrid(2794, 3322, 0)
    }
}
