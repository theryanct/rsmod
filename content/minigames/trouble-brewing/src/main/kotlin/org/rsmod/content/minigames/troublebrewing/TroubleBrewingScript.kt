package org.rsmod.content.minigames.troublebrewing

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Trouble Brewing, Fishing Trawler style (Ryan's rule for team minigames: walk on, done, rewards
 * free; no brewing simulation). Honest Jimmy's Join-Team plays one game for you, which counts as a
 * game where your team brewed one bottle of rum and you gathered fully (OSRS Wiki "Trouble
 * Brewing", Rewards):
 * - [PIECES] pieces of eight: 10 for the bottle plus the 100-piece gathering cap, scaled by the
 *   minigame point multiplier, given only with room for them;
 * - the Rum contribution reward for that bottle: 100 Crafting, 250 Cooking, 150 Firemaking xp;
 * - Morytania Medium "Complete a game of trouble brewing." (the Wiki: winning isn't needed). Honest
 *   Jimmy's Trade (the reward shop) stays with TeamRewardsScript, free. San Fan and Fancy Dan
 *   aren't spawned here. Messages are authored.
 */
class TroubleBrewingScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val diaries: AchievementDiaries,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        val op =
            npcTypes[TbNpcs.honest_jimmy].op.indexOfFirst {
                it.equals("Join-Team", ignoreCase = true)
            } + 1
        if (op == 0 || isNpcOpBound(TbNpcs.honest_jimmy, op)) return
        when (op) {
            1 -> onOpNpc1(TbNpcs.honest_jimmy) { playGame() }
            2 -> onOpNpc2(TbNpcs.honest_jimmy) { playGame() }
            3 -> onOpNpc3(TbNpcs.honest_jimmy) { playGame() }
            4 -> onOpNpc4(TbNpcs.honest_jimmy) { playGame() }
            else -> onOpNpc5(TbNpcs.honest_jimmy) { playGame() }
        }
    }

    private fun ProtectedAccess.playGame() {
        // Wiki: Trouble Brewing needs Cabin Fever (cache end state 140); locked until then (Ryan
        // 12-08).
        if (player.vars[TbVarps.fever] < CABIN_FEVER_COMPLETE) {
            mes("You need to complete Cabin Fever to play Trouble Brewing.") // Authored (not Wiki).
            return
        }
        val count = player.minigamePoints(PIECES)
        if (invAdd(inv, TbObjs.piece_of_eight, count).failure) {
            mes("You have no space for your pieces of eight.") // Authored (not Wiki).
            return
        }
        statAdvance(stats.crafting, CRAFTING_XP * xpMods.get(player, stats.crafting))
        statAdvance(stats.cooking, COOKING_XP * xpMods.get(player, stats.cooking))
        statAdvance(stats.firemaking, FIREMAKING_XP * xpMods.get(player, stats.firemaking))
        diaries.complete(player, DiaryTask.MorytaniaTroubleBrewing)
        mes(
            "Your team brews a bottle of rum. You receive $count pieces of eight."
        ) // Authored (not Wiki).
    }

    companion object {
        /** One bottle (10) plus the gathering cap (100). */
        const val PIECES = 110
        const val CRAFTING_XP = 100.0
        const val COOKING_XP = 250.0
        const val FIREMAKING_XP = 150.0
    }
}

/** Cabin Fever's progress varp: Trouble Brewing opens once it is complete. */
public object TbVarps : VarpReferences() {
    val fever = find("fever_quest")
}

public const val CABIN_FEVER_COMPLETE: Int = 140

internal object TbNpcs : NpcReferences() {
    val honest_jimmy = find("honest_jimmy")
}

internal object TbObjs : ObjReferences() {
    val piece_of_eight = find("brew_piece_of_eight")
}
