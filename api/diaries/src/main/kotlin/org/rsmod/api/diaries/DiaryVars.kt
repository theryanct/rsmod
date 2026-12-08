package org.rsmod.api.diaries

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.builders.varbit.VarBitBuilder
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

internal object DiaryVarps : VarpReferences() {
    /** Karamja Elite's task flags (bits 1-5, Quest Helper KaramjaElite). */
    val karamja_tasks_4 = find("atjun_tasks_4")
    /** Ardougne's task varps (the cache spells them "ardounge"). */
    val ardougne1 = find("ardounge_achievement_diary")
    val ardougne2 = find("ardounge_achievement_diary2")
    val lumbridge1 = find("lumb_dray_achievement_diary")
    val lumbridge2 = find("lumb_dray_achievement_diary2")
    val varrock1 = find("varrock_achievement_diary")
    val varrock2 = find("varrock_achievement_diary2")
    val falador1 = find("falador_achievement_diary")
    val falador2 = find("falador_achievement_diary2")
    val western1 = find("western_achievement_diary")
    val western2 = find("western_achievement_diary2")
    /** Counted varp-bit tasks' progress, 4 bits per [AchievementDiaries.COUNTED] slot. */
    val counts = find("diary_counts")
    /** Slots 8-15 (world 65816, b149: Wilderness/Desert Easy filled slots 4-6, Kandarin Medium 7-8). */
    val counts2 = find("diary_counts2")
    /** Slots 16-23 (world 65819, 12-07: the Hard tiers; table in rsmod-QUEUE.md). */
    val counts3 = find("diary_counts3")
    /** Slots 24-31 (world 65820). */
    val counts4 = find("diary_counts4")
    /** In slot order: slot N is in countVarps[N / 8]. Append only. */
    val countVarps = listOf(counts, counts2, counts3, counts4)
    val kandarin1 = find("kandarin_achievement_diary")
    val kandarin2 = find("kandarin_achievement_diary2")
    val fremennik1 = find("fremennik_achievement_diary")
    val fremennik2 = find("fremennik_achievement_diary2")
    val kourend1 = find("kourend_achievement_diary")
    val kourend2 = find("kourend_achievement_diary2")
    val wilderness1 = find("wilderness_achievement_diary")
    val wilderness2 = find("wilderness_achievement_diary2")
    val morytania1 = find("morytania_achievement_diary")
    val morytania2 = find("morytania_achievement_diary2")
    val desert1 = find("desert_achievement_diary")
    val desert2 = find("desert_achievement_diary2")
}

