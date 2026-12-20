package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.golem.TheGolem
import org.rsmod.content.quests.golem.TheGolem.Companion.THE_GOLEM
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm.Companion.SHADOW_OF_THE_STORM
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.map.CoordGrid

/**
 * Shadow of the Storm, one step per OSRS Wiki Quick guide step: Father Reen, Father Badden,
 * Silverlight dyed with a black mushroom, the strange implement, Evil Dave with three black items,
 * Denath, Jennifer's mould, Matthew, a sigil at the Al Kharid furnace, the clay golem and the kiln,
 * the book back to Matthew, the first ritual (Denath's order), the dropped sigils, rallying Evil Dave,
 * Badden, Reen and the golem (reprogrammed with the strange implement), the second ritual (the tome's
 * order), Agrith-Naar, and Darklight.
 *
 * Random rolls the runner can't drive are set: the incantation (0..4, so the tome reads Caldar
 * Nahudu Agrith-Naar Camerinthum Tarren and Denath recites it reversed) and the kiln (the first).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShadowOfTheStormPlaythroughTest {
    @Test
    fun GameTestState.`shadow of the storm playthrough`() =
        runPlaythrough(
            // TheGolem: the portal and the golem's head (GolemHooks); TempSpawnsScript: the throne
            // room cast's kills (onKilled); Crafting: the furnace use the sigil smelt answers.
            playthrough(
                SHADOW_OF_THE_STORM,
                ShadowOfTheStorm::class,
                TheGolem::class,
                TempSpawnsScript::class,
                Crafting::class,
            ) {
                completeOtherQuest(DEMON_SLAYER)
                completeOtherQuest(THE_GOLEM)
                setLevel("crafting", 30)
                setLevel("defence", 10)
                startingOut()
                ritual()
                // Interruption: log out and back in mid-quest; the state and the sigils survive.
                relog()
                expectState(OUTSIDE)
                rally()
                finalFight()
            }
        )

    /**
     * Wiki "Darklight": "If lost, Darklight can be reclaimed from Sir Prysin for a cost of 1,000
     * coins" (Transcript:Sir Prysin); the option needs no Silverlight-line sword owned.
     */
    @Test
    fun GameTestState.`sir prysin sells a lost darklight back for 1000 coins`() =
        runPlaythrough(
            playthrough(SHADOW_OF_THE_STORM, ShadowOfTheStorm::class, DemonSlayer::class) {
                completeOtherQuest(DEMON_SLAYER)
                completeOtherQuest(THE_GOLEM)
                // The quest itself is the precondition here (the main playthrough plays it).
                setVarbit("agrith_quest", COMPLETE)
                expectNotCarrying("darklight")
                give("coins", 1_000)
                talk(
                    "sir_prysin",
                    at = PRYSIN,
                    options =
                        listOf(
                            "Yes, although I'm afraid I've lost Silverlight.",
                            "Is there any chance of me borrowing it again?",
                            "Ok, I'll pay.",
                        ),
                )
                expectCarrying("darklight")
                expectNotCarrying("coins")
            }
        )

    /** Quick guide "Starting out". */
    private fun PlaythroughBuilder.startingOut() {
        talk("agrith_reen_alkharid", at = REEN, options = listOf("Yes."))
        expectState(STARTED)
        // No Silverlight with them: Reen "found it on the sand" and hands it over.
        expectCarrying("silverlight")
        talk("agrith_badden_uzer", at = BADDEN, options = listOf("Reen sent me.", "So what do you want me to do?", "How can I do that?"))
        expectState(INFILTRATE)
        locOp("golem_black_mushrooms", "Pick", near = MUSHROOMS, radius = 4, expectDialogue = true)
        useOnHeld("golem_mushroom", "silverlight")
        expectCarrying("agrith_silverlight_dyed")
        locOp("golem_insidestairs_top", "Climb-down", near = BADDEN, radius = 8)
        pickUp("golem_golemkey", near = IMPLEMENT)
        expectCarrying("golem_golemkey")
        for (item in listOf("black_full_helm", "black_platebody", "black_platelegs")) {
            give(item)
            wear(item)
        }
        wear("agrith_silverlight_dyed")
        // A chat closed after the escort leaves the player in the throne room: Denath carries on.
        talk(
            "agrith_dave_at_portal",
            at = DAVE_PORTAL,
            options = listOf("I want to join your group.", "I'm evil!", "What do I have to do?"),
            resumeNpc = "agrith_denath" to DENATH,
            resumeFromState = 30,
        )
        expectState(TASKS)
        // The incantation roll (Quest Helper's words by index): the tome reads 0 1 2 3 4.
        for (i in 1..5) setVarbit("agrith_incantation_$i", i - 1)
    }

    /** Quick guide "Ritual". */
    private fun PlaythroughBuilder.ritual() {
        talk("agrith_jennifer", at = JENNIFER, scripted = true, options = listOf("Do you have the demonic sigil mould?"))
        expectCarrying("agrith_sigil_mould")
        talk("agrith_matthew", at = MATTHEW, scripted = true, options = listOf("Do you know what happened to Josef?"))
        expectState(ASKED_MATTHEW)
        // Any furnace: Edgeville's (as in Between a Rock...).
        give("silver_bar")
        standAt(FURNACE_SIDE, teleport = true)
        useOnLoc("silver_bar", "varrock_diary_furnace", near = FURNACE, radius = 3)
        expectCarrying("agrith_sigil")
        standAt(UZER_SQUARE, teleport = true)
        talk("golem_golem", at = GOLEM, options = listOf("Speak about Shadow of the Storm", "Did you see anything happen last night?"))
        expectState(ASKED_GOLEM)
        setVarbit("agrith_kiln", 0)
        locOp("agrith_kiln_1", "Look-in", near = KILN_1, radius = 3, expectDialogue = true)
        expectCarrying("agrith_book")
        heldOp("agrith_book", "Read", expectDialogue = true)
        enterThroneRoom()
        // Denath's cast spawn, checked per step (step 53 chant once found none).
        expectNpc("agrith_denath", near = DENATH)
        talk("agrith_matthew", at = MATTHEW, scripted = true)
        expectState(BOOK_SHOWN)
        expectNpc("agrith_denath", near = DENATH)
        talk("agrith_matthew", at = MATTHEW, scripted = true)
        expectState(RITUAL)
        expectNpc("agrith_denath", near = DENATH)
        standAt(FIRST_CIRCLE)
        expectNpc("agrith_denath", near = DENATH)
        heldOp("agrith_sigil", "Chant", options = DENATH_ORDER, expectDialogue = true)
        expectState(AFTER_RITUAL)
        expectVarbit("agrith_convinced_dave", 1)
        // "TAKE THE DEMONIC SIGIL DENATH DROPPED ON THE FLOOR."
        pickUp("agrith_sigil", near = FIRST_CIRCLE, radius = 1)
        expectCarrying("agrith_sigil", 2)
        // Out through the portal: Tanya falls; her sigil.
        locOp("golem_demon_portal", "Enter", near = THRONE_EXIT, radius = 4, expectDialogue = true)
        expectState(OUTSIDE)
        pickUp("agrith_sigil", near = PORTAL_BACK, radius = 2)
        expectCarrying("agrith_sigil", 3)
    }

    /** Quick guide "Rallying the troops" (Evil Dave first, from the passage). */
    private fun PlaythroughBuilder.rally() {
        talk("agrith_dave_in_passage", at = DAVE_PASSAGE, options = listOf("You've got to get back to the throne room!"))
        expectVarbit("agrith_convinced_dave", 2)
        expectCarrying("agrith_sigil", 4)
        locOp("golem_insidestairs_base", "Climb-up", near = STAIRS_BASE, radius = 4)
        talk("agrith_badden_uzer", at = BADDEN)
        expectVarbit("agrith_badden_uzer", 2)
        talk("agrith_reen_uzer", at = REEN_UZER, options = listOf("Oh, don't be so simple-minded!"))
        expectVarbit("agrith_reen_uzer", 2)
        talk("golem_golem", at = GOLEM, options = listOf("Speak about Shadow of the Storm", "I could just reprogram you again."))
        expectVarbit("agrith_convinced_golem", 1)
        useOnNpc("golem_golemkey", "golem_golem", expectDialogue = true)
        expectVarbit("agrith_convinced_golem", 2)
        talk("golem_golem", at = GOLEM, options = listOf("Speak about Shadow of the Storm"))
        expectVarbit("agrith_convinced_golem", 3)
        expectCarrying("agrith_sigil", 1)
    }

    /** Quick guide "The final fight". */
    private fun PlaythroughBuilder.finalFight() {
        enterThroneRoom()
        talk("agrith_matthew", at = MATTHEW, scripted = true, options = listOf("Yes."))
        expectState(SECOND_RITUAL)
        standAt(SECOND_CIRCLE)
        heldOp("agrith_sigil", "Chant", options = TOME_ORDER, expectDialogue = true)
        expectState(FIGHT)
        setLevel("hitpoints", 99)
        // Wiki: "Kill Agrith Naar with any weapon, but the final blow must be with Silverlight."
        give("bronze_sword")
        wear("bronze_sword")
        hitSpawned("agrith_naar", near = NAAR, damage = 200, expectHp = 12, radius = 10)
        // "The demon will heal if you run away": out through the portal and back, he is whole.
        locOp("golem_demon_portal", "Enter", near = THRONE_EXIT, radius = 4)
        expectState(FIGHT)
        enterThroneRoom()
        hitSpawned("agrith_naar", near = NAAR, damage = 0, expectHp = NAAR_HP, radius = 10)
        hitSpawned("agrith_naar", near = NAAR, damage = 200, expectHp = 12, radius = 10)
        wear("agrith_silverlight_dyed")
        // Wiki: "The player must remain in melee distance when finishing him off".
        standAt(NAAR.translate(0, -1))
        killSpawned("agrith_naar", near = NAAR, radius = 10)
        expectState(KILLED)
        unequip("darklight", options = listOf("* Attack *"), expectDialogue = true)
        expectComplete()
        expectCarrying("darklight")
    }

    private fun PlaythroughBuilder.enterThroneRoom() {
        standAt(UZER_SQUARE, teleport = true)
        locOp("golem_insidestairs_top", "Climb-down", near = BADDEN, radius = 8)
        locOp("golem_demon_door", "Enter", near = PORTAL, radius = 8)
    }

    private companion object {
        const val STARTED = 10
        const val INFILTRATE = 20
        const val TASKS = 40
        const val ASKED_MATTHEW = 50
        const val ASKED_GOLEM = 60
        const val BOOK_SHOWN = 70
        const val RITUAL = 80
        const val AFTER_RITUAL = 90
        const val OUTSIDE = 100
        const val SECOND_RITUAL = 110
        const val FIGHT = 120
        const val KILLED = 124
        const val COMPLETE = 125

        /** Quest Helper's words by varbit value 0..4 (the tome's order here). */
        val TOME_ORDER = listOf("Caldar", "Nahudu", "Agrith-Naar", "Camerinthum", "Tarren")
        val DENATH_ORDER = TOME_ORDER.reversed()

        val REEN = coords("0_51_49_6_23")
        val BADDEN = coords("0_54_48_34_18")
        val REEN_UZER = coords("0_54_48_35_19")
        val GOLEM = coords("0_54_48_32_18")
        val UZER_SQUARE = coords("0_54_48_33_20")
        val MUSHROOMS = coords("0_54_48_39_16")
        val KILN_1 = coords("0_54_48_11_51")
        val IMPLEMENT = coords("0_42_76_25_49")
        val DAVE_PORTAL = coords("0_42_76_33_47")
        val DAVE_PASSAGE = coords("0_42_76_33_36")
        val PORTAL = coords("0_42_76_32_48")
        val STAIRS_BASE = coords("0_42_76_33_20")
        val PORTAL_BACK = coords("0_42_76_32_46")
        val THRONE_EXIT = coords("2_42_76_31_19")
        val FIRST_CIRCLE = coords("2_42_76_30_38")
        val SECOND_CIRCLE = coords("2_42_76_32_39")
        val NAAR = coords("2_42_76_32_44")
        /** Denath's throne-room cast tile (ShadowOfTheStorm CAST_DENATH). */
        val DENATH = CoordGrid(2720, 4912, 2)
        /** DemonSlayerPlaythroughTest's Sir Prysin (Varrock Palace). */
        val PRYSIN = CoordGrid(3203, 3472, 0)
        /** Wiki "Agrith Naar": 95 hitpoints. */
        const val NAAR_HP = 95
        // The throne-room cast's own spawns (ShadowOfTheStorm CAST_*): an unscripted talk stages
        // a fresh npc elsewhere and moves the player out of the room (Denath "gone", step 51).
        val MATTHEW = CoordGrid(2727, 4897, 2)
        val JENNIFER = CoordGrid(2723, 4901, 2)
        val FURNACE = CoordGrid(3110, 3499, 0)
        val FURNACE_SIDE = CoordGrid(3108, 3499, 0)
    }
}
