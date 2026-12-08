package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.basePrayerLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wilderness Achievement Diary, Easy tier (ui 2026-11-30, P2b): the kill / pickup / equip tasks,
 * the Demonic Ruins' prayer restoration, the Lesser Fanatic's
 * claim (Transcript:Lesser Fanatic) and Lundail's free runes (Transcript:Lundail). The other tasks
 * are hooked where their content is: MagicUtilityScript (Low Alchemy at the Fountain of Rune),
 * WildernessAccess (Edgeville / Ardougne lever), AltarPraying (Chaos Temple altar), Runecraft /
 * Abyss (the chaos altar ruins and rift), Mining (iron), EnterTheAbyss (the Mage of Zamorak), the
 * bosses' BossArenaScript (the King Black Dragon lair's entry lever).
 *
 * - "Kill a Mammoth in the Wilderness." / "Kill an Earth Warrior in the Wilderness beneath
 *   Edgeville." (the hero of the death, inside the Wilderness bounds).
 * - "Collect 5 Red spiders' eggs from the Wilderness." (each Take in the Wilderness counts, as the
 *   Wiki notes: dropped and retaken eggs count too).
 * - "Equip any team cape in the Wilderness." (equipping, not entering with one on).
 * - Demonic Ruins (Wiki "Demonic Ruins"): 1 prayer point per 5 ticks inside 3272-3303 x 3872-3895;
 *   the task is the first point actually restored.
 * - Lundail's "Claim-runes": 40 of one random catalytic rune a day once the Easy reward is claimed.
 * - Wilderness sword 1: always slashes webs (WildernessAccess).
 */
class WildernessEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val clock: MapClock,
    private val objTypes: ObjTypeList,
    private val shops: Shops,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val fanatic by lazy {
        DiaryTaskmaster(
            diaries,
            LESSER_FANATIC,
            WildernessObjs.wilderness_sword_1,
            WildernessObjs.easy_lamp,
            higherTiers = listOf(MEDIUM_CLAIM, HARD_CLAIM, ELITE_CLAIM),
        )
    }
    /** transient: only gates the ruins' entry message; the restore itself reads coords each tick. */
    private val inRuins = HashSet<Int>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, WildernessNpcs.lesser_fanatic) { with(fanatic) { talk(it) } }
            default(npcTypes, WildernessNpcs.lundail) { lundail(it) }
            default(npcTypes, WildernessNpcs.emblem_trader) { emblemTrader(it) }
        }
        onOpNpc4(WildernessNpcs.lundail) { claimRunes(it.npc) }
        onOpNpc3(WildernessNpcs.emblem_trader) { emblemRewards(it.npc) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        onEvent<HeldEquipEvents.WearposChange> { equipped(player, wearpos, objType) }
        onEvent<GameLifecycle.LateCycle> { ruinsTick() }
    }

    private fun killed(npc: Npc, hero: Player) {
        if (!inWilderness(npc.coords)) return
        if (npc.id == WildernessNpcs.mammoth.id) diaries.complete(hero, DiaryTask.WildernessMammoth)
        // Beneath Edgeville: the Edgeville Dungeon's Wilderness part (z 9920+).
        if (npc.id == WildernessNpcs.earth_warrior.id && npc.coords.z >= DUNGEON_Z) {
            diaries.complete(hero, DiaryTask.WildernessEarthWarrior)
        }
        // Medium: "Kill a Green Dragon." (in the Wilderness, per the Wiki note), "Kill an Ankou in
        // the Wilderness.", "Kill a Bloodveld in the Wilderness Godwars Dungeon." (its cave, z 9920+;
        // the main God Wars Dungeon's bloodvelds are outside these bounds).
        if (npc.id in WildernessNpcs.green_dragons) diaries.complete(hero, DiaryTask.WildernessGreenDragon)
        if (npc.id == WildernessNpcs.ankou.id) diaries.complete(hero, DiaryTask.WildernessAnkou)
        if (npc.id == WildernessNpcs.gwd_bloodveld.id && npc.coords.z >= DUNGEON_Z) {
            diaries.complete(hero, DiaryTask.WildernessBloodveld)
        }
        // Hard: "Kill a Lava Dragon.", "Kill the Chaos Elemental.", "Kill the Crazy Arc., Chaos
        // Fanatic & Scorpia." (one part each), "Kill a Spiritual warrior in the Wilderness Godwars
        // Dungeon."; Elite: "Slay a spiritual mage inside the wilderness Godwars Dungeon." (its
        // cave, z 9920+: the main God Wars Dungeon is outside these bounds).
        if (npc.id == WildernessNpcs.lava_dragon.id) diaries.complete(hero, DiaryTask.WildernessLavaDragon)
        if (npc.id == WildernessNpcs.chaos_elemental.id) diaries.complete(hero, DiaryTask.WildernessChaosElemental)
        val boss = WildernessNpcs.three_bosses.indexOf(npc.id)
        if (boss >= 0) diaries.progressPart(hero, DiaryTask.WildernessThreeBosses, part = boss, parts = 3)
        // Elite: "Kill Callisto, Venenatis & Vet'ion." (one part each; Vet'ion's real death is his
        // enraged vetion_2 form; the singles-plus Artio, Spindel and Calvar'ion do not count).
        val wildyBoss = WildernessNpcs.wildy_bosses.indexOf(npc.id)
        if (wildyBoss >= 0) diaries.progressPart(hero, DiaryTask.WildernessWildyBosses, part = wildyBoss, parts = 3)
        if (npc.coords.z >= DUNGEON_Z) {
            if (npc.id in WildernessNpcs.spiritual_warriors) diaries.complete(hero, DiaryTask.WildernessSpiritualWarrior)
            if (npc.id in WildernessNpcs.spiritual_mages) diaries.complete(hero, DiaryTask.WildernessSpiritualMage)
        }
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        if (obj == WildernessObjs.red_spiders_eggs.id && inWilderness(at)) {
            diaries.progress(player, DiaryTask.WildernessSpiderEggs, need = 5)
        }
    }

    private fun equipped(player: Player, wearpos: Wearpos, type: UnpackedObjType) {
        if (wearpos != Wearpos.Back || type.internalName?.startsWith(TEAM_CAPE_PREFIX) != true) return
        // WearposChange also fires on unequip: credit only a cape that is now worn.
        if (player.worn[Wearpos.Back.slot]?.id != type.id) return
        if (inWilderness(player.coords)) diaries.complete(player, DiaryTask.WildernessTeamCape)
    }

    /* Demonic Ruins */

    private fun ruinsTick() {
        val restore = clock.cycle % RUINS_TICKS == 0
        for (player in players) {
            val c = player.coords
            val inside = c.level == 0 && c.x in RUINS_X && c.z in RUINS_Z
            val uid = player.uid.packed
            if (!inside) {
                inRuins.remove(uid)
                continue
            }
            if (inRuins.add(uid)) {
                player.mes("A dark and ancient energy is emitted from the ruins granting you faster prayer restoration.")
            }
            if (restore && player.prayerLvl < player.basePrayerLvl) {
                player.statHeal(stats.prayer, constant = 1, percent = 0)
                diaries.complete(player, DiaryTask.WildernessDemonicRuins)
            }
        }
    }

    /* Lundail (Transcript:Lundail) */

    /*
     * The Emblem Trader in Edgeville (Transcript:Emblem Trader, "Outside Daimon's Crater"). The
     * Medium task "Talk to the Emblem Trader in Edgeville about emblems." is his opening question
     * about emblems. Not built: the PK skull option and the Skull op (no skull system).
     */
    private suspend fun ProtectedAccess.emblemTrader(npc: Npc) {
        startDialogue(npc) {
            chatNpc(
                quiz,
                "Don't suppose you've come across any strange emblems or artefacts along your journey? " +
                    "Ancient artefacts?",
            )
            chatPlayer(neutral, "Nothing to report now.")
            diaries.complete(player, DiaryTask.WildernessEmblemTrader)
            chatNpc(neutral, "If you find any, please bring them to me. I am happy to offer rewards for such items.")
            when (choice2("Let's trade for rewards.", 0, "I'll leave you alone.", 1)) {
                0 -> {
                    chatPlayer(neutral, "Let's trade for rewards.")
                    emblemNoRewards()
                }
                else -> chatPlayer(neutral, "I'll leave you alone.")
            }
        }
    }

    private suspend fun ProtectedAccess.emblemRewards(npc: Npc) {
        startDialogue(npc) { emblemNoRewards() }
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.emblemNoRewards() {
        chatNpc(neutral, "I don't carry rewards out here, it is far too dangerous.")
        chatNpc(neutral, "Meet me in Daimon's Crater if you would like to buy rewards.")
    }

    private suspend fun ProtectedAccess.lundail(npc: Npc) {
        var shop = false
        var claim = false
        startDialogue(npc) {
            chatNpc(happy, "Hello there. How can I help you, brave adventurer?")
            when (
                choice3(
                    "What are you selling?", 0,
                    "What's that big old building above us?", 1,
                    "Claim free runes.", 2,
                )
            ) {
                0 -> {
                    chatPlayer(quiz, "What are you selling?")
                    chatNpc(
                        happy,
                        "I sell rune stones. I've got some good stuff, some really powerful little rocks. " +
                            "Take a look.",
                    )
                    shop = true
                }
                1 -> {
                    chatPlayer(quiz, "What's that big old building above us?")
                    chatNpc(
                        neutral,
                        "That, my friend, is the mage battle arena. Top mages come from all over Gielinor to " +
                            "compete in the arena.",
                    )
                    chatPlayer(neutral, "Wow.")
                    chatNpc(neutral, "Few return, most get fried, hence the smell.")
                    chatPlayer(neutral, "Hmmm.. I did notice.")
                }
                else -> claim = true
            }
        }
        if (shop) openRuneShop()
        if (claim) claimRunes(npc)
    }

    private fun ProtectedAccess.openRuneShop() {
        // Wiki store "Lundail's Arena-side Rune Shop." (shops.tsv: sell 100%, buy 60%, delta 0.1%).
        shops.open(
            player = player,
            title = "Lundail's Arena-side Rune Shop.",
            shopInv = WildernessInvs.lundail_shop,
            buyPercentage = 100.0,
            sellPercentage = 60.0,
            changePercentage = 0.1,
        )
    }

    private suspend fun ProtectedAccess.claimRunes(npc: Npc) {
        diaryDailyReset()
        val rune = WildernessObjs.free_runes[random.of(WildernessObjs.free_runes.size)]
        startDialogue(npc) {
            when {
                !diaries.claimed(player, DiaryRegion.Wilderness, DiaryTier.Easy) ->
                    chatNpc(
                        neutral,
                        "You'll need to have completed the Easy Wilderness Achievement Diary to qualify for " +
                            "free runes.",
                    )
                access.vars[DailyVarBits.lundail_claimed] != 0 ->
                    chatNpc(
                        neutral,
                        "You've already claimed your free runes today. Come back tomorrow for some more.",
                    )
                access.inv.isFull() && access.invTotal(access.inv, rune) == 0 ->
                    chatNpc(neutral, "You need more free space before you can claim your free runes.")
                else -> {
                    // Wiki "Lundail": 40 a day with the Easy reward, 80 with the Medium.
                    val amount =
                        if (diaries.claimed(player, DiaryRegion.Wilderness, DiaryTier.Medium)) FREE_RUNES_MEDIUM else FREE_RUNES_EASY
                    access.vars[DailyVarBits.lundail_claimed] = 1
                    access.invAdd(access.inv, rune, amount)
                    chatNpc(happy, "There you go. Come back tomorrow for some more!")
                    val name = objTypes[rune].name.removeSuffix(" rune").lowercase()
                    objbox(rune, "Lundail hands you $amount free $name runes.")
                }
            }
        }
    }

    private companion object {
        const val RUINS_TICKS = 5
        const val DUNGEON_Z = 9920
        const val TEAM_CAPE_PREFIX = "wilderness_cape_"
        /** Wiki "Lundail": 40 runes a day at Easy. */
        const val FREE_RUNES_EASY = 40
        const val FREE_RUNES_MEDIUM = 80

        /** Transcript:Lesser Fanatic, "Medium tasks completed". */
        val MEDIUM_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Medium,
                reward = WildernessObjs.wilderness_sword_2,
                lamp = WildernessObjs.medium_lamp,
                claimAsk = "I've completed all of the medium tasks in my Wilderness Achievement Diary!",
                previousIncomplete =
                    "You need to complete all of the easy tasks too before I can reward you for the more " +
                        "difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Wilderness Sword for you. Mandrith will give you a 20% discount off " +
                            "entry to the Resource Area, you'll cut Ents faster, you can access a shortcut in the " +
                            "deep Wilderness dungeon. You'll also",
                        "receive increase rewards from the chests in Rogues' Castle, and you can also now own 4 " +
                            "ecumenical keys and receive 80 runes a day from Lundail.",
                    ),
            )
        }
        /** Transcript:Lesser Fanatic, "Hard tasks completed". */
        val HARD_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Hard,
                reward = WildernessObjs.wilderness_sword_3,
                lamp = WildernessObjs.hard_lamp,
                claimAsk = "I've completed all of the hard tasks in my Wilderness Achievement Diary!",
                previousIncomplete =
                    "You need to complete all of the easy and medium tasks too before I can reward you for the " +
                        "more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Wilderness Sword for you. It can now teleport you to the Fountain of " +
                            "Rune once per day.",
                        "You'll also get 50% more lava shards when grinding scales and even cheaper access to the " +
                            "Resource Area.",
                        "You can now own 5 ecumenical keys, and Lundail will give you 120 free runes each day.",
                        "You can also telegrab Wine of Zamorak from spanws in the Wilderness in banknote for, and " +
                            "control which Obelisk you want to travel to.",
                        "You'll also receive further increased rewards from the chests in Rogues' Castle. Finally, " +
                            "I'll be willing to buy ecumenical keys off you for 61,500 coins each.",
                        "Finally, you can now access the lairs of Artio, Spindel and Calvar'ion, three fearsome " +
                            "Wilderness bosses, without requiring a Slayer assignment.",
                    ),
            )
        }
        /** Transcript:Lesser Fanatic, "Elite tasks completed". */
        val ELITE_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Elite,
                reward = WildernessObjs.wilderness_sword_4,
                lamp = WildernessObjs.elite_lamp,
                claimAsk = "I've completed all of the elite tasks in my Wilderness achievement diary!",
                previousIncomplete =
                    "You need to complete all of the easy, medium and hard tasks too before I can reward you for " +
                        "the elite task set.",
                granted = "I can see that, well done! You've completed all of the tasks in the Wilderness! Here's your reward!",
                claimed =
                    listOf(
                        "I've upgraded your Wilderness Sword for you. Access to the Resource Area is now free and " +
                            "the sword will now give you unlimited teleports to the Fountain of Rune. All dragon bone " +
                            "drops in the Wilderness are now",
                        "noted and Lundail will give you 200 free runes per day and the rate at which you catch " +
                            "Dark Crabs has been increased.",
                    ),
            )
        }
        /** Wiki "Demonic Ruins": the 24x32 restoration area (3272-3303 x 3872-3895). */
        val RUINS_X = 3272..3303
        val RUINS_Z = 3872..3895

        /** Surface Wilderness (x 2944-3391, z 3520-3967) and its dungeons (z 9920-10367). */
        fun inWilderness(c: CoordGrid): Boolean = c.x in 2944..3391 && (c.z in 3520..3967 || c.z in 9920..10367)

        /** Transcript:Lesser Fanatic (the Easy pages; other tiers' text for the rewards menu). */
        val LESSER_FANATIC =
            TaskmasterText(
                npcName = "Lesser Fanatic",
                rewardNoun = "sword",
                region = DiaryRegion.Wilderness,
                whoAmI = "I'm Jeffery, the taskmaster for the Wilderness Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the " +
                            "Wilderness it can help you discover some quite useful things. Eventually, with " +
                            "enough exploration, the inhabitants will reward you.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Wilderness Swords, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Wilderness, you can speak to Lundail " +
                                "at the Mage Arena every day to receive 40 free runes and you can teleport to " +
                                "either Edgeville or Ardougne from the Wilderness lever.",
                        ),
                        listOf(
                            "In addition to the easy rewards, Mandrith will give you a 20% discount off entry " +
                                "to the Resource Area, you'll cut Ents faster, you can access a shortcut in the " +
                                "deep Wilderness dungeon. You can also own 4 ecumenical",
                            "keys at once and receive 80 runes a day from Lundail, and you can find loot in the " +
                                "chests at the Rogues' Castle. Finally, you can access the lairs of Callisto, " +
                                "Venenatis and Vet'ion, three fearsome Wilderness",
                            "bosses.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, the sword can teleport you to the " +
                                "Fountain of Rune once per day, you'll get 50% more lava shards when grinding " +
                                "scales and even cheaper access to the Resource Area.",
                            "You can own 5 ecumenical keys, Lundail will give you 120 free runes each day, and " +
                                "you'll get increased loot from the chests at the Rogues' Castle. You can also " +
                                "telegrab Wine of Zamorak from spawns in the",
                            "Wilderness in banknote form, and control which Obelisk you want to travel to. Also, " +
                                "I'll be willing to buy ecumenical keys off you for 61,500 coins each. Finally, " +
                                "you can access the lairs of Artio, Spindel and Calvar'ion,",
                            "three fearsome Wilderness bosses.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, access to the Resource Area is free " +
                                "and the sword will now give you unlimited teleports to the Fountain of Rune. " +
                                "All dragon bone drops in the Wilderness become noted and",
                            "Lundail will give you 200 free runes per day and the rate at which you catch Dark " +
                                "Crabs is increased.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Wilderness so they're ticked off, then come and speak to " +
                        "me for your rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "This sword is a symbol of your exploration of the Wilderness. Speak to Lundail at the " +
                            "Mage Arena every day to receive 40 free runes and you can teleport to either " +
                            "Edgeville or Ardougne from the Wilderness lever.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your sword, come back to me to reclaim it.",
                anotherBox = "Jeffery gives you another sword.",
            )
    }
}