internal object DiaryVarBits : VarBitReferences() {
    val ardougne_started = find("started_ardougne_diary")
    val ardougne_easy_count = find("ardougne_easy_count")
    val ardougne_easy_complete = find("ardougne_diary_easy_complete")
    val ardougne_easy_reward = find("ardougne_easy_reward")
    val ardougne_med_count = find("ardougne_med_count")
    val ardougne_medium_complete = find("ardougne_diary_medium_complete")
    val ardougne_medium_reward = find("ardougne_medium_reward")
    val ardougne_hard_count = find("ardougne_hard_count")
    val ardougne_hard_complete = find("ardougne_diary_hard_complete")
    val ardougne_hard_reward = find("ardougne_hard_reward")
    val ardougne_elite_count = find("ardougne_elite_count")
    val ardougne_elite_complete = find("ardougne_diary_elite_complete")
    val ardougne_elite_reward = find("ardougne_elite_reward")
    val lumbridge_started = find("started_lumbridge_diary")
    val lumbridge_easy_count = find("lumbridge_easy_count")
    val lumbridge_easy_complete = find("lumbridge_diary_easy_complete")
    val lumbridge_easy_reward = find("lumbridge_easy_reward")
    val lumbridge_med_count = find("lumbridge_med_count")
    val lumbridge_medium_complete = find("lumbridge_diary_medium_complete")
    val lumbridge_medium_reward = find("lumbridge_medium_reward")
    val lumbridge_hard_count = find("lumbridge_hard_count")
    val lumbridge_hard_complete = find("lumbridge_diary_hard_complete")
    val lumbridge_hard_reward = find("lumbridge_hard_reward")
    val lumbridge_elite_count = find("lumbridge_elite_count")
    val lumbridge_elite_complete = find("lumbridge_diary_elite_complete")
    val lumbridge_elite_reward = find("lumbridge_elite_reward")
    val varrock_started = find("started_varrock_diary")
    val varrock_easy_count = find("varrock_easy_count")
    val varrock_easy_complete = find("varrock_diary_easy_complete")
    val varrock_easy_reward = find("varrock_easy_reward")
    val varrock_med_count = find("varrock_med_count")
    val varrock_medium_complete = find("varrock_diary_medium_complete")
    val varrock_medium_reward = find("varrock_medium_reward")
    val varrock_hard_count = find("varrock_hard_count")
    val varrock_hard_complete = find("varrock_diary_hard_complete")
    val varrock_hard_reward = find("varrock_hard_reward")
    val varrock_elite_count = find("varrock_elite_count")
    val varrock_elite_complete = find("varrock_diary_elite_complete")
    val varrock_elite_reward = find("varrock_elite_reward")
    val falador_started = find("started_falador_diary")
    val falador_easy_count = find("falador_easy_count")
    val falador_easy_complete = find("falador_diary_easy_complete")
    val falador_easy_reward = find("falador_easy_reward")
    val falador_med_count = find("falador_med_count")
    val falador_medium_complete = find("falador_diary_medium_complete")
    val falador_medium_reward = find("falador_medium_reward")
    val falador_hard_count = find("falador_hard_count")
    val falador_hard_complete = find("falador_diary_hard_complete")
    val falador_hard_reward = find("falador_hard_reward")
    val falador_elite_count = find("falador_elite_count")
    val falador_elite_complete = find("falador_diary_elite_complete")
    val falador_elite_reward = find("falador_elite_reward")
    val western_started = find("started_western_diary")
    val western_easy_count = find("western_easy_count")
    val western_easy_complete = find("western_diary_easy_complete")
    val western_easy_reward = find("western_easy_reward")
    val western_med_count = find("western_med_count")
    val western_medium_complete = find("western_diary_medium_complete")
    val western_medium_reward = find("western_medium_reward")
    val western_hard_count = find("western_hard_count")
    val western_hard_complete = find("western_diary_hard_complete")
    val western_hard_reward = find("western_hard_reward")
    val western_elite_count = find("western_elite_count")
    val western_elite_complete = find("western_diary_elite_complete")
    val western_elite_reward = find("western_elite_reward")
    // Karamja: the cache names its tier flags atjun_* (count is karamja_easy_count).
    val karamja_started = find("atjun_started")
    val karamja_easy_count = find("karamja_easy_count")
    val karamja_easy_complete = find("atjun_easy_done")
    val karamja_easy_reward = find("atjun_easy_reward")
    val karamja_med_count = find("karamja_med_count")
    val karamja_med_complete = find("atjun_med_done")
    val karamja_med_reward = find("atjun_med_reward")
    val karamja_hard_count = find("karamja_hard_count")
    val karamja_hard_complete = find("atjun_hard_done")
    val karamja_hard_reward = find("atjun_hard_reward")
    val karamja_elite_count = find("karamja_elite_count")
    val karamja_elite_complete = find("karamja_diary_elite_complete")
    val karamja_elite_reward = find("karamja_elite_reward")
    /** Karamja Elite tasks: custom varbits over varp atjun_tasks_4 bits 1-5 ([DiaryVarBitBuilds]). */
    val atjun_elite_nature = find("atjun_elite_nature")
    val atjun_elite_cape = find("atjun_elite_cape")
    val atjun_elite_palm = find("atjun_elite_palm")
    val atjun_elite_antivenom = find("atjun_elite_antivenom")
    val atjun_elite_calquat = find("atjun_elite_calquat")
    val kandarin_started = find("started_kandarin_diary")
    val kandarin_easy_count = find("kandarin_easy_count")
    val kandarin_easy_complete = find("kandarin_diary_easy_complete")
    val kandarin_easy_reward = find("kandarin_easy_reward")
    val kandarin_med_count = find("kandarin_med_count")
    val kandarin_medium_complete = find("kandarin_diary_medium_complete")
    val kandarin_medium_reward = find("kandarin_medium_reward")
    val kandarin_hard_count = find("kandarin_hard_count")
    val kandarin_hard_complete = find("kandarin_diary_hard_complete")
    val kandarin_hard_reward = find("kandarin_hard_reward")
    val kandarin_elite_count = find("kandarin_elite_count")
    val kandarin_elite_complete = find("kandarin_diary_elite_complete")
    val kandarin_elite_reward = find("kandarin_elite_reward")
    val fremennik_started = find("started_fremennik_diary")
    val fremennik_easy_count = find("fremennik_easy_count")
    val fremennik_easy_complete = find("fremennik_diary_easy_complete")
    val fremennik_easy_reward = find("fremennik_easy_reward")
    val kourend_started = find("started_kourend_diary")
    val kourend_easy_count = find("kourend_easy_count")
    val kourend_easy_complete = find("kourend_diary_easy_complete")
    val kourend_easy_reward = find("kourend_easy_reward")
    val wilderness_started = find("started_wilderness_diary")
    val wilderness_easy_count = find("wilderness_easy_count")
    val wilderness_easy_complete = find("wilderness_diary_easy_complete")
    val wilderness_easy_reward = find("wilderness_easy_reward")
    val wilderness_med_count = find("wilderness_med_count")
    val wilderness_medium_complete = find("wilderness_diary_medium_complete")
    val wilderness_medium_reward = find("wilderness_medium_reward")
    val wilderness_hard_count = find("wilderness_hard_count")
    val wilderness_hard_complete = find("wilderness_diary_hard_complete")
    val wilderness_hard_reward = find("wilderness_hard_reward")
    val wilderness_elite_count = find("wilderness_elite_count")
    val wilderness_elite_complete = find("wilderness_diary_elite_complete")
    val wilderness_elite_reward = find("wilderness_elite_reward")
    val morytania_started = find("started_morytania_diary")
    val morytania_easy_count = find("morytania_easy_count")
    val morytania_easy_complete = find("morytania_diary_easy_complete")
    val morytania_easy_reward = find("morytania_easy_reward")
    val morytania_med_count = find("morytania_med_count")
    val morytania_medium_complete = find("morytania_diary_medium_complete")
    val morytania_medium_reward = find("morytania_medium_reward")
    val morytania_hard_count = find("morytania_hard_count")
    val morytania_hard_complete = find("morytania_diary_hard_complete")
    val morytania_hard_reward = find("morytania_hard_reward")
    val morytania_elite_count = find("morytania_elite_count")
    val morytania_elite_complete = find("morytania_diary_elite_complete")
    val morytania_elite_reward = find("morytania_elite_reward")
    val desert_started = find("started_desert_diary")
    val desert_easy_count = find("desert_easy_count")
    val desert_easy_complete = find("desert_diary_easy_complete")
    val desert_easy_reward = find("desert_easy_reward")
    val desert_med_count = find("desert_med_count")
    val desert_medium_complete = find("desert_diary_medium_complete")
    val desert_medium_reward = find("desert_medium_reward")
    val desert_hard_count = find("desert_hard_count")
    val desert_hard_complete = find("desert_diary_hard_complete")
    val desert_hard_reward = find("desert_hard_reward")
    val desert_elite_count = find("desert_elite_count")
    val desert_elite_complete = find("desert_diary_elite_complete")
    val desert_elite_reward = find("desert_elite_reward")
    val fremennik_med_count = find("fremennik_med_count")
    val fremennik_medium_complete = find("fremennik_diary_medium_complete")
    val fremennik_medium_reward = find("fremennik_medium_reward")
    val kourend_med_count = find("kourend_med_count")
    val kourend_medium_complete = find("kourend_diary_medium_complete")
    val kourend_medium_reward = find("kourend_medium_reward")
    val fremennik_hard_count = find("fremennik_hard_count")
    val fremennik_hard_complete = find("fremennik_diary_hard_complete")
    val fremennik_hard_reward = find("fremennik_hard_reward")
    val fremennik_elite_count = find("fremennik_elite_count")
    val fremennik_elite_complete = find("fremennik_diary_elite_complete")
    val fremennik_elite_reward = find("fremennik_elite_reward")
    val kourend_hard_count = find("kourend_hard_count")
    val kourend_hard_complete = find("kourend_diary_hard_complete")
    val kourend_hard_reward = find("kourend_hard_reward")
    val kourend_elite_count = find("kourend_elite_count")
    val kourend_elite_complete = find("kourend_diary_elite_complete")
    val kourend_elite_reward = find("kourend_elite_reward")
    /** Karamja Easy: one cache varbit per task (Quest Helper KaramjaEasy). */
    val atjun_easy_banana = find("atjun_easy_banana")
    val atjun_easy_swing = find("atjun_easy_swing")
    val atjun_easy_gold = find("atjun_easy_gold")
    val atjun_easy_boat_sarim = find("atjun_easy_boat_sarim")
    val atjun_easy_boat_ardy = find("atjun_easy_boat_ardy")
    val atjun_easy_cairn = find("atjun_easy_cairn")
    val atjun_easy_fishing = find("atjun_easy_fishing")
    val atjun_easy_seaweed = find("atjun_easy_seaweed")
    val atjun_easy_tzhaar = find("atjun_easy_tzhaar")
    val atjun_easy_jogre = find("atjun_easy_jogre")
    /** Karamja Medium: one cache varbit per task (Quest Helper KaramjaMedium). */
    val atjun_med_agility = find("atjun_med_agility")
    val atjun_med_volcano = find("atjun_med_volcano")
    val atjun_med_crandor = find("atjun_med_crandor")
    val atjun_med_cart = find("atjun_med_cart")
    val atjun_med_cleanup = find("atjun_med_cleanup")
    val atjun_med_spider = find("atjun_med_spider")
    val atjun_med_khazard = find("atjun_med_khazard")
    val atjun_med_teak = find("atjun_med_teak")
    val atjun_med_mahogany = find("atjun_med_mahogany")
    val atjun_med_karambwan = find("atjun_med_karambwan")
    val atjun_med_machette = find("atjun_med_machette")
    val atjun_med_glider = find("atjun_med_glider")
    val atjun_med_farming = find("atjun_med_farming")
    val atjun_med_graahk = find("atjun_med_graahk")
    val atjun_med_shilo_vines = find("atjun_med_shilo_vines")
    val atjun_med_shilo_lava = find("atjun_med_shilo_lava")
    val atjun_med_shilo_stairs = find("atjun_med_shilo_stairs")
    val atjun_med_charter = find("atjun_med_charter")
    val atjun_med_topaz = find("atjun_med_topaz")
    val atjun_hard_fightpits = find("atjun_hard_fightpits")
    val atjun_hard_fightcave = find("atjun_hard_fightcave")
    val atjun_hard_oomlie = find("atjun_hard_oomlie")
    val atjun_hard_nature = find("atjun_hard_nature")
    val atjun_hard_karambwan = find("atjun_hard_karambwan")
    val atjun_hard_deathwing = find("atjun_hard_deathwing")
    val atjun_hard_xbow = find("atjun_hard_xbow")
    val atjun_hard_palm = find("atjun_hard_palm")
    val atjun_hard_duradel = find("atjun_hard_duradel")
    val atjun_hard_dragon = find("atjun_hard_dragon")
}

