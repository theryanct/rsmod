package org.rsmod.content.quests.bigchompy

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.COMPLETE
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Chompy bird hunting after Big Chompy Bird Hunting (OSRS Wiki "Chompy bird hunting",
 * Transcript:Rantz "After Big Chompy Bird Hunting"): every chompy you kill counts (server varp
 * `chompy_kills`), and Rantz hands out a chompy bird hat for each kill total reached (30 ... 4,000)
 * when you show him an ogre bow (or comp ogre bow), claimed ones remembered in `chompy_hats`. The
 * 4,000th kill gives a one-time 30,000 Ranged xp. Western Easy: "Claim any Chompy bird hat from
 * Rantz."
 *
 * Not built: the ogre bow's Check-kills op, jubbly birds, the Western diary's double chompies.
 */
class ChompyHats
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // Rantz's quest handlers want state < COMPLETE; afterwards this default runs.
            for (rantz in BcNpcs.rantzes) default(npcTypes, rantz) { talk(it) }
        }
        onEvent<NpcKilledEvent> { if (npc.type.id == BcNpcs.chompy.id) counted(hero) }
    }

    private fun counted(player: Player) {
        if (player.questState(BIG_CHOMPY) < COMPLETE) return
        val kills = player.vars[HatVarps.kills] + 1
        VarPlayerIntMapSetter.set(player, HatVarps.kills, kills)
        if (kills == BONUS_KILLS) {
            player.statAdvanceBonus()
            player.mes("You've been awarded ranged experience for your relentless pursuit of chompies!")
        }
    }

    private fun Player.statAdvanceBonus() {
        statAdvance(stats.ranged, BONUS_XP * xpMods.get(this, stats.ranged))
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var claim = false
        startDialogue(npc) {
            chatNpc(happy, "Hey deyr, t'anks for da chompy, it was scrumbly!")
            chatPlayer(happy, "Hey, I hear you're giving away free hats!")
            chatNpc(
                neutral,
                "Huh, dat's a true thing but you's godda be da good shooter wiv da stabbie chucker and stick " +
                    "lotsa chompies for da hatsie.",
            )
            var asked = false
            while (true) {
                val pick =
                    if (asked) {
                        choice5(
                            "What are the hats like?", 0, "How do I get a hat?", 1,
                            "How many chompies do I have to stick?", 2, "Can I have a hat please?", 3, "Ok, thanks.", 4,
                        )
                    } else {
                        choice4(
                            "What are the hats like?", 0, "How many chompies do I have to stick?", 2,
                            "Can I have a hat please?", 3, "Ok, thanks.", 4,
                        )
                    }
                asked = true
                when (pick) {
                    0 -> {
                        chatPlayer(quiz, "What are the hats like?")
                        chatNpc(
                            neutral,
                            "Huh der is this many colours: ~ Rantz holds up six fingers. ~ And der is dis many " +
                                "different hatsies: ~ Rantz holds up three fingers. ~",
                        )
                    }
                    1 -> {
                        chatPlayer(quiz, "How do I get a hat?")
                        chatNpc(
                            neutral,
                            "If you creature shows me da bow wiv da notches on it, I'll give ya a flapper hat... " +
                                "is dat simple enough for you's creature?",
                        )
                    }
                    2 -> {
                        chatPlayer(quiz, "How many Chompies do I have to stick?")
                        chatNpc(
                            neutral,
                            "We'll dat's da fing wiv da hatsies, dey's many hatsies for da many chompies dat you " +
                                "stick. But you's godda get at least this many for a hat. ~ Rantz flashes fingers " +
                                "at you, you think he means 30. ~",
                        )
                    }
                    3 -> {
                        chatPlayer(quiz, "Can I have a hat please?")
                        chatNpc(neutral, "You's creature show me da bow den!")
                        claim = true
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "Ok, thanks.")
                        return@startDialogue
                    }
                }
            }
        }
        if (claim) claimHats(npc)
    }

    /** Transcript:Rantz "Can I have a hat please?": every newly reached hat, while space lasts. */
    private suspend fun ProtectedAccess.claimHats(npc: Npc) {
        val bow = HatObjs.bows.firstOrNull { invTotal(inv, it) > 0 || invTotal(worn, it) > 0 }
        val kills = player.vars[HatVarps.kills]
        var claimed = player.vars[HatVarps.claimed]
        val due = HAT_KILLS.indices.filter { kills >= HAT_KILLS[it] && claimed and (1 shl it) == 0 }
        startDialogue(npc) {
            if (bow == null) {
                chatPlayer(sad, "Sorry Rantz, I don't have the bow.")
                chatNpc(angry, "Dat's da shame thing dat is! No flapper hat for you den!")
                return@startDialogue
            }
            objbox(bow, "You show Rantz the marks on your bow.")
            when {
                kills == 0 ->
                    chatNpc(neutral, "Hey, yous creature needs to hunt da chompie if you's wants der's flappy hat!")
                kills < HAT_KILLS.first() ->
                    chatNpc(neutral, "Hey, yous creature needs to hunt more chompies if you's wants der's flappy hat!")
                due.isEmpty() ->
                    chatNpc(neutral, "Sorry, but der's no new hats for you this time! Go shoot some more chompies.")
                else -> {
                    chatNpc(happy, "Hey, you did good wiv da stabbie chucker, der's a flappy hat for ya.")
                    for (tier in due) {
                        if (access.inv.isFull()) {
                            chatNpc(
                                laugh,
                                "You's person has too much junk for da flappy hat... Rantz keeps it insteads! " +
                                    "~ Rantz chuckles to himself. ~",
                            )
                            return@startDialogue
                        }
                        val hat = HatObjs.hats[tier]
                        // Commit the hat before its box (a closed box mustn't lose it).
                        access.invAdd(access.inv, hat)
                        claimed = claimed or (1 shl tier)
                        VarPlayerIntMapSetter.set(player, HatVarps.claimed, claimed)
                        diaries.complete(player, DiaryTask.WesternChompyHat)
                        objbox(
                            hat,
                            "~ Rantz shows you a new hat that you can take ~ ~ as a reward for your chompy bird " +
                                "kill total. ~ ~ This is the hat for ${HAT_NAMES[tier]} ~",
                        )
                    }
                }
            }
        }
    }

    internal companion object {
        /** Wiki "Chompy bird hunting" hat table (kills for cbhat1 ... cbhat18). */
        val HAT_KILLS =
            listOf(30, 40, 50, 70, 95, 125, 170, 225, 300, 400, 550, 700, 1_000, 1_300, 1_700, 2_250, 3_000, 4_000)
        val HAT_NAMES =
            listOf(
                "Ogre Bowman", "Bowman", "Ogre Yeoman", "Yeoman", "Ogre Marksman", "Marksman", "Ogre Woodsman",
                "Woodsman", "Ogre Forester", "Forester", "Ogre Bowmaster", "Bowmaster", "Ogre Expert", "Expert",
                "Ogre Dragon Archer", "Dragon Archer", "Expert Ogre Dragon Archer", "Expert Dragon Archer",
            )
        const val BONUS_KILLS = 4_000
        const val BONUS_XP = 30_000.0
    }
}

internal object HatObjs : ObjReferences() {
    /** cbhat1-18 = Wiki item ids 2978-2995, the hat table's order. */
    val hats: List<ObjType> = (1..18).map { find("cbhat$it") }
    val bows = listOf(find("ogre_bow"), find("zogre_bow"))
}

internal object HatVarps : VarpReferences() {
    /** Server varp (65698): chompies killed after the quest. */
    val kills = find("chompy_kills")
    /** Server varp (65699): bit n = cbhat(n+1) claimed from Rantz. */
    val claimed = find("chompy_hats")
}

internal object HatVarpBuilds : VarpBuilder() {
    init {
        build("chompy_kills")
        build("chompy_hats")
    }
}
