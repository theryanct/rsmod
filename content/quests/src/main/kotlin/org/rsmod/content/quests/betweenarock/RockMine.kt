package org.rsmod.content.quests.betweenarock

import jakarta.inject.Inject
import jakarta.inject.Provider
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.ASSEMBLED
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.BETWEEN_A_ROCK
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.COMPLETE
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.DEFEATED
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.mining.scripts.MiningOreOverrides
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Between a Rock...: inside Dondakan's rock (the Arzinian mine).
 * - Dondakan fires you in ([fireIntoRock]); gold ore and bars you carry vanish. The quest trip
 *   lasts 800 ticks (cache varbit `dwarfrock_inside_timeleft`) with the Wiki's helmet lines; taking
 *   the helmet off, or the time running out, pulls you out beside Dondakan and the rock absorbs
 *   the gold you mined. After the quest the trip has no time limit (Dondakan's chat or the cannon's
 *   Fire option, both needing the helmet worn).
 * - The flames: Jump-through on every wall of flame; Talk-to on the inner flames (stage 90) runs
 *   the Arzinian Being's speech and summons its avatar: Magic for the strongest at Attack or
 *   Strength, Ranging for Magic, Strength for Ranged, with a 1 in 10 random other form (Mod Ash:
 *   "randomize it just a little bit"). Under 6 gold ore carried it is the invincible blue form and
 *   heals every hit; 6-14 the level 125 form, 15+ the level 75 one (the form follows the gold
 *   carried each time you hit it). Killing it sets stage 100 and pulls you out.
 * - Logging out inside puts you back beside Dondakan on login.
 *
 * Simplified: no launch cutscene (the Wiki lines, then a teleport); the "Claustrophobia" and "In
 * Between" music unlocks aren't tracked; the golden cannonball isn't left inside the rock.
 */