internal object DiaryVars {
    val taskVarps: Map<DiaryRegion, List<VarpType>> =
        mapOf(
            DiaryRegion.Ardougne to listOf(DiaryVarps.ardougne1, DiaryVarps.ardougne2),
            DiaryRegion.Lumbridge to listOf(DiaryVarps.lumbridge1, DiaryVarps.lumbridge2),
            DiaryRegion.Varrock to listOf(DiaryVarps.varrock1, DiaryVarps.varrock2),
            DiaryRegion.Falador to listOf(DiaryVarps.falador1, DiaryVarps.falador2),
            DiaryRegion.Western to listOf(DiaryVarps.western1, DiaryVarps.western2),
            DiaryRegion.Kandarin to listOf(DiaryVarps.kandarin1, DiaryVarps.kandarin2),
            DiaryRegion.Fremennik to listOf(DiaryVarps.fremennik1, DiaryVarps.fremennik2),
            DiaryRegion.Kourend to listOf(DiaryVarps.kourend1, DiaryVarps.kourend2),
            DiaryRegion.Wilderness to listOf(DiaryVarps.wilderness1, DiaryVarps.wilderness2),
            DiaryRegion.Morytania to listOf(DiaryVarps.morytania1, DiaryVarps.morytania2),
            DiaryRegion.Desert to listOf(DiaryVarps.desert1, DiaryVarps.desert2),
        )

