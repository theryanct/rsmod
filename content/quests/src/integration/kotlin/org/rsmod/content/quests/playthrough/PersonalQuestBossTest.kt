package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.ascentofarceuus.ArcTracking
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus.Companion.ASCENT_OF_ARCEUUS
import org.rsmod.content.quests.corsaircurse.CorsairCurse
import org.rsmod.content.quests.corsaircurse.CorsairCurse.Companion.CORSAIR_CURSE
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.fairytale1.FairytaleI
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.fightarena.FightArena
import org.rsmod.content.quests.fightarena.FightArena.Companion.FIGHT_ARENA
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.golem.TheGolem
import org.rsmod.content.quests.golem.TheGolem.Companion.THE_GOLEM
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.holygrail.HolyGrail
import org.rsmod.content.quests.holygrail.HolyGrail.Companion.HOLY_GRAIL
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.lostcity.Zanaris
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.mountaindaughter.MountainDaughter
import org.rsmod.content.quests.mountaindaughter.MountainDaughter.Companion.MOUNTAIN_DAUGHTER
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm.Companion.SHADOW_OF_THE_STORM
import org.rsmod.content.quests.shilovillage.ShiloDungeons
import org.rsmod.content.quests.shilovillage.ShiloVillage
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.content.quests.taleoftherighteous.TotrCave
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer.Companion.VAMPYRE_SLAYER
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW
import org.rsmod.content.quests.witchshouse.WitchsHouse
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid

