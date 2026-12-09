package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Morytania Achievement Diary, Easy tier: the kill tasks, Le-sabrè's claim (Transcript:Le-sabrè)
 * and Morytania legs 1's Ecto Teleport. The other tasks are hooked where their content is:
 * Crafting (snelm), Cooking (thin snail on the Port Phasmatys range), Slayer (a task from
 * Mazchna), Tanning (Sbott), NatureSpirit (the Mort Myre gate), Ectofuntus (worship),
 * AltarPraying (the Nature Grotto), Farming (the scarecrow).
 *
 * - "Kill a Banshee in the Slayer Tower." (the hero of the death; the tower's floors).
 * - "Kill a Ghoul." (anywhere).
 * - "Kill a werewolf in its human form using the Wolfbane Dagger." (a Canifis citizen, killed with
 *   the dagger wielded).
 * - Easy perks: the legs' 2 daily Ecto Teleports (Wiki "Morytania legs 1": to 3683,9888, the
 *   slime pit beneath the Ectofuntus); ghasts' 50% ignore chance (MortMyreHazards) and the Slayer
 *   Tower's +2.5% Slayer xp (Slayer).
 */
class MorytaniaEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()
    private val leSabre by lazy {
        DiaryTaskmaster(diaries, LE_SABRE, MorytaniaObjs.legs_1, MorytaniaObjs.easy_lamp, higherTiers = listOf(mediumClaim, hardClaim, eliteClaim))
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, MorytaniaNpcs.le_sabre) { with(leSabre) { talk(it) } } }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        bindLegs()
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        when {
            npc.id == MorytaniaNpcs.banshee.id && inSlayerTower(c) ->
                diaries.complete(hero, DiaryTask.MorytaniaBanshee)
            npc.id == MorytaniaNpcs.ghoul.id -> diaries.complete(hero, DiaryTask.MorytaniaGhoul)
            // Morytania Medium: "Kill a Fever Spider on Braindeath Island." (they only live there).
            npc.id == MorytaniaNpcs.fever_spider.id -> diaries.complete(hero, DiaryTask.MorytaniaFeverSpider)
            MorytaniaNpcs.citizens.any { it.id == npc.id } &&
                hero.worn[Wearpos.RightHand.slot]?.id == MorytaniaObjs.wolfbane.id ->
                diaries.complete(hero, DiaryTask.MorytaniaWerewolf)
            // Morytania Hard: "Kill a Cave Horror." (they only live under Mos Le'Harmless).
            MorytaniaNpcs.cave_horrors.any { it.id == npc.id } -> diaries.complete(hero, DiaryTask.MorytaniaCaveHorror)
            // Morytania Elite: "Kill an Abyssal demon in the Slayer Tower."
            MorytaniaNpcs.abyssal_demons.any { it.id == npc.id } && inSlayerTower(c) ->
                diaries.complete(hero, DiaryTask.MorytaniaAbyssalDemon)
        }
    }

    /* Morytania legs 1 */

    private fun ScriptContext.bindLegs() {
        val legs = MorytaniaObjs.legs_1
        if (!onOpHeldLabel(objTypes, legs, HELD_LABEL) { ectoTeleport() }) {
            logger.warn { "Morytania legs 1: no free \"$HELD_LABEL\" op." }
        }
        val unpacked = objTypes[legs]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(WORN_LABEL, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(legs) { ectoTeleport() }
            3 -> onOpWorn3(legs) { ectoTeleport() }
            4 -> onOpWorn4(legs) { ectoTeleport() }
            5 -> onOpWorn5(legs) { ectoTeleport() }
            else -> logger.warn { "Morytania legs 1: no worn \"$WORN_LABEL\" op." }
        }
    }

    private suspend fun ProtectedAccess.ectoTeleport() {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        diaryDailyReset()
        if (wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.")
            return
        }
        val used = vars[DailyVarBits.morytania_legs_used]
        if (used >= LEGS_TELEPORTS_PER_DAY) {
            mes("Your legs have no Ectofuntus teleports left today.") // Authored (not Wiki).
            return
        }
        vars[DailyVarBits.morytania_legs_used] = used + 1
        anim(CloakSeqs.teleport)
        spotanim(CloakSpots.teleport, height = SPOT_HEIGHT)
        soundSynth(CloakSynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(SLIME_PIT, radius = 1)
        resetAnim()
        spotanim(null)
    }

    private fun wildernessLevel(coords: CoordGrid): Int {
        if (coords.x !in 2944..3391) return 0
        return when (coords.z) {
            in 3520..3967 -> (coords.z - 3520) / 8 + 1
            in 9920..10367 -> (coords.z - 9920) / 8 + 1
            else -> 0
        }
    }

    private companion object {
        const val HELD_LABEL = "Ecto Teleport"
        const val WORN_LABEL = "Ectofuntus Pit"
        const val MAX_WILDERNESS = 20
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        /** Wiki "Morytania legs 1": 2 daily teleports. */
        const val LEGS_TELEPORTS_PER_DAY = 2
        /** Wiki "Morytania legs 1" destination map (3683,9888). */
        val SLIME_PIT = CoordGrid(3683, 9888, 0)
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)

        /** The Slayer Tower's three floors (authored bounds). */
        fun inSlayerTower(c: CoordGrid): Boolean = c.level in 0..2 && c.x in 3403..3452 && c.z in 3527..3579

        val LE_SABRE =
            TaskmasterText(
                npcName = "Le-sabrè",
                rewardNoun = "set of Morytania legs",
                region = DiaryRegion.Morytania,
                whoAmI = "My name is Le Sabre and I'm the task master for the Morytania Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. Here in " +
                            "Morytania it can help you discover some quite useful things. Eventually, with " +
                            "enough exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different pairs of Morytania platelegs, which match up with the " +
                            "four levels of difficulty. Each has the same rewards as the previous level and " +
                            "some additional benefits too... which tier of",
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
                            "In addition to the easy rewards, you get 5 daily slime pit teleports and a " +
                                "built-in ghostspeak amulet. Robin in Port Phasmatys will exchange some bonemeal " +
                                "for bones for you, and you'll receive a 5% increase in Slayer",
                            "XP when on assignment in the Slayer Tower too.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you can pick double Mort Myre Fungi in " +
                                "the swamp, get more experience from burning shades, receive more runes from " +
                                "Barrows, Robin will exchange more bonemeal for",
                            "bones each day and you'll receive a 7.5% increase in Slayer XP when on assignment " +
                                "in the Slayer Tower. The disciples at the Ectofuntus will give you a bonecrusher too!",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, Robin will exchange even more bonemeal " +
                                "for bones, you'll receive a 10% increase in Slayer XP when on assignment in the " +
                                "Slayer Tower, there's a new herb farming patch on",
                            "Harmony Island, you'll receive 50% more experience when cremating shade remains and " +
                                "the experience provided by the Bonecrusher is increased too.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in Morytania so they're ticked off, then come and speak to me for " +
                        "your rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "These platelegs are a symbol of your exploration of Morytania. You can use them to " +
                            "teleport to the Slime pit beneath the Ectofuntus twice a day, there's a chance " +
                            "Ghasts will ignore you in the swamp, and you'll receive",
                        "a 2.5% increase in Slayer XP when on assignment in the Slayer Tower too.",
                    ),
                easyClaimedAfterThanks = "If you ever lose them, come back to me to reclaim them.",
                anotherBox = "Le Sabre gives you another set of Morytania legs.",
            )
    }
}

