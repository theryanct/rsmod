package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Western Provinces Achievement Diary, Medium tier (skilling 2026-12-07): the Elder Gnome child's
 * Medium claim ([WESTERN_MEDIUM_CLAIM], wired into WesternEasyScript's taskmaster; Western banner 2
 * + the medium lamp). Every task is hooked where its content is:
 *
 * - "Take the agility shortcut from the Grand Tree to Otto's Grotto." (built: the Stronghold rocks,
 *   an agility.tsv shortcut; Agility)
 * - "Travel to the Gnome Stronghold by Spirit Tree." (farming's SpiritTrees)
 * - "Trap a Spined Larupia." (hunter's Pitfalls)
 * - "Fish some Bass on Ape Atoll." (Fishing)
 * - "Chop and burn some teak logs on Ape Atoll." (Woodcutting, then Firemaking)
 * - "Travel to the Feldip Hills by Gnome Glider." (GnomeGliders)
 * - "Travel from Eagles' Peak to the Feldip Hills by Eagle." (EaglesPeak)
 * - "Mine some Gold ore underneath the Grand Tree." (Mining)
 *
 * Medium perks are in WesternEasyScript (Rantz's 50 daily ogre arrows) and BigChompy (a 50% double
 * chompy); like the Easy perks they gate on the Medium tier being complete.
 *
 * Stand-in (Ryan Easy rule; manager 2026-12-07, BACKLOG: the real minigame): "Complete an
 * intermediate game of Pest Control." = crossing the intermediate lander's gangplank
 * (`pest_lander_gangplank_2`) at 70+ combat, as WesternEasyScript does for the novice lander.
 *
 * Blocked (BACKLOG; never credited): the tasks and perk logged in [startup].
 */
class WesternMediumScript
@Inject
constructor(private val locTypes: LocTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, WesternMediumLocs.intermediate_gangplank, "Cross") { boardIntermediateLander() }
        logger.info { "diary task WesternChompyHat125 blocked: chompy bird kill counts (Rantz's 125-kill hat) aren't tracked" }
        logger.info { "diary task WesternChocolateBomb blocked: gnome cooking (gnomebowls, Grand Tree oven) isn't built" }
        logger.info { "diary task WesternGnomeDelivery blocked: the Gnome Restaurant minigame isn't built" }
        logger.info { "diary task WesternCrystalSaw blocked: The Eyes of Glouphrie (the singing bowl in Brimstail's cave) isn't built" }
        logger.info { "diary perk Western Medium crystal saw 56 charges blocked: the crystal saw's charges aren't built" }
    }

    /** Stand-in (Ryan Easy rule): see the class KDoc. The player stays on the pier. */
    private fun ProtectedAccess.boardIntermediateLander() {
        if (PlayerSkillXP.calculateCombatLevel(player) < INTERMEDIATE_COMBAT) {
            mes("You need a combat level of 70 to board this lander.") // Authored (not Wiki).
            return
        }
        diaries.complete(player, DiaryTask.WesternIntermediatePest)
        mes("The Void Knights thank you for helping defend the outpost.") // Authored (not Wiki).
    }

    companion object {
        /** Wiki "Pest Control": the intermediate lander's combat level. */
        const val INTERMEDIATE_COMBAT = 70

        /** Transcript:Elder Gnome child, "Medium tasks completed". */
        internal val WESTERN_MEDIUM_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Medium,
                reward = WesternMediumObjs.western_banner_2,
                lamp = WesternMediumObjs.medium_lamp,
                claimAsk = "I've completed all of the medium tasks in my Western achievement diary!",
                // Transcript wording (sic: "all of the easy too").
                previousIncomplete = "You need to complete all of the easy too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Western banner for you. The Crystal saw will now last for twice as " +
                            "long before reverting to seed, you now have a 50% chance of 2 Chompy birds appearing " +
                            "when hunting and Rantz will",
                        "provide you with 50 free ogre arrows every day.",
                    ),
            )
        }
    }
}

internal object WesternMediumLocs : LocReferences() {
    val intermediate_gangplank = find("pest_lander_gangplank_2")
}

internal object WesternMediumObjs : ObjReferences() {
    val western_banner_2 = find("western_banner_medium")
    val medium_lamp = find("diary_med_lamp")
}