/**
 * The quest bosses who are there for one player, each in a real fight in his own place ([PersonalBossFight]). How hard and how
 * often they hit is in [PlainQuestBossBaselineTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class PersonalQuestBossTest {
    /** While he fights, the warlord to talk to is hidden from the player (`khazard_warlord_fighting`), and he has to come back. */
    @Test
    fun GameTestState.`the khazard warlord`() {
        val at = CoordGrid(2457, 3302, 0)
        PersonalBossFight(
            TREE_GNOME_VILLAGE, listOf(TreeGnomeVillage::class), "khazard_warlord_combat", full = 170, at, xs = 2432..2495, zs = 3264..3327,
            ready = { forceState(TreeGnomeVillage.ORB_RETURNED) },
            meet = {
                talk("khazard_warlord", at = at)
                expectVarbit("khazard_warlord_fighting", 1)
            },
            gone = {
                expectVarbit("khazard_warlord_fighting", 0)
                expectState(TreeGnomeVillage.ORB_RETURNED)
            },
            won = {
                expectVarbit("khazard_warlord_fighting", 0)
                expectState(TreeGnomeVillage.ORBS_FOUND)
                pickUp("orbs_of_protection", near = at)
                expectCarrying("orbs_of_protection")
            },
            kit = lowKit("Tree Gnome Village", 45),
        ).play(this)
    }

    /** The shed's key brings the first form; each form's death brings the next where it fell. */
    @Test
    fun GameTestState.`the witch's experiment`() {
        val at = CoordGrid(2936, 3464, 0)
        PersonalBossFight(
            WITCHS_HOUSE, listOf(WitchsHouse::class), "shapeshifterglob", full = 21, at, xs = 2880..2943, zs = 3456..3519,
            ready = {
                forceState(WitchsHouse.DOOR_UNLOCKED)
                give("witches_shedkey")
            },
            meet = {
                locOp("witchsheddoor", "Open", near = CoordGrid(2934, 3463, 0), radius = 1, side = Side.West)
            },
            gone = { expectState(WitchsHouse.DOOR_UNLOCKED) },
            won = {
                expectState(WitchsHouse.DEFEATED)
            },
            forms =
                listOf("shapeshifterspider", "shapeshifterbear", "shapeshifterwolf").map { form ->
                    PersonalBossFight.NextForm(form) { expectState(WitchsHouse.DOOR_UNLOCKED) }
                },
            kit = lowKit("Witch's House", 35),
        ).play(this)
    }

    /**
     * By the OSRS Wiki each of his forms leaves after five minutes. The player starts as a save with two bones on the tomb
     * doors from before 12-20 (12; it is 11 now, rsmod-backlog#1358): the third still goes in, and brings him.
     */
    @Test
    fun GameTestState.nazastarool() {
        val at = CoordGrid(2890, 9484, 0)
        PersonalBossFight(
            SHILO_VILLAGE, listOf(ShiloVillage::class, ShiloDungeons::class), "zq_mainzombie1", full = 70, at, xs = 2880..2943, zs = 9472..9535,
            ready = {
                forceState(12)
                setVarp("shilo_step", ShiloVillage.BONE_2)
                give("bones")
                useOnLoc("bones", "thzq_tombrooml1", near = CoordGrid(2892, 9480, 0), radius = 3, expectDialogue = true)
                expectNotCarrying("bones")
                expectState(ShiloVillage.real(ShiloVillage.BONE_3))
            },
            meet = { locOp("zqrashdolmen", "Search", near = CoordGrid(2892, 9487, 0), radius = 3, expectDialogue = true) },
            gone = { expectState(ShiloVillage.real(ShiloVillage.BONE_3)) },
            won = {
                expectState(ShiloVillage.real(ShiloVillage.NAZ_3))
                expectCarrying("zqcorpse")
            },
            forms =
                listOf(
                    PersonalBossFight.NextForm("zq_mainzombie2") { expectState(ShiloVillage.real(ShiloVillage.NAZ_1)) },
                    PersonalBossFight.NextForm("zq_mainzombie3") { expectState(ShiloVillage.real(ShiloVillage.NAZ_2)) },
                ),
            leaves = true,
            kit = lowKit("Shilo Village", 45),
        ).play(this)
    }

    /** While he fights, the Kendal to talk to is hidden from the player; walking out of the cave brings him back. */
    @Test
    fun GameTestState.`the kendal`() {
        val at = CoordGrid(2786, 10081, 0)
        PersonalBossFight(
            MOUNTAIN_DAUGHTER, listOf(MountainDaughter::class), "mdaughter_bearman_fighter", full = 50, at, xs = 2752..2815, zs = 10048..10111,
            ready = {
                forceState(MountainDaughter.CONVINCE)
                setVarbit("mdaughter_bear_discovery", 1)
            },
            meet = {
                npcOp("mdaughter_multi_bear", "Attack", at = at, expectDialogue = false)
                expectVarbit("mdaughter_bear_multi_state", 1)
            },
            gone = {
                locOp("mdaughter_caveexit", "Exit", near = CoordGrid(2805, 10104, 0), radius = 8)
                expectVarbit("mdaughter_bear_multi_state", 0)
                expectState(MountainDaughter.CONVINCE)
            },
            won = {
                expectState(MountainDaughter.KENDAL_DEAD)
                expectCarrying("mdaughter_bear_helmet")
            },
            kit = lowKit("Mountain Daughter", 40),
        ).play(this)
    }

    /** By the OSRS Wiki it disappears when the fight takes too long. */
    @Test
    fun GameTestState.`the trapped soul`() =
        PersonalBossFight(
            ASCENT_OF_ARCEUUS, listOf(AscentOfArceuus::class, ArcTracking::class), "arcquest_soul", full = 30, ArcTracking.SOUL_TILE,
            xs = 1216..1343, zs = 3712..3775,
            ready = { forceState(AscentOfArceuus.SOUL_FOUND) },
            meet = {
                locOp("arcquest_hunting_end", "Inspect", near = ArcTracking.TRAIL_END, radius = 0)
                standAt(ArcTracking.SOUL_TILE.translate(0, 2)) // out from behind the trail's end
            },
            gone = { expectState(AscentOfArceuus.SOUL_FOUND) },
            won = { expectState(AscentOfArceuus.SOUL_FREED) },
            leaves = true,
            kit = lowKit("The Ascent of Arceuus", 15),
        ).play(this)

    /** Only the magic secateurs hurt it, and by the OSRS Wiki it isn't aggressive. */
    @Test
    fun GameTestState.`the tanglefoot`() {
        val at = CoordGrid(2375, 4392, 0)
        PersonalBossFight(
            FAIRYTALE_I, listOf(FairytaleI::class), "fairy_tanglefoot", full = 102, at, xs = 2368..2431, zs = 4352..4415,
            ready = { forceState(FairytaleI.SECATEURS) },
            meet = {
                standAt(CoordGrid(2401, 4380, 0))
                locOp("fairy_wall_tangle_door_open", "Squeeze-through", near = CoordGrid(2399, 4380, 0), radius = 4)
                standAt(at.translate(0, -2))
            },
            gone = { expectState(FairytaleI.SECATEURS) },
            won = {
                expectState(FairytaleI.KILLED)
                pickUp("fairy_queen_secateurs", near = at)
                expectCarrying("fairy_queen_secateurs")
            },
            waits = true,
            weapon = "fairy_enchanted_secateurs",
            // Without prayer (run 50632535485): lost, 20 lobsters eaten, 34 of his 102 left.
            kit = prayingKit("Fairytale I", 50),
        ).play(this)
    }

    /** The monks of Entrana turn away weapons and armour; the Wiki's axe comes from the zombies in the dungeon, which drains prayer. */
    @Test
    fun GameTestState.`the tree spirit`() =
        PersonalBossFight(
            LOST_CITY, listOf(LostCity::class), "tree_spirit", full = 85, CoordGrid(2860, 9736, 0), xs = 2816..2879, zs = 9728..9791,
            ready = { forceState(LostCity.MET_SHAMUS) },
            meet = {
                locOp("dramentree", "Chop down", near = CoordGrid(2860, 9734, 0), expectDialogue = true)
                standAt(CoordGrid(2862, 9737, 0)) // out from behind the tree, which he can't walk round
            },
            gone = { expectState(LostCity.MET_SHAMUS) },
            won = { expectState(LostCity.SPIRIT_DEAD) },
            leaves = true,
            weapon = "bronze_axe",
            // Without prayer (run 50632535485): lost, 20 lobsters eaten, 5 of his 85 left.
            kit =
                FightKit(
                    ENTRANA_MELEE, "Wiki, Lost City: combat 45 recommended; the low levels are 51", food = 10, pray = "protect_from_melee",
                    restores = 4, drained = true,
                ),
        ).play(this)

    @Test
    fun GameTestState.`the skeleton hellhound`() =
        PersonalBossFight(
            IN_SEARCH_OF_THE_MYREQUE, listOf(InSearchOfTheMyreque::class), "skeleton_hellhound", full = 55, CoordGrid(3510, 9840, 0),
            xs = 3456..3519, zs = 9792..9855,
            ready = { forceState(InSearchOfTheMyreque.WEAPONS) },
            meet = {
                npcOp("route_veliaf_hurtz", "Talk-to", at = CoordGrid(3505, 9836, 0), expectDialogue = false)
                standAt(CoordGrid(3508, 9840, 0)) // out from behind Veliaf
            },
            gone = { expectState(InSearchOfTheMyreque.WEAPONS) },
            won = { expectState(InSearchOfTheMyreque.HELLHOUND_DEAD) },
            kit = lowKit("In Search of the Myreque", 45),
        ).play(this)

    /** The arena's door doesn't let anyone out before General Khazard is beaten, so logging in there brings the next one. */
    @Test
    fun GameTestState.`the bouncer`() =
        PersonalBossFight(
            FIGHT_ARENA, listOf(FightArena::class), "arena_bouncer", full = 116, CoordGrid(2597, 3156, 0), xs = 2560..2623, zs = 3136..3199,
            ready = { forceState(FightArena.SCORPION_DOWN) },
            meet = { locOp("fightarena_door2", "Open", near = CoordGrid(2606, 3152, 0), options = listOf("Yes."), expectDialogue = true) },
            gone = { expectState(FightArena.SCORPION_DOWN) },
            won = {
                expectState(FightArena.BOUNCER_DOWN)
                expectNpc("general_khazard", near = CoordGrid(2597, 3156, 0), radius = 16)
            },
            returns = true,
            // Without prayer (run 50632535485): won, but with 19 of 20 lobsters eaten and 10 of 40 health at the lowest.
            kit = prayingKit("Fight Arena", 50),
        ).play(this)

    @Test
    fun GameTestState.`the black demon of the grand tree`() =
        PersonalBossFight(
            GRAND_TREE, listOf(GrandTree::class), "grandtree_blackdemon", full = 157, CoordGrid(2482, 9864, 0), xs = 2432..2495, zs = 9856..9919,
            ready = { forceState(GrandTree.TRAPDOOR) },
            meet = {
                locOp("grandtree_trapdoortoweropen", "Climb-down", near = CoordGrid(2486, 3464, 2), radius = 8, expectDialogue = true)
                standAt(CoordGrid(2487, 9864, 0)) // he appears further away than he goes after anyone
            },
            gone = { expectState(GrandTree.TRAPDOOR) },
            won = { expectState(GrandTree.DEMON) },
            leaves = true,
            hunts = true,
            // Without prayer (run 50632535485): lost, 20 lobsters eaten, 72 of his 157 left.
            kit = prayingKit("The Grand Tree", 50),
        ).play(this)

    /** Logging out of the dream wakes the player up, and the Ethereal Being offers the fight again. */
    @Test
    fun GameTestState.me() =
        PersonalBossFight(
            LunarDreamTestScript.LD, listOf(LunarDiplomacy::class, LunarDreamTestScript::class), "quest_lunar_mirror_of_player", full = 45,
            CoordGrid(1823, 5087, 2), xs = 1792..1855, zs = 5056..5119,
            ready = {
                expectLoginRelocation(1720..1845, 5050..5120, CoordGrid(2074, 3911, 0), "Wiki: logging out wakes you", level = 2)
                forceState(LunarHooks.FIGHT_ME)
            },
            meet = {
                standAt(CoordGrid(1761, 5085, 2), teleport = true)
                talk("lunar_moon_dream_man", at = CoordGrid(1761, 5088, 2), options = listOf("Of course. I'm ready."), scripted = true)
            },
            gone = { expectState(LunarHooks.FIGHT_ME) },
            won = { expectState(LunarHooks.WAKE_TO_REPORT) },
            kit = lowKit("Lunar Diplomacy", 50),
        ).play(this)

    /** Gone after a relog in the shed; walking out doesn't bring it, walking in does. */
    @Test
    fun GameTestState.`the witch's experiment comes on the way in only`() {
        val door = CoordGrid(2934, 3463, 0)
        val glob = "shapeshifterglob"
        runPlaythrough(
            playthrough(WITCHS_HOUSE, WitchsHouse::class, TempSpawnsScript::class) {
                forceState(WitchsHouse.DOOR_UNLOCKED)
                give("witches_shedkey")
                locOp("witchsheddoor", "Open", near = door, radius = 1, side = Side.West)
                expectNpc(glob, near = door, radius = 8)
                relogHere(restart = false)
                useOnLoc("witches_shedkey", "witchsheddoor", near = door, radius = 1) // from inside: out
                expectNpc(glob, near = door, radius = 8, present = false)
                locOp("witchsheddoor", "Open", near = door, radius = 1, side = Side.West)
                expectNpc(glob, near = door, radius = 8)
            }
        )
    }

    /** In his cave after a relog: the fighter is gone, and the Kendal to talk to is back without leaving the cave. */
    @Test
    fun GameTestState.`the kendal is back after a relog`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                forceState(MountainDaughter.CONVINCE)
                setVarbit("mdaughter_bear_discovery", 1)
                npcOp("mdaughter_multi_bear", "Attack", at = CoordGrid(2786, 10081, 0), expectDialogue = false)
                expectVarbit("mdaughter_bear_multi_state", 1)
                relogHere(restart = false)
                expectVarbit("mdaughter_bear_multi_state", 0)
            }
        )

    /** Nothing kills King Roald: any last blow leaves him at 1, and the beacon ring ends the fight. */
    @Test
    fun GameTestState.`king roald`() {
        val king = "surok_king"
        val at = CoordGrid(3212, 3494, 0)
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val scripts =
            listOf(WhatLiesBelow::class, Herblore::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class)
        val kit =
            FightKit(
                CombatGear.LOW_MELEE, "Wiki, What Lies Below: combat 30 recommended; the low set is 51", food = 8,
            )
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(WHAT_LIES_BELOW, *scripts.toTypedArray()) {
                combat = true
                forceState(WhatLiesBelow.RING)
                setVarbit("surok_vis", 1)
                give("surok_ring")
                with(kit) { pack() }
                idle(20)
                talk("surok_surok_type2", at = CoordGrid(3210, 3495, 0), options = listOf("Bring it on!"))
                expectState(WhatLiesBelow.FIGHT)
                server("he is fought down to 1") {
                    val fight = RealFight(scope, food = kit.gear.food)
                    fight.fight(checkNotNull(FinaleSight.npc(king)) { "no $king" }, kit.pray, maxTicks = 2000) { it.hitpoints == 1 }
                    println("WON-FIGHT $king: ${fight.result}; $kit")
                }
                server("a blow for far more than he has left") { FinaleSight.hit(king, it, 1000) }
                endure(3)
                server("he is still here, at 1") {
                    assertEquals(1, FinaleSight.count(king), "of him in the world")
                    assertEquals(1, FinaleSight.npc(king)?.hitpoints, "hitpoints")
                }
                heldOp("surok_ring", "Operate", expectDialogue = true)
                expectState(WhatLiesBelow.DEFEATED)
                server("he is gone") { assertEquals(0, FinaleSight.count(king)) }
            }
        ) {
            scope = this
            CaveMap.load(map, 3200..3263, 3456..3519)
        }
    }

    /**
     * Cyrisus' four fears come one after the other; the second and third are beaten for real here, the first in
     * [InadequacyFightTest]. The test itself kills the first and the fourth, so it doesn't show that the food lasts for all four.
     */
    @Test
    fun GameTestState.`the everlasting and the untouchable`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val post = DreamMentorHooks.FEAR_POST
        val kit =
            FightKit(
                CombatGear.MEDIUM_MELEE, "Wiki, Dream Mentor: combat 85 required, the medium set is 89; no prayer works in the dream", food = 21,
            )
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, Herblore::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class) {
                combat = true
                forceState(DreamMentorHooks.POTION)
                with(kit) { pack() }
                standAt(DreamMentorHooks.ARENA_ENTRY, teleport = true)
                // The next fear attacks at once, and must still be unhurt when its fight starts.
                setVarp("option_nodef", 1)
                // Logging in inside the dream starts the fight.
                relogHere(restart = false)
                lateinit var fight: RealFight
                timedRun("a logout starts the fear over") {
                    killSpawned("dream_inadequacy", near = post, radius = 16)
                    for ((fear, full) in listOf("dream_everlasting" to 230, "dream_untouchable" to 90)) {
                        server("$fear is next, and beaten") {
                            val npc = checkNotNull(FinaleSight.npc(fear)) { "no $fear" }
                            assertEquals(full, npc.hitpoints, "hitpoints")
                            // The four fights are one for the player: the second goes on with what the first left.
                            if (fear == "dream_everlasting") fight = RealFight(scope, food = kit.gear.food)
                            fight.fight(npc, kit.pray, maxTicks = 3000)
                            println("WON-FIGHT $fear: so far ${fight.result}; $kit")
                        }
                        idle(8)
                        server("$fear stays dead") { assertEquals(0, FinaleSight.count(fear)) }
                    }
                    killSpawned("dream_illusive", near = post, radius = 16)
                }
                idle(2)
                expectState(DreamMentorHooks.CONQUERED)
            }
        ) {
            scope = this
            CaveMap.load(map, 1792..1855, 5120..5183, post.level)
        }
    }

    /** He waits to be attacked; a raw chicken on the shrine brings the player to him each time, until he is beaten. */
    @Test
    fun GameTestState.`the evil chicken`() =
        PersonalBossFight(
            RFD_AMIK, listOf(RfdAmik::class, Zanaris::class), "chickenquest_evil_chicken", full = 120, RfdAmik.CHICKEN_AT, xs = 2432..2495, zs = 4352..4415,
            ready = {
                forceState(RfdAmik.COOK_TOLD)
                setVarbit("chickenquest_wom_warning", 1)
            },
            meet = {
                give("raw_chicken")
                standAt(CoordGrid(2453, 4475, 0), teleport = true)
                useOnLoc("raw_chicken", "fairy_chicken_shrine", near = CoordGrid(2453, 4477, 0), radius = 2)
                standAt(CoordGrid(2455, 4397, 0), teleport = true)
            },
            gone = { expectVarbit("chickenquest_chicken_dead", 0) },
            won = {
                expectVarbit("chickenquest_chicken_dead", 1)
                pickUp("chickenquest_evil_chicken_egg", near = RfdAmik.CHICKEN_AT)
                expectCarrying("chickenquest_evil_chicken_egg")
            },
            waits = true,
            kit =
                FightKit(
                    CombatGear.MEDIUM_MELEE, "Wiki, Freeing Sir Amik Varze: combat 70 recommended; the medium set is 89", food = 17,
                ),
        ).play(this)

    /** Only a last blow with Excalibur in hand as it lands kills him; after any other he is back at full health, and stays. */
    @Test
    fun GameTestState.`the black knight titan`() {
        val at = CoordGrid(2778, 4722, 0)
        val titan = "black_knight_titan"
        PersonalBossFight(
            HOLY_GRAIL, listOf(HolyGrail::class), titan, full = 142, at, xs = 2752..2815, zs = 4672..4735,
            ready = {
                forceState(HolyGrail.PRIEST)
                server("Merlin's Crystal is done: Excalibur can be wielded") { it.setQuestState(MERLINS_CRYSTAL, MerlinsCrystal.COMPLETE) }
                give("magic_whistle")
            },
            meet = {
                standAt(CoordGrid(2740, 3232, 0))
                heldOp("magic_whistle", "Blow")
                talk(titan, at = at, options = listOf("Okay, have at ye oh evil knight!"), scripted = true)
            },
            gone = { expectState(HolyGrail.PRIEST) },
            won = {
                // Beaten for this visit, also after a relog; another whistle brings a new one.
                expectState(HolyGrail.PRIEST)
                relogHere(restart = false)
                endure(3)
                server("he is not back") { assertEquals(0, FinaleSight.count(titan)) }
                standAt(CoordGrid(2740, 3232, 0))
                heldOp("magic_whistle", "Blow")
                give("rune_scimitar")
                wear("rune_scimitar")
                talk(titan, at = at, options = listOf("Okay, have at ye oh evil knight!"), scripted = true)
                server("a scimitar hurts him, but not to death") { player ->
                    FinaleSight.hit(titan, player, 140)
                }
                endure(3)
                server("2 hitpoints left") { player ->
                    assertEquals(2, FinaleSight.npc(titan)?.hitpoints)
                    FinaleSight.hit(titan, player, 10)
                }
                endure(3)
                server("back at full health, and here for longer than the time he had left") { player ->
                    val npc = checkNotNull(FinaleSight.npc(titan))
                    assertEquals(142, npc.hitpoints)
                    FinaleSight.hit(titan, player, 140)
                    FinaleSight.leavesIn(npc, 5)
                }
                endure(3)
                server("made with Excalibur, but a scimitar in hand as it lands") { player ->
                    FinaleSight.hold(player, "excalibur")
                    FinaleSight.hit(titan, player, 10)
                    FinaleSight.hold(player, "rune_scimitar")
                }
                endure(40)
                server("he healed and stayed") { player ->
                    assertEquals(142, FinaleSight.npc(titan)?.hitpoints)
                    FinaleSight.hit(titan, player, 140)
                }
                endure(3)
                server("made with a scimitar, but Excalibur in hand as it lands") { player ->
                    FinaleSight.hit(titan, player, 10)
                    FinaleSight.hold(player, "excalibur")
                }
                endure(8)
                server("he is dead") { assertEquals(0, FinaleSight.count(titan)) }
                // He never moves, so a bow reaches him from where he can't hit back.
                standAt(CoordGrid(2740, 3232, 0))
                heldOp("magic_whistle", "Blow")
                server("shot at from afar, and his time is up") { player ->
                    FinaleSight.strike(titan, player, 20)
                    FinaleSight.leavesIn(checkNotNull(FinaleSight.npc(titan)), 5)
                }
                endure(40)
                server("he is gone, and not beaten") { assertEquals(0, FinaleSight.count(titan)) }
                heldOp("magic_whistle", "Blow") // out of the realm
                heldOp("magic_whistle", "Blow") // and in again
                server("a new one, at full health") {
                    assertEquals(1, FinaleSight.count(titan))
                    assertEquals(142, FinaleSight.npc(titan)?.hitpoints)
                }
            },
            weapon = "excalibur",
            returns = true,
            // He ate 10. A few more than the others, for worse luck: he hits for up to 15 and the fight is long.
            kit = lowKit("Holy Grail", 50, food = 21),
        ).play(this)
    }

    /** He comes out of the sculpture's rocks each time the scroll is read; by the OSRS Wiki he is gone within five minutes. */
    @Test
    fun GameTestState.slagilith() {
        val at = CoordGrid(2621, 9835, 0) // before the sculpture, which is in the wall on the east side
        PersonalBossFight(
            ONE_SMALL_FAVOUR, listOf(OneSmallFavour::class, OsfWorld::class), "slagilith", full = 60, at, xs = 2560..2687, zs = 9792..9855,
            ready = {
                forceState(OneSmallFavour.real(OneSmallFavour.SCROLL))
                setVarp("osf_step", OneSmallFavour.SCROLL)
                give("favour_animate_rock")
            },
            meet = {
                standAt(at)
                heldOp("favour_animate_rock", "Read", expectDialogue = true)
                expectState(OneSmallFavour.real(OneSmallFavour.SLAGILITH))
            },
            gone = { expectState(OneSmallFavour.real(OneSmallFavour.SLAGILITH)) },
            won = {
                expectState(OneSmallFavour.real(OneSmallFavour.SLAGILITH_DEAD))
                for (drop in listOf("adamantite_ore", "uncut_diamond", "uncut_ruby")) {
                    pickUp(drop, near = at, placeIfMissing = false)
                    expectCarrying(drop)
                }
            },
            leaves = true,
            weapon = "adamant_pickaxe", // the best one the low set's 40 Attack can wield
            kit = lowKit("One Small Favour", 45),
        ).play(this)
    }

    /** Passing the magic gate brings it, and passing it again while it is there doesn't bring a second one. */
    @Test
    fun GameTestState.`the corrupt lizardman`() {
        val gate = CoordGrid(1171, 9946, 0)
        PersonalBossFight(
            TALE_OF_THE_RIGHTEOUS, listOf(TaleOfTheRighteous::class, TotrCave::class), "shayzienquest_lizardman_boss", full = 50,
            CoordGrid(1172, 9950, 0), xs = 1152..1215, zs = 9920..9983,
            ready = { forceState(TaleOfTheRighteous.ROPE) },
            meet = {
                locOp("shayzienquest_cave_door", "Pass", near = gate, side = Side.North)
                locOp("shayzienquest_cave_door", "Pass", near = gate, side = Side.North)
            },
            gone = { expectState(TaleOfTheRighteous.ROPE) },
            won = {
                expectState(TaleOfTheRighteous.KILLED)
                repeat(3) { pickUp("xeric_fabric", near = CoordGrid(1172, 9950, 0), placeIfMissing = false) }
                expectCarrying("xeric_fabric", 3)
            },
            kit = lowKit("Tale of the Righteous", 20),
        ).play(this)
    }

    /** Captain Tock's order, given again, brings him back to his hut, where he attacks whoever comes up the stairs. */
    @Test
    fun GameTestState.ithoi() {
        val hut = CoordGrid(2529, 2839, 1)
        PersonalBossFight(
            CORSAIR_CURSE, listOf(CorsairCurse::class), "corscurs_navigator_combat", full = 55, hut, xs = 2496..2623, zs = 2816..2879,
            ready = { forceState(CorsairCurse.KILL_ORDER) },
            meet = {
                talk(
                    "corsair_ferry_covedocks", at = CoordGrid(2574, 2835, 1),
                    options = listOf("I've seen Ithoi running around. He's not sick at all.", "I'll be back."),
                )
                standAt(hut.translate(0, 1), teleport = true)
            },
            gone = { expectState(CorsairCurse.KILL_ORDER) },
            won = { expectState(CorsairCurse.ITHOI_DEAD) },
            returns = true,
            hunts = true,
            kit = lowKit("The Corsair Curse", 20),
        ).play(this)
    }

    /** The portal brings him, and so does logging in again. He never moves, so the player walks up to him. */
    @Test
    fun GameTestState.`agrith-naar`() {
        val at = CoordGrid(2720, 4908, 2)
        PersonalBossFight(
            SHADOW_OF_THE_STORM, listOf(ShadowOfTheStorm::class, TheGolem::class), "agrith_naar", full = 95, at, xs = 2688..2751, zs = 4864..4927,
            ready = {
                completeOtherQuest(THE_GOLEM)
                forceState(ShadowOfTheStorm.FIGHT)
            },
            meet = {
                standAt(CoordGrid(2720, 4910, 0), teleport = true)
                locOp("golem_demon_door", "Enter", near = CoordGrid(2720, 4912, 0), radius = 8)
                standAt(at.translate(0, -1), teleport = true)
            },
            gone = { expectState(ShadowOfTheStorm.FIGHT) },
            won = {
                expectState(ShadowOfTheStorm.KILLED)
                pickUp("vile_ashes", near = at, placeIfMissing = false)
                expectCarrying("vile_ashes")
            },
            weapon = "agrith_silverlight_dyed",
            returns = true,
            hunts = true,
            kit = lowKit("Shadow of the Storm", 50),
        ).play(this)
    }

    /** His first fight, in the flames. */
    @Test
    fun GameTestState.nezikchened() {
        val at = LegendsQuest.OCTAGRAM_INSIDE
        PersonalBossFight(
            LEGENDS_QUEST, listOf(LegendsQuest::class), "nezikchened", full = 150, at, xs = 2752..2815, zs = 9280..9343,
            ready = {
                forceState(LegendsQuest.PURE_WATER)
                give("book_of_binding")
            },
            meet = {
                standAt(at, teleport = true)
                useOnNpc("book_of_binding", "ungadulu_good")
            },
            gone = { expectState(LegendsQuest.PURE_WATER) },
            won = { expectState(LegendsQuest.FREED) },
            leaves = true,
            kit = mediumKit("Legends' Quest", 65),
        ).play(this)
    }

    /** His last fight, with the four free hits before it and no Protect from Melee. */
    @Test
    fun GameTestState.`nezikchened at the totem`() {
        val totem = CoordGrid(2852, 2917, 0)
        val at = CoordGrid(2853, 2916, 0)
        PersonalBossFight(
            LEGENDS_QUEST, listOf(LegendsQuest::class), "nezikchened", full = 150, at, xs = 2816..2879, zs = 2880..2943,
            ready = {
                forceState(LegendsQuest.POOL_RESTORED)
                give("thtotempole")
            },
            meet = {
                standAt(at, teleport = true)
                useOnLoc("thtotempole", "lg_ord_totem_pole", near = totem, radius = 1, expectDialogue = true)
            },
            gone = { expectState(LegendsQuest.FINAL_FIGHT) },
            won = { expectState(LegendsQuest.DEMON_SLAIN) },
            leaves = true,
            kit = mediumKit("Legends' Quest", 65),
        ).play(this)
    }

    /**
     * As the Wiki advises: from a distance with Protect from Magic on, and standing still, so he stays away. Without the
     * gnomes (#1374). By the Wiki's formula an arrow hits 32% of the time for 4 on average: about 134 of them, and 100
     * weren't enough (run 50669205967).
     */
    @Test
    fun GameTestState.`the jungle demon with the low set`() =
        jungleDemon(
            FightKit(
                CombatGear.LOW_RANGED, "Wiki, Monkey Madness I: combat 65 and 43 Prayer recommended, ranged; the low set is 51", food = 10,
                pray = "protect_from_magic", restores = 4, arrows = 200,
            )
        )

    @Test
    fun GameTestState.`the jungle demon with the medium set`() = jungleDemon(mediumKit("Monkey Madness I", 65))

    @Test
    fun GameTestState.`the jungle demon with the end game set`() =
        jungleDemon(FightKit(CombatGear.END_GAME_MELEE, "Wiki, Monkey Madness I: our third set, far above what it recommends", food = 17))

    /** The sigil brings the player to him. */
    private fun GameTestState.jungleDemon(kit: FightKit) =
        PersonalBossFight(
            MONKEY_MADNESS_I, listOf(MonkeyMadnessI::class), "mm_demon", full = 170, CoordGrid(2715, 9172, 1), xs = 2688..2751, zs = 9152..9215,
            ready = {
                forceState(MonkeyMadnessI.SIGIL)
                give("mm_sigil")
            },
            meet = { heldOp("mm_sigil", "Wear", options = listOf("Yes"), expectDialogue = true) },
            gone = { expectState(MonkeyMadnessI.SIGIL) },
            won = { expectState(MonkeyMadnessI.DEMON_SLAIN) },
            kit = kit,
        ).play(this)

    /** The coffin brings him, each time it has closed again. The kill takes the stake. */
    @Test
    fun GameTestState.`count draynor`() {
        val coffin = CoordGrid(3078, 9776, 0)
        PersonalBossFight(
            VAMPYRE_SLAYER, listOf(VampyreSlayer::class), "count_draynor", full = 35, coffin, xs = 3072..3135, zs = 9728..9791,
            ready = {
                forceState(2)
                for (obj in listOf("stake", "hammer", "garlic")) give(obj)
            },
            meet = {
                idle(50) // the coffin closes
                locOp("vampcoffin", "Open", near = coffin, radius = 3)
            },
            gone = {
                expectState(2)
                expectCarrying("stake")
            },
            won = {
                expectComplete()
                expectNotCarrying("stake")
                expectCarrying("hammer")
            },
            kit = lowKit("Vampyre Slayer", 20),
        ).play(this)
    }

    /**
     * Mezan's spar (QuestBossFight, his spec's prayer_switch). Wiki "Twilight's Promise": "he will start praying against
     * the one currently being used every four attacks", so it takes two styles: the real fight goes on with the other
     * weapon each time he shows his overhead icon, and his first line is the Transcript's "Ralos will defend me!".
     */
    @Test
    fun GameTestState.`mezan's spar`() {
        val at = TwilightsPromise.SPAR_TILE
        val mezan = CoordGrid(1804, 9522, 0)
        PersonalBossFight(
            TWILIGHTS_PROMISE, listOf(TwilightsPromise::class), "vmq2_knight_6_combat", full = 100, at, xs = 1792..1855, zs = 9472..9535,
            ready = {
                forceState(TwilightsPromise.KNIGHTS)
                give("vmq2_crest")
                setVarbit("vmq2_colosseum_knight", 1)
                give("yew_shortbow")
                give("rune_arrow", 300)
                setLevel("ranged", 40)
                wear("rune_arrow")
            },
            meet = {
                standAt(mezan.translate(1, 0), teleport = true)
                talk("vmq2_knight_6_colosseum", at = mezan, options = listOf("I'm ready. Let's do this."))
            },
            gone = { expectVarbit("vmq2_colosseum_knight", 1) },
            won = { expectVarbit("vmq2_colosseum_knight", 2) },
            kit = lowKit("Twilight's Promise", 40),
            winBy = { npc, player ->
                val seen = SeenPrayer()
                npc.infoProtocol = seen
                var bow = false
                while (npc.isSlotAssigned && npc.hitpoints > 0) {
                    val switches = seen.icons.size
                    fight(npc, maxTicks = 600) { it.hitpoints <= 0 || seen.icons.size > switches }
                    if (seen.icons.size > switches) {
                        // He prays against the style that hit him four times: 0 Protect from Melee, 1 Missiles.
                        check(seen.icons.last() == if (bow) 1 else 0) { "icon ${seen.icons} with the bow=$bow" }
                        FinaleSight.hold(player, if (bow) "rune_scimitar" else "yew_shortbow")
                        bow = !bow
                    }
                }
                check(seen.icons.isNotEmpty()) { "he never prayed" }
                check(seen.said.firstOrNull() == "Ralos will defend me!") { "his lines: ${seen.said}" }
            },
        ).play(this)
    }

    /** Records his overhead icons and lines. */
    private class SeenPrayer : NpcInfoProtocol by NoopNpcInfo {
        val icons = ArrayList<Int>()
        val said = ArrayList<String>()

        override fun isActive(): Boolean = true

        override fun setHeadIcon(slot: Int, graphic: Int, index: Int) {
            icons += index
        }

        override fun setSay(text: String) {
            said += text
        }
    }

    private companion object {
        /** The low levels with what a player can have in Entrana's dungeon: no armour, the zombies' axe, and jewellery. */
        val ENTRANA_MELEE =
            CombatGear(
                "low melee without armour", CombatStats.LOW, weapon = "bronze_axe", armour = listOf("amulet_of_power"), food = "lobster",
            )

        /** The low set is combat level 51, and the Wiki recommends [level] for [quest]. Without prayer: these are won without. */
        fun lowKit(quest: String, level: Int, food: Int = 17) =
            FightKit(CombatGear.LOW_MELEE, "Wiki, $quest: combat $level recommended; the low set is 51", food)

        /** The medium set is combat level 89. Without prayer. */
        fun mediumKit(quest: String, level: Int, food: Int = 17) =
            FightKit(CombatGear.MEDIUM_MELEE, "Wiki, $quest: combat $level recommended; the medium set is 89", food)

        /** As [lowKit], with Protect from Melee, which the set's 43 Prayer gives: only for who isn't beaten safely without. */
        fun prayingKit(quest: String, level: Int) =
            FightKit(
                CombatGear.LOW_MELEE, "Wiki, $quest: combat $level recommended; the low set is 51", food = 10, pray = "protect_from_melee", restores = 4,
            )
    }
}
