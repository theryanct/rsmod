package org.rsmod.api.diaries

import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

internal object DiaryVarps : VarpReferences() {
    /** Ardougne's task varps (the cache spells them "ardounge"). */
    val ardougne1 = find("ardounge_achievement_diary")
    val ardougne2 = find("ardounge_achievement_diary2")
    val lumbridge1 = find("lumb_dray_achievement_diary")
    val lumbridge2 = find("lumb_dray_achievement_diary2")
    val varrock1 = find("varrock_achievement_diary")
    val varrock2 = find("varrock_achievement_diary2")
    val falador1 = find("falador_achievement_diary")
    val falador2 = find("falador_achievement_diary2")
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
}

internal object DiaryVars {
    val taskVarps: Map<DiaryRegion, List<VarpType>> =
        mapOf(
            DiaryRegion.Ardougne to listOf(DiaryVarps.ardougne1, DiaryVarps.ardougne2),
            DiaryRegion.Lumbridge to listOf(DiaryVarps.lumbridge1, DiaryVarps.lumbridge2),
            DiaryRegion.Varrock to listOf(DiaryVarps.varrock1, DiaryVarps.varrock2),
            DiaryRegion.Falador to listOf(DiaryVarps.falador1, DiaryVarps.falador2),
        )

    val started: Map<DiaryRegion, VarBitType> =
        mapOf(
            DiaryRegion.Ardougne to DiaryVarBits.ardougne_started,
            DiaryRegion.Lumbridge to DiaryVarBits.lumbridge_started,
            DiaryRegion.Varrock to DiaryVarBits.varrock_started,
            DiaryRegion.Falador to DiaryVarBits.falador_started,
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
        )
}
