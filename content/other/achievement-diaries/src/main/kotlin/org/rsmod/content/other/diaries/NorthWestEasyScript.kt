package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Karamja, Kandarin and Fremennik Achievement Diaries, Easy tier (P2b, skilling): the kill and
 * pickup tasks (ObjTakenEvent), and the Kandarin / Fremennik taskmasters' claims (The 'Wedge', Thorodin; their
 * Wiki transcripts). Karamja's claim is in Pirate Jackie the Fruit's Brimhaven Arena talk
 * (BrimhavenArena). The other tasks are hooked where their content is (Fishing, Mining,
 * Firemaking, Thieving, Agility, TransportFallback, WaterSources, GenericShopsScript, Pickable,
 * TrollStronghold).
 *
 * - "Kill a Jogre in the Pothole dungeon." (the dungeon's jogres, 2820-2860 x 9480-9540)
 * - "Kill 5 Rock crabs." (anywhere: Rellekka's shore crabs)
 * - "Collect 5 seaweed from anywhere on Karamja." (a seaweed taken from the ground on Karamja)
 * - "Collect 5 Snape grass on Waterbirth Island." (taken from the ground on the island)
 */
class NorthWestEasyScript
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    private val wedge by lazy { DiaryTaskmaster(diaries, WEDGE, NorthWestObjs.kandarin_headgear_1, NorthWestObjs.easy_lamp) }
    private val thorodin by lazy { DiaryTaskmaster(diaries, THORODIN, NorthWestObjs.fremennik_sea_boots_1, NorthWestObjs.easy_lamp) }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, NorthWestNpcs.wedge) { with(wedge) { talk(it) } }
            default(npcTypes, NorthWestNpcs.thorodin) { with(thorodin) { talk(it) } }
        }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (npc.id == NorthWestNpcs.jogre.id && c.x in 2820..2860 && c.z in 9480..9540) {
            diaries.complete(hero, DiaryTask.KaramjaJogre)
        }
        if (NorthWestNpcs.rock_crabs.any { it.id == npc.id }) {
            diaries.progress(hero, DiaryTask.FremennikRockCrabs, need = 5)
        }
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        if (obj == NorthWestObjs.seaweed.id && at.level == 0 && at.x in 2688..2975 && at.z in 2880..3239) {
            diaries.complete(player, DiaryTask.KaramjaSeaweed)
        }
        if (obj == NorthWestObjs.snape_grass.id && at.x in 2496..2559 && at.z in 3712..3775) {
            diaries.progress(player, DiaryTask.FremennikSnapeGrass, need = 5)
        }
    }

    private companion object {
        /** Transcript:The 'Wedge' (the Easy pages; other tiers' text for the rewards menu). */
        val WEDGE =
            TaskmasterText(
                npcName = "The 'Wedge'",
                rewardNoun = "headgear",
                region = DiaryRegion.Kandarin,
                whoAmI = "Call me The 'Wedge', I'm the taskmaster for the Achievement Diary here in Kandarin.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In and around " +
                            "Kandarin it can help you discover some quite useful things. Eventually, with " +
                            "enough exploration, the inhabitants will reward you.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Kandarin headgears, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of rewards would you",
                        "like to know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in Kandarin, the headgear functions as a " +
                                "light source and you have a chance of receiving an extra log when cutting " +
                                "normal trees. You can get the flax keeper to convert 30 flax",
                            "to bowstrings each day, coal trucks hold up to 140 coal and you'll find 5% more " +
                                "marks of grace on Seers' rooftop agility course.",
                        ),
                        listOf(
                            "In addition to the easy rewards, cutting maples in Seers' village provides 10% " +
                                "more experience. You can spin materials 33% faster at the spinning wheel, get " +
                                "the flax keeper to convert 60 flax to bowstrings each day,",
                            "and the Catherby herb patch provides a 5% higher crop yield. Coal trucks will " +
                                "hold up to 280 coal too. You can also use the rope I left at Baxtorian falls, " +
                                "instead of bringing your own, as long as you have completed the",
                            "Waterfall quest.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, Thormac will enchant battlestaves " +
                                "for 30,000 gold and you can move the Camelot teleport location to outside of " +
                                "Seers' bank. You'll find 15% more marks of grace on Seers'",
                            "rooftop, receive 10% higher yield from Catherby farming patch, get the flax " +
                                "keeper to convert 120 flax to bowstrings each day, and get 10% more points " +
                                "from Barbarian Assault as well one free daily teleport to",
                            "Sherlock. Your chances of having an enchanted bolt use it's special attack has " +
                                "increased by 10% too.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, Thormac now enchants battlestaves " +
                                "for 20,000 gold, Otto will provide a 50% discount when converting Zamorakian " +
                                "spears into hastae. You'll get unlimited teleports to",
                            "Sherlock and 15% increased yield from Catherby herb patch and can get the flax " +
                                "keeper to convert 250 flax to bow strings every day. The first 200 coal placed " +
                                "in coal trucks every day will be automatically transported",
                            "to your bank too.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in Kandarin so they're ticked off, then come and speak to me " +
                        "for your rewards.",
                claimSpaceLine = null,
                easyClaimed =
                    listOf(
                        "This headgear is a symbol of your exploration of Kandarin. It functions as a light " +
                            "source and you now have a chance of receiving an extra log when cutting normal " +
                            "trees. You can get the flax keeper to convert",
                        "30 flax to bowstrings each day, coal trucks now hold up to 140 coal and you'll find " +
                            "5% more marks of grace on Seers' rooftop agility course.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your headgear, come back to me to reclaim it.",
                anotherAsk = "Can I have some more headgear?",
                anotherBox = "The 'Wedge' gives you some more headgear.",
            )

        /** Transcript:Thorodin (the Easy pages; other tiers' text for the rewards menu). */
        val THORODIN =
            TaskmasterText(
                npcName = "Thorodin",
                rewardNoun = "pair of boots",
                region = DiaryRegion.Fremennik,
                whoAmI = "Thorodin, taskmaster for the Fremennik Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the " +
                            "Fremennik lands it can help you discover some quite useful things. Eventually, " +
                            "with enough exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different pairs of Fremennik sea boots, which match up with " +
                            "the four levels of difficulty. Each has the same rewards as the previous level " +
                            "and some additional benefits too... which tier of rewards",
                        "would you like to know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Fremennik Province, Peer the Seer " +
                                "can bank items for you at all times and your enchanted lyre can hold an extra " +
                                "charge.",
                        ),
                        listOf(
                            "In addition to the easy rewards, your boots can teleport you to Rellekka once per " +
                                "day as well as an increased rate of gaining approval with your subjects.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you'll be able to change your lyre " +
                                "teleport location to Waterbirth Island, access two new Lunar spells and you'll " +
                                "receive extra Agility experience from the Rellekka rooftop",
                            "course.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, your boots now have unlimited " +
                                "teleports to Rellekka, your lyre can be attuned to teleport you to Jatiszo or " +
                                "Neitiznot, you'll no longer need a seal of passage on Lunar Isle,",
                            "Dagannoth bones will be dropped as notes and your subjects will approve of your " +
                                "kingdom management even faster than before.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Fremennik Province so they're ticked off, then come and " +
                        "speak to me for your rewards.",
                claimSpaceLine = null,
                easyClaimed =
                    listOf(
                        "These boots are a symbol of your exploration of the Fremennik lands. They can " +
                            "teleport you here once per day, Peer the Seer can now bank items for you at all " +
                            "times and your enchanted lyre can hold an extra",
                        "charge.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your boots, come back to me to reclaim them.",
                anotherAsk = "Can I have some more boots?",
                anotherBox = "Thorodin gives you another pair of boots.",
            )
    }
}

internal object NorthWestNpcs : NpcReferences() {
    val wedge = find("seers_diary_wedge")
    val thorodin = find("viking_frem_diary")
    val jogre = find("jogre")
    /** Rellekka's Rock crabs (cache ids 100 and 102, OSRS "Rock crab"). */
    val rock_crabs = listOf(find("horror_rockcrab"), find("horror_rockcrab_small"))
}

internal object NorthWestObjs : ObjReferences() {
    val kandarin_headgear_1 = find("seers_headband_easy")
    val fremennik_sea_boots_1 = find("fremennik_boots_easy")
    val easy_lamp = find("diary_easy_lamp")
    val seaweed = find("seaweed")
    val snape_grass = find("snape_grass")
}
