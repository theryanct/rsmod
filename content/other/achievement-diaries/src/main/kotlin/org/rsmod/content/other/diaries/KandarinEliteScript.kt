package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kandarin Achievement Diary, Elite tier (skilling 2026-12-08; Wiki "Kandarin Diary", Quest Helper
 * KandarinElite; real bits KANDARIN_ACHIEVEMENT_DIARY2 5-11). The 'Wedge''s Elite claim is
 * [KANDARIN_ELITE_CLAIM] (Kandarin headgear 4 + the elite lamp). Other hooks: Farming (Catherby
 * dwarf weed), Fishing + Cooking (five sharks, AchievementDiaries.kandarinShark*), Herblore (stamina
 * mix on the Seers' bank roof), BarbarianSmithing (rune hasta), BarbarianPyres (magic pyre ship),
 * MagicUtilityScript (Catherby Teleport).
 *
 * - "Read the Blackboard at Barbarian Assault after reaching level 5 in every role." STAND-IN
 *   (manager 2026-12-08, option b): Barbarian Assault isn't built, so its role levels
 *   (barbassult_rolelevel_*) can't be earned; reading the blackboard ticks the task. BACKLOG: the
 *   solo Barbarian Assault build switches this to the faithful role-level check.
 */
class KandarinEliteScript
@Inject
constructor(private val diaries: AchievementDiaries, private val locTypes: LocTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        if (!onLocOpLabel(locTypes, KandarinEliteLocs.blackboard, "Read") { readBlackboard() }) {
            logger.warn { "Kandarin Elite: barbassault_blackboard has no Read op" }
        }
    }

    private fun ProtectedAccess.readBlackboard() {
        mes("The blackboard shows a plan of attack for each of the four roles.") // Authored (not Wiki).
        if (!diaries.isDone(player, DiaryTask.KandarinBlackboard)) {
            logger.info { "Kandarin Elite blackboard stand-in (Barbarian Assault role levels not built)" }
        }
        diaries.complete(player, DiaryTask.KandarinBlackboard)
    }

    companion object {
        internal val KANDARIN_ELITE_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Elite,
                reward = KandarinEliteObjs.kandarin_headgear_4,
                lamp = KandarinEliteObjs.elite_lamp,
                claimAsk = "I've completed all of the elite tasks in my Kandarin achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here (as for Medium and Hard).
                previousIncomplete =
                    "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite set.",
                // Transcript:The 'Wedge', "Elite tasks completed".
                claimed =
                    listOf(
                        "I've upgraded your Kandarin headgear for you. Thormac now enchants battlestaves for " +
                            "20,000 gold, Otto will provide a 50% discount when converting Zamorakian spears " +
                            "into hastae. You've now got",
                        "unlimited daily teleports to Sherlock and 15% increased yield from Catherby herb " +
                            "patch and can get the flax keeper to convert 250 flax to bowstrings every day. The " +
                            "first 200 coal placed in coal trucks every day will",
                        "now be automatically transported to your bank too.",
                    ),
            )
        }
    }
}

internal object KandarinEliteLocs : LocReferences() {
    val blackboard = find("barbassault_blackboard")
}

internal object KandarinEliteObjs : ObjReferences() {
    val kandarin_headgear_4 = find("seers_headband_elite")
    val elite_lamp = find("diary_elite_lamp")
}
