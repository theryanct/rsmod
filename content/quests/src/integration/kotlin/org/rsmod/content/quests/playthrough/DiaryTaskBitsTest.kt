package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier

/**
 * Task <-> real OSRS varp bit, pinned per task by Quest Helper's requirement name (its
 * achievementdiaries helpers) and a keyword of the Wiki task line. Checks meaning, not just the
 * bit set (Biohazard lesson, 2026-11-29: values matched QH's list but meant different steps).
 */
class DiaryTaskBitsTest {
    private data class Row(val task: DiaryTask, val qhName: String, val bit: Int, val keyword: String)

    private val rows =
        listOf(
            // QH ArdougneEasy (ARDOUNGE_ACHIEVEMENT_DIARY).
            Row(DiaryTask.ArdyCromperty, "notEssMine", 0, "Cromperty"),
            Row(DiaryTask.ArdyCake, "notStealCake", 1, "cake"),
            Row(DiaryTask.ArdySilk, "notSellSilk", 2, "silk"),
            Row(DiaryTask.ArdyAltar, "notEastArdyAltar", 4, "altar"),
            Row(DiaryTask.ArdyTrawler, "notFishingTrawler", 5, "Trawler"),
            Row(DiaryTask.ArdyTrainingCamp, "notEnterCombatCamp", 6, "Combat Training Camp"),
            Row(DiaryTask.ArdyTindel, "notIdentifySword", 7, "rusted sword"),
            Row(DiaryTask.ArdyLever, "notWildyLever", 9, "lever"),
            Row(DiaryTask.ArdyAleck, "notAlecksEmporium", 11, "Aleck"),
            Row(DiaryTask.ArdyProbita, "notProbitaPet", 12, "Probita"),
            // QH ArdougneMedium (ARDOUNGE_ACHIEVEMENT_DIARY; bit 22 unused).
            Row(DiaryTask.ArdyUnicornPen, "notUniPen", 13, "Unicorn pen"),
            Row(DiaryTask.ArdyYanilleWall, "notGrapYan", 14, "Yanille"),
            Row(DiaryTask.ArdyStrawberries, "notArdyStraw", 15, "strawberries"),
            Row(DiaryTask.ArdyTeleport, "notTPArdy", 16, "Ardougne Teleport"),
            Row(DiaryTask.ArdyBalloonCastleWars, "notBalloonCW", 17, "Castlewars"),
            Row(DiaryTask.ArdyBertSand, "notClaimSand", 18, "Bert"),
            Row(DiaryTask.ArdyFishingPlatform, "notFishOnPlatform", 19, "Fishing Platform"),
            Row(DiaryTask.ArdyMasterFarmer, "notPickMasterFarmer", 20, "master farmer"),
            Row(DiaryTask.ArdyCaveNightshade, "notCaveNightshade", 21, "Nightshade"),
            Row(DiaryTask.ArdySwordchick, "notKillSwordchick", 23, "swordchick"),
            Row(DiaryTask.ArdyIbanStaff, "notIbanUpgrade", 24, "Iban"),
            Row(DiaryTask.ArdyNecromancerIsland, "notNecroTower", 25, "Necromancer"),
            // QH ArdougneHard (bits 26-31, then ARDOUNGE_ACHIEVEMENT_DIARY2 0-5 = 32-37).
            Row(DiaryTask.ArdyTotemRecharge, "notRecharge", 26, "Totem"),
            Row(DiaryTask.ArdyMagicGuild, "notMagicGuild", 27, "Magic Guild"),
            Row(DiaryTask.ArdyCastleChest, "notStealChest", 28, "chest"),
            Row(DiaryTask.ArdyMonkeyCage, "notMonkeyCage", 29, "monkey cage"),
            Row(DiaryTask.ArdyWatchtowerTeleport, "notTPWatchtower", 30, "Watchtower"),
            Row(DiaryTask.ArdyRedSalamander, "notRedSally", 31, "Red Salamander"),
            Row(DiaryTask.ArdyPalmTree, "notPalmTree", 32, "Palm tree"),
            Row(DiaryTask.ArdyPoisonIvy, "notPoisonIvy", 33, "Poison Ivy"),
            Row(DiaryTask.ArdyMithrilPlatebody, "notMithPlate", 34, "Mithril platebody"),
            Row(DiaryTask.ArdyYanillePoh, "notYanPOH", 35, "Yanille"),
            Row(DiaryTask.ArdyDragonSqShield, "notDragSquare", 36, "Dragon sq shield"),
            Row(DiaryTask.ArdyDeathRunes, "notDeathRune", 37, "Death rune"),
            // QH ArdougneElite (ARDOUNGE_ACHIEVEMENT_DIARY2 6-13 = 38-45).
            Row(DiaryTask.ArdyTrawlerManta, "notTrawlerRay", 38, "Manta ray"),
            Row(DiaryTask.ArdyYanilleLock, "notYanAgi", 39, "Yanille Agility Dungeon"),
            Row(DiaryTask.ArdyRuneCrossbow, "notRuneCrossbow", 40, "rune crossbow"),
            Row(DiaryTask.ArdyPickpocketHero, "notPickHero", 41, "Hero"),
            Row(DiaryTask.ArdySalveImbue, "notImbueSalve", 42, "Salve amulet"),
            Row(DiaryTask.ArdyTorstol, "notPickTorstol", 43, "Torstol"),
            Row(DiaryTask.ArdyRooftop, "notArdyRooftops", 44, "rooftop"),
            Row(DiaryTask.ArdyIceBarrage, "notIceBarrage", 45, "Ice Barrage"),
            // QH LumbridgeEasy (LUMB_DRAY_ACHIEVEMENT_DIARY).
            Row(DiaryTask.LumbDraynorAgility, "notDrayAgi", 1, "Draynor Village agility"),
            Row(DiaryTask.LumbCaveBug, "notKillCaveBug", 2, "Cave bug"),
            Row(DiaryTask.LumbSedridor, "notSedridor", 3, "Sedridor"),
            Row(DiaryTask.LumbWaterRunes, "notWaterRune", 4, "water runes"),
            Row(DiaryTask.LumbHans, "notHans", 5, "Hans"),
            Row(DiaryTask.LumbPickpocket, "notPickpocket", 6, "Pickpocket"),
            Row(DiaryTask.LumbOak, "notOak", 7, "oak logs"),
            Row(DiaryTask.LumbZombie, "notKillZombie", 8, "Zombie"),
            Row(DiaryTask.LumbAnchovies, "notFishAnchovies", 9, "Anchovies"),
            Row(DiaryTask.LumbBread, "notBread", 10, "Bread"),
            Row(DiaryTask.LumbIron, "notIron", 11, "Iron ore"),
            Row(DiaryTask.LumbHam, "notEnterHAM", 12, "H.A.M."),
            // QH LumbridgeMedium (LUMB_DRAY_ACHIEVEMENT_DIARY).
            Row(DiaryTask.LumbAlKharidRooftop, "notAlKharidRooftop", 13, "Al Kharid agility"),
            Row(DiaryTask.LumbGrappleLum, "notGrappleLum", 14, "River Lum"),
            Row(DiaryTask.LumbAvaDevice, "notUpgradeDevice", 15, "Ava"),
            Row(DiaryTask.LumbWizardsFairyRing, "notWizardFairy", 16, "Fairy ring"),
            Row(DiaryTask.LumbTeleport, "notTPlumb", 17, "Teleport to Lumbridge"),
            Row(DiaryTask.LumbSalmon, "notCatchSalmon", 18, "Salmon"),
            Row(DiaryTask.LumbCoif, "notCraftCoif", 19, "coif"),
            Row(DiaryTask.LumbDraynorWillow, "notChopWillow", 20, "willow"),
            Row(DiaryTask.LumbPickpocketMartin, "notPickGardener", 21, "Martin"),
            Row(DiaryTask.LumbChaeldar, "notChaeldarTask", 22, "Chaeldar"),
            Row(DiaryTask.LumbPuroImpling, "notPuroImp", 23, "Puro-Puro"),
            Row(DiaryTask.LumbLavaRunes, "notCraftLava", 24, "Lava runes"),
            // QH LumbridgeHard (bits 25-31, then LUMB_DRAY_ACHIEVEMENT_DIARY2 0-3 = 32-35).
            Row(DiaryTask.LumbBonesToPeaches, "notBonesToPeachesPalace", 25, "Bones to Peaches"),
            Row(DiaryTask.LumbJuttingWall, "notJuttingWall", 26, "jutting wall"),
            Row(DiaryTask.LumbCosmicRunes, "notCosmics", 27, "Cosmic"),
            Row(DiaryTask.LumbWakaEdgeville, "notWakaToEdge", 28, "Waka"),
            Row(DiaryTask.LumbTearsOfGuthix, "notHundredTears", 29, "Tears of Guthix"),
            Row(DiaryTask.LumbKeldagrimTrain, "notTrainToKeld", 30, "Keldagrim"),
            Row(DiaryTask.LumbBarrowsGloves, "notBarrowsGloves", 31, "Barrows gloves"),
            Row(DiaryTask.LumbBelladonna, "notBelladonna", 32, "Belladonna"),
            Row(DiaryTask.LumbMiningHelmet, "notLightMiningHelm", 33, "mining helmet"),
            Row(DiaryTask.LumbSmiteAltar, "notSmiteAltar", 34, "Smite"),
            Row(DiaryTask.LumbAmuletOfPower, "notPowerAmmy", 35, "Amulet of Power"),
            // QH LumbridgeElite (LUMB_DRAY_ACHIEVEMENT_DIARY2 4-9 = 36-41).
            Row(DiaryTask.LumbRichChest, "notRichChest", 36, "rich chest"),
            Row(DiaryTask.LumbGrapplePylon, "notGrapplePylon", 37, "pylon"),
            Row(DiaryTask.LumbMagicLogsMta, "notChopMagic", 38, "magic logs"),
            Row(DiaryTask.LumbAdamantPlatebody, "notAddyPlatebody", 39, "Adamant platebody"),
            Row(DiaryTask.LumbWaterRunes140, "notWaterRunes", 40, "Water runes"),
            Row(DiaryTask.LumbQuestCapeEmote, "notQCEmote", 41, "Quest cape emote"),
            // QH VarrockEasy (VARROCK_ACHIEVEMENT_DIARY).
            Row(DiaryTask.VarrockThessalia, "notThessalia", 1, "Thessalia"),
            Row(DiaryTask.VarrockAubury, "notAubury", 2, "Aubury"),
            Row(DiaryTask.VarrockIron, "notIron", 3, "Iron"),
            Row(DiaryTask.VarrockPlank, "notPlank", 4, "plank"),
            Row(DiaryTask.VarrockStronghold, "notStrongholdSecond", 5, "Stronghold"),
            Row(DiaryTask.VarrockFence, "notFence", 6, "fence"),
            Row(DiaryTask.VarrockDyingTree, "notDyingTree", 7, "dying tree"),
            Row(DiaryTask.VarrockNewspaper, "notNews", 8, "newspaper"),
            Row(DiaryTask.VarrockDogBone, "notDogBone", 9, "bone"),
            Row(DiaryTask.VarrockBowl, "notBowl", 10, "bowl"),
            Row(DiaryTask.VarrockKudos, "notKudos", 11, "Kudos"),
            Row(DiaryTask.VarrockEarthRunes, "notEarthRune", 12, "Earth runes"),
            Row(DiaryTask.VarrockTrout, "notTrout", 13, "trout"),
            Row(DiaryTask.VarrockTeaStall, "notTeaStall", 14, "Tea stall"),
            // QH VarrockMedium (VARROCK_ACHIEVEMENT_DIARY; bit 17 unused).
            Row(DiaryTask.VarrockApothecary, "notApothStr", 15, "Apothecary"),
            Row(DiaryTask.VarrockChampionsGuild, "notChamps", 16, "Champions' Guild"),
            Row(DiaryTask.VarrockKittenColour, "notCatColour", 18, "kitten"),
            Row(DiaryTask.VarrockSpiritTree, "notGESpirit", 19, "spirit tree"),
            Row(DiaryTask.VarrockStrongholdEmotes, "notStrongholdEmote", 20, "emotes"),
            Row(DiaryTask.VarrockTolna, "notTolna", 21, "Tolna"),
            Row(DiaryTask.VarrockDigsitePendant, "notTPDigsite", 22, "Digsite pendant"),
            Row(DiaryTask.VarrockTeleportSpell, "notTPVarrock", 23, "teleport to Varrock"),
            Row(DiaryTask.VarrockVannaka, "notVannaka", 24, "Vannaka"),
            Row(DiaryTask.VarrockMahoganyPlanks, "notMaho20", 25, "Mahogany"),
            Row(DiaryTask.VarrockWhiteTreeFruit, "notWhiteFruit", 26, "White tree fruit"),
            Row(DiaryTask.VarrockBalloon, "notBalloon", 27, "balloon"),
            Row(DiaryTask.VarrockAgility, "notVarrAgi", 28, "Agility course"),
            // QH VarrockHard (bits 29-31, then VARROCK_ACHIEVEMENT_DIARY2 0-6 = 32-38).
            Row(DiaryTask.VarrockSpottierCape, "notSpottyCape", 29, "spottier cape"),
            Row(DiaryTask.VarrockOrlandoKudos, "not153Kudos", 30, "153 Kudos"),
            Row(DiaryTask.VarrockWakaEdgeville, "notWakkaEdge", 31, "Waka"),
            Row(DiaryTask.VarrockPaddewwa, "notPaddewwaTP", 32, "Paddewwa"),
            Row(DiaryTask.VarrockSkullSceptre, "notSkullSceptre", 33, "Skull sceptre"),
            Row(DiaryTask.VarrockChurchYew, "notYewChurch", 34, "church"),
            Row(DiaryTask.VarrockFancyStone, "notFancyStone", 35, "Fancy Stone"),
            Row(DiaryTask.VarrockYewRoots, "notYewRoots", 36, "yew roots"),
            Row(DiaryTask.VarrockSmiteAltar, "notSmiteAltar", 37, "Smite"),
            Row(DiaryTask.VarrockObstaclePipe, "notPipe", 38, "obstacle pipe"),
            // QH VarrockElite (VARROCK_ACHIEVEMENT_DIARY2 7-11 = 39-43).
            Row(DiaryTask.VarrockSuperCombat, "notSuperCombat", 39, "super combat"),
            Row(DiaryTask.VarrockPlankMake, "notPlankMake", 40, "mahogany planks"),
            Row(DiaryTask.VarrockSummerPie, "notSummerPie", 41, "summer pie"),
            Row(DiaryTask.VarrockRuneDarts, "notRuneDart", 42, "rune darts"),
            Row(DiaryTask.VarrockEarthRunes100, "not100Earth", 43, "earth runes"),
            // QH FaladorEasy (FALADOR_ACHIEVEMENT_DIARY).
            Row(DiaryTask.FaladorCrest, "notFamilyCrest", 0, "family crest"),
            Row(DiaryTask.FaladorWall, "notClimbedWall", 1, "wall"),
            Row(DiaryTask.FaladorSarah, "notSarahFarmingShop", 2, "Sarah"),
            Row(DiaryTask.FaladorHaircut, "notGotHaircut", 3, "Hairdresser"),
            Row(DiaryTask.FaladorPump, "notFilledWater", 4, "pump"),
            Row(DiaryTask.FaladorDuck, "notKilledDuck", 5, "duck"),
            Row(DiaryTask.FaladorMindTiara, "notMindTiara", 6, "mind tiara"),
            Row(DiaryTask.FaladorEntrana, "notEntrana", 7, "Entrana"),
            Row(DiaryTask.FaladorStrut, "notMotherloadMine", 8, "strut"),
            Row(DiaryTask.FaladorSecurityBook, "notGotSecurityBook", 9, "security book"),
            Row(DiaryTask.FaladorBluriteLimbs, "notBluriteLimbs", 10, "Blurite Limbs"),
            // QH FaladorMedium (FALADOR_ACHIEVEMENT_DIARY; bit 19 unused).
            Row(DiaryTask.FaladorLantern, "notLitLantern", 11, "Bullseye lantern"),
            Row(DiaryTask.FaladorTelegrabWine, "notTelegrabbedWine", 12, "Wine of Zamorak"),
            Row(DiaryTask.FaladorCrystalChest, "notUnlockedCrystalChest", 13, "Crystal chest"),
            Row(DiaryTask.FaladorScarecrow, "notPlacedScarecrow", 14, "Scarecrow"),
            Row(DiaryTask.FaladorMogre, "notKilledMogre", 15, "Mogre"),
            Row(DiaryTask.FaladorRatPits, "notVisitRatPits", 16, "Rat Pits"),
            Row(DiaryTask.FaladorNorthWall, "notGrappleNorthWall", 17, "north Falador wall"),
            Row(DiaryTask.FaladorPickpocketGuard, "notPickpocketGuard", 18, "guard"),
            Row(DiaryTask.FaladorGuthixAltar, "notPrayAtAltar", 20, "Altar of Guthix"),
            Row(DiaryTask.FaladorCraftingGuildGold, "notMineGold", 21, "Crafting Guild"),
            Row(DiaryTask.FaladorDwarvenCrevice, "notDwarfShortcut", 22, "crevice"),
            Row(DiaryTask.FaladorTaverleyWillow, "notChopBurnWillowTav", 23, "Willow logs"),
            Row(DiaryTask.FaladorFruitBasket, "notBasketFalLoom", 24, "fruit basket"),
            Row(DiaryTask.FaladorTeleport, "notTeleportFalador", 25, "Teleport to Falador"),
            // QH FaladorHard (bits 26-31, then FALADOR_ACHIEVEMENT_DIARY2 0-4 = 32-36).
            Row(DiaryTask.FaladorMindRunes, "notCraftedMindRunes", 26, "140 Mind runes"),
            Row(DiaryTask.FaladorSaradominCrest, "notChangedFamilyCrest", 27, "Saradomin"),
            Row(DiaryTask.FaladorGiantMole, "notKilledMole", 28, "Giant Mole"),
            Row(DiaryTask.FaladorSkeletalWyvern, "notKilledWyvern", 29, "Skeletal Wyvern"),
            Row(DiaryTask.FaladorRooftop, "notCompleteAgiCourse", 30, "rooftop"),
            Row(DiaryTask.FaladorMiningGuildProspector, "notEnterMiningGuildWithProspector", 31, "Prospector"),
            Row(DiaryTask.FaladorBlueDragon, "notKilledBlueDragon", 32, "Blue Dragon"),
            Row(DiaryTask.FaladorWallSafe, "notCrackedWallSafe", 33, "wall safe"),
            Row(DiaryTask.FaladorProselyteAltar, "notPraySarimAltarProsy", 34, "Proselyte"),
            Row(DiaryTask.FaladorWarriorsGuild, "notEnterWarriorsGuild", 35, "Warriors' Guild"),
            Row(DiaryTask.FaladorDwarvenHelmet, "notDwarvenHelmetDwarvenMines", 36, "dwarven helmet"),
            // QH FaladorElite (FALADOR_ACHIEVEMENT_DIARY2 5-10 = 37-42).
            Row(DiaryTask.FaladorAirRunes, "notCraftedAirRunes", 37, "252 Air Runes"),
            Row(DiaryTask.FaladorWhite2h, "notPurchasedWhite2hSword", 38, "White 2h Sword"),
            Row(DiaryTask.FaladorMagicRoots, "notGotMagicRoots", 39, "magic roots"),
            Row(DiaryTask.FaladorCapeEmote, "notPerformedSkillCapeEmote", 40, "cape emote"),
            Row(DiaryTask.FaladorStrangeFloor, "notJumpedOverStrangeFloor", 41, "strange floor"),
            Row(DiaryTask.FaladorSaraBrew, "notMadeSaraBrew", 42, "Saradomin brew"),
            // QH KandarinMedium (KANDARIN_ACHIEVEMENT_DIARY).
            Row(DiaryTask.KandarinBarbarianAgility, "notBarbAgi", 12, "Barbarian agility"),
            Row(DiaryTask.KandarinSuperAntipoison, "notSuperAnti", 13, "Super Antipoison"),
            Row(DiaryTask.KandarinRangingGuild, "notEnterRange", 14, "Ranging guild"),
            Row(DiaryTask.KandarinGrapple, "notGrapOb", 15, "grapple"),
            Row(DiaryTask.KandarinBass, "notCatchCookBass", 16, "Bass"),
            Row(DiaryTask.KandarinCamelotTeleport, "notTPCam", 17, "Camelot"),
            Row(DiaryTask.KandarinMapleShortbow, "notStringMaple", 18, "Maple shortbow"),
            Row(DiaryTask.KandarinLimpwurt, "notPickLimp", 19, "Limpwurt"),
            Row(DiaryTask.KandarinMindHelmet, "notMindHelm", 20, "Mind helmet"),
            Row(DiaryTask.KandarinFireGiant, "notFireGiant", 21, "Fire Giant"),
            Row(DiaryTask.KandarinBarbarianAssault, "notBarbAss", 22, "Barbarian Assault"),
            Row(DiaryTask.KandarinHemensterChest, "notStealHemen", 23, "Hemenster"),
            Row(DiaryTask.KandarinFairyRing, "notTravelMcGrubor", 24, "McGrubor"),
            Row(DiaryTask.KandarinCoal, "notMineCoal", 25, "coal"),
            // QH KandarinHard (KANDARIN_ACHIEVEMENT_DIARY bits 26-31, then _DIARY2 bits 0-4 = 32-36).
            Row(DiaryTask.KandarinSturgeon, "notCatchSturgeon", 26, "Leaping Sturgeon"),
            Row(DiaryTask.KandarinSeersRooftop, "notSeersRooftop", 27, "agility course"),
            Row(DiaryTask.KandarinYewLongbow, "notYewLong", 28, "Yew Longbow"),
            Row(DiaryTask.KandarinPietyCourthouse, "notPietyCourt", 29, "piety"),
            Row(DiaryTask.KandarinWaterOrb, "notWaterOrb", 30, "Water Orb"),
            Row(DiaryTask.KandarinMapleBow, "notBurnMaple", 31, "Maple logs"),
            Row(DiaryTask.KandarinShadowHound, "notShadowHound", 32, "Shadow Hound"),
            Row(DiaryTask.KandarinMithrilDragon, "notMithrilDrag", 33, "Mithril Dragon"),
            Row(DiaryTask.KandarinGraniteBody, "notBuyGranite", 34, "granite body"),
            Row(DiaryTask.KandarinFancyStone, "notFancyStone", 35, "Fancy Stone"),
            Row(DiaryTask.KandarinAdamantSpear, "notAddySpear", 36, "Adamant spear"),
            // QH KandarinElite (KANDARIN_ACHIEVEMENT_DIARY2 bits 5-11 = 37-43).
            Row(DiaryTask.KandarinBlackboard, "notbarb5", 37, "Blackboard"),
            Row(DiaryTask.KandarinDwarfWeed, "notPickDwarf", 38, "Dwarf weed"),
            Row(DiaryTask.KandarinFiveSharks, "not5Shark", 39, "Sharks"),
            Row(DiaryTask.KandarinStaminaMix, "notStamMix", 40, "Stamina Mix"),
            Row(DiaryTask.KandarinRuneHasta, "notRuneHasta", 41, "Rune Hasta"),
            Row(DiaryTask.KandarinPyreShip, "notPyre", 42, "Pyre ship"),
            Row(DiaryTask.KandarinCatherbyTeleport, "notTPCath", 43, "Catherby"),
            // QH FremennikMedium (FREMENNIK_ACHIEVEMENT_DIARY; bit 16 unused).
            Row(DiaryTask.FremennikBrineRat, "notSlayBrineRat", 11, "Brine rat"),
            Row(DiaryTask.FremennikSnowyEagle, "notSnowyHunter", 12, "Snowy Hunter"),
            Row(DiaryTask.FremennikCoal, "notMineCoal", 13, "coal"),
            Row(DiaryTask.FremennikFishStall, "notStealFish", 14, "Fish stall"),
            Row(DiaryTask.FremennikMiscellania, "notTravelMisc", 15, "Miscellania"),
            Row(DiaryTask.FremennikSnowyKnight, "notSnowyKnight", 17, "Snowy knight"),
            Row(DiaryTask.FremennikPetRock, "notPetRockPOH", 18, "Pet Rock"),
            Row(DiaryTask.FremennikLighthouse, "notLighthouse", 19, "Lighthouse"),
            Row(DiaryTask.FremennikArzinianGold, "notMineGold", 20, "gold"),
            // QH KourendMedium (KOUREND_ACHIEVEMENT_DIARY).
            Row(DiaryTask.KourendFairyRing, "notFairyRing", 25, "Fairy Ring"),
            Row(DiaryTask.KourendLizardman, "notKillLizardman", 13, "Lizardman"),
            Row(DiaryTask.KourendMemoirs, "notTravelWithMemoirs", 14, "memoirs"),
            Row(DiaryTask.KourendSulphur, "notMineSulphur", 15, "Sulphur"),
            Row(DiaryTask.KourendFarmingGuild, "notEnterFarmingGuild", 21, "Farming Guild"),
            Row(DiaryTask.KourendSpellbook, "notSwitchSpellbooks", 16, "Spellbook"),
            Row(DiaryTask.KourendCrane, "notRepairCrane", 17, "crane"),
            Row(DiaryTask.KourendIntelligence, "notDeliverIntelligence", 18, "intelligence"),
            Row(DiaryTask.KourendBluegill, "notCatchBluegill", 19, "Bluegill"),
            Row(DiaryTask.KourendBoulderLeap, "notUseBoulderShortcut", 22, "boulder"),
            Row(DiaryTask.KourendWintertodt, "notSubdueWintertodt", 20, "Wintertodt"),
            Row(DiaryTask.KourendChinchompa, "notCatchChinchompa", 23, "Chinchompa"),
            Row(DiaryTask.KourendMahogany, "notChopMahoganyTree", 24, "Mahogany"),
            // QH FremennikHard (FREMENNIK_ACHIEVEMENT_DIARY bits 21, 23-30).
            Row(DiaryTask.FremennikTrollheimTeleport, "notTPTroll", 21, "Trollheim"),
            Row(DiaryTask.FremennikKyatt, "notCatchKyatt", 23, "Kyatt"),
            Row(DiaryTask.FremennikSuperDefence, "notMixSuperDef", 24, "super defence"),
            Row(DiaryTask.FremennikGemStall, "notStealGem", 25, "Gem Stall"),
            Row(DiaryTask.FremennikNeitiznotShield, "notCraftShield", 26, "Neitiznot shield"),
            Row(DiaryTask.FremennikJatizsoAddy, "notMineAddy", 27, "Adamantite"),
            Row(DiaryTask.FremennikMiscSupport, "notMiscSupport", 28, "support"),
            Row(DiaryTask.FremennikWaterbirthTeleport, "notTPWaterbirth", 29, "Waterbirth"),
            Row(DiaryTask.FremennikFreeBlastFurnace, "notFreeBlast", 30, "Blast Furnace"),
            // QH FremennikElite (FREMENNIK_ACHIEVEMENT_DIARY bit 31, then DIARY2 bits 0-4 = 32-36).
            Row(DiaryTask.FremennikDagannothKings, "notDagKings", 31, "Dagannoth Kings"),
            Row(DiaryTask.FremennikAstralRunes, "notAstralRunes", 32, "astral runes"),
            Row(DiaryTask.FremennikDragonstoneAmulet, "notDragonAmulet", 33, "dragonstone amulet"),
            Row(DiaryTask.FremennikRellekkaRooftop, "notRellRooftop", 34, "Rellekka agility course"),
            Row(DiaryTask.FremennikGodWarsGenerals, "notGodwarsGenerals", 35, "generals"),
            Row(DiaryTask.FremennikSpiritualMage, "notSpiritualMage", 36, "Spiritual mage"),
            // QH KourendHard (KOUREND_ACHIEVEMENT_DIARY bits 26-31, _DIARY2 bits 0-3 = 32-35).
            Row(DiaryTask.KourendWoodcuttingGuild, "notWoodcuttingGuild", 26, "Woodcutting Guild"),
            Row(DiaryTask.KourendForsakenAddy, "notSmeltAddyBar", 27, "Forsaken Tower"),
            Row(DiaryTask.KourendLizardmanShaman, "notKillLizardmanShaman", 28, "Shaman"),
            Row(DiaryTask.KourendLovakite, "notMineLovakite", 29, "Lovakite"),
            Row(DiaryTask.KourendLogavano, "notPlantLogavano", 31, "Logavano"),
            Row(DiaryTask.KourendCryptZombie, "notKillZombie", 30, "Zombie"),
            Row(DiaryTask.KourendXericHeart, "notTeleportHeart", 32, "Xeric's Heart"),
            Row(DiaryTask.KourendArtefact, "notDeliverArtifact", 33, "artefact"),
            Row(DiaryTask.KourendWyrm, "notKillWyrm", 34, "Wyrm"),
            Row(DiaryTask.KourendMonsterExamine, "notExamineMonster", 35, "Monster Examine"),
            // QH KourendElite (KOUREND_ACHIEVEMENT_DIARY2 bits 4-11 = 36-43).
            Row(DiaryTask.KourendBloodRune, "notCraftBloodRune", 36, "Blood rune"),
            Row(DiaryTask.KourendRedwood, "notChopRedwood", 37, "Redwood"),
            Row(DiaryTask.KourendSkotizo, "notDefeatSkotizo", 38, "Skotizo"),
            Row(DiaryTask.KourendAnglerfish, "notCatchAngler", 39, "Anglerfish"),
            Row(DiaryTask.KourendHydra, "notKillHydra", 40, "Hydra"),
            Row(DiaryTask.KourendApeTablet, "notCreateTeleport", 41, "Ape Atoll"),
            Row(DiaryTask.KourendRaid, "notCompleteRaid", 42, "Chambers of Xeric"),
            Row(DiaryTask.KourendBattlestaff, "notFletchBattlestaff", 43, "Battlestaff"),
            // QH WesternElite (WESTERN_ACHIEVEMENT_DIARY2 bits 6-9 and 12-14).
            Row(DiaryTask.WesternMagicLongbow, "notMagicLong", 38, "Magic Longbow"),
            Row(DiaryTask.WesternThermy, "notKillThermy", 39, "Smoke Devil"),
            Row(DiaryTask.WesternPrissyScilla, "notPrissyScilla", 40, "Prissy Scilla"),
            Row(DiaryTask.WesternAdvancedShortcut, "notAdvancedAgi", 41, "cliffside"),
            Row(DiaryTask.WesternVoidSet, "notFullVoid", 44, "void set"),
            Row(DiaryTask.WesternChompyHat1000, "notChompyHat", 45, "1,000"),
            Row(DiaryTask.WesternElfPickpocket, "notPickpocketElf", 46, "Elf"),
            // QH KaramjaEasy: one varbit per task (ATJUN_EASY_*); the bit is our order only.
            Row(DiaryTask.KaramjaBananas, "notPickedBananas", 0, "bananas"),
            Row(DiaryTask.KaramjaRopeSwing, "notSwungOnRope", 1, "rope swing"),
            Row(DiaryTask.KaramjaGold, "notMinedGold", 2, "gold"),
            Row(DiaryTask.KaramjaBoatSarim, "notGoneToSarim", 3, "Port Sarim"),
            Row(DiaryTask.KaramjaBoatArdougne, "notGoneToArdougne", 4, "Ardougne"),
            Row(DiaryTask.KaramjaCairn, "notGoneToCairn", 5, "Cairn Island"),
            Row(DiaryTask.KaramjaFishing, "notFished", 6, "Fishing spots"),
            Row(DiaryTask.KaramjaSeaweed, "notPickedUpSeaweed", 7, "seaweed"),
            Row(DiaryTask.KaramjaTzhaar, "notEnteredFightCave", 8, "TzHaar"),
            Row(DiaryTask.KaramjaJogre, "notKilledJogre", 9, "Jogre"),
            // QH KaramjaMedium: one varbit per task (ATJUN_MED_*); the bit is our order only.
            Row(DiaryTask.KaramjaArenaTicket, "notClaimedTicket", 10, "ticket"),
            Row(DiaryTask.KaramjaHiddenWall, "notEnteredWall", 11, "hidden wall"),
            Row(DiaryTask.KaramjaCrandor, "notEnteredCrandor", 12, "Crandor"),
            Row(DiaryTask.KaramjaCart, "notUsedCart", 13, "cart"),
            Row(DiaryTask.KaramjaCleanup, "notEarned100", 14, "100% favour"),
            Row(DiaryTask.KaramjaSpider, "notCookedSpider", 15, "spider"),
            Row(DiaryTask.KaramjaLadyOfTheWaves, "notTraveledToKhazard", 16, "Port Khazard"),
            Row(DiaryTask.KaramjaTeak, "notCutTeak", 17, "teak"),
            Row(DiaryTask.KaramjaMahogany, "notCutMahog", 18, "mahogany"),
            Row(DiaryTask.KaramjaKarambwan, "notCaughtKarambwan", 19, "karambwan"),
            Row(DiaryTask.KaramjaMachete, "notExchangedGems", 20, "machete"),
            Row(DiaryTask.KaramjaGlider, "notUsedGlider", 21, "glider"),
            Row(DiaryTask.KaramjaFruitTree, "notGrownFruitTree", 22, "fruit tree"),
            Row(DiaryTask.KaramjaGraahk, "notTrappedGraahk", 23, "graahk"),
            Row(DiaryTask.KaramjaVines, "notCutVine", 24, "vines"),
            Row(DiaryTask.KaramjaLava, "notCrossedLava", 25, "lava"),
            Row(DiaryTask.KaramjaStairs, "notClimbedStairs", 26, "stairs"),
            Row(DiaryTask.KaramjaShipyardCharter, "notCharteredFromShipyard", 27, "shipyard"),
            Row(DiaryTask.KaramjaRedTopaz, "notMinedRedRopaz", 28, "red topaz"),
            // QH KaramjaHard: one varbit per task (ATJUN_HARD_*); the bit is our order only.
            Row(DiaryTask.KaramjaFightPits, "notBecomeChampion", 29, "Fight Pits"),
            Row(DiaryTask.KaramjaKetZek, "notKilledZek", 30, "Ket-Zek"),
            Row(DiaryTask.KaramjaOomlie, "notEatenWrap", 31, "oomlie"),
            Row(DiaryTask.KaramjaNatureRunes, "notCraftedNature", 32, "nature"),
            Row(DiaryTask.KaramjaCookKarambwan, "notCookedKarambwan", 33, "karambwan"),
            Row(DiaryTask.KaramjaDeathwing, "notKilledDeathwing", 34, "deathwing"),
            Row(DiaryTask.KaramjaStrongTree, "notUsedShortcut", 35, "crossbow shortcut"),
            Row(DiaryTask.KaramjaPalmLeaves, "notCollectedLeaves", 36, "palm leaves"),
            Row(DiaryTask.KaramjaDuradel, "notAssignedTask", 37, "Shilo Village"),
            Row(DiaryTask.KaramjaMetalDragon, "notKilledDragon", 38, "metal dragon"),
            // QH KaramjaElite (ATJUN_TASKS_4 bits 1-5 through our atjun_elite_* varbits; bit = our order).
            Row(DiaryTask.KaramjaNatureRunes56, "notCraftedRunes", 39, "Nature runes"),
            Row(DiaryTask.KaramjaFireCapeMorUlRek, "notEquippedCape", 40, "Fire Cape"),
            Row(DiaryTask.KaramjaPalmHealth, "notCheckedPalm", 41, "palm tree"),
            Row(DiaryTask.KaramjaAntivenom, "notMadePotion", 42, "antivenom"),
            Row(DiaryTask.KaramjaCalquatHealth, "notCheckedCalquat", 43, "Calquat"),
            // QH KandarinEasy (KANDARIN_ACHIEVEMENT_DIARY).
            Row(DiaryTask.KandarinMackerel, "notCatchMackerel", 1, "Mackerel"),
            Row(DiaryTask.KandarinCandle, "notBuyCandle", 2, "candle"),
            Row(DiaryTask.KandarinFlax, "notCollectFlax", 3, "flax"),
            Row(DiaryTask.KandarinOrgan, "notPlayOrgan", 4, "organ"),
            Row(DiaryTask.KandarinJute, "notPlantJute", 5, "jute"),
            Row(DiaryTask.KandarinTea, "notCupTea", 6, "tea"),
            Row(DiaryTask.KandarinElementals, "notKillEle", 7, "elemental"),
            Row(DiaryTask.KandarinPetFish, "notPetFish", 8, "pet fish"),
            Row(DiaryTask.KandarinStew, "notBuyStew", 9, "stew"),
            Row(DiaryTask.KandarinSherlock, "notTalkSherlock", 10, "Sherlock"),
            Row(DiaryTask.KandarinLogShortcut, "notLogShortcut", 11, "log shortcut"),
            // QH WesternEasy (WESTERN_ACHIEVEMENT_DIARY).
            Row(DiaryTask.WesternLongtail, "notCopperLongtail", 1, "Copper Longtail"),
            Row(DiaryTask.WesternPestControl, "notNovicePest", 2, "novice game of Pest Control"),
            Row(DiaryTask.WesternIron, "notMineIron", 3, "Iron Ore"),
            Row(DiaryTask.WesternGnomeAgility, "notGnomeAgi", 4, "Gnome agility"),
            Row(DiaryTask.WesternGnomeball, "notGnomeBall", 5, "Gnomeball"),
            Row(DiaryTask.WesternChompyHat, "notChompyHat", 6, "Chompy bird hat"),
            Row(DiaryTask.WesternPestTeleport, "notTPPest", 7, "Minigame Teleport"),
            Row(DiaryTask.WesternSwampToad, "notSwampToadCollect", 8, "swamp toad"),
            Row(DiaryTask.WesternBrimstail, "notBrimstailEssence", 9, "Brimstail"),
            Row(DiaryTask.WesternOakShortbow, "notOakShortbow", 10, "Oak Shortbow"),
            Row(DiaryTask.WesternTerrorbird, "notTerrorbird", 11, "Terrorbird"),
            // QH WesternMedium (WESTERN_ACHIEVEMENT_DIARY).
            Row(DiaryTask.WesternGnomeShortcut, "notAgiShortcut", 12, "Otto's Grotto"),
            Row(DiaryTask.WesternSpiritTree, "notSpiritToStronghold", 13, "Spirit Tree"),
            Row(DiaryTask.WesternLarupia, "notSpinedLarupia", 14, "Spined Larupia"),
            Row(DiaryTask.WesternApeBass, "notApeBass", 15, "Bass"),
            Row(DiaryTask.WesternApeTeak, "notApeTeak", 16, "teak logs"),
            Row(DiaryTask.WesternIntermediatePest, "notInterPest", 17, "intermediate game of Pest Control"),
            Row(DiaryTask.WesternGliderFeldip, "notGliderToFeldip", 18, "Gnome Glider"),
            Row(DiaryTask.WesternChompyHat125, "notChompyHat", 19, "125 kills"),
            Row(DiaryTask.WesternEagleFeldip, "notEagleFeldip", 20, "Eagle"),
            Row(DiaryTask.WesternChocolateBomb, "notChocolateBomb", 21, "Chocolate Bomb"),
            Row(DiaryTask.WesternGnomeDelivery, "notGnomeDelivery", 22, "Gnome Restaurant"),
            Row(DiaryTask.WesternCrystalSaw, "notCrystalSaw", 23, "Crystal saw"),
            Row(DiaryTask.WesternGrandTreeGold, "notMineGold", 24, "Gold ore"),
            // QH WesternHard (WESTERN_ACHIEVEMENT_DIARY bits 25-31, then _DIARY2 bits 0-5 = 32-37).
            Row(DiaryTask.WesternElfCrystalBow, "notElfCystalBow", 25, "Crystal bow"),
            Row(DiaryTask.WesternPiscatorisMonkfish, "notMonkfishPisc", 26, "Monkfish"),
            Row(DiaryTask.WesternVeteranPest, "notVetPest", 27, "Veteran"),
            Row(DiaryTask.WesternDashingKebbit, "notDashingKebbit", 28, "Dashing Kebbit"),
            Row(DiaryTask.WesternApeAgility, "notApeAtollAgi", 29, "Ape Atoll agility"),
            Row(DiaryTask.WesternApeMahogany, "notMahoganyBurned", 30, "Mahogany"),
            Row(DiaryTask.WesternTirannwnAddy, "notMineAddyOre", 31, "Tirannwn"),
            Row(DiaryTask.WesternLletyaPalm, "notLletyaPalm", 32, "Palm tree"),
            Row(DiaryTask.WesternChompyHat300, "notChompyHat", 33, "300 kills"),
            Row(DiaryTask.WesternIsafdarPainting, "notIsafdarPainting", 34, "Isafdar"),
            Row(DiaryTask.WesternZulrah, "notKillZulrah", 35, "Zulrah"),
            Row(DiaryTask.WesternApeTeleport, "notTPApe", 36, "Ape Atoll"),
            Row(DiaryTask.WesternGnomePickpocket, "notPickpocketGnome", 37, "Gnome"),
            // QH FremennikEasy (FREMENNIK_ACHIEVEMENT_DIARY).
            Row(DiaryTask.FremennikTwitch, "notCatchCerulean", 1, "Cerulean"),
            Row(DiaryTask.FremennikBoots, "notChangeBoots", 2, "boots"),
            Row(DiaryTask.FremennikRockCrabs, "notKilledCrabs", 3, "Rock crabs"),
            Row(DiaryTask.FremennikTiara, "notCraftTiara", 4, "tiara"),
            Row(DiaryTask.FremennikStonemason, "notBrowseStonemason", 5, "Stonemason"),
            Row(DiaryTask.FremennikSnapeGrass, "notCollectSnapeGrass", 6, "Snape grass"),
            Row(DiaryTask.FremennikStall, "notStealStall", 7, "stall"),
            Row(DiaryTask.FremennikBucket, "notFillBucket", 8, "bucket"),
            Row(DiaryTask.FremennikTrollStronghold, "notEnterTrollStronghold", 9, "Troll Stronghold"),
            Row(DiaryTask.FremennikOak, "notChopAndBurnOak", 10, "oak logs"),
            // QH KourendEasy (KOUREND_ACHIEVEMENT_DIARY).
            Row(DiaryTask.KourendIron, "notMineIron", 1, "Mount Karuulm"),
            Row(DiaryTask.KourendSandCrab, "notSandCrab", 2, "Sandcrab"),
            Row(DiaryTask.KourendLibraryBook, "notArceuusBook", 3, "Arceuus Library"),
            Row(DiaryTask.KourendFruitStall, "notStealFruit", 4, "Hosidius Food Stall"),
            Row(DiaryTask.KourendWarrensStore, "notWarrensStore", 5, "Warrens General Store"),
            Row(DiaryTask.KourendLandsEnd, "notBoatLandsEnd", 6, "Land's End"),
            Row(DiaryTask.KourendCastleAltar, "notPrayCastle", 7, "Kourend Castle"),
            Row(DiaryTask.KourendSaltpetre, "notDigSaltpetre", 8, "Saltpetre"),
            Row(DiaryTask.KourendPoh, "notEnterPoh", 9, "Player Owned House"),
            Row(DiaryTask.KourendShayzienAgility, "notDoneAgilityCourse", 10, "Shayzien Agility"),
            Row(DiaryTask.KourendStrengthPotion, "notStrengthPotion", 11, "Strength potion"),
            Row(DiaryTask.KourendTrout, "notFishTrout", 12, "Trout"),
            // QH WildernessEasy (WILDERNESS_ACHIEVEMENT_DIARY).
            Row(DiaryTask.WildernessLowAlch, "notLowAlch", 1, "Low Alchemy"),
            Row(DiaryTask.WildernessLever, "notWildyLever", 2, "lever"),
            Row(DiaryTask.WildernessChaosAltar, "notChaosAltar", 3, "Chaos Altar"),
            Row(DiaryTask.WildernessChaosTemple, "notChaosTemple", 4, "Chaos Runecrafting temple"),
            Row(DiaryTask.WildernessMammoth, "notKillMammoth", 5, "Mammoth"),
            Row(DiaryTask.WildernessEarthWarrior, "notEarthWarrior", 6, "Earth Warrior"),
            Row(DiaryTask.WildernessDemonicRuins, "notDemonicPrayer", 7, "demonic ruins"),
            Row(DiaryTask.WildernessKbdLair, "notEnterKBDLair", 8, "King Black Dragon"),
            Row(DiaryTask.WildernessSpiderEggs, "notSpiderEggs", 9, "spiders' eggs"),
            Row(DiaryTask.WildernessIron, "notIronOre", 10, "Iron ore"),
            Row(DiaryTask.WildernessAbyss, "notEnterAbyss", 11, "Abyss"),
            Row(DiaryTask.WildernessTeamCape, "notEquipTeamCape", 12, "team cape"),
            // QH WildernessMedium (WILDERNESS_ACHIEVEMENT_DIARY; bit 17 unused).
            Row(DiaryTask.WildernessMithril, "notMineMith", 13, "Mithril ore"),
            Row(DiaryTask.WildernessEntYew, "notEntYew", 14, "fallen Ent"),
            Row(DiaryTask.WildernessGodWars, "notWildyGodWars", 15, "Godwars Dungeon"),
            Row(DiaryTask.WildernessAgility, "notWildyAgi", 16, "Agility course"),
            Row(DiaryTask.WildernessGreenDragon, "notKillGreenDrag", 18, "Green Dragon"),
            Row(DiaryTask.WildernessAnkou, "notKillAnkou", 19, "Ankou"),
            Row(DiaryTask.WildernessEarthOrb, "notEarthOrb", 20, "Earth Orb"),
            Row(DiaryTask.WildernessBloodveld, "notWildyGWBloodveld", 21, "Bloodveld"),
            Row(DiaryTask.WildernessEmblemTrader, "notEmblemTrader", 22, "Emblem Trader"),
            Row(DiaryTask.WildernessGoldHelmet, "notGoldHelm", 23, "Golden helmet"),
            Row(DiaryTask.WildernessMuddyChest, "notMuddyChest", 24, "Muddy Chest"),
            // QH WildernessHard (WILDERNESS_ACHIEVEMENT_DIARY 25-31, WILDERNESS_ACHIEVEMENT_DIARY2 0-2).
            Row(DiaryTask.WildernessGodSpell, "notGodSpells", 25, "God spells"),
            Row(DiaryTask.WildernessAirOrb, "notAirOrb", 26, "Air Orb"),
            Row(DiaryTask.WildernessBlackSalamander, "notBlackSally", 27, "Black Salamander"),
            Row(DiaryTask.WildernessAddyScimitar, "notAddyScim", 28, "Adamant scimitar"),
            Row(DiaryTask.WildernessLavaDragon, "notLavaDrag", 29, "Lava Dragon"),
            Row(DiaryTask.WildernessChaosElemental, "notChaosEle", 30, "Chaos Elemental"),
            Row(DiaryTask.WildernessThreeBosses, "notThreeBosses", 31, "Scorpia"),
            Row(DiaryTask.WildernessTrollShortcut, "notTrollWildy", 32, "Trollheim"),
            Row(DiaryTask.WildernessSpiritualWarrior, "notSprirtualWarrior", 33, "Spiritual warrior"),
            Row(DiaryTask.WildernessLavaEel, "notRawLavaEel", 34, "Lava Eel"),
            // QH WildernessElite (WILDERNESS_ACHIEVEMENT_DIARY2 3-11).
            Row(DiaryTask.WildernessWildyBosses, "notThreeBosses", 35, "Callisto"),
            Row(DiaryTask.WildernessGhorrock, "notTPGhorrock", 37, "Ghorrock"),
            Row(DiaryTask.WildernessDarkCrab, "notDarkCrab", 39, "Dark Crab"),
            Row(DiaryTask.WildernessRuneScimitar, "notRuneScim", 40, "rune scimitar"),
            Row(DiaryTask.WildernessRoguesChest, "notRoguesChest", 41, "Rogues' chest"),
            Row(DiaryTask.WildernessSpiritualMage, "notSpiritMage", 42, "spiritual mage"),
            Row(DiaryTask.WildernessMagicLogs, "notMagicLogs", 43, "magic logs"),
            // QH MorytaniaEasy (MORYTANIA_ACHIEVEMENT_DIARY).
            Row(DiaryTask.MorytaniaSnelm, "notCraftSnelm", 1, "Snelm"),
            Row(DiaryTask.MorytaniaThinSnail, "notCookSnail", 2, "thin Snail"),
            Row(DiaryTask.MorytaniaMazchna, "notMazchna", 3, "slayer task"),
            Row(DiaryTask.MorytaniaBanshee, "notKillBanshee", 4, "Banshee"),
            Row(DiaryTask.MorytaniaSbott, "notSbottTan", 5, "Sbott"),
            Row(DiaryTask.MorytaniaSwamp, "notEnterSwamp", 6, "Mort Myre"),
            Row(DiaryTask.MorytaniaGhoul, "notKillGhoul", 7, "Ghoul"),
            Row(DiaryTask.MorytaniaScarecrow, "notPlaceScarecrow", 8, "Scarecrow"),
            Row(DiaryTask.MorytaniaEctofuntus, "notOfferBonemeal", 9, "Ectofuntus"),
            Row(DiaryTask.MorytaniaWerewolf, "notKillWerewolf", 10, "werewolf"),
            Row(DiaryTask.MorytaniaGrotto, "notRestorePrayer", 11, "nature altar"),
            // QH MorytaniaMedium (MORYTANIA_ACHIEVEMENT_DIARY).
            Row(DiaryTask.MorytaniaSwampLizard, "notSwampLizard", 12, "swamp lizard"),
            Row(DiaryTask.MorytaniaCanifisAgility, "notCanifisAgi", 13, "Canifis agility"),
            Row(DiaryTask.MorytaniaHollowBark, "notHollowTree", 14, "Hollow tree"),
            Row(DiaryTask.MorytaniaDragontooth, "notDragontoothIsland", 15, "Dragontooth"),
            Row(DiaryTask.MorytaniaTerrorDog, "notTerrorDog", 16, "Terror Dog"),
            Row(DiaryTask.MorytaniaTroubleBrewing, "notTroubleBrewing", 17, "trouble brewing"),
            Row(DiaryTask.MorytaniaSwampBoaty, "notSwampBoaty", 18, "Swampy boat"),
            Row(DiaryTask.MorytaniaCannonballs, "notCannonBall", 19, "cannonballs"),
            Row(DiaryTask.MorytaniaFeverSpider, "notFeverSpider", 20, "Fever Spider"),
            Row(DiaryTask.MorytaniaEctophial, "notEctophialTP", 21, "ectophial"),
            Row(DiaryTask.MorytaniaGuthixBalance, "notGuthBalance", 22, "Guthix Balance"),
            // QH MorytaniaHard (MORYTANIA_ACHIEVEMENT_DIARY 23-30, MORYTANIA_ACHIEVEMENT_DIARY2 1-2).
            Row(DiaryTask.MorytaniaKharyrll, "notKharyrll", 23, "Kharyrll"),
            Row(DiaryTask.MorytaniaAdvancedSpikes, "notAdvancedSpikes", 24, "spike chain"),
            Row(DiaryTask.MorytaniaWatermelon, "notHarvestWatermelon", 25, "Watermelon"),
            Row(DiaryTask.MorytaniaMahogany, "notBurnMaho", 26, "mahogany"),
            Row(DiaryTask.MorytaniaTempleTrek, "notHardTempleTrekk", 27, "temple trek"),
            Row(DiaryTask.MorytaniaCaveHorror, "notCaveHorror", 28, "Cave Horror"),
            Row(DiaryTask.MorytaniaBittercap, "notBittercapMush", 29, "Bittercap"),
            Row(DiaryTask.MorytaniaPietyAltar, "notPietyAltar", 30, "Piety"),
            Row(DiaryTask.MorytaniaSalveBridge, "notBridgeSalve", 33, "Salve"),
            Row(DiaryTask.MorytaniaAbandonedMithril, "notMithOre", 34, "Mithril"),
            // QH MorytaniaElite (MORYTANIA_ACHIEVEMENT_DIARY2 3-8).
            Row(DiaryTask.MorytaniaBareHandShark, "notBareHandShark", 35, "bare hands"),
            Row(DiaryTask.MorytaniaCremateShade, "notCremateShade", 36, "Shade remains"),
            Row(DiaryTask.MorytaniaFertilizeHerb, "notFertilizeHerb", 37, "Lunar"),
            Row(DiaryTask.MorytaniaBlackDhideBody, "notCraftBlackDhideBody", 38, "Black dragonhide"),
            Row(DiaryTask.MorytaniaAbyssalDemon, "notAbyssalDemon", 39, "Abyssal demon"),
            Row(DiaryTask.MorytaniaBarrowsSet, "notBarrowsChest", 40, "barrows set"),
            // QH DesertEasy (DESERT_ACHIEVEMENT_DIARY).
            Row(DiaryTask.DesertWarbler, "notGoldWarbler", 1, "Golden Warbler"),
            Row(DiaryTask.DesertClay, "notFiveClay", 2, "clay"),
            Row(DiaryTask.DesertKalphiteHive, "notEnterKalph", 3, "Kalphite Hive"),
            Row(DiaryTask.DesertRobes, "notEnterDesert", 4, "desert robes"),
            Row(DiaryTask.DesertVulture, "notKillVulture", 5, "Vulture"),
            Row(DiaryTask.DesertNardahHerb, "notNardahHerb", 6, "Nardah Herbalist"),
            Row(DiaryTask.DesertPotatoCacti, "notCollectCacti", 7, "Potato Cacti"),
            Row(DiaryTask.DesertArtefact, "notSellArtefact", 8, "Simon Templeton"),
            Row(DiaryTask.DesertSarcophagus, "notOpenSarc", 9, "Sarcophagus"),
            Row(DiaryTask.DesertCactus, "notCutCactus", 10, "cactus"),
            Row(DiaryTask.DesertCarpet, "notMagicCarpet", 11, "magic carpet"),
            // QH DesertMedium (DESERT_ACHIEVEMENT_DIARY).
            Row(DiaryTask.DesertPyramidSummit, "notAgiPyramid", 12, "Agility Pyramid"),
            Row(DiaryTask.DesertLizard, "notDesertLizard", 13, "desert lizard"),
            Row(DiaryTask.DesertOrangeSalamander, "notOrangeSally", 14, "Orange Salamander"),
            Row(DiaryTask.DesertPhoenixFeather, "notPhoenixFeather", 15, "Phoenix"),
            Row(DiaryTask.DesertCarpetUzer, "notMagicCarpet", 16, "Uzer"),
            Row(DiaryTask.DesertEagle, "notEagleTravel", 17, "Eagle"),
            Row(DiaryTask.DesertElidinis, "notPrayElidinis", 18, "Elidinis"),
            Row(DiaryTask.DesertCombatPotion, "notCombatPot", 19, "combat potion"),
            Row(DiaryTask.DesertCamulet, "notTPEnakhra", 20, "Camulet"),
            Row(DiaryTask.DesertGenie, "notVisitGenie", 21, "Genie"),
            Row(DiaryTask.DesertPollnivneachTablet, "notTPPollnivneach", 22, "Pollnivneach"),
            Row(DiaryTask.DesertUzerTeak, "notChopTeak", 23, "Teak"),
            // QH DesertHard (bits 24-31, then DESERT_ACHIEVEMENT_DIARY2 0-1 = 32-33).
            Row(DiaryTask.DesertMenaphiteThug, "notMenaThug", 24, "Menaphite Thug"),
            Row(DiaryTask.DesertGranite, "notGranite", 25, "Granite"),
            Row(DiaryTask.DesertHumidify, "notRefillWaterskin", 26, "waterskins"),
            Row(DiaryTask.DesertKalphiteQueen, "notKalphQueen", 27, "Kalphite Queen"),
            Row(DiaryTask.DesertPollnivneachRooftop, "notPollRooftop", 28, "Pollnivneach"),
            Row(DiaryTask.DesertDustDevil, "notKillDust", 29, "Dust Devil"),
            Row(DiaryTask.DesertAncientMagicks, "notAncientMagicks", 30, "Ancient Magicks"),
            Row(DiaryTask.DesertLocustRider, "notKillLocustRider", 31, "Locust Rider"),
            Row(DiaryTask.DesertNardahYew, "notBurnYew", 32, "yew logs"),
            Row(DiaryTask.DesertNardahPlatebody, "notMithPlatebody", 33, "Mithril Platebody"),
            // QH DesertElite (DESERT_ACHIEVEMENT_DIARY2 2, 4-8 = 34, 36-40).
            Row(DiaryTask.DesertWildPie, "notWildPie", 34, "wild pie"),
            Row(DiaryTask.DesertIceBarrage, "notIceBarrage", 36, "Ice Barrage"),
            Row(DiaryTask.DesertDragonDarts, "notDragonDarts", 37, "Dragon darts"),
            Row(DiaryTask.DesertKqHead, "notTalkKQHead", 38, "KQ head"),
            Row(DiaryTask.DesertGrandGoldChest, "notGrandGoldChest", 39, "Grand Gold Chest"),
            Row(DiaryTask.DesertSophanemPrayer, "notRestorePrayer", 40, "Sophanem"),
        )

