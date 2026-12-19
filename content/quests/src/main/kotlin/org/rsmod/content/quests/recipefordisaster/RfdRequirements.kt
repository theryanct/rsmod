package org.rsmod.content.quests.recipefordisaster

import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseCookingLvl
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.murdermystery.MurderMystery.Companion.MURDER_MYSTERY
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm.Companion.SHADOW_OF_THE_STORM
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE

/** What a part of Recipe for Disaster wants before it starts. [boostable]: a boosted Cooking level counts. */
internal class RfdRequirement(
    val quests: List<QuestDef> = emptyList(),
    val started: List<QuestDef> = emptyList(),
    val questPoints: Int = 0,
    val cooking: Int = 1,
    val boostable: Boolean = true,
) {
    fun met(points: Int, cookingLevel: Int, state: (QuestDef) -> Int): Boolean =
        points >= questPoints &&
            cookingLevel >= cooking &&
            quests.all { state(it) >= it.complete } &&
            started.all { state(it) > 0 }
}

/** The Wiki's requirements of each part (pinned without a game world by RfdRequirementsTest). */
internal object RfdRequirements {
    val INTRO = RfdRequirement(quests = listOf(COOKS_ASSISTANT), cooking = 10, boostable = false)
    val DWARF = RfdRequirement(quests = listOf(FISHING_CONTEST))
    val GOBLINS = RfdRequirement(quests = listOf(GOBLIN_DIPLOMACY))
    val PIRATE = RfdRequirement(cooking = 31)
    val GUIDE =
        RfdRequirement(
            quests = listOf(BIG_CHOMPY, BIOHAZARD, DEMON_SLAYER, MURDER_MYSTERY, NATURE_SPIRIT, WITCHS_HOUSE),
            cooking = 40,
        )
    val DAVE = RfdRequirement(quests = listOf(GERTRUDES_CAT, SHADOW_OF_THE_STORM))
    val OGRE = RfdRequirement(quests = listOf(BIG_CHOMPY))

    /** Legends' Quest only has to be started. */
    val AMIK =
        RfdRequirement(
            quests = listOf(FAMILY_CREST, HEROES_QUEST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST),
            started = listOf(LEGENDS_QUEST),
            questPoints = 107,
        )
    val AWOWOGEI = RfdRequirement(quests = listOf(MONKEY_MADNESS_I))
    val FINALE = RfdRequirement(quests = listOf(DESERT_TREASURE, HORROR_FROM_THE_DEEP), questPoints = 175)

    fun ProtectedAccess.meets(wanted: RfdRequirement): Boolean {
        val cooking = if (wanted.boostable) stat(stats.cooking) else player.baseCookingLvl
        return wanted.met(player.questPoints, cooking) { player.questState(it) }
    }
}
