package org.rsmod.content.quests.lunardiplomacy

// HOOK-owned (Lunar Diplomacy's final dream challenge, LunarMeFight):
//   npc quest_lunar_mirror_of_player(_female)   "Me", a personal TempSpawns npc (175 -> 180)
//   lunar_dream_dream_tree "Chop" in the arena  "Now is not the time!" (only bound if the Trees
// trial leaves the loc unbound; otherwise it should call [LunarMeFight.chopDuringFight])

import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's final dream challenge (OSRS Wiki quick guide, Quest Helper stages 170 / 175 /
 * 180): after the sixth lesson the Ethereal Being offers the final challenge (-> 175); "Of course.
 * I'm ready." sends you to the arena east of the centre to fight Me (level 79, the male or female
 * mirror of the player, Quest Helper's two npc ids); Me's defeat (-> 180) puts you back by the
 * Being, who tells you to read "My life" (LunarHooks wakes you).
 *
 * Wiki: "Cannot tele from this area, must kill Me or log out." A logout despawns Me (TempSpawns)
 * and a login in the dream wakes you (LunarHooks) with the state still 175, so the fight restarts
 * by talking to the Being again.
 *
 * Authored (not on the Wiki): the arena landing tile, Me's lifetime, the taunt timing (once, when
 * the fight starts; the Wiki only says the chats happen), the return tile after the fight.
 */
@Singleton
class LunarMeFight
@Inject
constructor(
    private val spawns: TempSpawns,
    private val launcher: ProtectedAccessLauncher,
    private val fights: Provider<QuestBossFight>,
) {
    private lateinit var dream: LunarHooks

    fun ScriptContext.bind(dream: LunarHooks) {
        this@LunarMeFight.dream = dream
        // The same fight for either body type.
        for (spec in listOf("me", "me_female")) fights.get().start(this, spec)
        // The Trees trial's island uses the same tree loc; whichever binds first owns "Chop".
        if (!isLocOpBound(MeLocs.dream_tree, 1)) {
            onOpLoc1(MeLocs.dream_tree) {
                if (!chopDuringFight()) mes("Nothing interesting happens.")
            }
        }
    }

    /** After the last lesson (all six trials done, still at 170). */
    suspend fun ProtectedAccess.allTrialsDone(npc: Npc) {
        // Set first: closing the chat part-way still leaves the final challenge offered.
        player.setQuestState(dream.quest, LunarHooks.FIGHT_ME)
        offerFight(
            npc,
            "Continued conversation with the Ethereal Being after finishing all the challenges",
        )
    }

    /** The Being at 175+ (before / after the fight). */
    suspend fun ProtectedAccess.talkAfterTrials(npc: Npc) {
        if (player.questState(dream.quest) == LunarHooks.FIGHT_ME) {
            offerFight(
                npc,
                "Talking to the Ethereal Being after learning about the final challenge",
            )
            return
        }
        runQuestSection(
            npc,
            dream.dialogue,
            "Talking to the Ethereal Being after defeating Me",
            speakers = dream.speakers,
        )
    }

    /**
     * Chopping a dream tree while fighting Me (Wiki box). True when it was handled here; the Trees
     * trial's own Chop handler should call this first if it binds `lunar_dream_dream_tree`.
     */
    suspend fun ProtectedAccess.chopDuringFight(): Boolean {
        if (!inArena(player.coords)) return false
        runQuestSection(null, dream.dialogue, "Attempting to chop a tree while fighting Me")
        return true
    }

    private suspend fun ProtectedAccess.offerFight(npc: Npc, section: String) {
        var ready = false
        commitOnClose({ if (ready) startFight() }) {
            runQuestSection(
                npc,
                dream.dialogue,
                section,
                SimpleQuestHooks(options = mapOf(READY to { ready = true })),
                dream.speakers,
            )
        }
    }

    private fun ProtectedAccess.startFight() {
        telejump(ARENA_ENTRY)
        // A fresh Me each time (a restart after a lost fight or a relog starts over).
        spawns.despawn(player, ME_KEY)
        val type =
            if (player.appearance.bodyType == constants.bodytype_a) MeNpcs.me else MeNpcs.me_female
        val me =
            spawns.spawn(
                player,
                ME_KEY,
                type,
                ME_SPAWN,
                ME_LIFETIME,
                attack = true,
                onKilled = { meDefeated(it) },
            )
        // Wiki "Random dialogue from Me" / "Dialogue from the player during the fight with Me".
        me.say("Are you me? Am I you?") // Authored timing (not Wiki): once, as the fight starts.
        player.say("Leave me alone... Me...") // Authored timing (not Wiki).
    }

    private fun meDefeated(player: Player) {
        if (player.questState(dream.quest) != LunarHooks.FIGHT_ME) return
        player.setQuestState(dream.quest, LunarHooks.WAKE_TO_REPORT)
        launcher.launchWinScene(player) { telejump(LunarHooks.DREAM_ARRIVAL) }
    }

    private fun inArena(c: CoordGrid): Boolean =
        c.level == 2 && c.x in 1812..1840 && c.z in 5076..5099

    companion object {
        const val READY = "Of course. I'm ready."
        private const val ME_KEY = "lunar_me"
        private const val ME_LIFETIME =
            6000 // Authored (not Wiki): an hour, a fight never runs out.

        /** Quest Helper's fightMe step tile. */
        val ME_SPAWN = CoordGrid(1823, 5087, 2)
        val ARENA_ENTRY = CoordGrid(1829, 5087, 2) // Authored (not Wiki): east of Me.
    }
}

internal object MeNpcs : NpcReferences() {
    val me = find("quest_lunar_mirror_of_player")
    val me_female = find("quest_lunar_mirror_of_player_female")
}

internal object MeLocs : LocReferences() {
    val dream_tree = find("lunar_dream_dream_tree")
}
