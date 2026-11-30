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
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert, Morytania and Western Provinces Achievement Diaries, Easy tier (skilling): the kill
 * tasks. The others are hooked where their content is (Mining, Tanning, Slayer, Nature Spirit's
 * swamp gate, the Prayer altars, Pyramid Plunder, ...).
 *
 * - "Kill a Ghoul." (anywhere)
 * - "Kill a Banshee in the Slayer Tower." (the tower's banshees, 3405-3455 x 3530-3580)
 * - "Kill a werewolf in its human form using the Wolfbane Dagger." (Canifis' citizens, killed
 *   with the dagger wielded)
 * - "Kill a Terrorbird in the Terrorbird enclosure." (the Gnome Stronghold's, 2370-2390 x
 *   3425-3445)
 */
class SouthWestEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val jarr by lazy { DiaryTaskmaster(diaries, JARR, SouthWestObjs.desert_amulet_1, SouthWestObjs.easy_lamp) }
    private val lesabre by lazy { DiaryTaskmaster(diaries, LE_SABRE, SouthWestObjs.morytania_legs_1, SouthWestObjs.easy_lamp) }
    private val elder by lazy { DiaryTaskmaster(diaries, ELDER_GNOME_CHILD, SouthWestObjs.western_banner_1, SouthWestObjs.easy_lamp) }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, SouthWestNpcs.jarr) { with(jarr) { talk(it) } }
            default(npcTypes, SouthWestNpcs.lesabre) { with(lesabre) { talk(it) } }
            default(npcTypes, SouthWestNpcs.elder_gnome_child) { with(elder) { talk(it) } }
        }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        // Western Provinces Easy: "Collect a swamp toad at the Gnome Stronghold." (Wiki: only the
        // swamp pen's, north-west of the Grand Tree: 2405-2425 x 3505-3520)
        onEvent<ObjTakenEvent> {
            if (obj == SouthWestObjs.swamp_toad.id && at.x in 2400..2430 && at.z in 3500..3525) {
                diaries.complete(player, DiaryTask.WesternSwampToad)
            }
        }
        onLocOpLabel(locTypes, SouthWestLocs.novice_gangplank, "Cross") { boardNoviceLander() }
    }

    /**
     * Pest Control's novice lander (combat 40, Wiki). Western Provinces Easy: "Complete a novice
     * game of Pest Control." Pest Control is multiplayer and not built: boarding the novice lander
     * counts (the diary solo rule, as the Fishing Trawler's boarding does).
     */
    private fun ProtectedAccess.boardNoviceLander() {
        if (player.combatLevel < NOVICE_COMBAT) {
            mes("You need a combat level of $NOVICE_COMBAT to board this lander.") // Authored (not Wiki).
            return
        }
        mes("You board the lander, but the Void Knights aren't sending anyone out today.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.WesternNovicePestControl)
    }

    private fun killed(npc: Npc, hero: Player) {
        val id = npc.type.id
        val c = npc.coords
        when {
            id == SouthWestNpcs.ghoul.id -> diaries.complete(hero, DiaryTask.MorytaniaGhoul)
            // Desert Easy: "Kill a Vulture."
            SouthWestNpcs.vultures.any { it.id == id } -> diaries.complete(hero, DiaryTask.DesertVulture)
            id == SouthWestNpcs.banshee.id && c.x in 3405..3455 && c.z in 3530..3580 ->
                diaries.complete(hero, DiaryTask.MorytaniaBanshee)
            SouthWestNpcs.canifis_citizens.any { it.id == id } &&
                SouthWestObjs.wolfbane in hero.worn ->
                diaries.complete(hero, DiaryTask.MorytaniaWerewolf)
            SouthWestNpcs.terrorbirds.any { it.id == id } && c.x in 2368..2392 && c.z in 3424..3446 ->
                diaries.complete(hero, DiaryTask.WesternTerrorbird)
        }
    }

    private companion object {
        /** Transcript:Jarr (the Easy pages; other tiers' text for the rewards menu). */
        val JARR =
            TaskmasterText(
                npcName = "Jarr",
                rewardNoun = "amulet",
                region = DiaryRegion.Desert,
                whoAmI = "I'm Jarr, the taskmaster for the Kharidian Desert Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the Kharidian " +
                            "Desert it can help you discover some quite useful things. Eventually, with enough " +
                            "exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Desert amulets, which match up with the four levels of " +
                            "difficulty. Each has the same rewards as the previous level and some additional " +
                            "benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Desert, you can charge a Pharaoh's " +
                                "sceptre with 10 charges, Simon Templeton will purchase artefacts in banknote " +
                                "form and Desert goat horns are dropped as notes.",
                        ),
                        listOf(
                            "In addition to the easy rewards, you can charge a Pharaoh's sceptre with 25 charges " +
                                "and the amulet will teleport you to Nardah once per day.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you can charge a Pharaoh's sceptre with " +
                                "50 charges, you can adjust your Camulet to teleport you above the temple and the " +
                                "Nardah herbalist will create unfinished potions",
                            "for you, as well as cleaning noted herbs for the usual herb cleaning fee.",
                            "All your rides on a magic carpet are free and you'll receive extra Agility experience " +
                                "from the Pollnivneach rooftop course.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, you can charge a Pharaoh's sceptre with " +
                                "100 charges, the amulet will protect you from desert heat at all times, a " +
                                "shortcut opens up in the Kalphite hive and the amulet will",
                            "teleport you to Nardah and the kalphite hive to the East of the Shantay Pass as much as " +
                                "you desire. You'll also get completely free passage through the Shantay passes " +
                                "here and at the Ruins of Unkah.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Desert so they're ticked off, then come and speak to me for " +
                        "your rewards.",
                claimSpaceLine = null,
                easyClaimed =
                    listOf(
                        "This amulet is a symbol of your exploration of the Kharidian Desert. You can now charge a " +
                            "Pharaoh's sceptre with 10 charges, Simon Templeton will purchase artefacts in " +
                            "banknote form and Desert goat horns are",
                        "dropped as notes.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your amulet, come back to me to reclaim it.",
            )

        /** Transcript:Le-sabrè (the Easy pages; other tiers' text for the rewards menu). */
        val LE_SABRE =
            TaskmasterText(
                npcName = "Le Sabre",
                rewardNoun = "set of Morytania legs",
                region = DiaryRegion.Morytania,
                whoAmI = "My name is Le Sabre and I'm the task master for the Morytania Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. Here in Morytania it " +
                            "can help you discover some quite useful things. Eventually, with enough " +
                            "exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different pairs of Morytania platelegs, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of",
                        "rewards would you like to know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in Morytania, your legs can teleport to the " +
                                "Slime pit beneath the Ectofuntus twice a day, there's a chance Ghasts will " +
                                "ignore you in the swamp, and you'll receive a 2.5%",
                            "increase in Slayer XP when on assignment in the Slayer Tower too.",
                        ),
                        listOf(
                            "In addition to the easy rewards, you get 5 daily slime pit teleports and a built-in " +
                                "ghostspeak amulet. Robin in Port Phasmatys will exchange some bonemeal for bones " +
                                "for you, and you'll receive a 5% increase in Slayer",
                            "XP when on assignment in the Slayer Tower too.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you can pick double Mort Myre Fungi in the " +
                                "swamp, get more experience from burning shades, receive more runes from Barrows, " +
                                "Robin will exchange more bonemeal for",
                            "bones each day and you'll receive a 7.5% increase in Slayer XP when on assignment in " +
                                "the Slayer Tower. The disciples at the Ectofuntus will give you a bonecrusher too!",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, Robin will exchange even more bonemeal for " +
                                "bones, you'll receive a 10% increase in Slayer XP when on assignment in the Slayer " +
                                "Tower, there's a new herb farming patch on",
                            "Harmony Island, you'll receive 50% more experience when cremating shade remains and the " +
                                "experience provided by the Bonecrusher is increased too.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in Morytania so they're ticked off, then come and speak to me for your " +
                        "rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "These platelegs are a symbol of your exploration of Morytania. You can use them to teleport " +
                            "to the Slime pit beneath the Ectofuntus twice a day, there's a chance Ghasts will " +
                            "ignore you in the swamp, and you'll receive",
                        "a 2.5% increase in Slayer XP when on assignment in the Slayer Tower too.",
                    ),
                easyClaimedAfterThanks = "If you ever lose them, come back to me to reclaim them.",
                anotherAsk = "Can I have another set of Morytania legs?",
                anotherBox = "Le Sabre gives you another set of Morytania legs.",
                greeting = "Hello, welcome to Morytania!",
                byeLine = "See you later!",
            )

        /** Transcript:Elder Gnome child (the Easy pages; other tiers' text for the rewards menu). */
        val ELDER_GNOME_CHILD =
            TaskmasterText(
                npcName = "Elder Gnome child",
                rewardNoun = "banner",
                region = DiaryRegion.Western,
                whoAmI =
                    "I'm the eldest of the Gnome children and master of tasks for the Western Provinces " +
                        "Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the Western " +
                            "Provinces it can help you discover some quite useful things. Eventually, with " +
                            "enough exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Western banners, which match up with the four levels of " +
                            "difficulty. Each has the same rewards as the previous level and some additional " +
                            "benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Western Diary, you have a 25% chance of " +
                                "2 Chompy birds appearing when hunting and Rantz will provide you with 25 free " +
                                "ogre arrows every day.",
                        ),
                        listOf(
                            "In addition to the easy rewards, the Crystal saw will last for twice as long before " +
                                "reverting to seed, you have a 50% chance of 2 Chompy birds appearing when hunting " +
                                "and Rantz will provide you with 50 free ogre",
                            "arrows every day.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, Ilfeen of the Elves can enchant your " +
                                "crystal seed into a Halberd, a locked door under Ape Atoll becomes unlocked, The " +
                                "Void Knights can upgrade your Void armour, the",
                            "Hunter master in the Feldip hills will allow you to hunt in his private hunting ground, " +
                                "teleport crystals can now hold 5 charges, Rantz will provide you with 100 ogre " +
                                "arrows every day and the banner will teleport you",
                            "Piscatoris once per day.",
                        ),
                        // The transcript's "has not completed Monkey Madness II" variant (MM2 isn't built).
                        listOf(
                            "In addition to the previous tiers of rewards, two Chompy birds will always appear and " +
                                "they have a chance of dropping a pet, Nieve will reward your slayer assignments " +
                                "with more points and Rantz will provide",
                            "you with 150 free ogre arrows every day. The banner will teleport you to Piscatoris as " +
                                "much as you desire and you may resurrect once per day while battling Zulrah.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Western provinces so they're ticked off, then come and speak to " +
                        "me for your rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "This banner is a symbol of your exploration of the Western Provinces. You now have a 25% " +
                            "chance of 2 Chompy birds appearing when hunting and Rantz will provide you with 25 " +
                            "free ogre arrows every day.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your banner, come back to me to reclaim it.",
                anotherBox = "The child-shaped entity gives you another banner.",
                byeLine = "Goodbye adventurer.",
                claimName = "Western",
            )
    }
}

private const val NOVICE_COMBAT = 40

internal object SouthWestLocs : LocReferences() {
    val novice_gangplank = find("pest_lander_gangplank")
}

internal object SouthWestNpcs : NpcReferences() {
    val vultures = listOf(find("rag_vulture"), find("rag_vulture_flying"))
    val jarr = find("jarr_desert_diary")
    val lesabre = find("lesabre_mort_diary")
    val elder_gnome_child = find("western_gnome_child_diary")
    val ghoul = find("ghoul")
    val banshee = find("slayer_banshee_1")
    /** Canifis' werewolves in human form (Wiki "Werewolf": the citizens of Canifis). */
    val canifis_citizens =
        (1..8).map { find("canafis_man$it") } + (1..12).map { find("canafis_woman$it") }
    val terrorbirds = listOf(find("terrorbird"), find("terrorbird2"), find("terrorbird3"))
}

internal object SouthWestObjs : ObjReferences() {
    val wolfbane = find("dagger_wolfbane")
    val swamp_toad = find("swamp_toad")
    val desert_amulet_1 = find("desert_amulet_easy")
    val morytania_legs_1 = find("morytania_legs_easy")
    val western_banner_1 = find("western_banner_easy")
    val easy_lamp = find("diary_easy_lamp")
}