    @Test
    fun `every task sits on its real Quest Helper bit`() {
        for (r in rows) {
            assertEquals(r.bit, r.task.bit, "${r.task} (QH ${r.qhName})")
            assertTrue(r.keyword in r.task.text, "${r.task} text vs QH ${r.qhName}: ${r.task.text}")
        }
    }

    /**
     * `diary_counts` slots are saved: b148's four stay where they were (no save migration), no two
     * tasks share a slot or take a reserved one, and every slot fits a counts varp (8 per varp:
     * `diary_counts`, `diary_counts2`, `diary_counts3`, `diary_counts4`).
     */
    @Test
    fun `counted task slots are fixed, unique and fit the counts varps`() {
        val counted = AchievementDiaries.COUNTED
        val b148 =
            listOf(
                DiaryTask.FremennikRockCrabs,
                DiaryTask.FremennikSnapeGrass,
                DiaryTask.KandarinFlax,
                DiaryTask.KandarinElementals,
            )
        assertEquals(b148, counted.take(b148.size), "b148's saved slots moved")
        // World's claimed Varrock slots (rsmod-QUEUE.md slot table).
        assertEquals(10, AchievementDiaries.COUNTED_SLOTS[DiaryTask.VarrockStrongholdEmotes], "slot 10 moved")
        assertEquals(11, AchievementDiaries.COUNTED_SLOTS[DiaryTask.VarrockChurchYew], "slot 11 moved")
        assertEquals(16, AchievementDiaries.COUNTED_SLOTS[DiaryTask.LumbAmuletOfPower], "slot 16 moved")
        assertEquals(17, AchievementDiaries.COUNTED_SLOTS[DiaryTask.VarrockPlankMake], "slot 17 moved")
        assertEquals(19, AchievementDiaries.COUNTED_SLOTS[DiaryTask.VarrockRuneDarts], "slot 19 moved")
        // A WIDE counter's high nibble is the next slot: no task may take it.
        assertTrue(AchievementDiaries.COUNTED_SLOTS.values.none { it in AchievementDiaries.WIDE_HIGH_SLOTS }) {
            "a task took a wide counter's high slot: ${AchievementDiaries.WIDE_HIGH_SLOTS}"
        }
        val slots = AchievementDiaries.COUNTED_SLOTS
        for ((i, task) in b148.withIndex()) assertEquals(i, slots[task], "b148's $task moved")
        assertEquals(slots.size, slots.values.toSet().size, "two tasks share a slot")
        val reserved = AchievementDiaries.RESERVED_SLOTS.keys
        assertTrue(slots.values.none { it in reserved }) { "a task took a reserved slot: ${AchievementDiaries.RESERVED_SLOTS}" }
        assertTrue((slots.values + reserved).all { it in 0 until AchievementDiaries.COUNTER_CAPACITY }) {
            "a slot is past the counts varps (${AchievementDiaries.COUNTER_CAPACITY} slots)"
        }
        assertEquals(32, AchievementDiaries.COUNTER_CAPACITY, "four counts varps of 8 slots")
    }