class RockMine
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val avatarFights: Provider<QuestBossFight>,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(BetweenARock::class.java, "between_a_rock") }

    private val speakers: Map<String, NpcType> by lazy { mapOf("Arzinian Being of Bordanzan" to RockNpcs.being) }

    /** Helmet timer lines (Wiki "Golden helmet timer"): elapsed tick -> message. */
    private val helmetLines: Map<Int, String> by lazy {
        val out = LinkedHashMap<Int, String>()
        var at = -1
        for (node in dialogue.section("Golden helmet timer")) {
            when (node) {
                is Node.Action -> at = AFTER_TICKS.find(node.tag)?.groupValues?.get(1)?.toInt() ?: -1
                is Node.Box -> if (at >= 0) out[at] = node.text
                else -> {}
            }
        }
        out
    }

    private class Fight(val player: Player, var npc: Npc, val form: List<NpcType>)

    /** Live avatar fights by player uid. */
    private val fights = HashMap<Int, Fight>()

    override fun ScriptContext.startup() {
        onPlayerTimer(RockTimers.inside) { tick() }
        onPlayerLogin { loginOutside(player) }
        // Authored (the Wiki says nothing of a logout mid-fight): the avatar leaves with its player, not
        // at their next login (rsmod-backlog#1593).
        onPlayerLogout { despawnAvatar(player) }

        for (wall in RockLocs.firewalls) {
            if (!isLocOpBound(wall, 1)) onLocOpLabel(locTypes, wall, "Jump-through") { jumpThrough(it) }
        }
        for (centre in RockLocs.centre_flames) {
            if (!isLocOpBound(centre, 2)) onLocOpLabel(locTypes, centre, "Talk-to") { talkToFlames() }
        }
        if (!isLocOpBound(RockLocs.cannon, 1)) onLocOpLabel(locTypes, RockLocs.cannon, "Fire") { fireCannon() }

        // Each avatar's forms are its spec's (forms_chosen_by = "quest"): the carried gold says which he should have.
        for (key in AVATAR_SPECS) avatarFights.get().start(this, key, formFor = ::formFor, toForm = ::toForm)
        onEvent<NpcKilledEvent> { avatarKilled(this) }
        MiningOreOverrides.register { player, rock -> beingTaunt(player, rock) }
    }

    /* The trip */

    private suspend fun ProtectedAccess.tick() {
        if (!player.rockFlag(RockFlags.INSIDE)) {
            clearTimer(RockTimers.inside)
            return
        }
        if (!player.coords.inRockMine()) {
            // Died or teleported out: nothing to pull back.
            leave()
            return
        }
        val left = player.rockBit(RockVarBits.inside_timeleft)
        if (left > 0 && player.rockState == DEFEATED) {
            leave()
            telejump(collision.nearestWalkable(OUTSIDE))
            mes("You feel yourself being pulled back out of the rock.") // Authored (not Wiki).
            return
        }
        if (RockObjs.helmet !in player.worn) {
            eject()
            return
        }
        if (left <= 0) return
        val now = left - 1
        player.setRockBit(RockVarBits.inside_timeleft, now)
        helmetLines[TRIP_TICKS - now]?.let { mes(it) }
        if (now == 0) eject()
    }

    /** The helmet comes off: out beside Dondakan, and the gold you carry stays in the rock. */
    private fun ProtectedAccess.eject() {
        leave()
        telejump(collision.nearestWalkable(OUTSIDE))
        val removing = dialogue.section("Removing the helmet")
        removing.boxTexts().firstOrNull()?.let { mes(it) }
        val gold = invTotal(inv, RockObjs.gold_ore)
        if (gold > 0) {
            invDel(inv, RockObjs.gold_ore, gold)
            removing.cond("If the player had any gold ore on them:").boxTexts().firstOrNull()?.let { mes(it) }
        }
    }

    private fun ProtectedAccess.leave() {
        clearTimer(RockTimers.inside)
        player.setRockFlag(RockFlags.INSIDE, on = false)
        player.setRockBit(RockVarBits.inside_timeleft, 0)
        despawnAvatar(player)
    }

    private fun loginOutside(player: Player) {
        // A relog mid-trip: the old avatar (and its fight, keyed by the old login's uid) is gone
        // with the old session.
        val stale = fights.entries.filter { it.value.player.username == player.username }
        for ((uid, fight) in stale) {
            fights.remove(uid)
            if (fight.npc.isSlotAssigned) npcRepo.del(fight.npc, Int.MAX_VALUE)
        }
        // Still on the quest trip (Assembled, inside, helmet on): stay in the rock, the timer
        // re-armed, so "Talk-to" the flames summons the avatar again. Otherwise back outside.
        val onTrip =
            player.rockState == ASSEMBLED && player.rockFlag(RockFlags.INSIDE) && player.coords.inRockMine() &&
                RockObjs.helmet in player.worn
        if (onTrip) {
            player.timer(RockTimers.inside, 1)
            return
        }
        if (player.coords.inRockMine()) player.coords = collision.nearestWalkable(OUTSIDE)
        if (player.rockFlag(RockFlags.INSIDE)) {
            player.setRockFlag(RockFlags.INSIDE, on = false)
            player.setRockBit(RockVarBits.inside_timeleft, 0)
        }
    }

    private suspend fun ProtectedAccess.fireCannon() {
        when {
            player.rockState < COMPLETE -> mes("That's Dondakan's cannon. You'd better leave it alone.") // Authored.
            RockObjs.helmet !in player.worn ->
                // Transcript (post-quest Dondakan): the helmet is needed for the trip.
                mes("You need to wear that golden helmet... unless you want to crack open your skull on the rock.")
            else -> fireIntoRock(collision, timed = false)
        }
    }

    /* The flames */

    private suspend fun ProtectedAccess.jumpThrough(wall: BoundLocInfo) {
        val shape = wall.shapeId
        if (shape == WALL_STRAIGHT || shape == WALL_CORNER) {
            passThroughWall(wall)
            return
        }
        // Diagonal walls fill their tile: hop to the tile beyond it, away from the player.
        val at = wall.coords
        val dx = Integer.signum(at.x - player.coords.x)
        val dz = Integer.signum(at.z - player.coords.z)
        telejump(at.translate(dx, dz))
        delay(1)
    }

    private suspend fun ProtectedAccess.talkToFlames() {
        val live = fights[player.uid.packed]
        when {
            live != null && live.npc.isSlotAssigned -> mes("The avatar is already upon you!") // Authored.
            player.rockState != ASSEMBLED || !player.rockFlag(RockFlags.INSIDE) ->
                mes("The flames flicker, but nothing answers.") // Authored (not Wiki).
            else -> faceTheBeing()
        }
    }

    private suspend fun ProtectedAccess.faceTheBeing() {
        val form = pickForm()
        val gold = invTotal(inv, RockObjs.gold_ore)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If your highest combat stat is Attack or Strength:" to { form == RockNpcs.avatarMage },
                        "If your highest combat stat is Ranged:" to { form == RockNpcs.avatarWarrior },
                        "If your highest combat stat is Magic:" to { form == RockNpcs.avatarArcher },
                        "If you have no gold in your inventory:" to { gold < GOLD_ARMED - 1 },
                        "If you have 5-14 gold in your inventory:" to { gold in (GOLD_ARMED - 1) until GOLD_WEAK },
                        "If you have 15+ gold in your inventory:" to { gold >= GOLD_WEAK },
                    )
            )
        runQuestSection(null, dialogue, "Facing the Arzinian Being", hooks, speakers)
        val pin = collision.nearestWalkable(player.coords.translate(0, 1), radius = 2)
        val npc = Npc(npcTypes[form[tier(gold)]], pin)
        npcRepo.add(npc, AVATAR_TICKS)
        fights[player.uid.packed] = Fight(player, npc, form)
        npc.opPlayer2(player, aiInteractions)
    }

    /** The Being answers the player's strongest combat stat, "randomized just a little bit". */
    private fun ProtectedAccess.pickForm(): List<NpcType> {
        val melee = maxOf(statBase(stats.attack), statBase(stats.strength))
        val ranged = statBase(stats.ranged)
        val magic = statBase(stats.magic)
        val counter =
            when {
                magic > melee && magic >= ranged -> RockNpcs.avatarArcher
                ranged > melee && ranged > magic -> RockNpcs.avatarWarrior
                else -> RockNpcs.avatarMage
            }
        if (random.of(0, RANDOM_FORM_ONE_IN - 1) != 0) return counter
        val others = listOf(RockNpcs.avatarMage, RockNpcs.avatarArcher, RockNpcs.avatarWarrior) - setOf(counter)
        return others[random.of(0, others.size - 1)]
    }

    private fun tier(gold: Int): Int =
        when {
            gold < GOLD_ARMED -> 0
            gold < GOLD_WEAK -> 1
            else -> 2
        }

    /**
     * The form (the index in the avatar's spec: invincible, level 125, level 75) the carried gold allows, as a hit finds
     * him. An avatar with no fight of ours (a test spawn) keeps the form he has.
     */
    private fun formFor(npc: Npc): Int {
        val fight = fights.values.firstOrNull { it.npc === npc }
            ?: return RockNpcs.avatarForms.first { forms -> forms.any { it.id == npc.type.id } }.indexOfFirst { it.id == npc.type.id }
        return tier(fight.player.inv.count(objTypes[RockObjs.gold_ore]))
    }

    /** The avatar takes the shape the carried gold allows: that form's npc, at full hitpoints, on the same player. */
    private fun toForm(npc: Npc, index: Int) {
        val fight = fights.values.firstOrNull { it.npc === npc } ?: return
        val swapped = Npc(npcTypes[fight.form[index]], npc.coords)
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        npcRepo.add(swapped, AVATAR_TICKS)
        fight.npc = swapped
        swapped.opPlayer2(fight.player, aiInteractions)
    }

    private fun avatarKilled(event: NpcKilledEvent) {
        if (RockNpcs.avatars.none { it.id == event.npc.type.id }) return
        val entry = fights.entries.firstOrNull { it.value.npc === event.npc } ?: return
        fights.remove(entry.key)
        val player = entry.value.player
        player.setRockFlag(RockFlags.AVATAR_DEAD)
        if (player.rockState == ASSEMBLED) player.setQuestState(BETWEEN_A_ROCK, DEFEATED)
    }

    private fun despawnAvatar(player: Player) {
        val fight = fights.remove(player.uid.packed) ?: return
        if (fight.npc.isSlotAssigned) npcRepo.del(fight.npc, Int.MAX_VALUE)
    }

    /** "Randomly while mining gold": the Being's warnings during the quest trip (never a swap). */
    private fun beingTaunt(player: Player, rock: CoordGrid): ObjType? {
        if (!rock.inRockMine() || player.rockState != ASSEMBLED) return null
        if (random.of(0, TAUNT_ONE_IN - 1) != 0) return null
        val lines =
            dialogue.section("Randomly while mining gold").flatMap { it.children }.filterIsInstance<Node.Line>()
        if (lines.isNotEmpty()) player.mes("Arzinian Being of Bordanzan: ${lines[random.of(0, lines.size - 1)].text}")
        return null
    }

    companion object {
        /** dwarfrock_inside_timeleft at launch: the Wiki's eight minutes (800 ticks). */
        const val TRIP_TICKS = 800

        private const val GOLD_ARMED = 6
        private const val GOLD_WEAK = 15
        private const val AVATAR_TICKS = 1000

        /** The avatars' boss specs (content/bosses/specs), each with the forms of one of [RockNpcs.avatarForms]. */
        private val AVATAR_SPECS = listOf("arzinian_avatar_strength", "arzinian_avatar_ranging", "arzinian_avatar_magic")
        private const val RANDOM_FORM_ONE_IN = 10
        private const val TAUNT_ONE_IN = 60
        private const val WALL_STRAIGHT = 0
        private const val WALL_CORNER = 1

        private val AFTER_TICKS = Regex("""After (\d+) ticks""")

        /** Beside Dondakan (2824,10168) and his cannon. */
        val OUTSIDE = CoordGrid(2824, 10166, 0)

        /** West of the outer wall of flame (2347,4958), where Dondakan's shot lands. */
        val LANDING = CoordGrid(2344, 4958, 0)
    }
}

/**
 * Dondakan fires the player into the rock (the helmet must be worn; callers check). The quest trip
 * ([timed]) takes the gold ore and bars carried and starts the 800-tick helmet clock.
 */
internal suspend fun ProtectedAccess.fireIntoRock(collision: CollisionFlagMap, timed: Boolean) {
    if (timed) {
        for (gold in listOf(RockObjs.gold_ore, RockObjs.gold_bar)) {
            val count = invTotal(inv, gold)
            if (count > 0) invDel(inv, gold, count)
        }
        player.setRockBit(RockVarBits.inside_timeleft, RockMine.TRIP_TICKS)
        player.setRockBit(RockVarBits.inside_visited, 1)
    }
    player.setRockFlag(RockFlags.INSIDE)
    telejump(collision.nearestWalkable(RockMine.LANDING))
    timer(RockTimers.inside, 1)
    delay(1)
}
