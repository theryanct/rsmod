package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.zulrah.ZulAndraScript
import org.rsmod.content.bosses.zulrah.ZulrahScript
import org.rsmod.content.quests.regicide.Regicide
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.map.CoordGrid

/**
 * The way to Zulrah (Wiki "Zulrah"): Regicide to Port Tyras, High Priestess Zul-Harcinqa takes the
 * player as the sacrifice ("I won't let you sacrifice him - take me instead!"), then the sacrificial
 * boat's Board and Priestess Zul-Gwenwynig's "Yes, let's go." land the player on Zulrah's shrine.
 * Before the offer the boat refuses them; a return trip asks "Return to Zulrah's shrine?".
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZulAndraPlaythroughTest {
    @Test
    fun GameTestState.`offer yourself then board the boat to the shrine`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndraScript::class, BossArenaScript::class) {
                forceState(Regicide.CAMP_FOUND)
                // Before the offer: "The sacrificial boat is not for you!"
                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2, options = listOf("I'm off."), expectDialogue = true)
                expectVarbit("snakeboss_info", 0)
                expectNear(BOAT, radius = 6)

                talk(
                    "snakeboss_highpriest",
                    at = HARCINQA,
                    options =
                        listOf(
                            "How do people get chosen as a sacrifice to Zulrah?",
                            "I won't let you sacrifice him - take me instead!",
                            "I'm off.",
                        ),
                )
                expectVarbit("snakeboss_info", ZulAndraScript.OFFERED)

                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2, options = listOf("Yes, let's go."), expectDialogue = true)
                expectVarbit("snakeboss_info", ZulAndraScript.VISITED)
                expectNear(SHRINE, radius = 2)
            }
        )

    /**
     * Priestess Zul-Gwenwynig's "Yes, let's go." takes the offered player to the shrine (and only then is the visit
     * saved). There, on the real map's island (its U round her middle spot, water left out), a tile is free of every
     * cloud and of her in each phase of each rotation ("clouds never cover every tile").
     */
    @Test
    fun GameTestState.`the priestess takes the offered player to the shrine, where every phase leaves a free island tile`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndraScript::class, BossArenaScript::class, ZulrahScript::class) {
                forceState(Regicide.CAMP_FOUND)
                talk(
                    "snakeboss_highpriest",
                    at = HARCINQA,
                    options =
                        listOf(
                            "How do people get chosen as a sacrifice to Zulrah?",
                            "I won't let you sacrifice him - take me instead!",
                            "I'm off.",
                        ),
                )
                expectVarbit("snakeboss_info", ZulAndraScript.OFFERED)
                talk("snakeboss_priest_1op", at = GWENWYNIG, options = listOf("Yes, let's go."))
                expectVarbit("snakeboss_info", ZulAndraScript.VISITED)
                expectNear(SHRINE, radius = 2)
                server("on the real island, a free tile in every phase") { _ ->
                    val island = checkNotNull(ZulrahScript.live) { "her script isn't running" }.islandTiles().toSet()
                    val box = (ZulrahScript.ISLAND_NE.x - ZulrahScript.ISLAND_SW.x + 1) * (ZulrahScript.ISLAND_NE.z - ZulrahScript.ISLAND_SW.z + 1)
                    check(island.size in 1 until box) { "the island read ${island.size} walkable tiles of its $box box: not the real map's U" }
                    check(SHRINE in island) { "the shrine's landing $SHRINE isn't island floor" }
                    // Wiki "Zulrah": "It cannot be reached with melee (with the exception of halberds)": at every spot no
                    // island tile touches her 5x5, not even diagonally (one tile of swamp at least between).
                    for (spot in ZulrahScript.Spot.entries) {
                        val sw = spot.grid
                        val touching = island.filter { t -> t.x in sw.x - 1..sw.x + SIZE && t.z in sw.z - 1..sw.z + SIZE }
                        check(touching.isEmpty()) { "at $spot island tiles touch her: $touching (melee would reach her)" }
                    }
                    val clouds = cloudTiles()
                    for ((r, rotation) in ZulrahScript.ROTATIONS.withIndex()) {
                        for ((i, phase) in (listOf(ZulrahScript.OPENING) + rotation + ZulrahScript.CLOSING).withIndex()) {
                            val sw = phase.spot.grid
                            val free = island.filter { t -> t !in clouds && !(t.x in sw.x until sw.x + SIZE && t.z in sw.z until sw.z + SIZE) }
                            check(free.isNotEmpty()) { "rotation ${r + 1} phase ${i + 1}: every island tile is cloud or under her" }
                        }
                    }
                }
            }
        )

    @Test
    fun GameTestState.`the boat needs regicide to port tyras`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndraScript::class, BossArenaScript::class) {
                forceState(Regicide.CAMP_FOUND - 1)
                setVarbit("snakeboss_info", ZulAndraScript.VISITED)
                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2)
                expectNear(BOAT, radius = 6)
            }
        )

    /** Zul-Cheray (Wiki "Transcript:Zul-Cheray"): proud of her son before the player takes his place, cross after. */
    @Test
    fun GameTestState.`zul-cheray talks of her son's sacrifice before and after the player takes his place`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndraScript::class, BossArenaScript::class) {
                talk("snakeboss_gnome_1", at = CHERAY, options = listOf("How do you feel about that?", "Don't you mind that your son will die?"))
                expectHeard("The extra large ration of sacred swamp eels will be nice too.")
                setVarbit("snakeboss_info", ZulAndraScript.OFFERED)
                talk("snakeboss_gnome_1", at = CHERAY, options = listOf("I'm sorry."))
                expectHeard("You queue-jumper!")
                expectHeard("Now get on with sacrificing yourself.")
            }
        )

    /** The Sacrifice (Wiki "Transcript:Sacrifice"): the chosen one before, thankful after. */
    @Test
    fun GameTestState.`the sacrifice looks forward to zulrah before and thanks the player after`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndraScript::class, BossArenaScript::class) {
                talk(
                    "snakeboss_gnome_victim",
                    at = VICTIM,
                    options = listOf("Don't you care that you're going to die?", "Can I go and confront Zulrah myself?"),
                )
                expectHeard("I shall become one with my god.")
                expectHeard("perhaps you should ask her.")
                setVarbit("snakeboss_info", ZulAndraScript.OFFERED)
                talk("snakeboss_gnome_victim", at = VICTIM, options = listOf("Don't you understand that I've saved your life?"))
                expectHeard("Thank you for what you have done.")
            }
        )

    /** Her entry (content/bosses) reads Regicide's progress var itself: its camp-found value is the quest's. */
    @Test
    fun `the entry's regicide value is the quest's camp found`() {
        check(ZulAndraScript.REGICIDE_CAMP_FOUND == Regicide.CAMP_FOUND) {
            "ZulAndraScript.REGICIDE_CAMP_FOUND ${ZulAndraScript.REGICIDE_CAMP_FOUND}, Regicide.CAMP_FOUND ${Regicide.CAMP_FOUND}"
        }
    }

    /** Every tile her spec's clouds can cover (each `at_nearest` tile with its `spread`). */
    private fun cloudTiles(): Set<CoordGrid> {
        val spec = BossSpecLoader.load(ZulrahScript.KEY)
        val clouds = HashSet<CoordGrid>()
        for (special in spec.specials) for (effect in special.effects) {
            if (effect.effect != "lasting_pool") continue
            val spread = (effect.params["spread"] as Number).toInt()
            for (row in effect.params["at_nearest"] as List<*>) {
                val (x, z) = (row as List<*>).map { (it as Number).toInt() }
                for (dx in -spread..spread) for (dz in -spread..spread) clouds += CoordGrid(x + dx, z + dz, 0)
            }
        }
        check(clouds.isNotEmpty()) { "no cloud tiles read" }
        return clouds
    }

    private companion object {
        /** Her 5x5. */
        const val SIZE = 5
        /** World spawn 0_34_47_36_49. */
        val GWENWYNIG = CoordGrid(2212, 3057, 0)
        /** The sacrificial boat (map loc snakeboss_boat). */
        val BOAT = CoordGrid(2214, 3056, 0)
        /** World spawn 0_34_47_17_48. */
        val HARCINQA = CoordGrid(2193, 3056, 0)
        /**
         * Zul-Cheray's seat: the only seat in her Wiki square (2204,3051 r=2); the centre is the hut's table, which no
         * player reaches. Her sitting pose faces west (cache); the exact tile is our estimate. The Sacrifice: his Wiki
         * map (2210,3056).
         */
        val CHERAY = CoordGrid(2202, 3051, 0)
        val VICTIM = CoordGrid(2210, 3056, 0)
        /** Wiki Tile markers/Zulrah: the shrine's start tile. */
        val SHRINE = CoordGrid(2268, 3069, 0)
    }
}