    /** Tasks stored as their own varbit instead of a task-varp bit (Karamja). */
    val taskVarbits: Map<DiaryTask, VarBitType> =
        mapOf(
            DiaryTask.KaramjaBananas to DiaryVarBits.atjun_easy_banana,
            DiaryTask.KaramjaRopeSwing to DiaryVarBits.atjun_easy_swing,
            DiaryTask.KaramjaGold to DiaryVarBits.atjun_easy_gold,
            DiaryTask.KaramjaBoatSarim to DiaryVarBits.atjun_easy_boat_sarim,
            DiaryTask.KaramjaBoatArdougne to DiaryVarBits.atjun_easy_boat_ardy,
            DiaryTask.KaramjaCairn to DiaryVarBits.atjun_easy_cairn,
            DiaryTask.KaramjaFishing to DiaryVarBits.atjun_easy_fishing,
            DiaryTask.KaramjaSeaweed to DiaryVarBits.atjun_easy_seaweed,
            DiaryTask.KaramjaTzhaar to DiaryVarBits.atjun_easy_tzhaar,
            DiaryTask.KaramjaJogre to DiaryVarBits.atjun_easy_jogre,
            DiaryTask.KaramjaArenaTicket to DiaryVarBits.atjun_med_agility,
            DiaryTask.KaramjaHiddenWall to DiaryVarBits.atjun_med_volcano,
            DiaryTask.KaramjaCrandor to DiaryVarBits.atjun_med_crandor,
            DiaryTask.KaramjaCart to DiaryVarBits.atjun_med_cart,
            DiaryTask.KaramjaCleanup to DiaryVarBits.atjun_med_cleanup,
            DiaryTask.KaramjaSpider to DiaryVarBits.atjun_med_spider,
            DiaryTask.KaramjaLadyOfTheWaves to DiaryVarBits.atjun_med_khazard,
            DiaryTask.KaramjaTeak to DiaryVarBits.atjun_med_teak,
            DiaryTask.KaramjaMahogany to DiaryVarBits.atjun_med_mahogany,
            DiaryTask.KaramjaKarambwan to DiaryVarBits.atjun_med_karambwan,
            DiaryTask.KaramjaMachete to DiaryVarBits.atjun_med_machette,
            DiaryTask.KaramjaGlider to DiaryVarBits.atjun_med_glider,
            DiaryTask.KaramjaFruitTree to DiaryVarBits.atjun_med_farming,
            DiaryTask.KaramjaGraahk to DiaryVarBits.atjun_med_graahk,
            DiaryTask.KaramjaVines to DiaryVarBits.atjun_med_shilo_vines,
            DiaryTask.KaramjaLava to DiaryVarBits.atjun_med_shilo_lava,
            DiaryTask.KaramjaStairs to DiaryVarBits.atjun_med_shilo_stairs,
            DiaryTask.KaramjaShipyardCharter to DiaryVarBits.atjun_med_charter,
            DiaryTask.KaramjaRedTopaz to DiaryVarBits.atjun_med_topaz,
            DiaryTask.KaramjaFightPits to DiaryVarBits.atjun_hard_fightpits,
            DiaryTask.KaramjaKetZek to DiaryVarBits.atjun_hard_fightcave,
            DiaryTask.KaramjaOomlie to DiaryVarBits.atjun_hard_oomlie,
            DiaryTask.KaramjaNatureRunes to DiaryVarBits.atjun_hard_nature,
            DiaryTask.KaramjaCookKarambwan to DiaryVarBits.atjun_hard_karambwan,
            DiaryTask.KaramjaDeathwing to DiaryVarBits.atjun_hard_deathwing,
            DiaryTask.KaramjaStrongTree to DiaryVarBits.atjun_hard_xbow,
            DiaryTask.KaramjaPalmLeaves to DiaryVarBits.atjun_hard_palm,
            DiaryTask.KaramjaDuradel to DiaryVarBits.atjun_hard_duradel,
            DiaryTask.KaramjaMetalDragon to DiaryVarBits.atjun_hard_dragon,
            DiaryTask.KaramjaNatureRunes56 to DiaryVarBits.atjun_elite_nature,
            DiaryTask.KaramjaFireCapeMorUlRek to DiaryVarBits.atjun_elite_cape,
            DiaryTask.KaramjaPalmHealth to DiaryVarBits.atjun_elite_palm,
            DiaryTask.KaramjaAntivenom to DiaryVarBits.atjun_elite_antivenom,
            DiaryTask.KaramjaCalquatHealth to DiaryVarBits.atjun_elite_calquat,
        )

