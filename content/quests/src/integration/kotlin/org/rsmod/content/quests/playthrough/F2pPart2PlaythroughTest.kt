package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.belowicemountain.BelowIceMountain
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.BELOW_ICE_MOUNTAIN
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.doricsquest.DoricsQuest
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * More F2P quests played from scratch, in the order a new player meets them (Doric's Quest, Dragon
 * Slayer I, Below Ice Mountain, Romeo & Juliet, Demon Slayer): one step per OSRS Wiki Quick guide
 * step. Npc coords are the world spawns (`npcs.toml`); option labels are the menus the quest's
 * transcript shows. Each quest also closes one conversation mid-chat and re-talks (no lost items,
 * no stall).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class F2pPart2PlaythroughTest {
    /** Doric's Quest, the Quick guide route: gather first, then one chat starts and ends it. */
    @Test
    fun GameTestState.`dorics quest playthrough`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                val doric = coords("0_46_53_8_60")
                // Quick guide: 6 clay, 4 copper ore, 2 iron ore (un-noted).
                give("clay", 6)
                give("copper_ore", 4)
                give("iron_ore", 2)
                // Interruption: close the chat right after the opening menu. Nothing starts or
                // goes missing.
                talkAndClose(
                    "doric",
                    closeAfter = 2,
                    at = doric,
                    options = listOf("I wanted to use your anvils."),
                )
                expectState(0)
                expectCarrying("clay", 6)
                expectCarrying("copper_ore", 4)
                expectCarrying("iron_ore", 2)
                // Quick guide: talk to Doric with the materials; the quest starts and ends.
                talk("doric", options = listOf("I wanted to use your anvils.", "Yes."))
                expectComplete()
                expectNotCarrying("clay")
                expectNotCarrying("copper_ore")
                expectNotCarrying("iron_ore")
                expectCarrying("coins", 180)
            }
        )

    /** Doric's Quest started empty-handed: the pickaxe, the reminder menu, then the hand-in. */
    @Test
    fun GameTestState.`dorics quest talk first`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                talk(
                    "doric",
                    at = coords("0_46_53_8_60"),
                    options =
                        listOf(
                            "I wanted to use your anvils.",
                            "Yes.",
                            "Certainly, I'll be right back!",
                        ),
                )
                expectState(DoricsQuest.STARTED)
                expectCarrying("bronze_pickaxe")
                // Empty-handed: he repeats the list, the quest stays where it is.
                talk("doric", options = listOf("Where can I find those?"))
                expectState(DoricsQuest.STARTED)
                give("clay", 6)
                give("copper_ore", 4)
                give("iron_ore", 2)
                talk("doric")
                expectComplete()
                expectCarrying("coins", 180)
            }
        )

    /** Dragon Slayer I, Beginning 1-3: the Guildmaster, Oziach, the Guildmaster's briefing. */
    @Test
    fun GameTestState.`dragon slayer beginning`() =
        runPlaythrough(playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) { dragonSlayerBeginning() })

    /*
     * BUG (Dragon Slayer I): using silk / lobster pot / unfired bowl / wizard's mind bomb on the
     * Dwarven Mine magic door (3050,9839) does nothing ("Nothing interesting happens.", no OpU
     * trigger resolves for the map loc), so Thalzar's piece can't be had. Then Elvarg's death is
     * checked against `elvarg_alive` while the world spawns the multinpc base `elvarg`, so killing
     * her leaves the state at 8 (see `dragon slayer from crandor`). Re-enable after both fixes.
     */
    @Disabled("Dragon Slayer I: magic door ignores the four items; Elvarg's kill not credited")
    @Test
    fun GameTestState.`dragon slayer playthrough`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                dragonSlayerBeginning()
                shieldThroughBoat(doorItems = true)
                voyageToOziach()
            }
        )

    /**
     * Dragon Slayer I from the Guildmaster's briefing on (state 3, all five topics asked): the
     * shield, the map pieces, the boat and Ned. Runs the later steps even while the full route
     * stops earlier.
     */
    @Test
    fun GameTestState.`dragon slayer from the map pieces`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                // The briefing (see the full route): its topics set these varbits and the state.
                forceState(DragonSlayer.EXPLAINED)
                for (topic in listOf("melzar", "oracle", "wormbrain", "ship", "shield")) {
                    setVarbit("dragonslayer_instructions_$topic", 1)
                }
                give("melzarkey")
                // The magic door's four items (see the disabled full route): their varbits.
                for (item in listOf("silk", "wizards_mind_bomb", "bowl_unfired", "lobster_pot")) {
                    setVarbit("dragonslayer_used_$item", 1)
                }
                shieldThroughBoat(doorItems = false)
                voyageToOziach()
            }
        )

    /*
     * BUG (Dragon Slayer I): DragonSlayer.npcKilled credits Elvarg only for `elvarg_alive`, but the
     * world spawns (and the player kills) the multinpc base `elvarg`, whose type id is what the
     * NpcKilledEvent carries. The state stays at 8 and no head drops. Re-enable after the fix.
     */
    @Disabled("Dragon Slayer I: Elvarg's kill checks elvarg_alive, the spawn is the base elvarg")
    @Test
    fun GameTestState.`dragon slayer from crandor`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                // Where the voyage cutscene ends (see the full route).
                forceState(DragonSlayer.WRECKED)
                elvargToOziach()
            }
        )

    /** Below Ice Mountain: Willow's crew (Checkal, Marley, Burntof), the break-in, the guardian. */
    @Test
    fun GameTestState.`below ice mountain playthrough`() =
        runPlaythrough(
            playthrough(
                BELOW_ICE_MOUNTAIN,
                BelowIceMountain::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                // Starting off: Willow on the path south of Ice Mountain.
                talk("bim_willow", at = coords("0_46_53_58_44"), options = listOf("Yes."))
                expectState(BelowIceMountain.STARTED)
                // Checkal in Barbarian Village sends you to Atlas (world spawn: the multinpc base).
                talk("bim_checkal_barb", at = coords("0_48_53_15_23"))
                expectVarbit("bim_checkal", 10)
                // Atlas in the Long Hall trains you (Flex emote).
                // His spawn (0_48_53_3_47) is just inside the hall's west wall; the runner would
                // stand outside it, so he is placed one tile east, inside.
                talk("bim_atlas", at = coords("0_48_53_4_47"), options = listOf("Yes."))
                expectVarbit("bim_checkal", 20)
                expectVarbit("emote_flex", 1)
                // Back to Checkal: flex.
                talk("bim_checkal_barb")
                expectVarbit("bim_checkal", 40)
                // Marley at the Edgeville yews wants a steak sandwich.
                talk("bim_marley_edge", at = coords("0_48_54_16_16"))
                expectVarbit("bim_marley", 10)
                // The Blue Moon Inn cook gives the recipe.
                talk(
                    "fai_varrock_bluemoon_chef",
                    at = coords("0_50_53_30_8"),
                    options =
                        listOf("I was wondering if you'd be able to make me a Steak sandwich?"),
                )
                expectVarbit("bim_marley", 20)
                // The sandwich: knife on bread with cooked meat held (the Quick guide's knife on
                // cooked meat is the test below).
                give("knife")
                give("bread")
                give("cooked_meat")
                useOnHeld("knife", "bread")
                expectCarrying("bim_steak_sandwich")
                expectCarrying("knife")
                expectNotCarrying("bread")
                expectNotCarrying("cooked_meat")
                // Interruption: close Marley's chat before he takes the sandwich; nothing is lost.
                talkAndClose("bim_marley_edge", closeAfter = 1)
                expectCarrying("bim_steak_sandwich")
                expectVarbit("bim_marley", 20)
                talk("bim_marley_edge")
                expectVarbit("bim_marley", 40)
                expectNotCarrying("bim_steak_sandwich")
                // Burntof in the Rising Sun Inn: a beer, then rock-paper-scissors.
                give("beer")
                talk(
                    "bim_burntof_pub",
                    at = coords("0_46_52_13_39"),
                    options = listOf("Rock.", "Rock.", "Rock."),
                )
                expectVarbit("bim_burntof", 40)
                expectNotCarrying("beer")
                expectState(BelowIceMountain.STARTED)
                // Entering the dungeon: Willow at the ruins entrance; the break-in cutscene ends
                // inside with the Ancient Guardian awake.
                talk("bim_willow", options = listOf("Yes."))
                expectState(BelowIceMountain.RUINS_OPEN)
                kill("bim_golem_boss", at = CoordGrid(2952, 5774, 0))
                expectState(BelowIceMountain.GUARDIAN_DEAD)
                // Willow's bag holds the reward.
                locOp(
                    "bim_willows_bag",
                    "Investigate",
                    near = CoordGrid(2950, 5769, 0),
                    radius = 3,
                    expectDialogue = true,
                )
                expectComplete()
                expectCarrying("coins", 2000)
            }
        )

    /*
     * BUG (Below Ice Mountain): only knife-on-bread is bound (BelowIceMountain.kt onOpHeldU). The
     * Quick guide's knife on cooked meat (bread held) and the item page's bread on cooked meat
     * (knife held) do nothing, so a player following the guide can't make the sandwich.
     */
    /**
     * Below Ice Mountain's sandwich the way the Quick guide makes it (knife on cooked meat with
     * bread held) and the way the item page does (bread on cooked meat with a knife held).
     */
    @Disabled("Below Ice Mountain: knife on cooked meat / bread on cooked meat make no sandwich")
    @Test
    fun GameTestState.`below ice mountain steak sandwich combinations`() =
        runPlaythrough(
            playthrough(BELOW_ICE_MOUNTAIN, BelowIceMountain::class) {
                // The recipe is known once the cook has told it (Marley's varbit 20).
                forceState(BelowIceMountain.STARTED)
                setVarbit("bim_marley", 20)
                give("knife")
                give("bread")
                give("cooked_meat")
                useOnHeld("knife", "cooked_meat")
                expectCarrying("bim_steak_sandwich")
                expectNotCarrying("bread")
                expectNotCarrying("cooked_meat")
                give("bread")
                give("cooked_meat")
                useOnHeld("bread", "cooked_meat")
                expectCarrying("bim_steak_sandwich", 2)
                expectCarrying("knife")
            }
        )

    /*
     * BUG (Romeo & Juliet, transcript): romeo_and_juliet.dialogue opens "Talking to Romeo" with
     * Romeo's six random greetings written as options ("Dialogue 1".."Dialogue 6") at the menu's
     * level, so the first Talk-to shows a "Dialogue 1".."Dialogue 5" menu instead of his greeting
     * and the "Yes, I have seen her actually! / No sorry... / Perhaps I could help..." menu. The
     * rest of the quest runs in `romeo and juliet from juliet`.
     */
    @Disabled("Romeo & Juliet: first Talk-to shows a 'Dialogue 1..5' menu, not Romeo's menu")
    @Test
    fun GameTestState.`romeo and juliet playthrough`() =
        runPlaythrough(
            playthrough(ROMEO_AND_JULIET, RomeoAndJuliet::class) {
                val romeo = coords("0_50_53_11_33")
                // Quick guide 1: Romeo in Varrock Square.
                talk(
                    "romeo",
                    at = romeo,
                    options =
                        listOf("Perhaps I could help to find her for you?", "Yes.", "Ok, thanks."),
                )
                expectState(RomeoAndJuliet.STARTED)
                romeoAndJulietAfterStart()
            }
        )

    /** Romeo & Juliet from Romeo's request on (state 10). */
    @Test
    fun GameTestState.`romeo and juliet from juliet`() =
        runPlaythrough(
            playthrough(ROMEO_AND_JULIET, RomeoAndJuliet::class) {
                // Romeo's request (see the full route).
                forceState(RomeoAndJuliet.STARTED)
                romeoAndJulietAfterStart()
            }
        )

    /*
     * BUG (Demon Slayer, transcript): Sir Prysin's "He's back and unfortunately I've got to deal
     * with him." ends in `action above`, which re-shows the same menu (crystal ball / He's back)
     * instead of going on to "So give me the keys! / And why is this a problem?" as in OSRS, so
     * the Quick guide's next pick never appears. Aris's start passes up to this point; the keys
     * and Silverlight run in `demon slayer from the keys`.
     */
    @Disabled("Demon Slayer: Sir Prysin's 'He's back...' re-shows its own menu")
    @Test
    fun GameTestState.`demon slayer playthrough`() =
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class) { demonSlayer(fromStart = true) }
        )

    /**
     * Demon Slayer from Aris's vision on (state 1, a fixed incantation): Sir Prysin, the three keys
     * and Silverlight. Runs the later steps even while the full route stops earlier.
     */
    @Test
    fun GameTestState.`demon slayer from the keys`() =
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class) { demonSlayer(fromStart = false) }
        )

    private companion object {
        val DS1_SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DragonSlayer::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        val GUILDMASTER = coords("0_49_52_55_32")
        val OZIACH = coords("0_47_54_62_61")
        val DUKE = coords("1_50_50_10_24")
        val ORACLE = coords("0_47_54_3_45")
        val WORMBRAIN = coords("0_47_49_6_53")
        val KLARENSE = coords("0_47_50_38_4")
        val NED = coords("0_48_50_27_59")
        /* Captain Ned's spawn is 1_47_50_37_7 (the helm); the runner can't route to it on the
         * deck, so he stands on the deck tile the gangplank lands on. */
        val NED_ON_SHIP = CoordGrid(3047, 3207, 1)
        val ELVARG = coords("0_44_150_36_37")

        /* Loc tiles (cache map). */
        val MELZAR_DOOR = CoordGrid(2941, 3248, 0)
        val GREEN_DOOR = CoordGrid(2936, 9655, 0)
        val MAZE_CHEST = CoordGrid(2935, 9657, 0)
        val MAGIC_DOOR = CoordGrid(3050, 9839, 0)
        val ORACLE_CHEST = CoordGrid(3057, 9841, 0)
        val GANGPLANK = CoordGrid(3047, 3205, 1)
        val DECK_LADDER = CoordGrid(3049, 3208, 1)
        val SHIP_HOLE = CoordGrid(3047, 9639, 1)

        val GUILDMASTER_BRIEFING =
            listOf(
                "I talked to Oziach...",
                "Where can I find a map to Crandor?",
                "Where is Melzar's map piece?",
                "Where is Thalzar's map piece?",
                "Where is Lozar's map piece?",
                "What kind of ship do I need?",
                "How can I protect myself from the dragon's breath?",
                "Okay, I'll get going!",
            )

        /** Romeo & Juliet from Romeo's request (state 10) to the crypt. */
        fun PlaythroughBuilder.romeoAndJulietAfterStart() {
            val romeo = coords("0_50_53_11_33")
            // Quick guide 2: Juliet on her balcony (world spawn: the multinpc base).
            talk("juliet_multi_visible", at = coords("1_49_53_23_34"))
            expectState(RomeoAndJuliet.MESSAGE)
            expectCarrying("julietmessage")
            // Interruption: close Romeo's chat on its first page; the message stays.
            talkAndClose("romeo", closeAfter = 1, at = romeo)
            expectState(RomeoAndJuliet.MESSAGE)
            expectCarrying("julietmessage")
            // Quick guide 3: give Juliet's message to Romeo.
            talk("romeo", options = listOf("Ok, thanks."))
            expectState(RomeoAndJuliet.DELIVERED)
            expectNotCarrying("julietmessage")
            // Quick guide 4: Father Lawrence in the church east of the palace.
            talk("father_lawrence", at = coords("0_50_54_54_29"))
            expectState(RomeoAndJuliet.LAWRENCE)
            // Quick guide 5-6: cadava berries, then the Apothecary makes the potion.
            give("cadavaberries")
            talk(
                "apothecary",
                at = coords("0_49_53_59_12"),
                options = listOf("Talk about something else.", "Talk about Romeo & Juliet."),
            )
            expectCarrying("cadava")
            expectNotCarrying("cadavaberries")
            // Quick guide 7: the potion to Juliet.
            talk("juliet_multi_visible")
            expectState(RomeoAndJuliet.POTION_GIVEN)
            expectNotCarrying("cadava")
            // Quick guide 8: Romeo meets Juliet in the crypt (cutscene).
            talk("romeo")
            expectComplete()
        }

        /**
         * Demon Slayer: Aris (or, without [fromStart], state 1 with a fixed incantation), Sir
         * Prysin, the three keys, Silverlight. Not driven: the stone circle (an area trigger) and
         * the Banish op on the weakened Delrith the script spawns.
         */
        fun PlaythroughBuilder.demonSlayer(fromStart: Boolean) {
            val prysin = coords("0_50_54_3_16")
            if (fromStart) {
                // Quick guide: Aris in Varrock Square, 1 coin. Ask how Wally beat Delrith (the
                // incantation) and where Silverlight is, then leave: the quest starts.
                give("coins")
                talk(
                    "aris",
                    at = coords("0_50_53_3_32"),
                    options =
                        listOf(
                            "Yes.",
                            "Okay, where is he? I'll kill him for you!",
                            "So how did Wally kill Delrith?",
                            "Where can I find Silverlight?",
                            "Okay, thanks. I'll do my best to stop the demon.",
                        ),
                )
                expectState(DemonSlayer.STARTED)
                expectNotCarrying("coins")
            } else {
                forceState(DemonSlayer.STARTED)
                for (word in 1..5) setVarbit("delrith_incantation_$word", word - 1)
            }
            // Quick guide: Sir Prysin in the palace's south-west room (the keys need no talk).
            if (fromStart) {
                // Quick guide: Sir Prysin in the palace's south-west room.
                talk(
                    "sir_prysin",
                    at = prysin,
                    options =
                        listOf(
                            "Aris said I should come and talk to you.",
                            "I need to find Silverlight.",
                            "He's back and unfortunately I've got to deal with him.",
                            "And why is this a problem?",
                            "So give me the keys!",
                            "Can you give me your key?",
                            "So what does the drain lead to?",
                            "Well I'd better go key hunting.",
                        ),
                )
                expectState(DemonSlayer.STARTED)
            }
            // First key: Captain Rovin in the north-west tower.
            talk(
                "captain_rovin",
                at = coords("2_50_54_4_41"),
                options =
                    listOf(
                        "Yes I know, but this is important.",
                        // "There's a demon who wants to invade this city." is a lone option.
                        "Yes, very.",
                        "It's not them who are going to fight the demon, it's me.",
                        "Sir Prysin said you would give me the key.",
                        "Why did he give you one of the keys then?",
                    ),
            )
            expectCarrying("silverlight_key_1")
            // Second key: a bucket of water down the kitchen drain, then the key in the sewers.
            give("bucket_water")
            useOnLoc(
                "bucket_water",
                "qip_ds_questdrain_key",
                near = CoordGrid(3225, 3496, 0),
                radius = 2,
            )
            expectNotCarrying("bucket_water")
            expectCarrying("bucket_empty")
            expectVarbit("delrith_drain_key", 1)
            locOp(
                "qip_ds_rustykey_mud",
                "Take",
                near = CoordGrid(3225, 9897, 0),
                radius = 2,
                expectDialogue = true,
            )
            expectCarrying("silverlight_key_2")
            expectVarbit("delrith_drain_key", 2)
            // Third key: Wizard Traiborn wants 25 bones.
            talk(
                "traiborn",
                at = coords("1_48_49_40_21"),
                options =
                    listOf(
                        "Talk about Demon Slayer.",
                        "Well, have you got any keys knocking around?",
                        "I'll get the bones for you.",
                    ),
            )
            // Interruption: hand in 10 bones, close the chat mid-way; they still count.
            give("bones", 10)
            talkAndClose("traiborn", closeAfter = 2, options = listOf("Talk about Demon Slayer."))
            expectNotCarrying("bones")
            give("bones", 15)
            talk("traiborn", options = listOf("Talk about Demon Slayer."))
            expectNotCarrying("bones")
            expectCarrying("silverlight_key_3")
            // Delrith 1: the keys to Sir Prysin for Silverlight.
            talk("sir_prysin", at = prysin)
            expectState(DemonSlayer.SWORD)
            expectCarrying("silverlight")
            expectNotCarrying("silverlight_key_1")
            expectNotCarrying("silverlight_key_2")
            expectNotCarrying("silverlight_key_3")
            wear("silverlight")
            expectNotCarrying("silverlight")
            expectState(DemonSlayer.SWORD)
        }

        /** Dragon Slayer I, Beginning 1-3 (state 0 to 3, maze key). */
        fun PlaythroughBuilder.dragonSlayerBeginning() {
            // Beginning 1: the Guildmaster in the Champions' Guild.
            talk("guildmaster", at = GUILDMASTER, options = listOf("Can I have a quest?", "Yes."))
            expectState(DragonSlayer.TO_OZIACH)
            // Interruption: close Oziach's chat after his first question. Nothing changes.
            talkAndClose(
                "oziach",
                closeAfter = 3,
                at = OZIACH,
                options = listOf("Can you sell me a rune platebody?"),
            )
            expectState(DragonSlayer.TO_OZIACH)
            // Beginning 2: Oziach in Edgeville sets the task.
            talk(
                "oziach",
                options =
                    listOf(
                        "Can you sell me a rune platebody?",
                        "The Guildmaster of the Champions' Guild told me.",
                        "I thought you were going to give me a quest.",
                        "A dragon, that sounds like fun.",
                    ),
            )
            expectState(DragonSlayer.TASK)
            // Beginning 3: back to the Guildmaster; ask where all three map pieces are (Melzar's
            // gives the maze key). The piece submenu has no way back to the ship / breath
            // questions (transcript), so the chat ends there.
            talk("guildmaster", options = GUILDMASTER_BRIEFING.take(5))
            expectState(DragonSlayer.EXPLAINED)
            expectVarbit("dragonslayer_instructions_melzar", 1)
            expectVarbit("dragonslayer_instructions_oracle", 1)
            expectVarbit("dragonslayer_instructions_wormbrain", 1)
            expectCarrying("melzarkey")
        }

        /** Dragon Slayer I from the briefing (state 3) to Ned hired (state 7). */
        fun PlaythroughBuilder.shieldThroughBoat(doorItems: Boolean) {
            // Beginning 4: Duke Horacio hands over the anti-dragon shield.
            talk(
                "duke_of_lumbridge",
                at = DUKE,
                options =
                    listOf(
                        "I seek a shield that will protect me from dragonbreath.",
                        "Elvarg, the dragon of Crandor island!",
                        "Yes",
                        "So, are you going to give me the shield or not?",
                    ),
            )
            expectState(DragonSlayer.EXPLAINED)
            expectCarrying("antidragonbreathshield")
            // Thalzar's piece: the Oracle's riddle, the four items on the magic door, the chest.
            talk(
                "oracle",
                at = ORACLE,
                options = listOf("I seek a piece of the map to the island of Crandor."),
            )
            if (doorItems) {
                for (item in listOf("silk", "lobster_pot", "bowl_unfired", "wizards_mind_bomb")) {
                    give(item)
                    useOnLoc(item, "dragon_slayer_qip_magic_door", near = MAGIC_DOOR, radius = 2)
                    expectNotCarrying(item)
                }
            }
            locOp("dragon_slayer_qip_magic_door", "Open", near = MAGIC_DOOR, radius = 2)
            locOp("oraclechestshut", "Open", near = ORACLE_CHEST, radius = 2, expectDialogue = true)
            expectCarrying("mappart2")
            // Melzar's piece: the maze door (maze key), the green door (the lesser demon's key,
            // which the door eats), the chest. The maze fights drop their keys on the floor.
            locOp("melzardoor", "Open", near = MELZAR_DOOR, radius = 2)
            expectCarrying("melzarkey")
            give("greenkey")
            locOp("greendoor", "Open", near = GREEN_DOOR, radius = 2)
            expectNotCarrying("greenkey")
            locOp("funchestshut", "Open", near = MAZE_CHEST, radius = 2, expectDialogue = true)
            expectCarrying("mappart1")
            // Lozar's piece: pay Wormbrain in the Port Sarim jail 10,000 coins.
            give("coins", 10000)
            talk(
                "wormbrain",
                at = WORMBRAIN,
                options =
                    listOf(
                        "I believe you've got a piece of map that I need.",
                        "I suppose I could pay you for the map piece...",
                        "Alright then, 10,000 it is.",
                    ),
            )
            expectCarrying("mappart3")
            expectNotCarrying("coins")
            // Combine the three pieces.
            useOnHeld("mappart1", "mappart2", expectDialogue = true)
            expectCarrying("dragonmap")
            expectNotCarrying("mappart1")
            expectNotCarrying("mappart2")
            expectNotCarrying("mappart3")
            // Obtaining a boat: Klarense sells the Lady Lumbridge for 2,000 coins.
            give("coins", 2000)
            talk(
                "klarense",
                at = KLARENSE,
                options = listOf("I'd like to buy her.", "Yep, sounds good."),
            )
            expectNotCarrying("coins")
            // Board, climb down and patch the hole with three planks (30 steel nails each).
            locOp("dragonshipgangplank_on", "Cross", near = GANGPLANK, radius = 3)
            locOp("dragonshipladdertop", "Climb-down", near = DECK_LADDER, radius = 3)
            give("hammer")
            repeat(3) {
                give("woodplank")
                give("nails", 30)
                locOp(
                    "dragonslayer_shiphole",
                    "Repair",
                    near = SHIP_HOLE,
                    radius = 3,
                    expectDialogue = true,
                )
                expectNotCarrying("woodplank")
                expectNotCarrying("nails")
            }
            expectVarbit("dragonslayer_ship_fullyfixed", 1)
            // Ned in Draynor Village takes the map and agrees to captain her.
            talk(
                "ned",
                at = NED,
                options = listOf("You're a sailor? Could you take me to Crandor?"),
            )
            expectState(DragonSlayer.NED_HIRED)
            expectNotCarrying("dragonmap")
            expectCarrying("antidragonbreathshield")
        }

        /** Captain Ned on the ship (state 7) through the voyage to the hand-in. */
        fun PlaythroughBuilder.voyageToOziach() {
            // The fight 1: board the repaired ship and tell Captain Ned to sail (the voyage
            // cutscene ends on Crandor's beach).
            talk("dragonslayer_ned_on_ship", at = NED_ON_SHIP, options = listOf("Yes, let's go!"))
            expectState(DragonSlayer.WRECKED)
            elvargToOziach()
        }

        /** Elvarg (state 8) to the hand-in at Oziach. */
        fun PlaythroughBuilder.elvargToOziach() {
            // The fight 2: kill Elvarg; her head goes straight into the inventory.
            kill("elvarg", at = ELVARG)
            expectState(DragonSlayer.ELVARG_DEAD)
            expectCarrying("dragon_slayer_qip_elvargs_head")
            // Finishing up: Oziach in Edgeville.
            talk("oziach", at = OZIACH)
            expectComplete()
        }
    }
}
