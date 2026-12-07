package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fremennik Achievement Diary, Hard tier (skilling 2026-12-07): Thorodin's Hard claim
 * ([FREMENNIK_HARD_CLAIM]; Fremennik sea boots 3, five Rellekka teleports a day in
 * FremennikMediumScript, + the hard lamp). The tasks are hooked where their content is:
 * MagicUtilityScript (Trollheim and Waterbirth Teleport), Pitfalls (kyatt), Herblore (super
 * defence), Thieving (Keldagrim gem stall), Mining (5 adamantite on Jatizso) and BlastFurnace (the
 * foreman's free permission).
 *
 * Blocked (logged at startup):
 * - "Craft a Neitiznot shield on Neitiznot." needs The Fremennik Isles (Mawnis Burowgar teaches
 *   it), not built.
 * - "Obtain 100% support from your kingdom subjects." needs Managing Miscellania (the kingdom's
 *   approval rating), not built.
 * - "Teleport to Waterbirth Island." is a Lunar spell (Lunar Diplomacy, not built); the hook is in
 *   place for when the spellbook is reachable.
 */
class FremennikHardScript : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        logger.info { "diary task Fremennik Hard Neitiznot shield blocked: The Fremennik Isles isn't built" }
        logger.info { "diary task Fremennik Hard 100% Miscellania support blocked: Managing Miscellania isn't built" }
        logger.info { "diary perk Fremennik Hard lyre Waterbirth teleport / Rellekka rooftop xp blocked: not built" }
    }

    companion object {
        /** Transcript:Thorodin, "Hard tasks completed". */
        internal val FREMENNIK_HARD_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Hard,
                reward = FremennikHardObjs.sea_boots_3,
                lamp = FremennikHardObjs.hard_lamp,
                claimAsk = "I've completed all of the hard tasks in my Fremennik achievement diary!",
                previousIncomplete =
                    "You need to complete all of the easy and medium tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Fremennik sea boots for you. They can now teleport you here five " +
                            "times per day, you can now change your lyre teleport location to Waterbirth Island, " +
                            "access two new Lunar spells and you'll receive",
                        "extra Agility experience from the Rellekka rooftop course.",
                    ),
            )
        }
    }
}

internal object FremennikHardObjs : ObjReferences() {
    val sea_boots_3 = find("fremennik_boots_hard")
    val hard_lamp = find("diary_hard_lamp")
}