    @Test
    fun `every shipped medium tier is fully pinned and clear of its easy bits`() {
        val pinned = rows.map { it.task }.toSet()
        for (region in DiaryRegion.entries) {
            val tasks = DiaryTask.of(region, DiaryTier.Medium)
            if (tasks.isEmpty()) continue
            assertTrue(pinned.containsAll(tasks), "$region Medium has unpinned tasks")
            val bits = (DiaryTask.of(region, DiaryTier.Easy) + tasks).map { it.bit }
            assertEquals(bits.size, bits.toSet().size, "$region Easy/Medium bit collision")
        }
        assertEquals(14, DiaryTask.of(DiaryRegion.Kandarin, DiaryTier.Medium).size)
    }

    @Test
    fun `every shipped tier is fully pinned with unique bits`() {
        val pinned = rows.map { it.task }.toSet()
        for (region in DiaryRegion.entries) {
            val tasks = DiaryTask.of(region, DiaryTier.Easy)
            if (tasks.isEmpty()) continue
            assertTrue(pinned.containsAll(tasks), "$region Easy has unpinned tasks")
            assertEquals(tasks.size, tasks.map { it.bit }.toSet().size, "$region Easy bit collision")
        }
    }

    /** The cs2 `diary_completion_info` (proc 2200) reads kourend_easy_count in case 11, total 12. */
    @Test
    fun `kourend sits on cs2 area 11 with its 12 easy tasks`() {
        assertEquals(11, DiaryRegion.Kourend.areaIndex)
        assertEquals(12, DiaryTask.of(DiaryRegion.Kourend, DiaryTier.Easy).size)
        assertEquals(DiaryRegion.entries.size, DiaryRegion.entries.map { it.areaIndex }.toSet().size, "areaIndex collision")
    }
    /**
     * The tab's area index per region, from the cache cs2 `diary_completion_info` (proc 2200): its
     * switch case N reads `<region>_easy_count` (tools/cache-check/cs2_dump.py <cache> 2200).
     */
    @Test
    fun `every region sits on its cs2 diary_completion_info area index`() {
        val expected =
            mapOf(
                DiaryRegion.Karamja to 0, DiaryRegion.Ardougne to 1, DiaryRegion.Falador to 2,
                DiaryRegion.Fremennik to 3, DiaryRegion.Kandarin to 4, DiaryRegion.Lumbridge to 6,
                DiaryRegion.Varrock to 8, DiaryRegion.Wilderness to 9, DiaryRegion.Kourend to 11,
                DiaryRegion.Morytania to 7, DiaryRegion.Desert to 5,
            )
        for (region in DiaryRegion.entries) {
            expected[region]?.let { assertEquals(it, region.areaIndex, "$region areaIndex") }
        }
        assertEquals(DiaryRegion.entries.size, DiaryRegion.entries.map { it.areaIndex }.toSet().size, "areaIndex collision")
    }

