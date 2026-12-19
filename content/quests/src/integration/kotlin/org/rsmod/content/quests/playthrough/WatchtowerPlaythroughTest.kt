package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.watchtower.Watchtower
import org.rsmod.content.quests.watchtower.Watchtower.Companion.WATCHTOWER
import org.rsmod.map.CoordGrid

/**
 * Watchtower, one step per OSRS Wiki Quick guide step, from state 0 to complete (and the spell
 * scroll read) through the real ops: the trellis and ladders to the Watchtower Wizard, the
 * fingernails bush, Og's key, the rope to Grew's island, the tunnel to Toban's island (Gorad's
 * tooth, Toban's dragon bones, his chest's gold), Grew and Og again, the relic; Gu'Tanoth's
 * north-west gate guard, the market's rock cake, the battlement, the bridge gap, the city guard's
 * riddle; the scared skavid, the four skavids, the east gate's gold bar and the mad skavid; the
 * nightshade, the enclave; the potion; the six shamans, the Rock of Dalgroth; the pillars and the
 * lever.
 *
 * Every Quest Helper value the quest writes is asserted in order (1, 2, 3, 4, 5, 6, 7, 9, 10, 11,
 * 13, then 14 for the read scroll), with a relog after each stage. Value 6 covers the scared skavid
 * and the four skavids: their progress is the skavids' own varbits (and the server flag
 * watchtower_progress for "taught", checked through the skavids answering), asserted per skavid.
 *
 * The mad skavid's phrase and answer list are `rng` picks: the test random is seeded with zeros
 * right before the talk, so the phrase is "Ar cur" (answer "Gor"). Gorad is the world spawn's kill
 * event (`npcKilled`, combat isn't under test). Items the Quick guide has you bring (ropes, dragon
 * bones, a gold bar, coins, a death rune, nightshade, the potion's ingredients, a pickaxe) are
 * given.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WatchtowerPlaythroughTest {
    /** Set by the scope setup: queues zeros on the test random (a pick takes the first entry). */
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`watchtower playthrough`() =
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                setLevel("agility", GAP_AGILITY)
                setLevel("thieving", 15)
                setLevel("herblore", 14)
                setLevel("magic", 14)
                setLevel("mining", 40)
                setLevel("hitpoints", 99)
                startingOut()
                relicPieces()
                guTanoth()
                skavids()
                enclaveAndPotion()
                crystals()
            }
        ) {
            val scope = this
            seedRolls = { scope.random.fill(0, SEEDED_ROLLS) }
        }

    /**
     * The guards carry Quest Helper's ids (ogre_guard2 at the north-west gate, ogre_guard3 at the
     * battlement) and each still asks for its own item at its own post: the battlement guard takes the
     * rock cake, and the north-west gate guard doesn't.
     */
    @Test
    fun GameTestState.`watchtower guards keep their items under QH ids`() =
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                setLevel("thieving", 15)
                forceState(Watchtower.IN_CITY)
                locOp("rockcounter_withcakes", "Steal-From", near = COUNTER, radius = 1)
                expectCarrying("rockcake")
                talk("ogre_guard2", at = NW_GUARD)
                expectState(Watchtower.IN_CITY)
                expectCarrying("rockcake")
                talk("ogre_guard3", at = BATTLEMENT_GUARD)
                expectState(Watchtower.BATTLEMENT)
                expectNotCarrying("rockcake")
            }
        )

    /**
     * Requirements: the Wizard gives the quest with no levels (OSRS has no start gate; the skills
     * gate its steps). The trellis turns you back below 18 Agility, the bridge gap below 25, and
     * the jangerberries won't mix below 14 Herblore; each works at its level.
     */
    @Test
    fun GameTestState.`watchtower level gates`() =
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                setLevel("agility", TRELLIS_AGILITY - 1)
                locOp("qip_watchtower_trellis_base", "Climb-up", near = TRELLIS, radius = 1)
                expectLevel(0)
                setLevel("agility", TRELLIS_AGILITY)
                locOp("qip_watchtower_trellis_base", "Climb-up", near = TRELLIS, radius = 1)
                expectLevel(1)
                locOp("watchladderup", "Climb-up", near = UPPER_LADDER, radius = 1)
                talk("watchtower_wizard", at = WIZARD, options = START)
                expectState(Watchtower.STARTED)
                // The bridge gap (no stage needed): 24 Agility is turned back.
                give("coins", TOLL)
                setLevel("agility", GAP_AGILITY - 1)
                locOp("tanothjump1", "Jump-Over", near = GAP_SOUTH_LOC, radius = 1)
                expectCarrying("coins", TOLL)
                expectNear(GAP_SOUTH_LOC, radius = 2)
                setLevel("agility", GAP_AGILITY)
                locOp(
                    "tanothjump1",
                    "Jump-Over",
                    near = GAP_SOUTH_LOC,
                    radius = 1,
                    options = listOf("Okay, I'll pay it."),
                    expectDialogue = true,
                )
                expectNear(GAP_NORTH, radius = 0)
                expectNotCarrying("coins")
                // The jangerberries into the guam potion.
                give("guamvial")
                give("jangerberries")
                setLevel("herblore", 13)
                useOnHeld("guamvial", "jangerberries")
                expectCarrying("guamvial")
                expectCarrying("jangerberries")
                setLevel("herblore", 14)
                useOnHeld("guamvial", "jangerberries", expectDialogue = true)
                expectCarrying("guamjangervial")
            }
        )

    /** Up the Watchtower (the trellis), the Wizard, the fingernails, the Wizard again. */
    private fun PlaythroughBuilder.startingOut() {
        locOp("qip_watchtower_trellis_base", "Climb-up", near = TRELLIS, radius = 1)
        expectNear(TRELLIS_TOP, radius = 0)
        locOp("watchladderup", "Climb-up", near = UPPER_LADDER, radius = 1)
        expectLevel(2)
        talk("watchtower_wizard", at = WIZARD, options = START)
        expectState(Watchtower.STARTED)
        relog()
        // Down two ladders; the far north-west bush.
        downTower()
        locOp("watchtowerbushnail", "Search", near = NAIL_BUSH, radius = 1, expectDialogue = true)
        expectCarrying("fingernails")
        // Back up: the guard lets you past now.
        locOp("towerladder", "Climb-up", near = TOWER_LADDER, radius = 1, expectDialogue = true)
        expectLevel(1)
        locOp("watchladderup", "Climb-up", near = UPPER_LADDER, radius = 1)
        talk("watchtower_wizard", at = WIZARD, options = listOf("What do you suggest I do?", "So what do I do?"))
        expectState(Watchtower.NAILS)
        expectNotCarrying("fingernails")
        relog()
    }

    /** Og's key, Grew, Gorad's tooth, Toban, his chest, Grew and Og again: the relic. */
    private fun PlaythroughBuilder.relicPieces() {
        downTower()
        give("rope", 2)
        // Og, north-west of Yanille.
        talk("og", at = OG, options = listOf("I seek entrance to the city of ogres."))
        expectCarrying("toban_key")
        // The rope on the branch west of Grew's island; Grew wants Gorad's tooth.
        useOnLoc("rope", "tree_ropeswing4_norope", near = BRANCH, radius = 1)
        expectNear(GREW_ISLAND, radius = 0)
        talk("grew", at = GREW, options = listOf("Don't eat me; I can help you."))
        locOp("tree_ropeswing3", "Swing-on", near = ROPESWING, radius = 1)
        // The tunnel south of Gu'Tanoth to Toban's island: Gorad, Toban, the chest.
        locOp("tobancave", "Enter", near = TOBAN_CAVE, radius = 1, expectDialogue = true)
        expectNear(TOBAN_ISLAND, radius = 0)
        npcKilled("gorad", at = GORAD)
        expectCarrying("ogretooth")
        expectVarbit("watchtower_tooth_got", 1)
        // Toban wants an adult dragon's bones; with them he gives his part.
        talk("toban", at = TOBAN, options = listOf("I seek entrance to the city of ogres.", "I could do something for you..."))
        give("dragon_bones")
        talk("toban", at = TOBAN)
        expectCarrying("relicpart3")
        expectNotCarrying("dragon_bones")
        locOp("tobanchest", "Open", near = TOBAN_CHEST, radius = 1, expectDialogue = true)
        expectCarrying("stolen_gold")
        locOp("tobanladderdown", "Climb-down", near = TOBAN_LADDER, radius = 1)
        // Grew again (the second rope), then Og.
        useOnLoc("rope", "tree_ropeswing4_norope", near = BRANCH, radius = 1)
        talk("grew", at = GREW)
        expectCarrying("relicpart2")
        expectCarrying("powering_crystal1")
        expectNotCarrying("ogretooth")
        locOp("tree_ropeswing3", "Swing-on", near = ROPESWING, radius = 1)
        talk("og", at = OG)
        expectCarrying("relicpart1")
        expectNotCarrying("stolen_gold")
        expectState(Watchtower.NAILS)
        // The Wizard puts the relic together.
        upTower()
        talk("watchtower_wizard", at = WIZARD)
        expectState(Watchtower.RELIC)
        expectCarrying("ogrerelic")
        expectNotCarrying("relicpart1")
        relog()
    }

    /** Gu'Tanoth: the gate guards, the rock cake, the battlement, the gap, the city guard. */
    private fun PlaythroughBuilder.guTanoth() {
        downTower()
        talk("ogre_guard2", at = NW_GUARD)
        expectHeard("Welcome to Gu'Tanoth")
        expectState(Watchtower.IN_CITY)
        relog()
        locOp("rockcounter_withcakes", "Steal-From", near = COUNTER, radius = 1)
        expectCarrying("rockcake")
        locOp("ganothbattlement", "Climb-over", near = BATTLEMENT, radius = 1, expectDialogue = true)
        expectState(Watchtower.BATTLEMENT)
        expectNotCarrying("rockcake")
        relog()
        give("coins", TOLL)
        locOp(
            "tanothjump1",
            "Jump-Over",
            near = GAP_SOUTH_LOC,
            radius = 1,
            options = listOf("Okay, I'll pay it."),
            expectDialogue = true,
        )
        expectNear(GAP_NORTH, radius = 0)
        talk("city_guard", at = CITY_GUARD, options = listOf("I seek passage into the skavid caves"))
        expectVarbit("watchtower_puzzle_chat", 1)
        give("deathrune")
        talk("city_guard", at = CITY_GUARD)
        expectState(Watchtower.MAP)
        expectCarrying("skavidmap")
        expectNotCarrying("deathrune")
        relog()
        locOp("tanothjump2", "Jump-Over", near = GAP_NORTH_LOC, radius = 1, expectDialogue = true)
        expectNear(GAP_SOUTH, radius = 0)
    }

    /** The scared skavid, the four skavids, the east gate, the mad skavid. */
    private fun PlaythroughBuilder.skavids() {
        cave(5)
        talk("scared_skavid", at = SCARED_SKAVID, options = listOf("Okay, okay, I'm not going to hurt you."))
        leave(5)
        // The four regular skavids (the quest's phrase pairs: Tanath gor > Nod, Bidith tanath >
        // Cur, Gor cur > Ar, Cur bidith > Ig).
        cave(1)
        talk("skavidtalker4", at = SKAVID_4, options = listOf("Nod"))
        expectVarbit("watchtower_nightshade_chat", 1)
        leave(1)
        cave(4)
        talk("skavidtalker3", at = SKAVID_3, options = listOf("Cur"))
        expectVarbit("watchtower_gate_chat_3", 1)
        leave(4)
        cave(3)
        talk("skavidtalker2", at = SKAVID_2, options = listOf("Ar"))
        expectVarbit("watchtower_gate_chat_2", 1)
        leave(3)
        cave(2)
        talk("skavidtalker1", at = SKAVID_1, options = listOf("Ig"))
        expectVarbit("watchtower_gate_chat_1", 1)
        leave(2)
        expectState(Watchtower.MAP)
        relog()
        // The east gate takes a gold bar; across the bridge, the mad skavid's cave.
        give("gold_bar")
        locOp("ogreguardgate1", "Open", near = EAST_GATE, radius = 1, from = EAST_GATE, expectDialogue = true)
        expectVarbit("watchtower_guard", 1)
        expectNotCarrying("gold_bar")
        cave(6)
        server("seed the mad skavid's phrase") { seedRolls?.invoke() ?: error("no seeded random") }
        talk("mad_skavid", at = MAD_SKAVID, options = listOf("Gor."))
        expectHeard("Ar cur...")
        expectState(Watchtower.MAD_CRYSTAL)
        expectCarrying("powering_crystal2")
        relog()
        leave(6)
    }

    /** The enclave scene, the Wizard's recipe, the potion, the Wizard's magic. */
    private fun PlaythroughBuilder.enclaveAndPotion() {
        give("nightshade", 2)
        useOnNpc("nightshade", "enclave_guard", at = ENCLAVE_GUARD, options = listOf("I'm not scared"))
        expectNear(ENCLAVE_INSIDE, radius = 1)
        expectVarbit("watchtower_enclave_scene", 1)
        expectCarrying("nightshade")
        locOp("enclavecave", "Enter", near = ENCLAVE_EXIT_CAVE, radius = 1)
        expectNear(ENCLAVE_EXIT, radius = 0)
        upTower()
        talk("watchtower_wizard", at = WIZARD)
        expectState(Watchtower.POTION_RECIPE)
        relog()
        // Guam first, then the jangerberries, then the ground bat bones.
        give("guamvial")
        give("jangerberries")
        give("bat_bones")
        give("pestle_and_mortar")
        useOnHeld("pestle_and_mortar", "bat_bones")
        expectCarrying("ground_bat_bones")
        useOnHeld("guamvial", "jangerberries", expectDialogue = true)
        expectCarrying("guamjangervial")
        useOnHeld("guamjangervial", "ground_bat_bones", expectDialogue = true)
        expectCarrying("ogre_potion")
        talk("watchtower_wizard", at = WIZARD)
        expectState(Watchtower.MAGIC_POTION)
        expectCarrying("magic_ogre_potion")
        relog()
    }

    /** The shamans (the cyan crystal), the rock (grey), the Wizard, the pillars, the lever. */
    private fun PlaythroughBuilder.crystals() {
        downTower()
        useOnNpc("nightshade", "enclave_guard", at = ENCLAVE_GUARD, options = listOf("I'm not scared"))
        expectNear(ENCLAVE_INSIDE, radius = 1)
        for ((index, at) in SHAMANS.withIndex()) {
            useOnNpc("magic_ogre_potion", "qip_watchtower_ogre_shaman_0${index + 1}_normal", at = at)
            expectVarbit("watchtower_shaman_${index + 1}", 1)
        }
        expectCarrying("powering_crystal3")
        give("bronze_pickaxe")
        locOp("rock_of_dalgroth", "Mine", near = ROCK, radius = 1, expectDialogue = true)
        expectCarrying("powering_crystal4")
        expectState(Watchtower.MAGIC_POTION)
        relog()
        locOp("enclavecave", "Enter", near = ENCLAVE_EXIT_CAVE, radius = 1)
        upTower()
        talk("watchtower_wizard", at = WIZARD)
        expectState(Watchtower.ALL_CRYSTALS)
        relog()
        // NW cyan, SW yellow, NE magenta, SE grey; then the lever.
        useOnLoc("powering_crystal3", "qip_watchtower_pillar_nocrystal_cyan", near = PILLAR_NW, radius = 1)
        useOnLoc("powering_crystal1", "qip_watchtower_pillar_nocrystal_yellow", near = PILLAR_SW, radius = 1)
        useOnLoc("powering_crystal2", "qip_watchtower_pillar_nocrystal_magenta", near = PILLAR_NE, radius = 1)
        useOnLoc("powering_crystal4", "qip_watchtower_pillar_nocrystal_white", near = PILLAR_SE, radius = 1)
        for (pillar in 1..4) expectVarbit("watchtower_pillar_$pillar", 1)
        locOp("watchleverup", "Pull", near = LEVER, radius = 1, expectDialogue = true)
        expectComplete()
        expectCarrying("coins", REWARD_COINS)
        expectCarrying("watchtowerspell")
        relog()
        expectComplete()
        // The spell scroll (the spellbook's Watchtower Teleport reads 14).
        heldOp("watchtowerspell", "Read", expectDialogue = true)
        expectState(Watchtower.SCROLL_READ)
        expectNotCarrying("watchtowerspell")
        relog()
        expectState(Watchtower.SCROLL_READ)
    }

    private fun PlaythroughBuilder.downTower() {
        locOp("watchladderdown", "Climb-down", near = UPPER_LADDER_TOP, radius = 1)
        expectLevel(1)
        locOp("qip_watchtower_ladder_top", "Climb-down", near = TOWER_LADDER_TOP, radius = 1)
        expectLevel(0)
    }

    private fun PlaythroughBuilder.upTower() {
        locOp("towerladder", "Climb-up", near = TOWER_LADDER, radius = 1)
        expectLevel(1)
        locOp("watchladderup", "Climb-up", near = UPPER_LADDER, radius = 1)
        expectLevel(2)
    }

    /** Skavid cave [n] (1-6): in through its entrance (the map carried). */
    private fun PlaythroughBuilder.cave(n: Int) {
        locOp("skavid_cave$n", "Enter", near = CAVE_ENTRANCES[n - 1], radius = 1)
        expectNear(CAVE_INSIDE[n - 1], radius = 0)
    }

    private fun PlaythroughBuilder.leave(n: Int) {
        locOp("cave${n}exit", "Leave", near = CAVE_EXITS[n - 1], radius = 1)
        expectNear(CAVE_OUTSIDE[n - 1], radius = 0)
    }

    private companion object {
        const val SEEDED_ROLLS = 16
        const val TRELLIS_AGILITY = 18
        const val GAP_AGILITY = 25
        const val TOLL = 20
        const val REWARD_COINS = 5000

        val START = listOf("What's the matter?", "So how come the spell doesn't work?", "Yes.")

        /** World spawns. */
        val WIZARD = coords("2_39_48_51_43")
        val OG = coords("0_39_48_10_43")
        val GREW = coords("0_39_48_15_14")
        val TOBAN = coords("0_40_47_15_20")
        val GORAD = coords("0_40_47_17_13")
        /** ogre_guard2, the north-west gate (Quest Helper enterGuTanoth). */
        val NW_GUARD = coords("0_39_47_9_54")
        val CITY_GUARD = coords("0_39_47_45_21")
        val ENCLAVE_GUARD = coords("0_39_47_11_28")
        val SCARED_SKAVID = coords("0_39_147_3_25")
        val SKAVID_1 = coords("0_39_147_34_57")
        val SKAVID_2 = coords("0_39_147_19_44")
        val SKAVID_3 = coords("0_39_147_4_43")
        val SKAVID_4 = coords("0_39_147_7_7")
        val MAD_SKAVID = coords("0_39_147_27_3")
        /** The shaman multinpc bases (qip_watchtower_ogre_shaman_01-06). */
        val SHAMANS =
            listOf(
                coords("0_40_147_17_43"),
                coords("0_40_147_22_29"),
                coords("0_40_147_32_28"),
                coords("0_40_147_39_53"),
                coords("0_40_147_46_30"),
                coords("0_40_147_47_43"),
            )

        /** Real map locs (maplocs). */
        val TRELLIS = CoordGrid(2548, 3119, 0)
        val TOWER_LADDER = CoordGrid(2544, 3111, 0)
        val TOWER_LADDER_TOP = CoordGrid(2544, 3111, 1)
        val UPPER_LADDER = CoordGrid(2549, 3111, 1)
        val UPPER_LADDER_TOP = CoordGrid(2549, 3111, 2)
        val NAIL_BUSH = CoordGrid(2544, 3134, 0)
        val BRANCH = CoordGrid(2499, 3087, 0)
        val ROPESWING = CoordGrid(2511, 3090, 0)
        val TOBAN_CAVE = CoordGrid(2499, 2989, 0)
        val TOBAN_LADDER = CoordGrid(2575, 3029, 0)
        val TOBAN_CHEST = CoordGrid(2575, 3031, 0)
        val COUNTER = CoordGrid(2513, 3036, 0)
        val BATTLEMENT = CoordGrid(2507, 3012, 0)
        /** ogre_guard3 by the battlement (Quest Helper talkToGuardBattlement 2503,3012). */
        val BATTLEMENT_GUARD = coords("0_39_47_7_3")
        val GAP_SOUTH_LOC = CoordGrid(2530, 3026, 0)
        val GAP_NORTH_LOC = CoordGrid(2531, 3029, 0)
        /** The east gate (ogreguardgate1): a wall on the south edge of this, the city-side tile. */
        val EAST_GATE = CoordGrid(2550, 3028, 0)
        val CAVE_ENTRANCES =
            listOf(
                CoordGrid(2560, 3022, 0),
                CoordGrid(2522, 3068, 0),
                CoordGrid(2539, 3052, 0),
                CoordGrid(2552, 3052, 0),
                CoordGrid(2553, 3033, 0),
                CoordGrid(2527, 3011, 0),
            )
        val CAVE_EXITS =
            listOf(
                CoordGrid(2497, 9418, 0),
                CoordGrid(2532, 9470, 0),
                CoordGrid(2518, 9456, 0),
                CoordGrid(2497, 9451, 0),
                CoordGrid(2504, 9442, 0),
                CoordGrid(2521, 9411, 0),
            )
        val ROCK = CoordGrid(2590, 9449, 0)
        val ENCLAVE_EXIT_CAVE = CoordGrid(2598, 9468, 0)
        val PILLAR_NW = CoordGrid(2545, 3116, 2)
        val PILLAR_SW = CoordGrid(2545, 3113, 2)
        val PILLAR_NE = CoordGrid(2548, 3116, 2)
        val PILLAR_SE = CoordGrid(2548, 3113, 2)
        val LEVER = CoordGrid(2543, 3115, 2)

        /** Watchtower's arrival tiles. */
        val TRELLIS_TOP = CoordGrid(2548, 3116, 1)
        val GREW_ISLAND = CoordGrid(2507, 3087, 0)
        val TOBAN_ISLAND = CoordGrid(2576, 3029, 0)
        val GAP_NORTH = CoordGrid(2530, 3030, 0)
        val GAP_SOUTH = CoordGrid(2530, 3025, 0)
        val ENCLAVE_INSIDE = CoordGrid(2588, 9412, 0)
        val ENCLAVE_EXIT = CoordGrid(2506, 3038, 0)
        val CAVE_INSIDE =
            listOf(
                CoordGrid(2498, 9418, 0),
                CoordGrid(2532, 9469, 0),
                CoordGrid(2518, 9455, 0),
                CoordGrid(2498, 9451, 0),
                CoordGrid(2504, 9441, 0),
                CoordGrid(2522, 9411, 0),
            )
        val CAVE_OUTSIDE =
            listOf(
                CoordGrid(2560, 3021, 0),
                CoordGrid(2523, 3070, 0),
                CoordGrid(2540, 3054, 0),
                CoordGrid(2552, 3054, 0),
                CoordGrid(2553, 3032, 0),
                CoordGrid(2529, 3012, 0),
            )
    }
}