internal object WildernessNpcs : NpcReferences() {
    val lesser_fanatic = find("lesser_fanatic_diary")
    /** Lundail (Mage Arena bank): Talk-to, Trade, Claim-runes. */
    val lundail = find("magearena_runeshop")
    val mammoth = find("wilderness_mammoth")
    val earth_warrior = find("earthwarrior")
    val ankou = find("wilderness_ankou")
    /** Edgeville, north of the bank: Talk-to, Rewards (op 3), Skull (op 5). */
    val emblem_trader = find("emblem_trader")
    val gwd_bloodveld = find("godwars_bloodveld")
    /** The Wilderness green dragons' types (Wiki: any of them counts; not the Myths' Guild ones). */
    private val greens =
        listOf(find("green_dragon"), find("green_dragon2"), find("green_dragon3"), find("green_dragon4"), find("green_dragon5"))
    val green_dragons: Set<Int> by lazy { greens.map { it.id }.toSet() }
    /** The Lava Dragon Isle's type (the only one spawned). */
    val lava_dragon = find("lava_dragon")
    val chaos_elemental = find("chaoselemental")
    /** Wilderness Hard 7's parts, in task order: Crazy archaeologist, Chaos Fanatic, Scorpia. */
    private val bosses = listOf(find("crazy_archaeologist"), find("chaos_fanatic"), find("scorpia"))
    val three_bosses: List<Int> by lazy { bosses.map { it.id } }
    private val wildyBossTypes = listOf(find("callisto"), find("venenatis"), find("vetion_2"))
    val wildy_bosses: List<Int> by lazy { wildyBossTypes.map { it.id } }
    /** The Wilderness GWD spawns every god's spirituals (Wiki LocLine pins, world 12-08). */
    private val spiritualWarriorTypes =
        listOf(
            find("godwars_spiritual_armadyl_warrior"),
            find("godwars_spiritual_bandos_warrior"),
            find("godwars_spiritual_saradomin_warrior"),
            find("godwars_spiritual_zamorak_warrior"),
        )
    private val spiritualMageTypes =
        listOf(
            find("godwars_spiritual_armadyl_mage"),
            find("godwars_spiritual_bandos_mage"),
            find("godwars_spiritual_saradomin_mage"),
            find("godwars_spiritual_zamorak_mage"),
        )
    val spiritual_warriors: Set<Int> by lazy { spiritualWarriorTypes.mapTo(HashSet()) { it.id } }
    val spiritual_mages: Set<Int> by lazy { spiritualMageTypes.mapTo(HashSet()) { it.id } }
}

internal object WildernessInvs : InvReferences() {
    val lundail_shop = find("magearena_runeshop")
}

internal object WildernessObjs : ObjReferences() {
    val wilderness_sword_1 = find("wilderness_sword_easy")
    val easy_lamp = find("diary_easy_lamp")
    val wilderness_sword_2 = find("wilderness_sword_medium")
    val medium_lamp = find("diary_med_lamp")
    val wilderness_sword_3 = find("wilderness_sword_hard")
    val hard_lamp = find("diary_hard_lamp")
    val wilderness_sword_4 = find("wilderness_sword_elite")
    val elite_lamp = find("diary_elite_lamp")
    val red_spiders_eggs = find("red_spiders_eggs")
    /** Wiki "Lundail": one of the seven catalytic runes he sells. */
    val free_runes =
        listOf(
            find("mindrune"), find("bodyrune"), find("cosmicrune"), find("naturerune"),
            find("lawrune"), find("chaosrune"), find("deathrune"),
        )
}