    /** The cs2's Easy totals (diary_completion_info's iconst after each count varbit). */
    @Test
    fun `wilderness easy has the cs2's 12 tasks`() {
        assertEquals(12, DiaryTask.of(DiaryRegion.Wilderness, DiaryTier.Easy).size)
        assertEquals(11, DiaryTask.of(DiaryRegion.Wilderness, DiaryTier.Medium).size)
        assertEquals(13, DiaryTask.of(DiaryRegion.Varrock, DiaryTier.Medium).size)
        assertEquals(14, DiaryTask.of(DiaryRegion.Falador, DiaryTier.Medium).size)
        assertEquals(12, DiaryTask.of(DiaryRegion.Ardougne, DiaryTier.Medium).size)
        assertEquals(12, DiaryTask.of(DiaryRegion.Lumbridge, DiaryTier.Medium).size)
        assertEquals(11, DiaryTask.of(DiaryRegion.Morytania, DiaryTier.Medium).size)
        assertEquals(12, DiaryTask.of(DiaryRegion.Desert, DiaryTier.Medium).size)
        // diary_completion_info: morytania_easy_count, then iconst 11.
        assertEquals(11, DiaryTask.of(DiaryRegion.Morytania, DiaryTier.Easy).size)
        assertEquals(11, DiaryTask.of(DiaryRegion.Desert, DiaryTier.Easy).size)
    }
}
