package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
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
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val wedge by lazy {
        // Kandarin Medium's and Hard's claims: KandarinMediumScript, KandarinHardScript.
        val medium =
            listOf(
                KandarinMediumScript.KANDARIN_MEDIUM_CLAIM,
                KandarinHardScript.KANDARIN_HARD_CLAIM,
                KandarinEliteScript.KANDARIN_ELITE_CLAIM,
            )
        DiaryTaskmaster(diaries, WEDGE, NorthWestObjs.kandarin_headgear_1, NorthWestObjs.easy_lamp, medium)
    }
    private val thorodin by lazy {
        // Fremennik Medium's claim: FremennikMediumScript.
        val medium =
            listOf(
                FremennikMediumScript.FREMENNIK_MEDIUM_CLAIM,
                FremennikHardScript.FREMENNIK_HARD_CLAIM,
                FremennikEliteScript.FREMENNIK_ELITE_CLAIM,
            )
        DiaryTaskmaster(diaries, THORODIN, NorthWestObjs.fremennik_sea_boots_1, NorthWestObjs.easy_lamp, medium)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, NorthWestNpcs.wedge) { with(wedge) { talk(it) } }
            default(npcTypes, NorthWestNpcs.thorodin) { with(thorodin) { talk(it) } }
            default(npcTypes, NorthWestNpcs.galahad) { galahad(it) }
            default(npcTypes, NorthWestNpcs.sherlock) { sherlock(it) }
            default(npcTypes, NorthWestNpcs.foresters_bartender) { forestersBar(it) }
        }
        onLocOpLabel(locTypes, NorthWestLocs.seers_organ, "Play") { playOrgan() }
        onLocOpLabel(locTypes, NorthWestLocs.fight_pit_entrance, "Pass") { passFightPitDoor(it.coords) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
    }

    /** Transcript:Galahad (standard dialogue): the tea is Kandarin Easy "Have Galahad make you a cup of tea." */
    private suspend fun ProtectedAccess.galahad(npc: Npc) {
        startDialogue(npc) {
            chatNpc(
                happy,
                "Welcome to my home. It's rare for me to have guests! Would you like a cup of tea? I'll just put the kettle on.",
            )
            mesbox("Brother Galahad hangs a kettle over the fire.")
            val relation =
                choice2("Are you any relation to Sir Galahad?", true, "Do you get lonely here on your own?", false)
            if (relation) {
                chatPlayer(quiz, "Are you any relation to Sir Galahad?")
                chatNpc(neutral, "I AM Sir Galahad.")
                chatNpc(
                    neutral,
                    "Although I've retired as a Knight, and now live as a solitary monk. Also, I prefer to be " +
                        "known as brother rather than sir now. Half a moment, your cup of tea is ready.",
                )
            } else {
                chatPlayer(quiz, "Do you get lonely out here on your own?")
                chatNpc(
                    neutral,
                    "Sometimes I do, yes. Still not many people to share my solidarity with, as most of the " +
                        "religious men around here are worshippers of Saradomin. Half a moment, your cup of tea is ready.",
                )
            }
            if (access.inv.isFull()) {
                mesbox("You don't have enough inventory space.") // Authored (not Wiki).
                return@startDialogue
            }
            access.invAdd(access.inv, NorthWestObjs.cup_of_tea)
            objbox(NorthWestObjs.cup_of_tea, "Sir Galahad gives you a cup of tea.")
            diaries.complete(player, DiaryTask.KandarinTea)
        }
    }

    /**
     * Wiki "Church organ": Play plays one of two songs. Kandarin Easy: "Play the church organ in the
     * Seers' Village church." Simplified (Authored, not Wiki): the song is a message, no music.
     */
    private suspend fun ProtectedAccess.playOrgan() {
        anim(NorthWestSeqs.organ)
        delay(4)
        mes("You play a tune on the organ.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.KandarinOrgan)
    }

    /**
     * Transcript:Bartender (Forester's Arms), standard dialogue: beer 2, meat pie 16, stew 20.
     * Kandarin Easy: "Buy a stew from the Seers' Village pub."
     */
    private suspend fun ProtectedAccess.forestersBar(npc: Npc) {
        startDialogue(npc) {
            chatNpc(happy, "Good morning, what would you like?")
            when (choice3("What do you have?", 0, "Beer please.", 1, "I don't really want anything thanks.", 2)) {
                0 -> {
                    chatPlayer(quiz, "What do you have?")
                    chatNpc(
                        happy,
                        "Well we have beer, or if you want some food, we have our home made stew and meat pies.",
                    )
                    when (
                        choice4(
                            "Beer please.", 1, "I'll try the meat pie.", 3,
                            "Could I have some stew please?", 4, "I don't really want anything thanks.", 2,
                        )
                    ) {
                        1 -> beer()
                        3 -> {
                            chatPlayer(quiz, "I'll try the meat pie.")
                            chatNpc(neutral, "Ok, that'll be 16 coins.")
                            buy(NorthWestObjs.meat_pie, 16, "You buy a nice hot meat pie.")
                        }
                        4 -> {
                            chatPlayer(quiz, "Could I have some stew please?")
                            chatNpc(neutral, "A bowl of stew, that'll be 20 coins please.")
                            if (buy(NorthWestObjs.stew, 20, "You buy a bowl of home made stew.")) {
                                diaries.complete(player, DiaryTask.KandarinStew)
                            }
                        }
                        else -> chatPlayer(neutral, "I don't really want anything thanks.")
                    }
                }
                1 -> beer()
                else -> chatPlayer(neutral, "I don't really want anything thanks.")
            }
        }
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.beer() {
        chatPlayer(quiz, "Beer please.")
        chatNpc(neutral, "One beer coming up. Ok, that'll be two coins.")
        buy(NorthWestObjs.beer, 2, "You buy a pint of beer.")
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.buy(
        obj: org.rsmod.game.type.obj.ObjType,
        price: Int,
        message: String,
    ): Boolean {
        if (access.invTotal(access.inv, NorthWestObjs.coins) < price) {
            chatPlayer(sad, "Oh dear. I don't seem to have enough money.")
            return false
        }
        if (access.inv.isFull() && access.invTotal(access.inv, NorthWestObjs.coins) > price) {
            mesbox("You don't have enough inventory space.") // Authored (not Wiki).
            return false
        }
        access.invDel(access.inv, NorthWestObjs.coins, price)
        access.invAdd(access.inv, obj)
        access.mes(message)
        return true
    }

    /**
     * The TzHaar Fight Pit's waiting-room door (2399,5176; the room lies south, up to the inner
     * door at 5168). Karamja Easy: "Attempt the TzHaar Fight Pits or Fight Cave." Simplified (the
     * minigame isn't built; Fight Pits is multiplayer): entering the waiting room counts as the
     * attempt, as the diary's solo rule allows.
     */
    private suspend fun ProtectedAccess.passFightPitDoor(door: CoordGrid) {
        val entering = player.coords.z > door.z
        telejump(CoordGrid(door.x, if (entering) door.z - 1 else door.z + 1, door.level))
        if (entering) diaries.complete(player, DiaryTask.KaramjaTzhaar)
    }

    /** Transcript:Sherlock (standard dialogue): Kandarin Easy "Speak to Sherlock". */
    private suspend fun ProtectedAccess.sherlock(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(quiz, "Hey, who're you?")
            chatNpc(neutral, "I'm Sherlock, master of clues and challenges.")
            diaries.complete(player, DiaryTask.KandarinSherlock)
            chatPlayer(quiz, "Clues and challenges?")
            chatNpc(neutral, "If you find a scroll that requires my attention, bring it to me and I shall handle it.")
            chatPlayer(happy, "I will! but...")
            chatPlayer(quiz, "You're not wearing a shirt?")
            chatNpc(neutral, "Yeah, no shirt Sherlock.....")
        }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (npc.id == NorthWestNpcs.jogre.id && c.x in 2820..2860 && c.z in 9480..9540) {
            diaries.complete(hero, DiaryTask.KaramjaJogre)
        }
        // Kandarin Easy: "Defeat one of each elemental in the workshop." (fire, earth, air, water;
        // the Elemental Workshop's own spawns, 2700-2750 x 9860-9910)
        val elemental = NorthWestNpcs.elementals.indexOfFirst { it.id == npc.id }
        if (elemental >= 0 && c.x in 2690..2750 && c.z in 9860..9915) {
            diaries.progressPart(hero, DiaryTask.KandarinElementals, elemental)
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
    val galahad = find("brother_galahad")
    /** The Elemental Workshop's: fire, earth, air, water (progressPart bits 0-3). */
    val elementals =
        listOf(find("elemental_fire"), find("elemental_earth"), find("elemental_air"), find("elemental_water"))
    val sherlock = find("sherlock")
    val foresters_bartender = find("foresters_bartender")
    /** Rellekka's Rock crabs (cache ids 100 and 102, OSRS "Rock crab"). */
    val rock_crabs = listOf(find("horror_rockcrab"), find("horror_rockcrab_small"))
}

internal object NorthWestObjs : ObjReferences() {
    val kandarin_headgear_1 = find("seers_headband_easy")
    val fremennik_sea_boots_1 = find("fremennik_boots_easy")
    val easy_lamp = find("diary_easy_lamp")
    val seaweed = find("seaweed")
    val cup_of_tea = find("cup_of_tea")
    val coins = find("coins")
    val beer = find("beer")
    val meat_pie = find("meat_pie")
    val stew = find("stew")
    val snape_grass = find("snape_grass")
}

internal object NorthWestLocs : LocReferences() {
    val seers_organ = find("kr_churchorgan")
    val fight_pit_entrance = find("tzhaar_fightpit_door_entrance")
}

internal object NorthWestSeqs : SeqReferences() {
    val organ = find("human_use_chapel_organ")
}
