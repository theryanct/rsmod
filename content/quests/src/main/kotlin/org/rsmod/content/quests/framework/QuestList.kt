package org.rsmod.content.quests.framework

import org.rsmod.api.type.refs.dbrow.DbRowReferences
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus.Companion.ASCENT_OF_ARCEUUS
import org.rsmod.content.quests.barbariantraining.BarbarianTraining.Companion.BARBARIAN_TRAINING
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.bearyoursoul.BearYourSoul.Companion.BEAR_YOUR_SOUL
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.BELOW_ICE_MOUNTAIN
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.BETWEEN_A_ROCK
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.birdsandwasps.BirdsAndWasps.Companion.BIRDS_AND_WASPS
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.cabinfever.CabinFever.Companion.CABIN_FEVER
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.clocktower.ClockTower.Companion.CLOCK_TOWER
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.content.quests.contact.Contact.Companion.CONTACT
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.corsaircurse.CorsairCurse.Companion.CORSAIR_CURSE
import org.rsmod.content.quests.crabquest.CrabQuest.Companion.CRAB_QUEST
import org.rsmod.content.quests.daddyshome.DaddysHome.Companion.DADDYS_HOME
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair.Companion.DEPTHS_OF_DESPAIR
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.ethicallyacquiredantiquities.EthicallyAcquiredAntiquities.Companion.ETHICALLY_ACQUIRED_ANTIQUITIES
import org.rsmod.content.quests.eaglespeak.EaglesPeak.Companion.EAGLES_PEAK
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI.Companion.ELEMENTAL_WORKSHOP_I
import org.rsmod.content.quests.elementalworkshop2.ElementalWorkshopII.Companion.ELEMENTAL_WORKSHOP_II
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.ENAKHRAS_LAMENT
import org.rsmod.content.quests.enchantedkey.EnchantedKey.Companion.ENCHANTED_KEY
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney.Companion.ENLIGHTENED_JOURNEY
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.fairytale2.FairytaleII.Companion.FAIRYTALE_II
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.familypest.FamilyPest.Companion.FAMILY_PEST
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain.Companion.CREATURE_OF_FENKENSTRAIN
import org.rsmod.content.quests.fightarena.FightArena.Companion.FIGHT_ARENA
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.forgettabletale.ForgettableTale.Companion.FORGETTABLE_TALE
import org.rsmod.content.quests.forsakentower.ForsakenTower.Companion.THE_FORSAKEN_TOWER
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.gardenofdeath.GardenOfDeath.Companion.GARDEN_OF_DEATH
import org.rsmod.content.quests.gardenoftranquillity.GARDEN_OF_TRANQUILLITY
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.gettingahead.GettingAhead.Companion.GETTING_AHEAD
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.giantdwarf.GIANT_DWARF
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.golem.TheGolem.Companion.THE_GOLEM
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.handinthesand.HandInTheSand.Companion.HAND_IN_THE_SAND
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants.Companion.HIS_FAITHFUL_SERVANTS
import org.rsmod.content.quests.holygrail.HolyGrail.Companion.HOLY_GRAIL
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.idesofmilk.IdesOfMilk.Companion.IDES_OF_MILK
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.insearchofknowledge.InSearchOfKnowledge.Companion.IN_SEARCH_OF_KNOWLEDGE
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.learningtheropes.LearningTheRopes.Companion.LEARNING_THE_ROPES
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.misthalinmystery.MisthalinMystery.Companion.MISTHALIN_MYSTERY
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.monksfriend.MonksFriend.Companion.MONKS_FRIEND
import org.rsmod.content.quests.mountaindaughter.MountainDaughter.Companion.MOUNTAIN_DAUGHTER
import org.rsmod.content.quests.mudfoot.MudfootsBigAdventure.Companion.MUDFOOT
import org.rsmod.content.quests.murdermystery.MurderMystery.Companion.MURDER_MYSTERY
import org.rsmod.content.quests.myarmsbigadventure.MyArmsBigAdventure.Companion.MY_ARMS_BIG_ADVENTURE
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.observatory.ObservatoryQuest.Companion.OBSERVATORY_QUEST
import org.rsmod.content.quests.olafsquest.OlafsQuest.Companion.OLAFS_QUEST
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.pandemonium.Pandemonium.Companion.PANDEMONIUM
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.content.quests.piratestreasure.PiratesTreasure.Companion.PIRATES_TREASURE
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.content.quests.porcine.PorcineOfInterest.Companion.PORCINE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.content.quests.queenofthieves.QueenOfThieves.Companion.QUEEN_OF_THIEVES
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI.Companion.RAG_AND_BONE_MAN_I
import org.rsmod.content.quests.ragandboneman.RagAndBoneManII.Companion.RAG_AND_BONE_MAN_II
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET
import org.rsmod.content.quests.rovingelves.RovingElves.Companion.ROVING_ELVES
import org.rsmod.content.quests.ruffsituation.RuffSituation.Companion.A_RUFF_SITUATION
import org.rsmod.content.quests.rumdeal.RumDeal.Companion.RUM_DEAL
import org.rsmod.content.quests.ribbitingtale.RibbitingTale.Companion.RIBBITING_TALE
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher.Companion.SCORPION_CATCHER
import org.rsmod.content.quests.seaslug.SeaSlug.Companion.SEA_SLUG
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SHADES_OF_MORTTON
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm.Companion.SHADOW_OF_THE_STORM
import org.rsmod.content.quests.sheepherder.SheepHerder.Companion.SHEEP_HERDER
import org.rsmod.content.quests.sheepshearer.SheepShearer.Companion.SHEEP_SHEARER
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.skippy.SkippyAndTheMogres.Companion.SKIPPY_AND_THE_MOGRES
import org.rsmod.content.quests.sleepinggiants.SleepingGiants.Companion.SLEEPING_GIANTS
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.content.quests.soulsbane.SoulsBane.Companion.SOULS_BANE
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid.Companion.SPIRITS_OF_THE_ELID
import org.rsmod.content.quests.swansong.SwanSong.Companion.SWAN_SONG
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio.Companion.TAI_BWO_WANNAI_TRIO
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.content.quests.tarnslair.TarnsLair.Companion.TARNS_LAIR
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix.Companion.TEARS_OF_GUTHIX
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye.Companion.TEMPLE_OF_THE_EYE
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania.Companion.THRONE_OF_MISCELLANIA
import org.rsmod.content.quests.touristtrap.TouristTrap.Companion.TOURIST_TRAP
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.quests.tribaltotem.TribalTotem.Companion.TRIBAL_TOTEM
import org.rsmod.content.quests.trollromance.TrollRomance.Companion.TROLL_ROMANCE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.valetotems.ValeTotemsMiniquest.Companion.VALE_TOTEMS
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer.Companion.VAMPYRE_SLAYER
import org.rsmod.content.quests.wanted.Wanted.Companion.WANTED
import org.rsmod.content.quests.watchtower.Watchtower.Companion.WATCHTOWER
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.content.quests.witchspotion.WitchsPotion.Companion.WITCHS_POTION
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE

