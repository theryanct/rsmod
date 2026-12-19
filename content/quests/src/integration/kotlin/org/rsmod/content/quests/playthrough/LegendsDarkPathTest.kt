package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.map.CoordGrid

/**
 * Legends' Quest's Dark Path (focused: set up from Echned's bargain; the full Light Path run is
 * [LegendsQuestPlaythroughTest]).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LegendsDarkPathTest {
    /**
     * The Dark Path (Quick guide's "short path"), from Echned's bargain: the blue hat raises
     * Viyeldi, the dark dagger slays him, Echned takes the glowing dagger and shows his true face;
     * at the totem the three corrupted heroes rise before Nezikchened's last stand.
     */
    @Test
    fun GameTestState.`legends quest - the dark path`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class) {
                setVarp("legendsquest", LegendsQuest.BARGAINED)
                give("deathdagger")
                standAt(BLUE_HAT, teleport = true)
                pickUp("viyeldihat", near = BLUE_HAT, radius = 2)
                useOnNpc("deathdagger", "viyeldi", at = BLUE_HAT, scripted = true)
                expectCarrying("deathdaggerdone")
                standAt(SOURCE_STAND, teleport = true)
                npcOp("boulder_legends", "Push", at = SOURCE_BOULDER)
                killSpawned("nezikchened", near = SOURCE_STAND, radius = 10, mes = "Nezikchened's unearthly frame crumbles into dust.")
                expectState(LegendsQuest.SOURCE_FREED)
                expectNotCarrying("deathdaggerdone")
                // On to the totem (the tree is the Light Path test's): the heroes rise first.
                setVarp("legendsquest", LegendsQuest.POOL_RESTORED)
                give("thtotempole")
                standAt(OLD_TOTEM_STAND, teleport = true)
                useOnLoc("thtotempole", "lg_ord_totem_pole", near = OLD_TOTEM, radius = 1, expectDialogue = true)
                for (hero in listOf("san_tojalon", "irvig_senay", "ranalph_devere")) {
                    killSpawned(hero, near = OLD_TOTEM, radius = 10)
                }
                killSpawned("nezikchened", near = OLD_TOTEM, radius = 10)
                expectState(LegendsQuest.DEMON_SLAIN)
                useOnLoc("thtotempole", "lg_ord_totem_pole", near = OLD_TOTEM, radius = 1, expectDialogue = true)
                expectCarrying("thtotempolegift")
            }
        )

    /**
     * The dark dagger (or the Holy Force spell made of it) lost after the bargain: Echned tells his
     * story again and gives another, which Ungadulu turns into the spell that shows his true face.
     */
    @Test
    fun GameTestState.`legends quest - a lost dagger can be had again`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class) {
                setVarp("legendsquest", LegendsQuest.BARGAINED)
                anotherDagger()
                // With the dagger in the backpack he only asks why the task isn't done.
                npcOp("boulder_legends", "Push", at = SOURCE_BOULDER, options = listOf("I have to be going..."))
                expectHeard("Why do you return when your task is still incomplete?")
                expectCarrying("deathdagger", 1)
                standAt(LegendsQuest.OCTAGRAM_INSIDE, teleport = true)
                useOnNpc("deathdagger", "ungadulu_good")
                expectCarrying("holyforce")
                expectNotCarrying("deathdagger")
                standAt(SOURCE_STAND, teleport = true)
                npcOp("boulder_legends", "Push", at = SOURCE_BOULDER, options = listOf("I have to be going..."))
                heldOp("holyforce", "Cast Spell", expectDialogue = true)
                killSpawned("nezikchened", near = SOURCE_STAND, radius = 10, mes = "Nezikchened's unearthly frame crumbles into dust.")
                expectState(LegendsQuest.SOURCE_FREED)
            }
        )

    /** The glowing dagger lost after Viyeldi's death: the new dark one still opens the Light Path. */
    @Test
    fun GameTestState.`legends quest - a lost glowing dagger leaves the light path`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class) {
                setVarp("legendsquest", LegendsQuest.BARGAINED)
                give("deathdagger")
                standAt(BLUE_HAT, teleport = true)
                pickUp("viyeldihat", near = BLUE_HAT, radius = 2)
                useOnNpc("deathdagger", "viyeldi", at = BLUE_HAT, scripted = true)
                server("the glowing dagger is lost") { player ->
                    player.inv[player.inv.indexOfFirst { it?.id == PlaythroughNames.obj("deathdaggerdone") }] = null
                }
                anotherDagger()
                standAt(LegendsQuest.OCTAGRAM_INSIDE, teleport = true)
                useOnNpc("deathdagger", "ungadulu_good")
                expectCarrying("holyforce")
            }
        )

    /** Echned's story once more, up to the dagger. */
    private fun PlaythroughBuilder.anotherDagger() {
        standAt(SOURCE_STAND, teleport = true)
        npcOp("boulder_legends", "Push", at = SOURCE_BOULDER, options = BARGAIN)
        expectCarrying("deathdagger")
        expectState(LegendsQuest.BARGAINED)
    }

    private companion object {
        val SOURCE_STAND = CoordGrid(2391, 4681, 0)
        /** QH pushBoulder 2393,4679 (the Wiki's south boulder 2392,4678). */
        val SOURCE_BOULDER = CoordGrid(2392, 4678, 0)
        val BARGAIN =
            listOf(
                "Er... me?",
                "Not really, I just wondered if I could push that big rock.",
                "Why are you tortured?",
                "What can I do about that?",
                "I'll do what I must to get the water.",
                "Ok, I'll do it.",
            )
        /** QH useTotemOnTotem 2852,2917 (the old totem just east of the pool). */
        val OLD_TOTEM = CoordGrid(2852, 2917, 0)
        val OLD_TOTEM_STAND = CoordGrid(2853, 2916, 0)
        /** The blue hat's world spawn (objs.toml 0_37_73_11_40; QH pickUpHat 2379,4712). */
        val BLUE_HAT = CoordGrid(2379, 4712, 0)
    }
}
