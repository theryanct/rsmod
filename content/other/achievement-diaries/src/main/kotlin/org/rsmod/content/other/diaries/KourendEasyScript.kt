package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kourend & Kebos Achievement Diary, Easy tier (skilling 2026-12-06, ported from ui's unmerged
 * 3c842d876): the sand crab kill, the Hosidius saltpetre deposits, Elise's claim
 * (Transcript:Elise) and Rada's blessing 1. The other tasks are hooked where their content is:
 * Mining (Mount Karuulm iron), Thieving (Hosidius fruit stall), GenericShopsScript (Warrens General
 * Store), VeosBoat (Land's End), AltarPraying (Kourend Castle altar), Construction (the Hosidius
 * house portal), Herblore (strength potion in The Deeper Lode), Fishing (River Molch trout; Rada's
 * blessing's extra fish), ArceuusLibrary (a customer's book handed in), Agility (a Shayzien basic
 * lap).
 *
 * Tier-reward perks (Wiki "Kourend & Kebos Diary" Easy rewards): the blessing's 3 daily Woodland
 * teleports (here) and 2% extra fish (Fishing); Xeric's talisman 1/125 from lizardmen (here);
 * Eodan's 20% off (Tanning, by the reward varbits); the Hosidius Kitchen ranges (Cooking, gated on
 * the tier). Hosidius patches never diseasing: disease is off on this server (Farming). Crabclaw
 * Isle's 5,000 fee: the isle isn't built (BACKLOG).
 *
 * - "Kill a Sandcrab." (Great Kourend and Kebos only: z 3328+, x < 2000; Varlamore's crabs share
 *   the npc type and don't count, Wiki note).
 * - Saltpetre (Wiki "Saltpetre (deposit)"): Dig with a spade, 1 saltpetre (2 with a chance of
 *   Mining level / 100), no xp. Simplified: all five deposits are placed and always active (OSRS:
 *   one at a time, moving when depleted, with Konoo digging it; Konoo isn't spawned).
 * - Rada's blessing 1 (Wiki): "Kourend Woodland" (held and worn) teleports 3 times a day
 *   (`zeah_blessing_woodland_teleport`, reset with the other diary dailies).
 */
class KourendEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()
    private val elise by lazy {
        // Kourend Medium's claim: KourendMediumScript.
        val medium = listOf(KourendMediumScript.KOUREND_MEDIUM_CLAIM, KourendHardScript.KOUREND_HARD_CLAIM, KourendHardScript.KOUREND_ELITE_CLAIM)
        DiaryTaskmaster(diaries, ELISE, KourendObjs.radas_blessing_1, KourendObjs.easy_lamp, medium)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, KourendNpcs.elise) { with(elise) { talk(it) } } }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        for (deposit in KourendLocs.saltpetre) onLocOpLabel(locTypes, deposit, "Dig") { digSaltpetre() }
        onPlayerLogin { placeDeposits() }
        bindBlessing(KourendObjs.radas_blessing_1, WOODLAND_PER_DAY)
        bindBlessing(KourendObjs.radas_blessing_2, WOODLAND_PER_DAY_MEDIUM)
        // Rada's blessing 3 (Transcript:Elise, Hard): "unlimited teleports to the Kourend Woodland".
        bindBlessing(KourendObjs.radas_blessing_3, Int.MAX_VALUE)
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (KourendNpcs.sand_crabs.any { it.id == npc.id } && c.x < KOUREND_EAST_EDGE && c.z >= KOUREND_SOUTH_EDGE) {
            diaries.complete(hero, DiaryTask.KourendSandCrab)
        }
        // Easy reward perk (Wiki): Xeric's talisman from lizardmen, brutes and shamans at 1/125, up
        // from 1/250. Simplified: the drop table's own 1/250 roll plus a second independent 1/250
        // (about 1/125.3 overall).
        if (KourendNpcs.lizardmen.any { it.id == npc.id } && diaries.claimed(hero, DiaryRegion.Kourend, DiaryTier.Easy)) {
            if (random.of(XERIC_TALISMAN_CHANCE) == 0) {
                objRepo.add(KourendObjs.xeric_talisman, c, constants.lootdrop_duration, hero)
            }
        }
    }

    /* Saltpetre */

    /**
     * The cache map has no deposits (OSRS spawns the active one by script, beside Konoo): this
     * server keeps one at each of the Wiki's five pins for good (as Monk's Friend's ladder).
     */
    private fun placeDeposits() {
        for ((i, at) in DEPOSITS.withIndex()) {
            val type = KourendLocs.saltpetre[i % KourendLocs.saltpetre.size]
            if (locRepo.findExact(at, type) != null) continue
            locRepo.add(at, type, Int.MAX_VALUE, LocAngle.North, LocShape.CentrepieceStraight)
        }
    }

    private suspend fun ProtectedAccess.digSaltpetre() {
        if (!player.hasTool(KourendObjs.spade)) {
            mes("You need a spade to dig here.") // Authored (not Wiki).
            return
        }
        if (inv.isFull() && invTotal(inv, KourendObjs.saltpetre) == 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        anim(KourendSeqs.dig)
        delay(DIG_TICKS)
        val count = if (random.of(MINING_CHANCE_OUT_OF) < player.miningLvl) 2 else 1
        invAdd(inv, KourendObjs.saltpetre, count)
        mes("You dig up some saltpetre.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.KourendSaltpetre)
    }

    /* Rada's blessing 1 */

    /** Rada's blessing 1 / 2: [perDay] daily Woodland teleports (Wiki: 3, then 5). */
    private fun ScriptContext.bindBlessing(blessing: ObjType, perDay: Int) {
        val name = objTypes[blessing].name
        if (!onOpHeldLabel(objTypes, blessing, WOODLAND_LABEL) { woodland(perDay) }) {
            logger.warn { "$name: no free \"$WOODLAND_LABEL\" op." }
        }
        val unpacked = objTypes[blessing]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(WOODLAND_LABEL, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(blessing) { woodland(perDay) }
            3 -> onOpWorn3(blessing) { woodland(perDay) }
            4 -> onOpWorn4(blessing) { woodland(perDay) }
            5 -> onOpWorn5(blessing) { woodland(perDay) }
            else -> logger.warn { "$name: no worn \"$WOODLAND_LABEL\" op." }
        }
    }

    private suspend fun ProtectedAccess.woodland(perDay: Int) {
        diaryDailyReset()
        if (vars[DailyVarBits.woodland_teleports_used] >= perDay) {
            mes("You have used up all of your Kourend Woodland teleports for today.") // Authored (not Wiki).
            return
        }
        if (wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.") // Authored (not Wiki).
            return
        }
        vars[DailyVarBits.woodland_teleports_used] = vars[DailyVarBits.woodland_teleports_used] + 1
        anim(CloakSeqs.teleport)
        spotanim(CloakSpots.teleport, height = SPOT_HEIGHT)
        soundSynth(CloakSynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(WOODLAND, radius = 2)
        resetAnim()
        spotanim(null)
    }

    private fun wildernessLevel(c: CoordGrid): Int {
        if (c.x !in 2944..3391) return 0
        return when (c.z) {
            in 3520..3967 -> (c.z - 3520) / 8 + 1
            in 9920..10367 -> (c.z - 9920) / 8 + 1
            else -> 0
        }
    }

    private companion object {
        /** Everything west of this is Zeah; Varlamore lies south of [KOUREND_SOUTH_EDGE]. */
        const val KOUREND_EAST_EDGE = 2000
        const val KOUREND_SOUTH_EDGE = 3328
        const val DIG_TICKS = 2
        /** The lizardmen's drop-table talisman rate (1/250); the perk rolls it a second time. */
        const val XERIC_TALISMAN_CHANCE = 250
        const val MINING_CHANCE_OUT_OF = 100
        const val WOODLAND_LABEL = "Kourend Woodland"
        /** Wiki "Rada's blessing 1": 3 daily teleports. */
        const val WOODLAND_PER_DAY = 3
        /** Wiki "Rada's blessing 2": 5 daily teleports. */
        const val WOODLAND_PER_DAY_MEDIUM = 5
        const val MAX_WILDERNESS = 20
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        /** The middle of the Wiki's landing area (1549-1560 x 3450-3461). */
        val WOODLAND = CoordGrid(1555, 3456, 0)
        /** Wiki "Saltpetre (deposit)" map pins. */
        val DEPOSITS =
            listOf(
                CoordGrid(1708, 3545, 0), CoordGrid(1716, 3518, 0), CoordGrid(1687, 3512, 0),
                CoordGrid(1686, 3529, 0), CoordGrid(1702, 3508, 0),
            )
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)

        /** Transcript:Elise (the Easy pages; other tiers' text for the rewards menu). */
        val ELISE =
            TaskmasterText(
                npcName = "Elise",
                rewardNoun = "Rada's blessing",
                region = DiaryRegion.Kourend,
                whoAmI = "I'm Elise, the taskmaster for the Kourend & Kebos Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In Great " +
                            "Kourend and the Kebos Lowlands, it can help you discover some quite useful things.",
                        "Eventually, with enough exploration, you'll be rewarded.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different blessings, which match up with the four levels of " +
                            "difficulty. Each has the same rewards as the previous level and some additional " +
                            "benefits too...",
                        "which tier of rewards would you like to know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks, you'll get a 2% chance of catching two fish " +
                                "at once while using the blessing. It will also provide 3 daily teleports to the " +
                                "Kourend Woodland. On top of that, you'll be able to",
                            "access Crabclaw Island for half the price, lizardmen will be more likely to drop a " +
                                "Xeric's talisman,, the people of Hosidius will protect your farming patches for " +
                                "free, you'll be able to use the Hosidius Kitchens and Eodan",
                            "in the Forthos Dungeon will now tan hide for you at 8 times the normal price down " +
                                "from 10 times.",
                        ),
                        listOf(
                            "In addition to the easy rewards, you'll get a 4% chance of catching two fish at " +
                                "once while using the blessing. It will also provide 5 daily teleports to the " +
                                "Kourend Woodland. On top of that, you'll have a 5% chance to",
                            "mine two dense essence blocks at once, Thirus will give you 20 free Dynamite per " +
                                "day and Eodan in the Forthos Dungeon will now tan hide for you at 6 times the " +
                                "normal price down from 8 times.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you'll get a 6% chance of catching " +
                                "two fish at once while using the blessing. It will also provide unlimited " +
                                "teleports to the Kourend Woodland and 3 daily teleports to Mount",
                            "Karuulm. On top of that, Captain Cleive will show you how to use a Slayer helmet " +
                                "in place of a Shayzien helm, you'll get a 5% increase in yield from the " +
                                "Hosidius and Farming Guild Herb patches, Thirus will give you 40",
                            "free Dynamite per day and Eodan in the Forthos Dungeon will now tan hide for you " +
                                "at 4 times the normal price down from 6 times. Tyss at the Dark Altar will give " +
                                "you an ash sanctifier too!",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, you'll get an 8% chance of catching " +
                                "two fish at once while using the blessing. It will also provide unlimited " +
                                "teleports to the Kourend Woodland and to Mount Karuulm. On top of",
                            "that, Konar quo Maten will give you 20 Slayer Points per task rather than 18, " +
                                "you'll be 10% less likely to burn food at the Hosidius City Kitchens, you'll " +
                                "get 10% more Blood runes when Runecrafting, you'll no longer",
                            "need to wear heat protection inside of the Karuulm Slayer Dungeon, Thirus will " +
                                "give you 80 free Dynamite per day, Eodan in the Forthos Dungeon will now tan " +
                                "hide for you at 2 times the normal price down",
                            "from 4 times and the experience provided by the ash sanctifier is increased too.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in Kourend & Kebos area so they're ticked off, then come and " +
                        "speak to me for your rewards.",
                claimSpaceLine = null,
                easyClaimed =
                    listOf(
                        "This blessing is a symbol of your exploration of Great Kourend and the Kebos " +
                            "Lowlands. You now have a 2% chance of catching two fish at once while using the " +
                            "blessing. It also provides 3 daily teleports to the",
                        "Kourend Woodland. On top of that, you can access Crabclaw Island for half the price, " +
                            "lizardmen are more likely to drop a Xeric's talisman, the people of Hosidius will " +
                            "protect your farming patches for free, you'll be able",
                        "to use the Hosidius Kitchens and Eodan in the Forthos Dungeon will now tan hide for " +
                            "you at 8 times the normal price down from 10 times.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your blessing, come back to me to reclaim it.",
                anotherFull = "Not unless you free up some space.",
                questionAsk = "I have a question about my Achievement Diary.",
                tierOptions =
                    listOf("easy", "medium", "hard", "elite").map { "Tell me more about the $it rewards please." },
                // The transcript gives the Easy, Hard and Elite asks; the Medium one follows them.
                tierAsk = { "Tell me more about the $it rewards please." },
            )
    }
}

internal object KourendNpcs : NpcReferences() {
    val elise = find("elise_kourend_kebos_diary")
    val sand_crabs = listOf(find("zeah_sandcrab"), find("zeah_sandcrab_small"))
    /** The lizardmen whose drop tables hold Xeric's talisman (drop_tables.tsv). */
    val lizardmen =
        listOf(
            find("zeah_lizardman_1_vn"), find("zeah_lizardman_1_vp"), find("zeah_lizardman_2_vn"),
            find("zeah_lizardman_2_vp"), find("zeah_lizardman_3_vn"), find("zeah_lizardman_3_vp"),
            find("molch_lizardman_1"), find("molch_lizardbrute_1"), find("molch_lizardshaman_1"),
            find("akd_egg_lizardman"),
        )
}

internal object KourendLocs : LocReferences() {
    /** Wiki "Saltpetre (deposit)": the four deposit looks (27433-27436). */
    val saltpetre =
        listOf(
            find("hosidius_saltpetre_1"), find("hosidius_saltpetre_2"),
            find("hosidius_saltpetre_3"), find("hosidius_saltpetre_4"),
        )
}

internal object KourendObjs : ObjReferences() {
    val radas_blessing_1 = find("zeah_blessing_easy")
    val radas_blessing_2 = find("zeah_blessing_medium")
    val radas_blessing_3 = find("zeah_blessing_hard")
    val easy_lamp = find("diary_easy_lamp")
    val saltpetre = find("hosidius_saltpetre")
    val spade = find("spade")
    val xeric_talisman = find("xeric_talisman_empty")
}

internal object KourendSeqs : SeqReferences() {
    val dig = find("human_dig")
}