/**
 * Every quest this server implements. **Add a quest here when it's built**: quest points and
 * QuestTalk ordering use this list.
 */
public object BuiltQuests {
    public val all: List<QuestDef> =
        listOf(
            A_RUFF_SITUATION,
            ANIMAL_MAGNETISM,
            ASCENT_OF_ARCEUUS,
            BARBARIAN_TRAINING,
            BARCRAWL,
            BEAR_YOUR_SOUL,
            BELOW_ICE_MOUNTAIN,
            BETWEEN_A_ROCK,
            BIOHAZARD,
            BIG_CHOMPY,
            BIRDS_AND_WASPS,
            BLACK_KNIGHTS_FORTRESS,
            CABIN_FEVER,
            CHILDREN_OF_THE_SUN,
            CLIENT_OF_KOUREND,
            CLOCK_TOWER,
            COLD_WAR,
            CONTACT,
            COOKS_ASSISTANT,
            CORSAIR_CURSE,
            CREATURE_OF_FENKENSTRAIN,
            CRAB_QUEST,
            DADDYS_HOME,
            DEATH_PLATEAU,
            DEMON_SLAYER,
            DEPTHS_OF_DESPAIR,
            DESERT_TREASURE,
            DIG_SITE,
            DORICS_QUEST,
            DRAGON_SLAYER,
            DREAM_MENTOR,
            DRUIDIC_RITUAL,
            DWARF_CANNON,
            EADGARS_RUSE,
            EAGLES_PEAK,
            ELEMENTAL_WORKSHOP_I,
            ELEMENTAL_WORKSHOP_II,
            ENLIGHTENED_JOURNEY,
            ENAKHRAS_LAMENT,
            ENCHANTED_KEY,
            ENTER_THE_ABYSS,
            ERNEST,
            ETHICALLY_ACQUIRED_ANTIQUITIES,
            EYES_OF_GLOUPHRIE,
            FAIRYTALE_I,
            FAIRYTALE_II,
            FAMILY_CREST,
            FAMILY_PEST,
            FIGHT_ARENA,
            LUNAR_DIPLOMACY,
            THE_GOLEM,
            FISHING_CONTEST,
            FORGETTABLE_TALE,
            THE_FORSAKEN_TOWER,
            FREMENNIK_ISLES,
            FREMENNIK_TRIALS,
            GARDEN_OF_DEATH,
            GARDEN_OF_TRANQUILLITY,
            GERTRUDES_CAT,
            GETTING_AHEAD,
            GHOSTS_AHOY,
            GIANT_DWARF,
            GOBLIN_DIPLOMACY,
            GRAND_TREE,
            GRIM_TALES,
            HAND_IN_THE_SAND,
            HAUNTED_MINE,
            HAZEEL_CULT,
            HEROES_QUEST,
            HIS_FAITHFUL_SERVANTS,
            HOLY_GRAIL,
            HORROR_FROM_THE_DEEP,
            ICTHLARINS_LITTLE_HELPER,
            IDES_OF_MILK,
            IMP_CATCHER,
            IN_AID_OF_THE_MYREQUE,
            IN_SEARCH_OF_KNOWLEDGE,
            IN_SEARCH_OF_THE_MYREQUE,
            JUNGLE_POTION,
            KNIGHTS_SWORD,
            TARNS_LAIR,
            LEARNING_THE_ROPES,
            LEGENDS_QUEST,
            LOST_CITY,
            MAGE_ARENA_I,
            MERLINS_CRYSTAL,
            LOST_TRIBE,
            DTTD,
            MAKING_HISTORY,
            MISTHALIN_MYSTERY,
            MONKEY_MADNESS_I,
            MONKS_FRIEND,
            MOUNTAIN_DAUGHTER,
            MUDFOOT,
            MURDER_MYSTERY,
            MY_ARMS_BIG_ADVENTURE,
            NATURE_SPIRIT,
            OBSERVATORY_QUEST,
            OLAFS_QUEST,
            ONE_SMALL_FAVOUR,
            PANDEMONIUM,
            PIRATES_TREASURE,
            PLAGUE_CITY,
            PORCINE,
            PRIEST_IN_PERIL,
            PRINCE_ALI_RESCUE,
            QUEEN_OF_THIEVES,
            RAG_AND_BONE_MAN_I,
            RAG_AND_BONE_MAN_II,
            RATCATCHERS,
            RFD_INTRO,
            RFD_DWARF,
            RFD_GOBLINS,
            RFD_PIRATE,
            RFD_GUIDE,
            RFD_AWOWOGEI,
            RFD_DAVE,
            RFD_OGRE,
            RFD_AMIK,
            RFD_FINALE,
            RECRUITMENT_DRIVE,
            RESTLESS_GHOST,
            RIBBITING_TALE,
            ROMEO_AND_JULIET,
            RUM_DEAL,
            RUNE_MYSTERIES,
            SCORPION_CATCHER,
            SEA_SLUG,
            SHADES_OF_MORTTON,
            SHADOW_OF_THE_STORM,
            SHEEP_HERDER,
            SHEEP_SHEARER,
            SHIELD_OF_ARRAV,
            SHILO_VILLAGE,
            SKIPPY_AND_THE_MOGRES,
            SOULS_BANE,
            SLEEPING_GIANTS,
            TAI_BWO_WANNAI_TRIO,
            SLUG_MENACE,
            SPIRITS_OF_THE_ELID,
            SWAN_SONG,
            TALE_OF_THE_RIGHTEOUS,
            TOTC,
            TEARS_OF_GUTHIX,
            TEMPLE_OF_IKOV,
            TEMPLE_OF_THE_EYE,
            THE_FEUD,
            THRONE_OF_MISCELLANIA,
            TOURIST_TRAP,
            TOWER_OF_LIFE,
            TREE_GNOME_VILLAGE,
            TRIBAL_TOTEM,
            TROLL_ROMANCE,
            TROLL_STRONGHOLD,
            TWILIGHTS_PROMISE,
            PERILOUS_MOONS,
            UNDERGROUND_PASS,
            REGICIDE,
            ROVING_ELVES,
            BONE_VOYAGE,
            DRAGON_SLAYER_II,
            VALE_TOTEMS,
            VAMPYRE_SLAYER,
            WANTED,
            WATCHTOWER,
            WATERFALL_QUEST,
            WHAT_LIES_BELOW,
            WITCHS_HOUSE,
            WITCHS_POTION,
            WRITINGS_ON_THE_WALL,
            X_MARKS_THE_SPOT,
            ZOGRE,
        )

    public val rows: Set<String> = all.mapTo(HashSet()) { it.listRow }
}

/*
 * The quest tab used to hide unbuilt quests (release_type 0 on their dbrows); Ryan asked for the
 * full real list instead (2026-11-28), so no quest rows are edited any more.
 */

internal object QuestListRows : DbRowReferences() {
    /** Every quest row in the cache (resources quest_rows.txt, from .data/symbols/dbrow.sym). */
    val byName =
        checkNotNull(QuestListRows::class.java.getResourceAsStream("quest_rows.txt")) {
                "quest_rows.txt missing"
            }
            .bufferedReader()
            .useLines { lines ->
                lines
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
            }
            .associateWith { find(it) }
}