internal object MorytaniaNpcs : NpcReferences() {
    val le_sabre = find("lesabre_mort_diary")
    val banshee = find("slayer_banshee_1")
    val ghoul = find("ghoul")
    val fever_spider = find("deal_fever_spiders1")
    /** Canifis citizens: the werewolves' human forms. */
    val citizens =
        (1..8).map { find("canafis_man$it") } + (1..12).map { find("canafis_woman$it") }
    val cave_horrors =
        listOf(
            "harmless_island_cave_horror_alpha",
            "harmless_island_cave_horror_guard",
            "harmless_island_cave_horror_small_guard",
            "harmless_island_cave_horror_worker",
            "harmless_island_cave_horror_young_worker",
            "superior_cave_horror",
        ).map { find(it) }
    val abyssal_demons = listOf(find("slayer_abyssal"))
}

/** Transcript:Le-sabrè, "Medium tasks completed" ({{tmissing}} previous-tiers reply: Jarr's wording). */
private val mediumClaim by lazy {
    TierClaim(
        tier = DiaryTier.Medium,
        reward = MorytaniaObjs.legs_2,
        lamp = MorytaniaObjs.medium_lamp,
        claimAsk = "I've completed all of the medium tasks in my Morytania achievement diary!",
        previousIncomplete = "You need to complete all of the easy tasks too before I can reward you for the more difficult sets.",
        claimed =
            listOf(
                "I've upgraded your Morytania legs for you. They've now got 5 daily slime pit teleports and a built-in ghostspeak amulet. Robin in Port Phasmatys will exchange some bonemeal for bones for you, and you'll",
                "receive a 5% increase in Slayer XP when on assignment in the Slayer Tower too.",
            ),
    )
}

/** Transcript:Le-sabrè, "Hard tasks completed" ({{tmissing}} previous-tiers reply as the medium claim). */
private val hardClaim by lazy {
    TierClaim(
        tier = DiaryTier.Hard,
        reward = MorytaniaObjs.legs_3,
        lamp = MorytaniaObjs.hard_lamp,
        claimAsk = "I've completed all of the hard tasks in my Morytania achievement diary!",
        previousIncomplete =
            "You need to complete all of the easy and medium tasks too before I can reward you for the hard task set.",
        claimed =
            listOf(
                "I've upgraded your Morytania legs for you. You can now pick double Mort Myre Fungi in the swamp, get more experience from burning shades, receive more runes from Barrows, Robin will exchange more",
                "bonemeal for bones each day and you'll receive a 7.5% increase in Slayer XP when on assignment in the Slayer Tower. The disciples at the Ectofuntus have something for you too.",
            ),
    )
}

/** Transcript:Le-sabrè, "Elite tasks completed". */
private val eliteClaim by lazy {
    TierClaim(
        tier = DiaryTier.Elite,
        reward = MorytaniaObjs.legs_4,
        lamp = MorytaniaObjs.elite_lamp,
        claimAsk = "I've completed all of the elite tasks in my Morytania achievement diary!",
        previousIncomplete =
            "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite task set.",
        claimed =
            listOf(
                "I've upgraded your Morytania legs for you. Robin will exchange even more bonemeal for bones, you'll receive a 10% increase in Slayer XP when on assignment in the Slayer Tower, there's a new herb farming patch on",
                "Harmony Island, you'll receive 50% more experience when cremating shade remains and the experience provided by the Bonecrusher has been increased too.",
            ),
    )
}

internal object MorytaniaObjs : ObjReferences() {
    val legs_1 = find("morytania_legs_easy")
    val easy_lamp = find("diary_easy_lamp")
    val legs_2 = find("morytania_legs_medium")
    val medium_lamp = find("diary_med_lamp")
    val legs_3 = find("morytania_legs_hard")
    val hard_lamp = find("diary_hard_lamp")
    val legs_4 = find("morytania_legs_elite")
    val elite_lamp = find("diary_elite_lamp")
    val wolfbane = find("dagger_wolfbane")
}
