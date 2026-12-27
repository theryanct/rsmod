package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.doors.DoorScript
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.plaguecity.PlagueCity
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.map.CoordGrid

/**
 * Legends' Quest, one step per OSRS Wiki Quick guide step, built in parts (see [LegendsQuest]).
 * Part A: the guild gate, Radimus Erkle, the machete, mapping the Kharazi Jungle, the forester's
 * bullroarer and Gujuo (0 to 5).
 *
 * Not driven: the walk south through Shilo and the jungle (the runner teleports to each map point);
 * the jungle's own cutting is JungleCutting's (woodcutting) and has its own tests.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LegendsQuestPlaythroughTest {
    @Test
    fun GameTestState.`legends quest - start to finish`() =
        runPlaythrough(
            // Herblore: the prayer potions' Drink (focused 52162735310 without it: every drink took nothing).
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, DoorScript::class, Herblore::class) {
                // Nezikchened's three fights are fought for real (fightToDeath), with the prayer tab.
                combat = true
                // The whole requirement chain (Wiki): Heroes' Quest's own (Shield of Arrav, Lost City, Merlin's Crystal,
                // Dragon Slayer I: the platebody and the dragon longsword need the last two), Shilo Village's (Jungle
                // Potion, Druidic Ritual) and Underground Pass's (Biohazard, Plague City).
                for (quest in REQUIREMENT_CHAIN) {
                    completeOtherQuest(quest)
                }
                // A finished Plague City has read its scroll (Ardougne Teleport): the login moves a finished save without
                // it there (PlagueCity.migrateScrollRead; strict 52164704542 step 15 RELOG_LOSS elenaquest 29 -> 30).
                setOtherQuestState(PLAGUE_CITY, PlagueCity.SCROLL_READ)
                setQuestPoints(107)
                setLevel("crafting", 50)
                // The guard checks the scroll and opens the gate.
                locOp(
                    "legendsguildgatel",
                    "Open",
                    near = GATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("What is this place?", "Can I go on the quest?", "Yes, I'd like to talk to Grand Vizier Erkle."),
                )
                expectNear(INSIDE_GATE, 1)
                // Radimus in his study starts the quest with his notes.
                // Radimus stands just inside his hut's east door (poshdoor 2726,3368): open it first
                // (DoorScript is loaded above: the runner adds it only in strict mode).
                locOp("poshdoor", "Open", near = HUT_DOOR, radius = 1)
                // The runner's reach check reads the static map (door shut): click across the doorway.
                talk("radimus_erkle_hut", at = RADIMUS, options = listOf("Yes actually, what's involved?", "Yes."), from = HUT_EAST)
                expectState(LegendsQuest.STARTED)
                expectCarrying("thkaramjamap")
                // A machete from the cupboard.
                locOp("legends_cupboard", "Open", near = CUPBOARD, radius = 2)
                locOp("legends_cupboardopen", "Search", near = CUPBOARD, radius = 2, expectDialogue = true)
                expectCarrying("machette")
                // The three map sections: papyrus + charcoal each (no failed attempt, the charcoal kept).
                give("papyrus", 3)
                give("charcoal", 1)
                for (point in listOf(MAP_WEST, MAP_MIDDLE, MAP_EAST)) {
                    standAt(point, teleport = true)
                    pinRandom(1, 1)
                    heldOp("thkaramjamap", "Complete")
                    idle(5)
                }
                // "Well done! You have finished mapping..." is a game message, not a dialogue page
                // (expectHeard reads dialogue only): the finished map and the state show it.
                expectCarrying("thkaramjamapcomp")
                expectNotCarrying("papyrus")
                expectState(LegendsQuest.MAPPED)
                // The finished map on a forester: his bullroarer for a copy.
                useOnNpc("thkaramjamapcomp", "jungleforester_m", at = FORESTER, options = listOf("Go ahead, make a copy!"))
                expectCarrying("bullroarer")
                expectCarrying("thkaramjamapcomp")
                expectState(LegendsQuest.BULLROARER)
                // Swung in the jungle it brings Gujuo, who sends you after Ungadulu.
                standAt(MAP_MIDDLE, teleport = true)
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options =
                        listOf(
                            "I was hoping to attract the attention of a Kharazi tribe member.",
                            "I've been sent by the Legends' Guild.",
                            "Can you get everyone together?",
                            "Is there any way I could help?",
                            "How do we make the totem pole?",
                            "I'll go find Ungadulu.",
                        ),
                )
                expectState(LegendsQuest.SEEK_UNGADULU)
                // Part B1: the mossy rocks in the north-west (50 Agility; the crawl's roll pinned).
                setLevel("agility", 50)
                pinRandom(1)
                locOp(
                    "lgshamancaverock1",
                    "Search",
                    near = MOSSY_ROCK,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("Yes, I'll crawl through. I'm very athletic."),
                )
                expectNear(LegendsQuest.CAVE_ARRIVAL, 3)
                expectState(LegendsQuest.IN_CAVES)
                // The possessed shaman in the fire asks for pure water.
                locOp(
                    "lqfirewall_straight",
                    "Investigate",
                    near = FIRE_WALL,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("How can I extinguish the flames?", "Where do I get pure water from?"),
                )
                expectState(LegendsQuest.FIRE_WALL)
                locOp("shaman_entrance_caver", "Walk through", near = CAVE_EXIT, radius = 2)
                expectNear(LegendsQuest.MOSSY_ROCK_OUTSIDE, 3)
                // Gujuo: the sacred pool, the metal of the sun and the sketch.
                standAt(MAP_MIDDLE, teleport = true)
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options =
                        listOf(
                            "I need some pure water to douse some magic flames.",
                            "What kind of vessel?",
                            "Okay, thanks for your help.",
                        ),
                )
                expectState(LegendsQuest.PURE_WATER)
                expectCarrying("goldbowlpic")
                // Two gold bars on an anvil make the golden bowl (50 Smithing: no failure).
                setLevel("smithing", 50)
                give("gold_bar", 2)
                give("hammer")
                useOnLoc("gold_bar", "anvil", near = ANVIL, radius = 2, expectDialogue = true, options = listOf("Yes."))
                idle(4)
                expectCarrying("goldbowl_empty")
                // The sketch only shows how to make the bowl (Gujuo's state-8 talk): made, a player drops it. Strict carries
                // one thing more than focused here (soa_lamp, Shield of Arrav's reward); strict 52166850849 step 222 was a
                // slot short at the third crystal.
                heldOp("goldbowlpic", "Drop")
                expectNotCarrying("goldbowlpic")
                // Gujuo blesses it (42 Prayer; the failure roll pinned).
                setLevel("prayer", 42)
                standAt(MAP_MIDDLE, teleport = true)
                pinRandom(1)
                heldOp("bullroarer", "Swing", expectDialogue = true, options = listOf("Yes please!"))
                expectCarrying("goldbowlbless_empty")
                // A hollow reed from the tall reeds siphons sacred water into it.
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                expectCarrying("reed_hollow")
                useOnLoc("reed_hollow", "sacred_water", near = POOL, radius = 2, expectDialogue = true)
                expectCarrying("goldbowlbless_pure")
                // Part B2: behind the bookcase to the binding book.
                setLevel("thieving", 50)
                setLevel("mining", 52)
                setLevel("strength", 50)
                give("lockpick")
                give("rune_pickaxe")
                for (rune in listOf("soulrune", "mindrune", "earthrune")) give(rune)
                give("lawrune", 2)
                for (gem in GEMS.keys) give(gem)
                standAt(LegendsQuest.BEHIND_BOOKCASE, teleport = true)
                locOp(
                    "shaman_bookcase",
                    "Search",
                    near = BOOKCASE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("Yes please, I love crevices!"),
                )
                expectNear(LegendsQuest.TUNNEL, 3)
                pinRandom(1)
                locOp("lglockpickgatebottoml", "Search", near = LOCKPICK_GATE, radius = 2, expectDialogue = true)
                expectNear(PAST_LOCKPICK_GATE, 2)
                // The world's other random users (wandering npcs) took every pin during the walk to
                // boulder 3, then the seeded roll failed (runs 47977043979, 47979292574). Stand next
                // to each boulder first (its north side), then pin the swing's one roll to 1 (strict pins
                // reach only the step's own roll, so no deep pin is needed against tickers; the failure
                // line satisfied expectDialogue in run 47980549393). Each landing is checked
                // so a failed swing names its boulder. 99 Mining is the 95% cap (52 the requirement).
                setLevel("mining", 99)
                for ((boulder, at) in BOULDERS) {
                    standAt(at.translate(0, 2), teleport = true)
                    pinRandom(1)
                    // From the north tile: the runner's own approach could pick the south side, and a
                    // smash from there lands the player back north (runs 47980549393, 47982208595).
                    locOp(boulder, "Smash-to-bits", near = at, radius = 2, expectDialogue = true, from = at.translate(0, 2))
                    clearPins()
                    // Landed just south of the 2x2 boulder.
                    expectNear(at.translate(0, -1), 1)
                }
                expectNear(PAST_BOULDERS, 2)
                pinRandom(1)
                locOp(
                    "lgstrengthtrialgatel",
                    "Open",
                    near = STRENGTH_GATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("Yes, I'm very strong, I'll force them open."),
                )
                expectNear(PAST_STRENGTH_GATE, 2)
                // The marked wall's riddle spells SMELL.
                standAt(MARKED_WALL_SIDE, teleport = true)
                locOp(
                    "lgancientwalldoor",
                    "Search",
                    near = MARKED_WALL,
                    radius = 1,
                    expectDialogue = true,
                    options = listOf("Yes, I'll read it."),
                )
                for (rune in listOf("soulrune", "mindrune", "earthrune", "lawrune")) {
                    useOnLoc(rune, "lgancientwalldoor", near = MARKED_WALL, radius = 1, expectDialogue = true)
                }
                useOnLoc(
                    "lawrune",
                    "lgancientwalldoor",
                    near = MARKED_WALL,
                    radius = 1,
                    expectDialogue = true,
                    options = listOf("Yes, I'll go through!"),
                )
                expectNear(LegendsQuest.MARKED_WALL_INNER_LANDING, 0)
                // "Ordered in stature": each gem on its carved rock; the binding book appears.
                for ((gem, rock) in GEMS) {
                    useOnLoc(gem, "lg_gemplacerock", near = rock, radius = 1, expectDialogue = true)
                }
                pickUp("book_of_binding", near = LegendsQuest.GEM_ROOM_MIDDLE, radius = 4)
                expectCarrying("book_of_binding")
                expectState(LegendsQuest.PURE_WATER)
                // The pack is full later (focused 52164699798 step 189, the snake weed): the tools whose work is done go,
                // dropped as a player drops them. Counted from here, the most carried is 27 of 28 (D2, after the warriors).
                for (spent in SPENT_TOOLS) {
                    heldOp(spent, "Drop")
                    expectNotCarrying(spent)
                }
                // Part C: the pure water parts the flames; the binding book draws out Nezikchened.
                // He is fought for real, three times. The Wiki's kit ("Weapon, armour, food and several prayer
                // potions"): rune armour and a dragon longsword at 60 Attack, Strength and Defence, 70 Hitpoints, 43
                // Prayer; sharks and prayer potions, all brought before the first fight. Auto Retaliate off: the runner
                // waits for an idle player, who would otherwise box him first (runs 50479829329, 50480515229).
                for ((stat, level) in KIT_LEVELS) setLevel(stat, level)
                setVarp("option_nodef", 1)
                for (piece in KIT_WORN) {
                    give(piece)
                    wear(piece)
                    // Worn, not refused (focused 52162735310: "You need to complete Lost City to wield this.").
                    expectNotCarrying(piece)
                }
                roomFor(KIT_FOOD + KIT_POTIONS, "the fights' food and potions")
                give("shark", KIT_FOOD)
                give(PRAYER_DOSES.first(), KIT_POTIONS)
                standAt(OUTSIDE_FLAMES, teleport = true)
                // The wall is on the tile's south edge: its own tile is the outside reach tile (useOnLoc's
                // from= is where the use fires, not an approach start).
                useOnLoc("goldbowlbless_pure", "lqfirewall_straight", near = FLAME_WALL_NORTH, radius = 0, expectDialogue = true, from = FLAME_WALL_NORTH)
                expectNear(LegendsQuest.OCTAGRAM_INSIDE, 2)
                expectCarrying("goldbowlbless_empty")
                // Protect from Melee first (the quick guide's advice); his drain takes the prayer to a tenth.
                pray("protect_from_melee")
                useOnNpc("book_of_binding", "ungadulu_good")
                fightNezikchened(LegendsQuest.NEZIKCHENED_SPOT)
                expectState(LegendsQuest.FREED)
                // Part D1: Ungadulu's Yommi tree seeds.
                talk("ungadulu_good", options = listOf("I need to collect some Yommi tree seeds for Gujuo.", "Okay, thanks..."))
                expectCarrying("yommiseeds", 3)
                // Ungadulu's spell now lets you walk through the flames.
                locOp("lqfirewall_straight", "Touch", near = FLAME_WALL_NORTH, radius = 0, expectDialogue = true, from = INSIDE_FLAMES)
                expectNear(OUTSIDE_FLAMES, 2)
                // Fresh pure water germinates them; then the pool is found fouled.
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                useOnLoc("reed_hollow", "sacred_water", near = POOL, radius = 2, expectDialogue = true)
                useOnHeld("goldbowlbless_pure", "yommiseeds", expectDialogue = true)
                expectCarrying("yommiseeds_germ", 3)
                expectState(LegendsQuest.GERMINATED)
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                useOnLoc("reed_hollow", "sacred_water", near = POOL, radius = 2, expectDialogue = true)
                expectState(LegendsQuest.POOL_DRIED)
                // Gujuo: the source lies deep below; a bravery potion is needed.
                standAt(MAP_MIDDLE, teleport = true)
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options =
                        listOf(
                            "The water pool has dried up, but I need more water.",
                            "Where's the source of the pure water?",
                            "If I looked for the source, could you help me?",
                            "Okay, thanks for your help.",
                        ),
                )
                expectState(LegendsQuest.BRAVERY)
                // Part D2: the bravery potion, the third gate, the winch and the rocky path.
                // The potion first (three slots become one), then what the gate and the winch take.
                for (herb in listOf("vial_water", "ardrigal", "snake_weed")) give(herb)
                useOnHeld("vial_water", "ardrigal")
                useOnHeld("ardrigal_sol", "snake_weed", expectDialogue = true)
                heldOp("bravery_pot", "Drink", expectDialogue = true, options = listOf("Yes, I'll bravely drink the Bravery Potion."))
                // Drunk, it leaves its vial (LegendsQuest.drinkBravery); nothing later fills it, so it is dropped (the op fails
                // without one). No "none left" check: a prayer potion drunk dry leaves a vial of the same kind.
                heldOp("vial_empty", "Drop")
                for (item in listOf("rope", "stafforb")) give(item)
                give("waterrune", 30)
                give("cosmicrune", 3)
                setLevel("magic", 56)
                standAt(LegendsQuest.MAGIC_GATE_SOUTH, teleport = true)
                castOnLoc("magic_spellbook:charge_water_orb", "lgmagictrialgateclosed", near = MAGIC_GATE, radius = 1, expectDialogue = true)
                expectNear(LegendsQuest.MAGIC_GATE_NORTH, 3)
                useOnLoc("rope", "lg_winchdown_norope", near = WINCH, radius = 2, expectDialogue = true)
                pinRandom(1)
                locOp("lg_winchdown_rope", "Climb-down", near = WINCH, radius = 2, expectDialogue = true, options = listOf("I'm not scared. Let's go!"))
                expectNear(LegendsQuest.VIYELDI_LANDING, 3)
                // Part D3: three warriors' crystals, the furnace, the dragon's eye and the field.
                setLevel("crafting", 50)
                for ((warrior, piece) in WARRIORS) {
                    kill(warrior.first, at = warrior.second)
                    pickUp(piece, near = warrior.second, radius = 3)
                }
                for ((_, piece) in WARRIORS) {
                    useOnLoc(piece, "furnace_legendsquest", near = FURNACE, radius = 2, expectDialogue = true)
                }
                expectCarrying("heartcrystal")
                useOnLoc("heartcrystal", "dragons_eye_rock", near = DRAGONS_EYE, radius = 1, expectDialogue = true)
                expectCarrying("heartcrystal_glow")
                useOnLoc("heartcrystal_glow", "heart_recess_empty", near = RECESS, radius = 1, expectDialogue = true)
                locOp("legendsquest_force_barrier", "Walk-through", near = BARRIER, radius = 1)
                expectNear(PAST_BARRIER, 2)
                expectState(LegendsQuest.AT_SOURCE)
                // Part D4 (the Light Path): Echned's bargain, Ungadulu's Holy Force, Nezikchened.
                npcOp(
                    "boulder_legends",
                    "Push",
                    at = SOURCE_BOULDER,
                    options =
                        listOf(
                            "Er... me?",
                            "Not really, I just wondered if I could push that big rock.",
                            "Why are you tortured?",
                            "What can I do about that?",
                            "I'll do what I must to get the water.",
                            "Ok, I'll do it.",
                        ),
                )
                expectCarrying("deathdagger")
                expectState(LegendsQuest.BARGAINED)
                standAt(LegendsQuest.OCTAGRAM_INSIDE, teleport = true)
                useOnNpc("deathdagger", "ungadulu_good")
                expectCarrying("holyforce")
                standAt(SOURCE_STAND, teleport = true)
                eatIfBelow("shark", EAT_BELOW)
                pray("protect_from_melee")
                // The spell halves what is left of the prayer (the quest's page).
                heldOp("holyforce", "Cast Spell", expectDialogue = true)
                fightNezikchened(SOURCE_STAND)
                expectState(LegendsQuest.SOURCE_FREED)
                npcOp("boulder_legends", "Push", at = SOURCE_BOULDER)
                useOnLoc("goldbowlbless_empty", "lgwaterpool", near = SOURCE_BOULDER, radius = 3, expectDialogue = true)
                expectCarrying("goldbowlbless_pure")
                expectState(LegendsQuest.POOL_RESTORED)
                // Part E: the Yommi tree, the totem, Nezikchened's last stand, the guild.
                setLevel("herblore", 99)
                setLevel("woodcutting", 50)
                give("rune_axe")
                standAt(SOIL, teleport = true)
                pinRandom(1)
                useOnLoc("yommiseeds_germ", "fertilesoil", near = SOIL, radius = 2, expectDialogue = true)
                useOnLoc("goldbowlbless_pure", "yommitree_sapling", near = SOIL, radius = 2, expectDialogue = true)
                useOnLoc("rune_axe", "yommitree_adult", near = SOIL, radius = 2, expectDialogue = true)
                useOnLoc("rune_axe", "yommitree_felled", near = SOIL, radius = 2, expectDialogue = true)
                useOnLoc("rune_axe", "yommitree_trimmed", near = SOIL, radius = 2, expectDialogue = true)
                locOp("yommitree_totem", "Lift", near = SOIL, radius = 2, expectDialogue = true)
                expectCarrying("thtotempole")
                standAt(OLD_TOTEM_STAND, teleport = true)
                eatIfBelow("shark", EAT_BELOW)
                // Wiki: "turn on Protect from Melee before replacing the totem": his four hits while he speaks.
                pray("protect_from_melee")
                useOnLoc("thtotempole", "lg_ord_totem_pole", near = OLD_TOTEM, radius = 1, expectDialogue = true)
                fightNezikchened(OLD_TOTEM)
                expectState(LegendsQuest.DEMON_SLAIN)
                useOnLoc("thtotempole", "lg_ord_totem_pole", near = OLD_TOTEM, radius = 1, expectDialogue = true)
                expectCarrying("thtotempolegift")
                expectState(LegendsQuest.GILDED)
                // Radimus stands on the doorway tile; the door on its east edge may be shut by now, so
                // talk from inside the hut (run 47998277202: "I can't reach that!" from 2727,3368).
                standAt(HUT_INSIDE, teleport = true)
                talk("radimus_erkle_hut", at = RADIMUS, from = HUT_INSIDE)
                expectState(LegendsQuest.IN_GUILD)
                talk(
                    "radimus_erkle_guild",
                    at = RADIMUS_GUILD,
                    options =
                        listOf(
                            "Yes, I'll train now.",
                            "* Attack *",
                            "* Defence *",
                            "* Strength *",
                            "--- Go to Skill Menu 2 ----",
                            "* Hitpoints *",
                        ),
                )
                // The quest completes right after the last training pick (run 48006401622).
                expectState(LegendsQuest.COMPLETE)
            }
        )

    @Test
    fun GameTestState.`legends quest - the guard turns away an ineligible player`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, DoorScript::class) {
                setQuestPoints(50)
                // From outside: the runner otherwise approaches the gate from the guild side.
                standAt(OUTSIDE_GATE, teleport = true)
                locOp(
                    "legendsguildgatel",
                    "Open",
                    near = GATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("What is this place?", "Can I go on the quest?"),
                    from = OUTSIDE_GATE,
                )
                expectNear(OUTSIDE_GATE, 1)
                expectState(0)
            }
        )

    /**
     * Nezikchened fought to his death as the player is (the drain kept, nothing restored by the test): sharks below
     * [EAT_BELOW]% health, a prayer potion as soon as the prayer is under [DRINK_BELOW] (his drain, then Protect from
     * Melee's own drain), and the prayer back on if it went off.
     */
    private fun PlaythroughBuilder.fightNezikchened(at: CoordGrid) {
        fightToDeath(
            "nezikchened",
            KIT_STATS,
            at = at,
            maxTicks = FIGHT_TICKS,
            spawned = true,
            food = "shark",
            eatBelow = EAT_BELOW,
            asTheyAre = true,
            drink = PRAYER_DOSES,
            drinkBelow = DRINK_BELOW,
            keepPraying = "protect_from_melee",
        )
        server("after the fight: what the player has left") { player ->
            val held = player.inv.indices.mapNotNull { player.inv[it] }
            println("LEGENDS-KIT after the fight at $at: hp ${player.hitpoints}, ${held.size} slots: ${held.map { "${it.id} x${it.count}" }}")
        }
    }

    /** Fails, with what is carried, unless [slots] are free: a give into a full pack would lose its items. */
    private fun PlaythroughBuilder.roomFor(slots: Int, why: String) {
        server("room for $why") { player ->
            val free = player.inv.indices.count { player.inv[it] == null }
            check(free >= slots) { "$why: $free free slots, $slots needed; carried ${player.inv.indices.mapNotNull { player.inv[it]?.id }}" }
        }
    }

    private companion object {
        /** Part B's tools, not used again: the bowl's hammer, the gate's lockpick, the boulders' pickaxe, the map's charcoal. */
        val SPENT_TOOLS = listOf("hammer", "lockpick", "rune_pickaxe", "charcoal")
        val REQUIREMENT_CHAIN =
            listOf(
                SHIELD_OF_ARRAV, LOST_CITY, MERLINS_CRYSTAL, DRAGON_SLAYER, HEROES_QUEST, FAMILY_CREST, DRUIDIC_RITUAL,
                JUNGLE_POTION, SHILO_VILLAGE, BIOHAZARD, UNDERGROUND_PASS, WATERFALL_QUEST,
            )
        /** The fights' levels (manager 12-27): set once, before the first, and only checked by each fight. */
        val KIT_STATS = CombatStats(attack = 60, strength = 60, defence = 60, hitpoints = 70, ranged = 1, magic = 56, prayer = 43)
        val KIT_LEVELS =
            listOf("attack" to 60, "strength" to 60, "defence" to 60, "hitpoints" to 70, "ranged" to 1, "magic" to 56, "prayer" to 43)
        val KIT_WORN = listOf("rune_full_helm", "rune_platebody", "rune_platelegs", "rune_kiteshield", "dragon_longsword")
        const val KIT_FOOD = 10
        const val KIT_POTIONS = 4
        /** Prayer potion doses, full first. */
        val PRAYER_DOSES = listOf("4doseprayerrestore", "3doseprayerrestore", "2doseprayerrestore", "1doseprayerrestore")
        /** Hitpoints % below which a shark is eaten: two of his 18s still leave the player standing. */
        const val EAT_BELOW = 60
        /** Prayer points below which a potion is drunk (a dose gives 17 at 43 Prayer: none wasted). */
        const val DRINK_BELOW = 10
        const val FIGHT_TICKS = 1000
        val GATE = CoordGrid(2728, 3349, 0)
        val HUT_DOOR = CoordGrid(2726, 3368, 0)
        val HUT_EAST = CoordGrid(2727, 3368, 0)
        val HUT_INSIDE = CoordGrid(2725, 3368, 0)
        val INSIDE_GATE = CoordGrid(2728, 3350, 0)
        val OUTSIDE_GATE = CoordGrid(2728, 3348, 0)
        val RADIMUS = CoordGrid(2726, 3368, 0)
        val CUPBOARD = CoordGrid(2724, 3370, 0)
        val FORESTER = CoordGrid(2850, 2940, 0)
        val MOSSY_ROCK = CoordGrid(2781, 2936, 0)
        val FIRE_WALL = CoordGrid(2788, 9325, 0)
        val CAVE_EXIT = CoordGrid(2773, 9342, 0)
        val ANVIL = CoordGrid(3188, 3424, 0)
        val REEDS = CoordGrid(2836, 2916, 0)
        val POOL = CoordGrid(2837, 2915, 0)
        val BOOKCASE = CoordGrid(2795, 9339, 0)
        val LOCKPICK_GATE = CoordGrid(2810, 9332, 0)
        val PAST_LOCKPICK_GATE = CoordGrid(2810, 9331, 0)
        val BOULDERS =
            listOf(
                "mine_test_boulder1" to CoordGrid(2809, 9327, 0),
                "mine_test_boulder2" to CoordGrid(2809, 9323, 0),
                "mine_test_boulder3" to CoordGrid(2809, 9319, 0),
            )
        val PAST_BOULDERS = CoordGrid(2810, 9318, 0)
        val STRENGTH_GATE = CoordGrid(2810, 9314, 0)
        val PAST_STRENGTH_GATE = CoordGrid(2810, 9313, 0)
        val MARKED_WALL = CoordGrid(2779, 9305, 0)
        /** North of the flaming octagram (QH useBowlOnFireWall 2790,9333). */
        val FLAME_WALL_NORTH = CoordGrid(2790, 9333, 0)
        val MAGIC_GATE = CoordGrid(2762, 9313, 0)
        val WINCH = CoordGrid(2759, 9329, 0)
        /** One spawn of each (Wiki LocLines) and the crystal each leaves. */
        val WARRIORS =
            listOf(
                ("san_tojalon" to CoordGrid(2393, 4713, 0)) to "heartcrystal_sectiona",
                ("irvig_senay" to CoordGrid(2405, 4712, 0)) to "heartcrystal_sectionb",
                ("ranalph_devere" to CoordGrid(2408, 4698, 0)) to "heartcrystal_sectionc",
            )
        val FURNACE = CoordGrid(2426, 4726, 0)
        val DRAGONS_EYE = CoordGrid(2410, 4715, 0)
        val RECESS = CoordGrid(2422, 4691, 0)
        val BARRIER = CoordGrid(2420, 4690, 0)
        val PAST_BARRIER = CoordGrid(2420, 4689, 0)
        /** QH pushBoulder 2393,4679 (the Wiki's south boulder 2392,4678). */
        val SOURCE_BOULDER = CoordGrid(2392, 4678, 0)
        val SOURCE_STAND = CoordGrid(2391, 4681, 0)
        /** QH plantSeed's fertile soil (map loc 2778,2916, 3x3). */
        val SOIL = CoordGrid(2779, 2917, 0)
        /** QH useTotemOnTotem 2852,2917 (the old totem just east of the pool). */
        val OLD_TOTEM = CoordGrid(2852, 2917, 0)
        val OLD_TOTEM_STAND = CoordGrid(2853, 2916, 0)
        val RADIMUS_GUILD = CoordGrid(2729, 3382, 0)
        val OUTSIDE_FLAMES = CoordGrid(2790, 9334, 0)
        /** Inside the octagram, just south of the north flame wall (side-dependent ops need from=). */
        val INSIDE_FLAMES = CoordGrid(2790, 9332, 0)
        /** QH caveRoom4P2, the riddle's side of the marked wall. */
        val MARKED_WALL_SIDE = CoordGrid(2780, 9306, 0)
        /** Quest Helper's carved-rock tiles per gem. */
        val GEMS =
            linkedMapOf(
                "opal" to CoordGrid(2764, 9309, 0),
                "jade" to CoordGrid(2771, 9303, 0),
                "red_topaz" to CoordGrid(2772, 9295, 0),
                "sapphire" to CoordGrid(2781, 9291, 0),
                "emerald" to CoordGrid(2757, 9297, 0),
                "ruby" to CoordGrid(2767, 9289, 0),
                "diamond" to CoordGrid(2774, 9287, 0),
            )

        /** Quest Helper's sketch points (LegendsQuest sketchWest/Middle/East). */
        val MAP_WEST = CoordGrid(2791, 2917, 0)
        val MAP_MIDDLE = CoordGrid(2852, 2915, 0)
        val MAP_EAST = CoordGrid(2910, 2916, 0)
    }
}
