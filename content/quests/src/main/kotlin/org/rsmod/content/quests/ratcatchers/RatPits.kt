package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Rat Pits (OSRS Wiki "Rat Pits", "Wily cat", "Cat"). Each pit takes one kind of cat: Ardougne
 * kittens (Jimmy Dazzler), Varrock cats (Hooknosed Jack), Keldagrim overgrown cats (Smokin' Joe),
 * Port Sarim wily cats (The Face). Lazy cats are barred. Bets run from 100 to 20,000 coins; a cat
 * that runs away or dies loses, and cats that tire out on the same number of kills draw (bets
 * returned). Ardougne and Varrock add about fifteen minutes of growth for a win, half for a loss
 * (kitten growth only: the cat-to-overgrown clock isn't modelled).
 *
 * Authored (OSRS's pits are player against player; Ryan 2026-12-08: group/PvP minigames follow
 * the Fishing Trawler pattern, walk on and it's done, rewards free):
 * - Talking to a pit's ratcatcher with the right kind of cat following counts as a won match: no
 *   bet, no fight. Ardougne and Varrock grow a kitten by [WIN_GROWTH] cycles (about fifteen minutes).
 * - Entrances: Ardougne, Varrock and Port Sarim open at Ratcatchers' sent-to-Jack, sent-to-Joe and
 *   sent-to-Face states; Keldagrim's stairs keep the Shortest Path rows. Entering the Port Sarim pit
 *   completes Falador Medium "Visit the Port Sarim Rat Pits.".
 * - All npc lines here are authored.
 */
class RatPits
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    enum class Kind(val prefix: String, val label: String) {
        Kitten("kittenobject", "kitten"),
        Cat("growncatobject", "cat"),
        Overgrown("overgrowncatobject", "overgrown cat"),
        Wily("wileycatobject", "wily cat"),
    }

    class Pit(val name: String, val npc: NpcType, val kind: Kind, val opens: Int, val growth: Boolean)

    private val pits by lazy {
        listOf(
            Pit("Ardougne", npcTypes[RcNpcs.jimmy], Kind.Kitten, Ratcatchers.SENT_TO_JACK, growth = true),
            Pit("Varrock", npcTypes[RjkNpcs.jack], Kind.Cat, RatcatchersJack.SENT_TO_JOE, growth = true),
            Pit("Keldagrim", npcTypes[RjoNpcs.joe], Kind.Overgrown, RatcatchersJoe.SENT_TO_FACE, growth = false),
            Pit("Port Sarim", npcTypes[RfkNpcs.face], Kind.Wily, Ratcatchers.COMPLETE, growth = false),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { for (pit in pits) default(npcTypes, pit.npc) { offerMatch(pit, it) } }
        onLocOpLabel(locTypes, RpLocs.ladder_down, "Climb-down") { enter(it.coords) }
        onLocOpLabel(locTypes, RpLocs.manhole, "Climb-down") { enter(it.coords) }
        onLocOpLabel(locTypes, RpLocs.ladder, "Climb-up") { leave(it.coords) }
    }

    /* Entrances */

    private fun ProtectedAccess.enter(at: CoordGrid) {
        val entrance = ENTRANCES.firstOrNull { it.top.chebyshevDistance(at) <= 1 } ?: return
        if (player.questState(RATCATCHERS) < entrance.opens) {
            mes("You'd best learn some ratcatching before going down there.") // Authored (not Wiki).
            return
        }
        telejump(walkableNear(entrance.pit))
        if (entrance.sarim) diaries.complete(player, DiaryTask.FaladorRatPits)
    }

    private fun ProtectedAccess.leave(at: CoordGrid) {
        val entrance = ENTRANCES.firstOrNull { it.pitLadder.chebyshevDistance(at) <= 1 } ?: return
        telejump(walkableNear(entrance.surface))
    }

    private fun walkableNear(c: CoordGrid): CoordGrid {
        for (r in 0..3) {
            for (dx in -r..r) for (dz in -r..r) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                val x = c.x + dx
                val z = c.z + dz
                if (!collision.isZoneAllocated(x, z, c.level)) continue
                if (collision[x, z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0) {
                    return CoordGrid(x, z, c.level)
                }
            }
        }
        return c
    }

    /* Matches */

    private suspend fun ProtectedAccess.offerMatch(pit: Pit, npc: Npc) {
        if (player.questState(RATCATCHERS) < pit.opens) {
            startDialogue(npc) { chatNpc(neutral, "Not now, I'm busy.") } // Authored (not Wiki).
            return
        }
        val form = PetHooks.followerForm(player)
        if (form == null || !form.item.startsWith(pit.kind.prefix)) {
            startDialogue(npc) { chatNpc(neutral, "Bring a ${pit.kind.label} if you want a bout in the ${pit.name} pits.") } // Authored (not Wiki).
            return
        }
        startDialogue(npc) { chatNpc(happy, "What a bout! Your ${pit.kind.label} cleaned out the pit.") } // Authored (not Wiki).
        mes("Your cat wins the match!") // Authored (not Wiki).
        if (pit.growth) PetHooks.growKitten(player, WIN_GROWTH)
    }

    private class Entrance(val top: CoordGrid, val pit: CoordGrid, val pitLadder: CoordGrid, val surface: CoordGrid, val opens: Int, val sarim: Boolean = false)

    companion object {
        /** Kitten growth cycles are 90 s: about fifteen minutes for a win. */
        const val WIN_GROWTH = 10

        /** Ardougne and Varrock: the surface loc, the landing below, the pit ladder, the landing above. */
        private val ENTRANCES =
            listOf(
                Entrance(
                    CoordGrid(2561, 3320, 0),
                    CoordGrid(2662, 9641, 0),
                    CoordGrid(2661, 9641, 0),
                    CoordGrid(2561, 3321, 0),
                    Ratcatchers.SENT_TO_JACK,
                ),
                Entrance(
                    CoordGrid(3267, 3400, 0),
                    CoordGrid(2894, 5097, 0),
                    CoordGrid(2895, 5097, 0),
                    CoordGrid(3266, 3400, 0),
                    RatcatchersJack.SENT_TO_JOE,
                ),
                // Port Sarim (Shortest Path's manhole/ladder tiles).
                Entrance(
                    CoordGrid(3018, 3232, 0),
                    CoordGrid(2962, 9650, 0),
                    CoordGrid(2962, 9651, 0),
                    CoordGrid(3018, 3233, 0),
                    RatcatchersJoe.SENT_TO_FACE,
                    sarim = true,
                ),
            )
    }
}

internal object RpLocs : LocReferences() {
    val ladder_down = find("vc_ladder_down")
    val manhole = find("vc_manhole_open")
    val ladder = find("vc_ladder")
}
