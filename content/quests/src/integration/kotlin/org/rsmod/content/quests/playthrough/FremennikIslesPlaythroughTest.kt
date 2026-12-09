package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.objs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremennikisles.FremennikIslesBridges
import org.rsmod.content.quests.fremennikisles.FremennikIslesFerries
import org.rsmod.content.quests.fremennikisles.FremennikIslesNeitiznot
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.map.CoordGrid

/**
 * The Fremennik Isles, Jatizso (phase 1): Mord's start and ferry, the King's audience, Hrafn's raw
 * tuna (used on the cat, or handed over through the King), the Red Axe ore (noted through the King,
 * unnoted through Thorkel), the briefing and the jester costume chest; Maria only sails to
 * Neitiznot once the King has sent you.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikIslesPlaythroughTest {
    private fun GameTestState.isles(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                FREMENNIK_ISLES,
                FremennikIsles::class,
                FremennikIslesFerries::class,
                FremennikIslesNeitiznot::class,
                FremennikIslesBridges::class,
                FremennikIslesTrolls::class,
            ) {
                completeOtherQuest(FREMENNIK_TRIALS)
                block()
            }
        )

    @Test
    fun GameTestState.`mord to jatizso, the cat, the ore and the jester chest`() = isles {
        jatizso()
    }

    @Test
    fun GameTestState.`the king takes the tuna himself and sets the ore by mining level`() = isles {
        forceState(FremennikIsles.TUNA_ASKED)
        give("raw_tuna")
        talk("fris_r_king", at = KING)
        expectNotCarrying("raw_tuna")
        // Mining 1 when asked: eight tin.
        expectState(FremennikIsles.ORE_ASKED)
        give("tin_ore", 8)
        talk("fris_r_king", at = KING)
        expectNotCarrying("tin_ore")
        expectState(FremennikIsles.SPY_MISSION)
    }

    @Test
    fun GameTestState.`thorkel takes unnoted coal and hands over to the king`() = isles {
        forceState(FremennikIsles.ORE_ASKED)
        setVarp("fris_ore_task", 2)
        give("coal", 7)
        talk("fris_r_chancellor", at = KING)
        expectNotCarrying("coal")
        expectCarrying("coins", FremennikIsles.ORE_REWARD)
        expectState(FremennikIsles.SPY_MISSION)
    }

    @Test
    fun GameTestState.`maria sails to neitiznot once the king has sent you`() = isles {
        forceState(FremennikIsles.SPY_MISSION)
        npcOp("fris_r_ferry_rellikka", "Neitiznot", at = MORD_RELLEKKA, expectDialogue = false)
        idle(8)
        expectNear(NEITIZNOT_JETTY, radius = 4)
    }

    @Test
    fun GameTestState.`slug sends the jester in and the burgher's council gives away its plans`() = isles {
        forceState(FremennikIsles.SPY_MISSION)
        firstAct()
    }

    @Test
    fun GameTestState.`a wrong move ends the act and slug refuses a wrong answer`() = isles {
        forceState(FremennikIslesNeitiznot.PERFORM)
        for (piece in JESTER) {
            give(piece)
            wear(piece)
        }
        talk("fris_r_burgher", at = MAWNIS)
        idle(4)
        // The first call is "Talk, fool": a bow is wrong.
        ifButton("frisd_jestertask:frisd_bowbutton", settle = false)
        idle(2)
        expectVarbit("minimap_state", 0)
        expectState(FremennikIslesNeitiznot.PERFORM)
        forceState(FremennikIslesNeitiznot.PERFORMED)
        talk(
            "fris_spymaster",
            at = SLUG,
            options =
                listOf(
                    "Yes I have.",
                    "They are ready now.",
                    "Seventeen militia have been trained.",
                    "There are two bridges to repair.",
                ),
        )
        expectNotCarrying("coins")
        expectState(FremennikIslesNeitiznot.PERFORMED)
    }

    @Test
    fun GameTestState.`the burgher's rope and split logs, then both bridges repaired`() = isles {
        forceState(FremennikIslesNeitiznot.MAWNIS_OFFER)
        bridges()
    }

    @Test
    fun GameTestState.`a broken bridge turns you back and the stump splits arctic pine`() = isles {
        forceState(FremennikIslesNeitiznot.LOGS_ASKED)
        locOp("frisb_bridge_3_s", "Repair", near = BRIDGE_3, expectDialogue = true)
        expectVarbit("fris_m_b3", 0)
        setLevel("woodcutting", 56)
        give("bronze_axe")
        give("arctic_pine_log", 2)
        locOp("iznot_shield_stump", "Cut-wood", near = STUMP, settle = false)
        idle(8)
        expectNotCarrying("arctic_pine_log")
        expectCarrying("arctic_pine_split", 2)
    }

    @Test
    fun GameTestState.`the window and beard taxes fill the king's bag`() = isles {
        forceState(FremennikIsles.BRIDGES_DONE)
        taxes()
    }

    @Test
    fun GameTestState.`a wrong amount is refused and a lost bag is replaced`() = isles {
        forceState(Stage.WINDOWS)
        // No bag: "Something odd" hands a replacement, then Keepa won't pay a miscount.
        talk("frisd_cook", at = FISH_SHOP, options = listOf("#4000"))
        expectCarrying("frisd_taxbag_empty")
        expectVarbit("frisd_cook_taxcollected", 0)
    }

    @Test
    fun GameTestState.`the second act, slug's report and the king's decree for mawnis`() = isles {
        forceState(Stage.SPY_AGAIN)
        secondAct()
    }

    @Test
    fun GameTestState.`yak-hide cured, the armour shown, the shield made and the oaths sworn`() = isles {
        forceState(Stage.GEAR)
        gear()
    }

    @Test
    fun GameTestState.`the troll cave, the ice troll king's head and the rewards`() = isles {
        forceState(Stage.TROLLS)
        trolls()
    }

    /** The exit ramp loads at level 0 (a LINK_BELOW column): from the level-1 cave it still works. */
    @Test
    fun GameTestState.`the cave's exit ramp takes a player in the cave back to the surface`() = isles {
        forceState(Stage.TROLLS)
        sturdy()
        locOp("fris_troll_trapdoor_r2", "Open", near = EAST_TRAPDOOR, expectDialogue = true)
        locOp("fris_ramp_mid_02", "Exit-cave", near = CAVE_RAMP, from = CAVE_RAMP.translateZ(-2))
        expectNear(SURFACE, radius = 5)
    }

    @Test
    fun GameTestState.`bork hands out each supply once`() = isles {
        forceState(Stage.BATTLE)
        sturdy()
        setVarbit("fris_task", 10)
        locOp("fris_troll_trapdoor_r2", "Open", near = EAST_TRAPDOOR)
        talk("frisb_n_phy", at = CAVE_RAMP, options = listOf("Give me food, Bork!"))
        expectCarrying("tuna", 8)
        talk("frisb_n_phy", at = CAVE_RAMP, options = listOf("Give me food, Bork!"))
        expectMessage("Bork has none of those left.")
    }

    /**
     * The whole quest in one run, 0 to complete (340) with no ForceState (the full-runner DoD
     * check reads one unbroken QH-TRACE chain): the sections above in order, carrying everything
     * from one into the next (the jester outfit from the chest is worn, not given again). Coin
     * rewards are checked as gains over each section's start.
     */
    @Test
    fun GameTestState.`the whole quest from mord to the kingly helm`() = isles {
        jatizso()
        firstAct(fresh = false)
        // Mawnis turns a jester away ("Right now I need a Champion, not a jester."): the player
        // takes the outfit off (kept in the pack for the second act).
        undress()
        bridges()
        taxes()
        secondAct(fresh = false)
        gear()
        trolls()
    }

    /** Coins carried at the last [markCoins] (one test instance per test: a plain field). */
    private var coinMark = 0

    private fun coins(p: org.rsmod.game.entity.Player): Int =
        p.inv.objs.filterNotNull().filter { it.id == objs.coins.id }.sumOf { it.count }

    private fun PlaythroughBuilder.markCoins() {
        server("mark coins") { p -> coinMark = coins(p) }
    }

    private fun PlaythroughBuilder.expectCoinsGained(amount: Int) {
        server("coins gained $amount") { p ->
            check(coins(p) - coinMark == amount) { "coins ${coins(p)} - ${coinMark} at the mark != $amount" }
        }
    }

    /** The jester outfit: a fresh test is given it; the full run wears the chest's (jatizso). */
    private fun PlaythroughBuilder.jester(fresh: Boolean) {
        for (piece in JESTER) {
            if (fresh) give(piece)
            wear(piece)
        }
    }

    private fun PlaythroughBuilder.undress() {
        for (piece in JESTER) unequip(piece)
    }

    private fun PlaythroughBuilder.jatizso() {
        setLevel("mining", 60)
        talk(
            "fris_r_ferryman_rellekka",
            at = MORD_RELLEKKA,
            options = listOf("Yes.", "Can you ferry me to Jatizso?"),
        )
        expectState(FremennikIsles.STARTED)
        idle(8)
        expectNear(JATIZSO_JETTY, radius = 4)
        talk("fris_r_king", at = KING)
        expectState(FremennikIsles.TUNA_ASKED)
        give("raw_tuna")
        useOnNpc("raw_tuna", "fris_r_kingscat", at = KING)
        expectNotCarrying("raw_tuna")
        expectState(FremennikIsles.TUNA_FED)
        talk("fris_r_king", at = KING)
        // Mining 60 when asked: six mithril (noted is fine).
        expectState(FremennikIsles.ORE_ASKED)
        give("cert_mithril_ore", 6)
        talk("fris_r_king", at = KING)
        expectNotCarrying("cert_mithril_ore")
        expectCarrying("coins", FremennikIsles.ORE_REWARD)
        expectState(FremennikIsles.SPY_MISSION)
        // One search takes the pieces in turn; the last is the menu's lone option.
        locOp(
            "fris_chest_closed",
            "Open",
            near = CHEST,
            options =
                listOf(
                    "Take the jester's hat.",
                    "Take the jester's top.",
                    "Take the jester's tights.",
                ),
            expectDialogue = true,
        )
        expectCarrying("frisd_jester_hat")
        expectCarrying("frisd_jester_top")
        expectCarrying("frisd_jester_legs")
        expectCarrying("frisd_jester_boots")
    }

    private fun PlaythroughBuilder.firstAct(fresh: Boolean = true) {
        markCoins()
        jester(fresh)
        talk("fris_spymaster", at = SLUG, options = listOf("Free stuff please.", "I am ready."))
        expectState(FremennikIslesNeitiznot.PERFORM)
        talk("fris_r_burgher", at = MAWNIS)
        expectVarbit("minimap_state", FremennikIslesNeitiznot.MINIMAP_HIDDEN)
        idle(4)
        // Mawnis calls the moves in the transcript's order; each answered in time.
        for (round in 0 until FremennikIslesNeitiznot.ROUNDS) {
            ifButton("frisd_jestertask:" + CALLS[round % CALLS.size], settle = false)
            idle(3)
        }
        expectState(FremennikIslesNeitiznot.PERFORMED)
        expectVarbit("minimap_state", 0)
        talk(
            "fris_spymaster",
            at = SLUG,
            options =
                listOf(
                    "Yes I have.",
                    "They will be ready in two days.",
                    "Seventeen militia have been trained.",
                    "There are two bridges to repair.",
                ),
        )
        expectCoinsGained(FremennikIslesNeitiznot.REPORT_REWARD)
        expectState(FremennikIslesNeitiznot.MAWNIS_OFFER)
    }

    private fun PlaythroughBuilder.bridges() {
        markCoins()
        // Eight ropes carried: shown at once (kept), 1,000 coins, and the split-log task.
        give("rope", 8)
        talk("fris_r_burgher", at = MAWNIS)
        expectCoinsGained(FremennikIslesNeitiznot.ROPE_REWARD)
        expectCarrying("rope", 8)
        expectState(FremennikIslesNeitiznot.LOGS_ASKED)
        // Eight arctic pine logs split on the stump (3 ticks each).
        setLevel("woodcutting", 56)
        give("bronze_axe")
        give("arctic_pine_log", 8)
        locOp("iznot_shield_stump", "Cut-wood", near = STUMP, settle = false)
        idle(28)
        expectCarrying("arctic_pine_split", 8)
        talk("fris_r_engineer", at = THAKKRAD)
        expectCoinsGained(FremennikIslesNeitiznot.ROPE_REWARD + FremennikIslesNeitiznot.LOGS_REWARD)
        expectState(FremennikIslesBridges.REPAIRING)
        setLevel("construction", 20)
        give("knife")
        locOp("frisb_bridge_3_s", "Repair", near = BRIDGE_3, settle = false)
        idle(5)
        expectVarbit("fris_m_b3", 1)
        expectCarrying("rope", 4)
        // A repaired bridge crosses to the northern isle: the landing is past its paired north
        // end (map: 7 tiles north), which the test world only has once placed.
        placeLoc("frisb_bridge_3_n", BRIDGE_3.translateZ(7))
        locOp("frisb_bridge_3_s", "Walk-across", near = BRIDGE_3)
        server("crossed north of bridge 3") { p ->
            check(p.coords.z > BRIDGE_3.z + 1) { "still south of the bridge at ${p.coords}" }
        }
        locOp("frisb_bridge_4_s", "Repair", near = BRIDGE_4, settle = false)
        idle(5)
        expectVarbit("fris_m_b4", 1)
        expectNotCarrying("rope")
        expectNotCarrying("arctic_pine_split")
        expectState(FremennikIslesBridges.BRIDGES_REPAIRED)
        talk("fris_r_burgher", at = MAWNIS)
        expectCoinsGained(
            FremennikIslesNeitiznot.ROPE_REWARD + FremennikIslesNeitiznot.LOGS_REWARD + FremennikIslesNeitiznot.BRIDGES_REWARD
        )
        expectState(FremennikIsles.BRIDGES_DONE)
    }

    private fun PlaythroughBuilder.taxes() {
        talk("fris_r_king", at = KING)
        expectCarrying("frisd_taxbag_empty")
        expectState(Stage.WINDOWS)
        // Magnus Gram, the banker (Wiki): exempt, or his bank would start charging.
        talk(
            "frisd_banker",
            at = coords("0_37_59_49_24"),
            options = listOf("More options...", "I need to talk to you about tax."),
        )
        expectHeard("Ho hum, I suppose bankers know how to save money...")
        // Window Tax: one payer per building, the amount typed in.
        val pay = "But rules are rules. Pay up!"
        talk("frisd_armourmerchant", at = ARMOUR_HUT, options = listOf("#8000", pay))
        expectVarbit("frisd_armourmerchant_taxcollected", 1)
        talk("frisd_weaponmerchant", at = WEAPON_HUT, options = listOf("#6000", pay))
        talk("frisd_cook", at = FISH_SHOP, options = listOf("#5000", pay))
        // Vanligga's is paid for her: her favour.
        give("coins", 5000)
        markCoins()
        talk(
            "frisd_izso_landlady",
            at = EATING_HALL,
            options = listOf("#5000", "I suppose I could pay the tax for you."),
        )
        expectCoinsGained(-5000)
        expectVarbit("frisd_pub_favours", 1)
        expectCarrying("frisd_taxbag_hefty")
        talk("fris_r_king", at = KING)
        expectState(Stage.BEARDS)
        // Beard Tax: 1,000 from each of the five.
        talk("frisd_armourmerchant", at = ARMOUR_HUT, options = listOf(pay))
        talk("frisd_oremerchant", at = ARMOUR_HUT, options = listOf(pay))
        talk("frisd_weaponmerchant", at = WEAPON_HUT, options = listOf(pay))
        talk("frisd_fishmerchant", at = FISH_SHOP, options = listOf(pay))
        talk("frisd_cook", at = FISH_SHOP, options = listOf(pay))
        expectCarrying("frisd_taxbag_bulging")
        talk("fris_r_king", at = KING)
        expectNotCarrying("frisd_taxbag_bulging")
        expectState(Stage.SPY_AGAIN)
    }

    private fun PlaythroughBuilder.secondAct(fresh: Boolean = true) {
        markCoins()
        // Slug wants the jester back: on with the outfit (a full run kept it in the pack after
        // the bridges).
        jester(fresh)
        talk("fris_spymaster", at = SLUG)
        expectState(Stage.PERFORM_AGAIN)
        talk("fris_r_burgher", at = MAWNIS)
        expectVarbit("minimap_state", FremennikIslesNeitiznot.MINIMAP_HIDDEN)
        idle(4)
        for (round in 0 until FremennikIslesNeitiznot.ROUNDS) {
            ifButton("frisd_jestertask:" + CALLS[round % CALLS.size], settle = false)
            idle(3)
        }
        expectState(Stage.PERFORMED_AGAIN)
        talk(
            "fris_spymaster",
            at = SLUG,
            options =
                listOf(
                    "Yes, I am.",
                    "They are in a secluded bay, near Etceteria.",
                    "They will be given some potions.",
                    "I have been helping Neitiznot.",
                ),
        )
        expectCoinsGained(FremennikIslesNeitiznot.REPORT_REWARD)
        expectState(Stage.REPORTED_AGAIN)
        talk("fris_r_king", at = KING)
        expectCarrying("frisd_reciept")
        expectState(Stage.DECREE)
        talk("fris_r_burgher", at = MAWNIS)
        expectNotCarrying("frisd_reciept")
        expectState(Stage.GEAR)
    }

    private fun PlaythroughBuilder.gear() {
        give("yak_hide", 3)
        give("coins", 15)
        markCoins()
        talk(
            "fris_r_engineer",
            at = THAKKRAD,
            options = listOf("Cure my yak-hide, please.", "Cure all my hides."),
        )
        expectCarrying("yak_hide_cured", 3)
        expectNotCarrying("yak_hide")
        expectCoinsGained(-15)
        give("yak_hide_armour_body")
        talk("fris_r_burgher", at = MAWNIS, options = listOf("No, thanks. I'll be off then."))
        expectState(Stage.GEAR)
        give("yak_hide_armour_greaves")
        talk("fris_r_burgher", at = MAWNIS)
        expectState(Stage.SHIELD)
        setLevel("woodcutting", 56)
        give("hammer")
        give("arctic_pine_log", 2)
        give("rope")
        give("nails_bronze")
        useOnLoc("rope", "iznot_shield_stump", near = STUMP, expectDialogue = true)
        idle(5)
        expectCarrying("fremmenik_round_shield")
        expectNotCarrying("arctic_pine_log")
        server("Fremennik Hard: Neitiznot shield") { p ->
            check(org.rsmod.api.diaries.AchievementDiaries().isDone(p, org.rsmod.api.diaries.DiaryTask.FremennikNeitiznotShield)) {
                "Fremennik Hard shield task not done"
            }
        }
        talk("fris_r_burgher", at = MAWNIS)
        expectState(Stage.TROLLS)
    }

    private fun PlaythroughBuilder.trolls() {
        sturdy()
        locOp("fris_troll_trapdoor_r2", "Open", near = EAST_TRAPDOOR, expectDialogue = true)
        expectState(Stage.BATTLE)
        expectVarbit("fris_task", 10)
        locOp("frisb_bridge_6_n", "Walk-across", near = BRIDGE_6, expectDialogue = true)
        expectState(Stage.BATTLE)
        // One troll left: the first spawn (an ice troll female) is the tenth kill.
        setVarbit("fris_task", 1)
        killSpawned("fris_trollf", near = TROLLS, radius = 20)
        expectVarbit("fris_task", 0)
        expectMessage("You have defeated enough trolls to attack the King.")
        locOp("frisb_bridge_6_n", "Walk-across", near = BRIDGE_6, expectDialogue = true)
        killSpawned("fris_troll_king_true", near = TROLL_KING, radius = 12)
        expectState(Stage.KING_DEAD)
        expectVarbit("fris_king", 1)
        locOp("fris_troll_king_dead_head", "Decapitate", near = TROLL_KING, radius = 12)
        expectCarrying("frisr_trollkinghead")
        expectState(Stage.HEAD)
        locOp("fris_ramp_mid_02", "Exit-cave", near = CAVE_RAMP, from = CAVE_RAMP.translateZ(-2))
        talk("fris_r_burgher", at = MAWNIS, options = listOf("Attack", "Defence"))
        expectNotCarrying("frisr_trollkinghead")
        expectComplete()
        expectCarrying("fris_kingly_helm")
    }

    /** Four trolls and the King attack in these tests: keep the test player alive. */
    private fun PlaythroughBuilder.sturdy() {
        for (stat in listOf("hitpoints", "defence", "attack", "strength")) setLevel(stat, 99)
    }

    @Test
    fun GameTestState.`a lost decree is written out again`() = isles {
        forceState(Stage.DECREE)
        talk("fris_r_king", at = KING)
        expectCarrying("frisd_reciept")
        expectState(Stage.DECREE)
    }

    private companion object {
        /* Quest Helper TheFremennikIsles WorldPoints. */
        val MORD_RELLEKKA = CoordGrid(2644, 3709, 0)
        val KING = CoordGrid(2407, 3804, 0)
        val CHEST = CoordGrid(2407, 3800, 0)
        val JATIZSO_JETTY = CoordGrid(2420, 3782, 0)
        val NEITIZNOT_JETTY = CoordGrid(2311, 3782, 0)
        val SLUG = CoordGrid(2336, 3811, 0)
        val MAWNIS = CoordGrid(2335, 3799, 0)
        val THAKKRAD = CoordGrid(2334, 3798, 0)
        val ARMOUR_HUT = CoordGrid(2396, 3797, 0)
        val WEAPON_HUT = CoordGrid(2397, 3805, 0)
        val FISH_SHOP = CoordGrid(2417, 3813, 0)
        val EATING_HALL = CoordGrid(2408, 3814, 0)
        /** Quest Helper's repair steps. */
        val BRIDGE_3 = CoordGrid(2314, 3840, 0)
        val BRIDGE_4 = CoordGrid(2355, 3840, 0)
        /** Wiki "Woodcutting stump" map pin. */
        val STUMP = CoordGrid(2343, 3808, 0)
        /** Quest Helper's enterCave; map: bridge 6 north end, the cave ramp. */
        val EAST_TRAPDOOR = CoordGrid(2402, 3890, 0)
        val BRIDGE_6 = CoordGrid(2385, 10263, 1)
        val CAVE_RAMP = CoordGrid(2394, 10298, 1)
        /** FremennikIslesTrolls.SURFACE_LANDING: next to the eastern trapdoor. */
        val SURFACE = CoordGrid(2403, 3887, 0)
        val TROLLS = CoordGrid(2392, 10280, 1)
        val TROLL_KING = CoordGrid(2386, 10249, 1)
        val JESTER =
            listOf(
                "frisd_jester_hat",
                "frisd_jester_top",
                "frisd_jester_legs",
                "frisd_jester_boots",
            )
        val CALLS =
            listOf(
                "frisd_talkbutton",
                "frisd_dancebutton",
                "frisd_jugglebutton",
                "frisd_skipbutton",
                "frisd_piebutton",
                "frisd_jigbutton",
            )
    }
}

/** FremennikIslesTax's stages (that class is internal to the main source set). */
private object Stage {
    const val WINDOWS = 200
    const val BEARDS = 210
    const val SPY_AGAIN = 230
    const val PERFORM_AGAIN = 235
    const val PERFORMED_AGAIN = 240
    const val REPORTED_AGAIN = 260
    const val DECREE = 270
    const val GEAR = 280
    const val SHIELD = 290
    const val TROLLS = 300
    const val BATTLE = 310
    const val KING_DEAD = 320
    const val HEAD = 325
}
