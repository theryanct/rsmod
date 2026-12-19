package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.inv.HeldUOpScript
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.inv.PlayerUOpScript
import org.rsmod.api.obj.plugin.ObjTakePlugin
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.losttribe.LostTribe
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Lost Tribe, one step per OSRS Wiki Quick guide step: Sigmund, the castle witness, the Duke,
 * the cellar rubble and brooch, Reldo's book, the goblin generals, Mistag's greeting, Sigmund's key
 * and chest, the H.A.M. hideout's silverware, the treaty and Mistag.
 *
 * The witness (Cook, Hans, Bob, Father Aereck, Donie or Gee) is a random roll at the start, kept in
 * the server varp `lt_progress` (which `setVarbit` can't reach). These tests seed the test random
 * with zeros so the roll picks the first, the Cook (see [runSeeded]).
 *
 * Npcs are their world spawns: the `lost_tribe_sigmund`, `reldo` and `lost_tribe_mistag` multinpc
 * bases (the quest binds their children).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LostTribePlaythroughTest {
    @Test
    fun GameTestState.`lost tribe playthrough`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                requirements()
                toSilverware()
                // Bring the silverware to the Duke: he fires Sigmund and signs the treaty.
                talk("duke_of_lumbridge", options = listOf(SILVERWARE))
                expectCarrying("lost_tribe_treaty")
                expectNotCarrying("lost_tribe_silverware")
                // Mistag, with the treaty: the leaders' meeting.
                talk("lost_tribe_mistag")
                expectComplete()
                expectNotCarrying("lost_tribe_treaty")
            }
        )

    /** Interruption: closing the Duke's silverware hand-in early keeps it; talking again signs. */
    @Test
    fun GameTestState.`lost tribe close the silverware hand-in then talk again`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                requirements()
                toSilverware()
                talkAndClose("duke_of_lumbridge", closeAfter = 2, options = listOf(SILVERWARE))
                expectState(LostTribe.SILVERWARE)
                expectCarrying("lost_tribe_silverware")
                expectNotCarrying("lost_tribe_treaty")
                talk("duke_of_lumbridge", options = listOf(SILVERWARE))
                expectCarrying("lost_tribe_treaty")
                expectNotCarrying("lost_tribe_silverware")
            }
        )

    /** Sigmund won't start it without Goblin Diplomacy and Rune Mysteries; with both he does. */
    @Test
    fun GameTestState.`lost tribe needs goblin diplomacy and rune mysteries`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                talk("lost_tribe_sigmund", at = SIGMUND)
                expectState(0)
                completeOtherQuest(GOBLIN_DIPLOMACY)
                talk("lost_tribe_sigmund")
                expectState(0)
                completeOtherQuest(RUNE_MYSTERIES)
                talk("lost_tribe_sigmund", options = SIGMUND_START)
                expectState(LostTribe.STARTED)
            }
        )

    /** Requirement: the cellar rubble needs 17 Mining. */
    @Test
    fun GameTestState.`lost tribe rubble needs 17 mining`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                completeOtherQuest(GOBLIN_DIPLOMACY)
                completeOtherQuest(RUNE_MYSTERIES)
                setLevel("mining", 16)
                toConvinced()
                give("bronze_pickaxe")
                useOnLoc(
                    "bronze_pickaxe",
                    "lost_tribe_cellar_hole_blocking",
                    near = CELLAR_HOLE,
                    radius = 4,
                )
                expectState(LostTribe.CONVINCED)
                setLevel("mining", 17)
                useOnLoc(
                    "bronze_pickaxe",
                    "lost_tribe_cellar_hole_blocking",
                    near = CELLAR_HOLE,
                    radius = 4,
                )
                expectState(LostTribe.TUNNEL)
            }
        )

    /** The brooch lies in the tunnel (Quest Helper's tile), so one that's lost can be fetched again. */
    @Test
    fun GameTestState.`lost tribe a lost brooch lies in the tunnel again`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                forceState(LostTribe.TUNNEL)
                talk("duke_of_lumbridge", at = DUKE, options = listOf("I dug through the rubble..."))
                expectHeard("That tunnel could have many origins. I suggest you investigate further.")
                expectState(LostTribe.TUNNEL)
                fetchBrooch()
                talk("duke_of_lumbridge", at = DUKE, options = listOf("I dug through the rubble..."))
                expectState(LostTribe.BROOCH_SHOWN)
            }
        )

    /** Standing right at the hole, the first squeeze already takes you through, both ways. */
    @Test
    fun GameTestState.`lost tribe squeeze through from the hole's own tile`() =
        runSeeded(
            playthrough(LOST_TRIBE, LostTribe::class) {
                forceState(LostTribe.TUNNEL)
                locOp(HOLE, "Squeeze-through", near = HOLE_CELLAR, radius = 0, from = HOLE_CELLAR)
                expectNear(TUNNEL_SIDE, 0)
                locOp(HOLE, "Squeeze-through", near = HOLE_TUNNEL, radius = 0, from = HOLE_TUNNEL)
                expectNear(CELLAR_SIDE, 0)
            }
        )

    /** Through the hole, the brooch off the cave floor, and back to the cellar. */
    private fun PlaythroughBuilder.fetchBrooch() {
        expectNotCarrying("lost_tribe_brooch")
        locOp(HOLE, "Squeeze-through", near = HOLE_CELLAR, radius = 0)
        expectNear(TUNNEL_SIDE, 0)
        pickUp("lost_tribe_brooch", near = BROOCH)
        expectCarrying("lost_tribe_brooch")
        locOp(HOLE, "Squeeze-through", near = HOLE_TUNNEL, radius = 0)
        expectNear(CELLAR_SIDE, 0)
    }

    private fun PlaythroughBuilder.requirements() {
        // Goblin Diplomacy, Rune Mysteries; 13 Agility, 13 Thieving, 17 Mining.
        completeOtherQuest(GOBLIN_DIPLOMACY)
        completeOtherQuest(RUNE_MYSTERIES)
        setLevel("agility", 13)
        setLevel("thieving", 13)
        setLevel("mining", 17)
    }

    /** Quick guide 1-3: Sigmund, the witness (the Cook, seeded) and the Duke convinced. */
    private fun PlaythroughBuilder.toConvinced() {
        talk("lost_tribe_sigmund", at = SIGMUND, options = SIGMUND_START)
        expectState(LostTribe.STARTED)
        // The witness's own menu; its cellar option tells his account.
        talk("cook", at = COOK, options = speakAbout("The Lost Tribe") + listOf("Do you know what happened in the castle cellar?"))
        expectState(LostTribe.SAW_GOBLIN) // Quest Helper 2: go to the Duke
        // The Duke's option names the witness ("[NPC]" rewritten).
        talk(
            "duke_of_lumbridge",
            at = DUKE,
            options = listOf("The cook says he saw something in the cellar"),
        )
        expectState(LostTribe.CONVINCED)
    }

    /** Quick guide 3 to "Search the crate south of the ladder": the silverware in hand. */
    private fun PlaythroughBuilder.toSilverware() {
        toConvinced()
        // The cellar: a pickaxe on the rubble reopens the tunnel; the brooch lies a little way in.
        give("bronze_pickaxe")
        useOnLoc(
            "bronze_pickaxe",
            "lost_tribe_cellar_hole_blocking",
            near = CELLAR_HOLE,
            radius = 4,
        )
        expectState(LostTribe.TUNNEL)
        fetchBrooch()
        // Show the brooch to the Duke.
        talk("duke_of_lumbridge", options = listOf("I dug through the rubble..."))
        expectState(LostTribe.BROOCH_SHOWN)
        // Reldo in the Varrock Palace library, then the northern bookcase on the west wall.
        talk("reldo", at = RELDO, options = speakAbout("The Lost Tribe") + listOf("What can you tell me about this brooch?"))
        locOp("lost_tribe_bookcase", "Search", near = BOOKCASE, radius = 3)
        // Quest Helper 5 -> 6: the book sends you straight to the generals.
        expectState(LostTribe.SYMBOL)
        expectCarrying("lost_tribe_book")
        // The goblin generals in Goblin Village teach the old greetings.
        talk("general_wartface_green", at = WARTFACE, options = GENERALS)
        expectState(LostTribe.GENERALS)
        // Mistag at the end of the mines: the Goblin Bow (chosen from a menu here).
        talk("lost_tribe_mistag", at = MISTAG, options = listOf("Perform the Goblin Bow."))
        expectState(LostTribe.MET)
        // The Duke won't believe it, and tells of the missing silverware.
        talk("duke_of_lumbridge", options = listOf("I've made contact with the cave goblins..."))
        expectState(LostTribe.SIGMUND)
        // Pickpocket Sigmund's key; his chest in the spinning-wheel room holds H.A.M. robes.
        npcOp("lost_tribe_sigmund", "Pickpocket", expectDialogue = false)
        expectCarrying("lost_tribe_chest_key")
        locOp("lost_tribe_chest", "Open", near = CHEST, radius = 3)
        expectCarrying("ham_robe")
        talk("duke_of_lumbridge", options = listOf("Did you know Sigmund is a member of HAM?"))
        expectState(LostTribe.SILVERWARE)
        // The H.A.M. hideout: the crate south of the ladder.
        locOp("lost_tribe_crate", "Search", near = HAM_CRATE, radius = 10)
        expectCarrying("lost_tribe_silverware")
    }

    /**
     * [runPlaythrough], with the test random's first [SEEDED_ROLLS] rolls set to 0 so Sigmund's
     * witness roll (`random.of(0, 5) + 1`) picks the Cook. The setup mirrors `runPlaythrough`
     * (whose bridge list is private), as `UiPlaythroughTest.runPlaythroughWith` does.
     */
    private fun GameTestState.runSeeded(playthrough: Playthrough) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val realCollision = realCollision()
        val scripts = ((playthrough.scripts + BRIDGES) + strictLocScripts()).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, strictChildModule(), *scripts) { deps ->
            PlaythroughTypes.varBits = deps.varBitTypes
            random.fill(0, SEEDED_ROLLS)
            try {
                PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
            } finally {
                characterDatabase.close()
            }
        }
    }

    private companion object {
        /** The test random's sequence capacity (GameTestScope.VariableGameRandom). */
        const val SEEDED_ROLLS = 128

        val BRIDGES: List<KClass<out PluginScript>> =
            listOf(
                NpcUOpScript::class,
                LocUOpScript::class,
                PlayerUOpScript::class,
                HeldUOpScript::class,
                ObjTakePlugin::class,
                HeldOpScript::class,
            )

        val SIGMUND = coords("1_50_50_11_19")
        val DUKE = coords("1_50_50_10_24")
        val COOK = coords("0_50_50_8_15")
        val RELDO = coords("0_50_54_10_39")
        val WARTFACE = coords("0_46_54_14_56")
        val MISTAG = coords("0_51_150_56_15")

        /** The cellar's blocked hole (LostTribe CELLAR_SIDE/TUNNEL_SIDE are either side). */
        val CELLAR_HOLE = CoordGrid(3220, 9618, 0)
        const val HOLE = "lost_tribe_cavewall_hole_walldecor"
        val HOLE_CELLAR = CoordGrid(3219, 9618, 0)
        val HOLE_TUNNEL = CoordGrid(3221, 9618, 0)
        val CELLAR_SIDE = CoordGrid(3218, 9618, 0)
        val TUNNEL_SIDE = CoordGrid(3222, 9618, 0)
        /** Quest Helper's "Pick up the brooch on the floor" (objs.toml). */
        val BROOCH = CoordGrid(3230, 9610, 0)
        /** Wiki maps: Reldo's bookcase, Sigmund's chest (1st floor), the H.A.M. hideout crate. */
        val BOOKCASE = CoordGrid(3207, 3496, 0)
        val CHEST = CoordGrid(3209, 3217, 1)
        val HAM_CRATE = CoordGrid(3152, 9645, 0)

        val SIGMUND_START = listOf("Do you have any quests for me?", "Yes.")
        const val SILVERWARE = "I found the missing silverware in the HAM cave!"
        val GENERALS =
            listOf(
                "Have you ever heard of the Dorgeshuun?",
                "It doesn't really matter",
                "Well either way they refused to fight",
                "Well I found a brooch underground...",
                "Well why not show me both greetings?",
                "Thanks",
            )
    }
}