    val started: Map<DiaryRegion, VarBitType> =
        mapOf(
            DiaryRegion.Ardougne to DiaryVarBits.ardougne_started,
            DiaryRegion.Lumbridge to DiaryVarBits.lumbridge_started,
            DiaryRegion.Varrock to DiaryVarBits.varrock_started,
            DiaryRegion.Falador to DiaryVarBits.falador_started,
            DiaryRegion.Western to DiaryVarBits.western_started,
            DiaryRegion.Karamja to DiaryVarBits.karamja_started,
            DiaryRegion.Kandarin to DiaryVarBits.kandarin_started,
            DiaryRegion.Fremennik to DiaryVarBits.fremennik_started,
            DiaryRegion.Kourend to DiaryVarBits.kourend_started,
            DiaryRegion.Wilderness to DiaryVarBits.wilderness_started,
            DiaryRegion.Morytania to DiaryVarBits.morytania_started,
            DiaryRegion.Desert to DiaryVarBits.desert_started,
        )

    val tiers: Map<DiaryRegion, Map<DiaryTier, DiaryTierVars>> =
        mapOf(
            DiaryRegion.Ardougne to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.ardougne_easy_count,
                            DiaryVarBits.ardougne_easy_complete,
                            DiaryVarBits.ardougne_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.ardougne_med_count,
                            DiaryVarBits.ardougne_medium_complete,
                            DiaryVarBits.ardougne_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.ardougne_hard_count,
                            DiaryVarBits.ardougne_hard_complete,
                            DiaryVarBits.ardougne_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.ardougne_elite_count,
                            DiaryVarBits.ardougne_elite_complete,
                            DiaryVarBits.ardougne_elite_reward,
                        ),
                ),
            DiaryRegion.Varrock to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.varrock_easy_count,
                            DiaryVarBits.varrock_easy_complete,
                            DiaryVarBits.varrock_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.varrock_med_count,
                            DiaryVarBits.varrock_medium_complete,
                            DiaryVarBits.varrock_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.varrock_hard_count,
                            DiaryVarBits.varrock_hard_complete,
                            DiaryVarBits.varrock_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.varrock_elite_count,
                            DiaryVarBits.varrock_elite_complete,
                            DiaryVarBits.varrock_elite_reward,
                        ),
                ),
            DiaryRegion.Falador to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.falador_easy_count,
                            DiaryVarBits.falador_easy_complete,
                            DiaryVarBits.falador_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.falador_med_count,
                            DiaryVarBits.falador_medium_complete,
                            DiaryVarBits.falador_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.falador_hard_count,
                            DiaryVarBits.falador_hard_complete,
                            DiaryVarBits.falador_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.falador_elite_count,
                            DiaryVarBits.falador_elite_complete,
                            DiaryVarBits.falador_elite_reward,
                        ),
                ),
            DiaryRegion.Western to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.western_easy_count,
                            DiaryVarBits.western_easy_complete,
                            DiaryVarBits.western_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.western_med_count,
                            DiaryVarBits.western_medium_complete,
                            DiaryVarBits.western_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.western_hard_count,
                            DiaryVarBits.western_hard_complete,
                            DiaryVarBits.western_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.western_elite_count,
                            DiaryVarBits.western_elite_complete,
                            DiaryVarBits.western_elite_reward,
                        ),
                ),
            DiaryRegion.Lumbridge to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.lumbridge_easy_count,
                            DiaryVarBits.lumbridge_easy_complete,
                            DiaryVarBits.lumbridge_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.lumbridge_med_count,
                            DiaryVarBits.lumbridge_medium_complete,
                            DiaryVarBits.lumbridge_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.lumbridge_hard_count,
                            DiaryVarBits.lumbridge_hard_complete,
                            DiaryVarBits.lumbridge_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.lumbridge_elite_count,
                            DiaryVarBits.lumbridge_elite_complete,
                            DiaryVarBits.lumbridge_elite_reward,
                        ),
                ),
            DiaryRegion.Karamja to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.karamja_easy_count,
                            DiaryVarBits.karamja_easy_complete,
                            DiaryVarBits.karamja_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.karamja_med_count,
                            DiaryVarBits.karamja_med_complete,
                            DiaryVarBits.karamja_med_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.karamja_hard_count,
                            DiaryVarBits.karamja_hard_complete,
                            DiaryVarBits.karamja_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.karamja_elite_count,
                            DiaryVarBits.karamja_elite_complete,
                            DiaryVarBits.karamja_elite_reward,
                        ),
                ),
            DiaryRegion.Kandarin to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.kandarin_easy_count,
                            DiaryVarBits.kandarin_easy_complete,
                            DiaryVarBits.kandarin_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.kandarin_med_count,
                            DiaryVarBits.kandarin_medium_complete,
                            DiaryVarBits.kandarin_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.kandarin_hard_count,
                            DiaryVarBits.kandarin_hard_complete,
                            DiaryVarBits.kandarin_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.kandarin_elite_count,
                            DiaryVarBits.kandarin_elite_complete,
                            DiaryVarBits.kandarin_elite_reward,
                        ),
                ),
            DiaryRegion.Fremennik to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.fremennik_easy_count,
                            DiaryVarBits.fremennik_easy_complete,
                            DiaryVarBits.fremennik_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.fremennik_med_count,
                            DiaryVarBits.fremennik_medium_complete,
                            DiaryVarBits.fremennik_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.fremennik_hard_count,
                            DiaryVarBits.fremennik_hard_complete,
                            DiaryVarBits.fremennik_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.fremennik_elite_count,
                            DiaryVarBits.fremennik_elite_complete,
                            DiaryVarBits.fremennik_elite_reward,
                        ),
                ),
            DiaryRegion.Kourend to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.kourend_easy_count,
                            DiaryVarBits.kourend_easy_complete,
                            DiaryVarBits.kourend_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.kourend_med_count,
                            DiaryVarBits.kourend_medium_complete,
                            DiaryVarBits.kourend_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.kourend_hard_count,
                            DiaryVarBits.kourend_hard_complete,
                            DiaryVarBits.kourend_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.kourend_elite_count,
                            DiaryVarBits.kourend_elite_complete,
                            DiaryVarBits.kourend_elite_reward,
                        ),
                ),
            DiaryRegion.Wilderness to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.wilderness_easy_count,
                            DiaryVarBits.wilderness_easy_complete,
                            DiaryVarBits.wilderness_easy_reward,
                        )
                ),
            DiaryRegion.Morytania to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.morytania_easy_count,
                            DiaryVarBits.morytania_easy_complete,
                            DiaryVarBits.morytania_easy_reward,
                        )
                ),
            DiaryRegion.Desert to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.desert_easy_count,
                            DiaryVarBits.desert_easy_complete,
                            DiaryVarBits.desert_easy_reward,
                        )
                ),
            DiaryRegion.Wilderness to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.wilderness_easy_count,
                            DiaryVarBits.wilderness_easy_complete,
                            DiaryVarBits.wilderness_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.wilderness_med_count,
                            DiaryVarBits.wilderness_medium_complete,
                            DiaryVarBits.wilderness_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.wilderness_hard_count,
                            DiaryVarBits.wilderness_hard_complete,
                            DiaryVarBits.wilderness_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.wilderness_elite_count,
                            DiaryVarBits.wilderness_elite_complete,
                            DiaryVarBits.wilderness_elite_reward,
                        ),
                ),
            DiaryRegion.Morytania to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.morytania_easy_count,
                            DiaryVarBits.morytania_easy_complete,
                            DiaryVarBits.morytania_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.morytania_med_count,
                            DiaryVarBits.morytania_medium_complete,
                            DiaryVarBits.morytania_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.morytania_hard_count,
                            DiaryVarBits.morytania_hard_complete,
                            DiaryVarBits.morytania_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.morytania_elite_count,
                            DiaryVarBits.morytania_elite_complete,
                            DiaryVarBits.morytania_elite_reward,
                        ),
                ),
            DiaryRegion.Desert to
                mapOf(
                    DiaryTier.Easy to
                        DiaryTierVars(
                            DiaryVarBits.desert_easy_count,
                            DiaryVarBits.desert_easy_complete,
                            DiaryVarBits.desert_easy_reward,
                        ),
                    DiaryTier.Medium to
                        DiaryTierVars(
                            DiaryVarBits.desert_med_count,
                            DiaryVarBits.desert_medium_complete,
                            DiaryVarBits.desert_medium_reward,
                        ),
                    DiaryTier.Hard to
                        DiaryTierVars(
                            DiaryVarBits.desert_hard_count,
                            DiaryVarBits.desert_hard_complete,
                            DiaryVarBits.desert_hard_reward,
                        ),
                    DiaryTier.Elite to
                        DiaryTierVars(
                            DiaryVarBits.desert_elite_count,
                            DiaryVarBits.desert_elite_complete,
                            DiaryVarBits.desert_elite_reward,
                        ),
                ),
        )
}

/** Custom temp varp 65498 (skilling overflow): Kandarin Elite's shark progress (not saved). */
internal object DiaryTempVarpBuilds : VarpBuilder() {
    init {
        build("kandarin_elite_sharks") { temporary = true }
    }
}

internal object DiaryTempVarps : VarpReferences() {
    val kandarin_sharks = find("kandarin_elite_sharks")
}
/**
 * Custom varbits (skilling range 65695-65699) over the cache varp atjun_tasks_4, where OSRS keeps
 * the Karamja Elite task flags at bits 1-5 (Quest Helper KaramjaElite): the tasks keep Karamja's
 * one-varbit-per-task model and the save holds the real bits.
 */
internal object DiaryVarBitBuilds : VarBitBuilder() {
    init {
        for ((i, name) in listOf("nature", "cape", "palm", "antivenom", "calquat").withIndex()) {
            build("atjun_elite_$name") {
                baseVar = DiaryVarps.karamja_tasks_4
                startBit = i + 1
                endBit = i + 1
            }
        }
    }
}
