package org.rsmod.content.minigames.gnomeball

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Gnome Ball, solo (OSRS Wiki "Gnome Ball", Transcript:Gnome ball referee), on the Tree Gnome
 * Stronghold's pitch: the referee hands you a gnome ball; Shoot at the gnome goal scores by your
 * Ranged level and distance; each shot uses the ball (ask the referee for another). A goal gives
 * 4-7 Agility and Ranged xp; the fifth wins (+25 of each and a gnomeball) and resets the score
 * (server varp `gnomeball_score`). Western Easy: "Score a goal in a Gnomeball match."
 *
 * Not built (solo rules): the gnome ballers' tackles, passing to the wingers, other players,
 * unequipping weapons on entry (the ball is carried, not held). Authored: the shot chance and the
 * shot / goal / miss messages (the Wiki has none).
 */
class GnomeBall
@Inject
constructor(
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isNpcOpBound(GbNpcs.referee, 1)) onOpNpc1(GbNpcs.referee) { referee(it.npc) }
        onOpLoc1(GbLocs.goal) { shoot(it.loc) }
    }

    private suspend fun ProtectedAccess.referee(npc: Npc) {
        var play = false
        startDialogue(npc) {
            if (player.vars[GbVarps.played] == 0) {
                chatNpc(
                    happy,
                    "Hi, welcome to Gnomeball. It's pretty simple really: You take the ball from me, charge at the " +
                        "gnome defence and try to throw the ball through the net using your ranged skill.",
                )
                chatNpc(happy, "It's a rough game but great fun. It's also great for improving agility. So do you fancy a game?")
                if (!choice2("Looks too dangerous for me!", false, "Okay then, I'll have a go.", true)) {
                    chatPlayer(neutral, "Looks too dangerous for me!")
                    chatNpc(neutral, "You may be right, we've seen humans die on this field.")
                    return@startDialogue
                }
                chatPlayer(happy, "Okay then, I'll have a go.")
                chatNpc(happy, "Great stuff! There are few rules to Gnomeball, so it can get a bit rough.")
                rules()
                play = true
                return@startDialogue
            }
            chatNpc(happy, "Hi, welcome back to Gnomeball. Would you like to hear the rules again?")
            when (choice3("Yes please.", 0, "I just want to play.", 1, "No, I don't want to play.", 2)) {
                0 -> {
                    chatNpc(
                        happy,
                        "It's pretty simple really: You take the ball from me, charge at the gnome defence and try " +
                            "to throw the ball through the net using your ranged skill.",
                    )
                    chatNpc(happy, "It's a rough game but great fun. It's also great for improving agility.")
                    rules()
                    play = true
                }
                1 -> {
                    chatPlayer(neutral, "I just want to play")
                    chatNpc(happy, "Okay... Let's play GNOMEBALL!")
                    play = true
                }
                else -> {
                    chatPlayer(neutral, "No, I don't want to play.")
                    chatNpc(neutral, "Okay, never mind. Maybe next time...")
                }
            }
        }
        if (!play) return
        VarPlayerIntMapSetter.set(player, GbVarps.played, 1)
        if (invTotal(inv, GbObjs.ball) == 0 && invTotal(worn, GbObjs.ball) == 0) {
            if (inv.isFull()) {
                mes("You don't have enough inventory space.") // Authored (not Wiki).
                return
            }
            invAdd(inv, GbObjs.ball)
        }
        npc.say("Peeeeeeeeep")
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.rules() {
        chatNpc(
            happy,
            "You can pass to the green winger gnomes. Then you can make a run and they'll pass back. Otherwise, " +
                "if you're feeling brave, you can just charge and dodge.",
        )
        chatPlayer(happy, "Sounds easy enough.")
        chatNpc(happy, "The main aim is to leave with no broken limbs. I think you should be fine.")
    }

    private suspend fun ProtectedAccess.shoot(goal: BoundLocInfo) {
        val inInv = invTotal(inv, GbObjs.ball) > 0
        if (!inInv && invTotal(worn, GbObjs.ball) == 0) {
            mes("You need a gnome ball to shoot. Ask the gnome ball referee for one.") // Authored (not Wiki).
            return
        }
        if (inInv) invDel(inv, GbObjs.ball) else invDel(worn, GbObjs.ball)
        faceSquare(goal.coords)
        mes("You throw the gnome ball at the goal...") // Authored (not Wiki).
        delay(2)
        val distance = maxOf(kotlin.math.abs(player.coords.x - goal.coords.x), kotlin.math.abs(player.coords.z - goal.coords.z))
        // Authored chance: better with Ranged, worse with distance (the Wiki gives no formula).
        val chance = (40 + player.rangedLvl / 2 - distance * 4).coerceIn(10, 95)
        if (random.of(1, 100) > chance) {
            mes("...and miss.") // Authored (not Wiki).
            return
        }
        statAdvance(stats.agility, random.of(4, 7) * xpMods.get(player, stats.agility))
        statAdvance(stats.ranged, random.of(4, 7) * xpMods.get(player, stats.ranged))
        val score = player.vars[GbVarps.score] + 1
        diaries.complete(player, DiaryTask.WesternGnomeball)
        if (score < WIN) {
            VarPlayerIntMapSetter.set(player, GbVarps.score, score)
            mes("...and score! That's $score.") // Authored (not Wiki).
            return
        }
        VarPlayerIntMapSetter.set(player, GbVarps.score, 0)
        statAdvance(stats.agility, WIN_XP * xpMods.get(player, stats.agility))
        statAdvance(stats.ranged, WIN_XP * xpMods.get(player, stats.ranged))
        invAddOrDropHere(GbObjs.ball)
        mes("...and score! That's five: you win the game.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.invAddOrDropHere(obj: org.rsmod.game.type.obj.ObjType) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space for the gnomeball.") // Authored (not Wiki).
            return
        }
        invAdd(inv, obj)
    }

    private companion object {
        const val WIN = 5
        const val WIN_XP = 25.0
    }
}

internal object GbNpcs : NpcReferences() {
    val referee = find("gnomereferee")
}

internal object GbLocs : LocReferences() {
    val goal = find("goal_gnomeball_game")
}

internal object GbObjs : ObjReferences() {
    val ball = find("ball_gnomeball_game")
}

internal object GbVarps : VarpReferences() {
    /** Server varp (65043): goals this game (0-4). */
    val score = find("gnomeball_score")
    /** Server varp (65044): 1 once the referee's first-time talk is done. */
    val played = find("gnomeball_played")
}

internal object GbVarpBuilds : VarpBuilder() {
    init {
        build("gnomeball_score")
        build("gnomeball_played")
    }
}
