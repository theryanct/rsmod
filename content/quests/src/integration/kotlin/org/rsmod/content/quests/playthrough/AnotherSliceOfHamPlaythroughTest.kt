package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.specials.events.AncientMaceSpecialEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam.Companion.ANOTHER_SLICE_OF_HAM
import org.rsmod.content.quests.anothersliceofham.Oldak
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.game.entity.Npc
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Another Slice of H.A.M., chapter by chapter (feat/world-quest-ham). Chapter 1, `slice_quest` 0-3:
 * Ur-tag's start (refused without the requirements), the railway doorway (closed before the quest),
 * Tegdak's trowel and brush, the six artefacts dug up, cleaned and handed in in one conversation.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AnotherSliceOfHamPlaythroughTest {
    @Test
    fun GameTestState.`another slice of ham start to finish`() =
        runPlaythrough(
            playthrough(
                ANOTHER_SLICE_OF_HAM,
                AnotherSliceOfHam::class,
                Oldak::class,
                TempSpawnsScript::class,
                FollowersScript::class,
                // Real player-vs-npc combat for the Sigmund fight (the runner loads npc hits only).
                *COMBAT_SCRIPTS,
            ) {
                // The prerequisite chain (the generals' own quests stay out of their menu).
                completeOtherQuest(GOBLIN_DIPLOMACY)
                completeOtherQuest(LOST_TRIBE)
                completeOtherQuest(DTTD)
                completeOtherQuest(giantDwarf())
                completeOtherQuest(DIG_SITE)
                setLevel("attack", AnotherSliceOfHam.REQUIRED_ATTACK)
                setLevel("prayer", AnotherSliceOfHam.REQUIRED_PRAYER)

                // Before the quest the railway doorway is shut.
                locOp("slice_goblin_station_entrance", "Enter", near = STATION, expectDialogue = true)
                expectHeard("The staircase is closed while the train station is being completed.")
                expectState(0)

                // 0 -> 1: Ur-tag and Ambassador Alvijar's argument.
                talk("dorgesh_urtaq", at = URTAG, options = listOf("What are you arguing about?", "Yes."))
                expectState(AnotherSliceOfHam.TEGDAK)
                expectVarbit("slice_zanik_at_dig", 1)

                // Down to the dig.
                locOp("slice_goblin_station_entrance", "Enter", near = STATION)
                expectNear(AnotherSliceOfHam.RAILWAY_ARRIVAL, radius = 3, walkable = true)

                // 1 -> 2: Tegdak hands over the trowel and specimen brush.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectState(AnotherSliceOfHam.ARTEFACTS_STAGE)
                expectCarrying("trowel")
                expectCarrying("specimen_brush")
                talk("slice_zanik_archaeology", at = ZANIK)
                expectHeard("I'm having a look at the things that are being dug up here!")

                // The six artefacts; a dropped one rolls back into the ground and is dug up again.
                for ((i, hotspot) in HOTSPOTS.withIndex()) {
                    useOnLoc("trowel", "slice_artifact_hotspot_0${i + 1}", near = hotspot, expectDialogue = true)
                    expectCarrying("slice_artifact_${i + 1}_dirty")
                    expectVarbit("slice_artifact_${i + 1}", AnotherSliceOfHam.DUG)
                }
                heldOp("slice_artifact_1_dirty", "Drop", expectDialogue = true)
                expectNotCarrying("slice_artifact_1_dirty")
                expectVarbit("slice_artifact_1", AnotherSliceOfHam.BURIED)
                useOnLoc("trowel", "slice_artifact_hotspot_01", near = HOTSPOTS[0], expectDialogue = true)
                expectCarrying("slice_artifact_1_dirty")

                // Tegdak won't take them dirty.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectHeard("Thanks for extracting that artefact, but you'll need to clean it as well.")

                for (i in 1..6) {
                    useOnLoc("slice_artifact_${i}_dirty", "slice_table_01", near = TABLE, expectDialogue = true)
                    expectCarrying("slice_artifact_${i}_clean")
                }

                // 2 -> 3: all six in one conversation, the mace last.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectHeard("It looks like a fragment of armour.")
                expectHeard("I have another one.")
                expectHeard("I think it's a mace.")
                expectHeard("That's all the artefacts we needed to extract.")
                expectState(AnotherSliceOfHam.SCRIBE)
                for (i in 1..6) expectVarbit("slice_artifact_$i", AnotherSliceOfHam.HANDED_IN)

                // Back up into the city.
                locOp("slice_underground_wall_exit_goblin", "Enter", near = RAILWAY_EXIT)
                expectNear(AnotherSliceOfHam.CITY_ARRIVAL, radius = 3, walkable = true)

                // Chapter 2, 3 -> 4: Zanik follows; sent back to the dig and picked up again.
                expectVarbit("slice_zanik_at_dig", 0)
                talk("slice_zanik_follower", options = listOf("I need to do something else for a bit"), scripted = true)
                expectVarbit("slice_zanik_at_dig", 1)
                locOp("slice_goblin_station_entrance", "Enter", near = STATION)
                talk("slice_zanik_archaeology", at = ZANIK, options = listOf("Yes"))
                expectVarbit("slice_zanik_at_dig", 0)
                locOp("slice_underground_wall_exit_goblin", "Enter", near = RAILWAY_EXIT)
                talk("dorgesh_male_scribe", at = SCRIBE)
                expectHeard("Perhaps you could talk to them again.")
                expectState(AnotherSliceOfHam.OLDAK)

                // 4 -> 5: Oldak's sphere to the Goblin Village.
                talk("dorgesh_oldak", at = OLDAK)
                expectHeard("Oldak carefully measures out some crushed runes and makes a glass sphere around them.")
                expectHeard("Sorry about that,")
                expectState(AnotherSliceOfHam.GENERALS)
                expectNear(AnotherSliceOfHam.GOBLIN_VILLAGE_ARRIVAL, radius = 3, walkable = true)

                // Chapter 3, 5 -> 6: a red goblin names Bentnoze; the generals and the ambush.
                talk("goblin_red_soldier_3", at = RED_GOBLIN)
                expectHeard("That General Bentnoze. He live in big hut.")
                expectHeard("No General Wartface is leader!")
                talk("general_wartface_green", at = WARTFACE)
                expectHeard("There are two snipers up there.")
                expectState(AnotherSliceOfHam.HAM_FIGHT)
                expectNear(AnotherSliceOfHam.AMBUSH_ARRIVAL, radius = 3, walkable = true)
                locOp("slice_goblin_ladder_bottom", "Climb-up", near = TOWER_LADDER)
                expectNear(AnotherSliceOfHam.TOWER_TOP, radius = 2, walkable = true)

                // Cover behind the crates: no damage while hidden; stepping out ends it.
                var hpHidden = 0
                locOp("slice_large_crates", "Hide-behind", near = TOWER_CRATES)
                expectVarbit("slice_hiding", 1)
                server("hp while hidden") { hpHidden = it.hitpoints }
                idle(8)
                server("no damage behind the crates") {
                    check(it.hitpoints >= hpHidden) { "hit while hidden (hp ${it.hitpoints} < $hpHidden)" }
                }
                standAt(TOWER_WEST)
                idle(2)
                expectVarbit("slice_hiding", 0)

                // 6 -> 7: both snipers down; Sigmund takes Zanik, the generals hand over the mace.
                killSpawned("slice_ham_archer", near = AnotherSliceOfHam.ARCHER_AT)
                killSpawned("slice_ham_mage", near = AnotherSliceOfHam.MAGE_AT)
                idle(3)
                expectState(AnotherSliceOfHam.GENERALS_AGAIN)
                expectCarrying("ancient_goblin_mace")
                expectVarbit("slice_received_mace", 1)
                expectNear(AnotherSliceOfHam.GOBLIN_VILLAGE_ARRIVAL, radius = 3, walkable = true)

                // 7 -> 8: lose the mace and buy it back for 1,000 coins.
                heldOp("ancient_goblin_mace", "Drop")
                expectNotCarrying("ancient_goblin_mace")
                give("coins", AnotherSliceOfHam.MACE_PRICE)
                talk("general_wartface_green", at = WARTFACE, options = listOf("Fair enough. Here you go."))
                expectHeard("You want mace, you give us 1,000 coins.")
                expectCarrying("ancient_goblin_mace")
                expectNotCarrying("coins")
                expectState(AnotherSliceOfHam.SERGEANTS)

                // Chapter 4, 8 -> 9: the sergeants in the swamp, then the new ladder in the caves.
                talk("slice_sergeant_slimetoes_swamp", at = SWAMP_SERGEANT)
                expectHeard("Generals say we help you rescue Chosen Commander.")
                expectState(AnotherSliceOfHam.BASE)
                locOp("goblin_cave_entrance", "Climb-down", near = DARK_HOLE)
                talk("slice_sergeant_mossfists_cave", at = CAVE_SERGEANT)
                expectHeard("Look, there new hole with ladder just next to climby-out rope.")
                locOp("slice_ladder_laddertop_swamp", "Climb-down", near = SWAMP_LADDER)
                expectHeard("Oh no! Goblins!")
                expectNear(AnotherSliceOfHam.BASE_ARRIVAL, radius = 3, walkable = true)

                // Out past the crates before the guards go by: caught and thrown out.
                // (The box opens after the throw-out; an idle step doesn't page through it.)
                standAt(PAST_CRATES)
                idle(3)
                expectNear(AnotherSliceOfHam.SWAMP_LADDER_FOOT, radius = 3, walkable = true)

                // Again: hide behind the marked crate, then out in front of the end guard.
                locOp("slice_ladder_laddertop_swamp", "Climb-down", near = SWAMP_LADDER)
                talk("slice_sergeant_mossfists", at = BASE_MOSSFISTS, scripted = true, options = listOf("One of you wait here"))
                expectHeard("One of you wait here.")
                locOp("slice_stealth_crate_stacked", "Hide-behind", near = MARKED_CRATE)
                idle(10)
                expectMessage("The guards walk past the crates and around the corner.")
                standAt(PAST_CRATES)
                idle(2)
                // (The sergeant's shout is overhead chat; the railway climb below needs him engaged.)
                // A logout mid-fight ends it (Sigmund respawns fresh): no auto-relog in here.
                timedRun("Sigmund boss fight") {
                    locOp("slice_laddertop", "Climb-down", near = BASE_LADDERTOP)
                    expectHeard("At last I have defeated you, you filthy goblin!")
                    expectNear(AnotherSliceOfHam.RAILWAY_ROOM_ARRIVAL, radius = 3, walkable = true)
                    expectState(AnotherSliceOfHam.BASE)

                    // Chapter 5: Zanik can't be untied mid-fight; Sigmund down, then the tracks.
                    locOp("slice_zanik_tied_up", "Untie", near = ZANIK_TIED, expectDialogue = true)
                    expectHeard("You cannot untie Zanik until you have defeated Sigmund!")
                    // The real fight: melee and he prays against it (no damage, his melee form); the
                    // ancient mace's special takes his prayers away; then real hits finish him.
                    setLevel("attack", 99)
                    setLevel("strength", 99)
                    setLevel("defence", 99)
                    setLevel("hitpoints", 99)
                    wear("ancient_goblin_mace")
                    npcOp("slice_sigmund_showdown", "Attack", at = SIGMUND, expectDialogue = false, scripted = true)
                    var target: Npc? = null
                    server("fighting Sigmund") { p ->
                        target = (p.interaction as? InteractionNpc)?.target
                        check(p.isFacingNpc && target != null) { "not fighting Sigmund (${p.interaction}) at=${p.coords}" }
                    }
                    idle(8)
                    server("Sigmund prays against melee") { p ->
                        val sigmund = target ?: error("no Sigmund")
                        check(sigmund.visType.internalName == "slice_sigmund_melee") { "Sigmund shows ${sigmund.visType.internalName}" }
                        check(sigmund.hitpoints == sigmund.baseHitpointsLvl) { "melee went through his prayer (hp ${sigmund.hitpoints})" }
                    }
                    // The mace special: its own roll/energy/drain is AncientMaceSpecialTest's (the
                    // runner can't install SpecialAttackModule); here its event takes his prayers away.
                    server("the ancient mace special lands") { p ->
                        val sigmund = target ?: error("no Sigmund")
                        eventBus.publish(AncientMaceSpecialEvent(p, sigmund, 0))
                        check(sigmund.visType.internalName == "slice_sigmund_noprayer") { "Sigmund still shows ${sigmund.visType.internalName}" }
                    }
                    idle(12)
                    server("real hits get through now") { p ->
                        val sigmund = target ?: error("no Sigmund")
                        check(sigmund.hitpoints < sigmund.baseHitpointsLvl) { "no damage after the special (hp ${sigmund.hitpoints}, ${p.interaction})" }
                    }
                    // The last blow (drives the finale the death opens).
                    killSpawned("slice_sigmund_showdown", near = SIGMUND)
                    expectHeard("Bah! You win again")
                    expectHeard("Untie me before the train comes!")
                    expectState(AnotherSliceOfHam.SIGMUND)
                }

                // 10 -> 11: the grand opening; Wiki rewards 1 QP, 3,000 Mining and Prayer xp.
                var miningBefore = 0
                var prayerBefore = 0
                var qpBefore = 0
                server("reward baseline at 1x") {
                    it.setSkillXpOverride(stats.mining, 1.0)
                    it.setSkillXpOverride(stats.prayer, 1.0)
                    miningBefore = it.statMap.getFineXP(stats.mining)
                    prayerBefore = it.statMap.getFineXP(stats.prayer)
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                }
                locOp("slice_zanik_tied_up", "Untie", near = ZANIK_TIED, expectDialogue = true)
                expectHeard("It gives me great pleasure to declare this new train link open!")
                expectComplete()
                server("rewards: 1 QP, 3,000 Mining, 3,000 Prayer") {
                    assertEquals(1, it.questPoints - qpBefore)
                    assertEquals(30_000, it.statMap.getFineXP(stats.mining) - miningBefore)
                    assertEquals(30_000, it.statMap.getFineXP(stats.prayer) - prayerBefore)
                }
                expectCarrying("ancient_goblin_mace")

                // The train, unlocked: Dorgesh-Kaan's station to Keldagrim in 50 ticks.
                locOp("slice_goblin_station_entrance", "Enter", near = STATION)
                expectNear(AnotherSliceOfHam.DK_PLATFORM, radius = 8)
                idle(52)
                expectNear(AnotherSliceOfHam.KELD_PLATFORM, radius = 8)
            }
        )

    @Test
    fun GameTestState.`the train is locked until the quest is complete`() =
        runPlaythrough(
            playthrough(ANOTHER_SLICE_OF_HAM, AnotherSliceOfHam::class) {
                locOp("slice_dwarf_station_entrance", "Enter", near = KELD_STATION)
                expectMessage("Completion of Another Slice of H.A.M. is required to use the train.")
                expectNear(KELD_STATION, radius = 4)
                locOp("slice_goblin_station_entrance", "Enter", near = STATION, expectDialogue = true)
                expectHeard("The staircase is closed while the train station is being completed.")
            }
        )

    @Test
    fun GameTestState.`another slice of ham needs its requirements to start`() =
        runPlaythrough(
            playthrough(ANOTHER_SLICE_OF_HAM, AnotherSliceOfHam::class) {
                completeOtherQuest(DTTD)
                completeOtherQuest(giantDwarf())
                completeOtherQuest(DIG_SITE)
                setLevel("attack", AnotherSliceOfHam.REQUIRED_ATTACK)
                setLevel("prayer", AnotherSliceOfHam.REQUIRED_PRAYER - 1)
                talk("dorgesh_urtaq", at = URTAG, options = listOf("What are you arguing about?"))
                expectHeard("You do not meet all of the requirements to start the Another Slice of H.A.M. quest.")
                expectState(0)
                // Alvijar's own version has no check: without the requirements he gives Ur-tag's.
                talk("slice_dwarf_alvijar", at = ALVIJAR, options = listOf("What are you arguing about?"))
                expectHeard("You do not meet all of the requirements to start the Another Slice of H.A.M. quest.")
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`oldak makes and the spheres break`() =
        runPlaythrough(
            playthrough(ANOTHER_SLICE_OF_HAM, AnotherSliceOfHam::class, Oldak::class) {
                completeOtherQuest(DTTD)
                // Before the quest's Oldak stage a Goblin Village sphere does nothing.
                give("slice_teleport_artifact")
                heldOp("slice_teleport_artifact", "Break")
                expectCarrying("slice_teleport_artifact")
                // Still at the test start (Lumbridge), not in the Goblin Village.
                expectNear(CoordGrid(3234, 3231, 0), radius = 10)
                // Four law runes and two molten glass (one noted): enough for two, one asked for.
                give("lawrune", 4)
                give("molten_glass")
                give("cert_molten_glass")
                npcOp("dorgesh_oldak", "Buy-sphere", at = OLDAK, options = listOf("Dorgesh-Kaan.", "#1"))
                expectHeard("I have 4 law runes and 2 pieces of molten glass here!")
                expectHeard("I can make you 2 moving-over-distance spheres with them!")
                expectHeard("Oldak makes you 1 moving-over-distance spheres.")
                expectCarrying("dorgesh_teleport_artifact", 1)
                expectCarrying("lawrune", 2)
                expectCarrying("cert_molten_glass", 1)
                expectNotCarrying("molten_glass")
                heldOp("dorgesh_teleport_artifact", "Break")
                expectNotCarrying("dorgesh_teleport_artifact")
                expectNear(CoordGrid(2715, 5356, 0), radius = 20)
            }
        )

    private companion object {
        @Suppress("UNCHECKED_CAST")
        fun combatScript(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val COMBAT_SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                combatScript("org.rsmod.api.combat.scripts.PvNCombatScript"),
                combatScript("org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript"),
                combatScript("org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript"),
            )

        val RED_GOBLIN = CoordGrid(2954, 3500, 0)
        val WARTFACE = CoordGrid(2958, 3512, 0)
        val TOWER_LADDER = CoordGrid(2442, 5417, 0)
        val ZANIK_TIED = CoordGrid(2542, 5512, 0)
        val SIGMUND = CoordGrid(2543, 5513, 0)
        val KELD_STATION = CoordGrid(2942, 10179, 0)
        val TOWER_CRATES = CoordGrid(2444, 5416, 2)
        val TOWER_WEST = CoordGrid(2440, 5417, 2)
        val SWAMP_SERGEANT = CoordGrid(3171, 3170, 0)
        val DARK_HOLE = CoordGrid(3169, 3172, 0)
        val CAVE_SERGEANT = CoordGrid(3170, 9571, 0)
        val SWAMP_LADDER = CoordGrid(3171, 9568, 0)
        /** Where the quest spawns Mossfists on entering the base. */
        val BASE_MOSSFISTS = CoordGrid(2398, 5555, 0)
        val MARKED_CRATE = CoordGrid(2408, 5538, 0)
        /** Quest Helper's lure tile, in front of the end guard. */
        val PAST_CRATES = CoordGrid(2412, 5537, 0)
        val BASE_LADDERTOP = CoordGrid(2413, 5526, 0)
        /** The goblin scribe, west of Ur-tag (middle level). */
        val SCRIBE = CoordGrid(2713, 5369, 1)
        /** Oldak, north-west of the lower level. */
        val OLDAK = CoordGrid(2704, 5366, 0)
        /** Ur-tag's house, Dorgesh-Kaan middle level (Quest Helper 2733,5366). */
        val URTAG = CoordGrid(2733, 5366, 1)
        /** Ambassador Alvijar's spawn, beside Ur-tag. */
        val ALVIJAR = CoordGrid(2737, 5351, 1)
        /** The railway doorway, south-west of the middle level. */
        val STATION = CoordGrid(2695, 5277, 1)
        val RAILWAY_EXIT = CoordGrid(2521, 5607, 0)
        val TEGDAK = CoordGrid(2512, 5564, 0)
        val ZANIK = CoordGrid(2512, 5562, 0)
        val TABLE = CoordGrid(2513, 5558, 0)
        val HOTSPOTS =
            listOf(
                CoordGrid(2513, 5563, 0),
                CoordGrid(2511, 5561, 0),
                CoordGrid(2513, 5550, 0),
                CoordGrid(2511, 5547, 0),
                CoordGrid(2512, 5544, 0),
                CoordGrid(2513, 5539, 0),
            )

        /** The Giant Dwarf's def is `internal` to main: looked up by name. */
        fun giantDwarf(): QuestDef = BuiltQuests.all.first { it.name == "The Giant Dwarf" }
    }
}
