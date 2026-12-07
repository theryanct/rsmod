package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Karamja Achievement Diary, Medium tier (skilling). The tasks are hooked where their content is:
 * BrimhavenArena (a ticket; Pirate Jackie's claim: Karamja gloves 2 and the medium lamp, and the
 * gloves' +10% arena xp), DragonSlayer (the hidden wall; the rope up to Crandor after it),
 * ShiloAccess (the cart), Cooking (a spider on a stick or shaft), Woodcutting (teak / mahogany on
 * Karamja), Fishing (a karambwan), GnomeGliders (to Gandius), Farming (the Brimhaven fruit tree's
 * health check), Pitfalls (a horned graahk), Charter (from the Karamja shipyard) and SpecialRocks
 * (a red topaz from Shilo's gem rocks).
 *
 * Here: the medium perk "Access to the underground portion of the Shilo Village mine" (Wiki "Shilo
 * Village mine": the ladder at 2825,2998 shows once the medium reward is claimed, a cache multiloc
 * on atjun_med_reward), and the blocked tasks' stubs (BACKLOG; never credited):
 * - "Earn 100% favour in the village of Tai Bwo Wannai." (Tai Bwo Wannai Cleanup isn't built)
 * - "Charter the Lady of the Waves from Cairn Isle to Port Khazard." (Seravel and the ship aren't built)
 * - "Exchange gems for a machete." (Safta Doc's trade needs the cleanup's trading sticks)
 * - "Chop the vines ...", "Cross the lava ..." and "Climb the stairs within Brimhaven Dungeon."
 *   (the dungeon's entrance, Saniboch's fee, the vines, stepping stones and stairs aren't built)
 */
class KaramjaMediumScript
@Inject
constructor(private val locTypes: LocTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, KaramjaMediumLocs.mine_hole, "Climb-down") { mineDown() }
        onLocOpLabel(locTypes, KaramjaMediumLocs.mine_ladder, "Climb-up") { telejumpNear(MINE_SURFACE, radius = 1) }
        logger.info { "diary task KaramjaCleanup blocked: Tai Bwo Wannai Cleanup isn't built" }
        logger.info { "diary task KaramjaLadyOfTheWaves blocked: Seravel's tickets and the Lady of the Waves aren't built" }
        logger.info { "diary task KaramjaMachete blocked: Safta Doc's machete trade (Tai Bwo Wannai trading sticks) isn't built" }
        logger.info { "diary task KaramjaVines blocked: Brimhaven Dungeon (Saniboch's entrance, the vines) isn't built" }
        logger.info { "diary task KaramjaLava blocked: Brimhaven Dungeon's western stepping stones aren't built" }
        logger.info { "diary task KaramjaStairs blocked: Brimhaven Dungeon (entrance, stairs) isn't built" }
    }

    /** The hole only shows with the medium reward claimed; the check guards a stale client. */
    private fun ProtectedAccess.mineDown() {
        if (!diaries.claimed(player, DiaryRegion.Karamja, DiaryTier.Medium)) {
            mes("You need to have completed the medium Karamja Diary to go down there.") // Authored (not Wiki).
            return
        }
        telejumpNear(MINE_BOTTOM, radius = 1)
    }

    private companion object {
        /** Beside atjun_mine_ladder (2838,9388) underground. */
        val MINE_BOTTOM = CoordGrid(2838, 9387, 0)
        /** Beside the surface ladder hole (2825,2998). */
        val MINE_SURFACE = CoordGrid(2825, 2997, 0)
    }
}

internal object KaramjaMediumLocs : LocReferences() {
    /** atjun_ladder_multi's shown form once atjun_med_reward is set. */
    val mine_hole = find("atjun_mine_ladder_hole")
    val mine_ladder = find("atjun_mine_ladder")
}
