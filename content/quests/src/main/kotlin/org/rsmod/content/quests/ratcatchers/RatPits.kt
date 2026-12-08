package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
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
import org.rsmod.game.type.obj.ObjTypeList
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
 * Authored (OSRS's pits are player against player; manager-approved 2026-12-08):
 * - The pit's ratcatcher fields a house cat of the same kind with the same Wiki stats and matches
 *   the bet, so an equal match is a coin flip. The house cat fights to the death unmodified.
 * - Rats to win ([RATS_TO_WIN], the Wiki gives no numbers): kitten 2, cat 3, overgrown 4, wily 5.
 * - A win pays the pot (twice the bet). The pit rats are the cache's three pitrat_sarim types
 *   (Rat: 4 hp 1/1/4, 2 hp 4/4/1, 2 hp 1/4/3), max hit 1, the same sequence for both cats.
 * - Catspeak strategies (Wiki labels and directions): "greatly" is x1.5 / x0.5 and plain x1.25 /
 *   x0.75 on Attack, Strength (and max hit), Defence and Hitpoints. "Be careful" leaves at half
 *   health, "stay in" at a quarter. Without a catspeak amulet the cat fights to the death.
 * - The fight is resolved behind the npc's commentary, a round every 4 ticks, not with spawned
 *   rats. Entrances: Ardougne, Varrock and Port Sarim open at Ratcatchers 40, 90 and 105 (Jimmy's
 *   manual, Jack's go-ahead, The Face's summons); Keldagrim's stairs keep the Shortest Path rows.
 *   Entering the Port Sarim pit completes Falador Medium "Visit the Port Sarim Rat Pits.".
 * - All npc lines here are authored.
 */
class RatPits
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
    private val objRepo: ObjRepository,
) : PluginScript() {
    enum class Kind(val prefix: String, val label: String, val stats: Stats) {
        Kitten("kittenobject", "kitten", Stats(4, 1, 1, 1, 0)),
        Cat("growncatobject", "cat", Stats(6, 4, 3, 1, 0)),
        Overgrown("overgrowncatobject", "overgrown cat", Stats(10, 3, 5, 1, 0)),
        Wily("wileycatobject", "wily cat", Stats(12, 12, 8, 2, 2)),
    }

    data class Stats(val hp: Int, val attack: Int, val strength: Int, val maxHit: Int, val defence: Int)

    enum class Strategy(val label: String, val offence: Double, val defence: Double, val leaveAt: Double) {
        Careful("Just be careful in there cat.", 0.5, 1.5, 0.5),
        StayIn("Stay in for as long as you can.", 0.75, 1.25, 0.25),
        NoGuts("No guts, no glory!", 1.25, 0.75, 0.0),
        Berserk("Go berserk!", 1.5, 0.5, 0.0),
        None("", 1.0, 1.0, 0.0),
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
        // Authored lines (the Wiki has no Rat Pits transcript).
        if (player.questState(RATCATCHERS) < pit.opens) {
            startDialogue(npc) { chatNpc(neutral, "Not now, I'm busy.") }
            return
        }
        var fight = false
        startDialogue(npc) {
            chatNpc(happy, "Fancy a bout in the ${pit.name} pits? My ${pit.kind.label} against yours, winner takes the pot.")
            fight = choice2("Yes, let's fight.", true, "No thanks.", false)
        }
        if (!fight) return
        val form = PetHooks.followerForm(player)
        if (form == null || !form.item.startsWith(pit.kind.prefix)) {
            startDialogue(npc) { chatNpc(neutral, "You'll need a ${pit.kind.label} following you to fight in this pit.") }
            return
        }
        val bet = countDialog("Enter your bet (100-20,000 coins):")
        if (bet !in MIN_BET..MAX_BET) {
            startDialogue(npc) { chatNpc(neutral, "Bets are between 100 and 20,000 coins.") }
            return
        }
        if (inv.count(objTypes[RfkObjs.coins]) < bet) {
            mes("You don't have that many coins.")
            return
        }
        val strategy = chooseStrategy(npc)
        invDel(inv, RfkObjs.coins, bet)
        val result = fight(pit, npc, strategy)
        when (result) {
            Result.Won -> {
                invAddOrDrop(objRepo, RfkObjs.coins, bet * 2)
                mes("Your cat wins the match! You win ${bet * 2} coins.")
                if (pit.growth) PetHooks.growKitten(player, WIN_GROWTH)
            }
            Result.Draw -> {
                invAddOrDrop(objRepo, RfkObjs.coins, bet)
                mes("Both cats are worn out: the match is a draw and your bet is returned.")
            }
            Result.Lost -> {
                mes("Your cat loses the match.")
                if (pit.growth) PetHooks.growKitten(player, LOSE_GROWTH)
            }
            Result.Died -> {
                PetHooks.loseFollower(player)
                mes("Your cat has passed away.")
            }
        }
    }

    private suspend fun ProtectedAccess.chooseStrategy(npc: Npc): Strategy {
        if (RcObjs.catspeak.none { it in worn }) return Strategy.None
        var picked = Strategy.None
        startDialogue(npc) {
            picked =
                choice4(
                    Strategy.Careful.label,
                    Strategy.Careful,
                    Strategy.StayIn.label,
                    Strategy.StayIn,
                    Strategy.NoGuts.label,
                    Strategy.NoGuts,
                    Strategy.Berserk.label,
                    Strategy.Berserk,
                )
        }
        return picked
    }

    enum class Result {
        Won,
        Lost,
        Draw,
        Died,
    }

    private class Fighter(base: Stats, s: Strategy) {
        val attack = scale(base.attack, s.offence)
        val strength = scale(base.strength, s.offence)
        val maxHit = scale(base.maxHit, s.offence)
        val defence = if (base.defence == 0) 0 else scale(base.defence, s.defence)
        val maxHp = scale(base.hp, s.defence)
        val leaveAt = (maxHp * s.leaveAt).toInt()
        var hp = maxHp
        var kills = 0
        var ratHp = -1
        var rat = 0
        var out = false
        var dead = false

        private fun scale(v: Int, f: Double) = maxOf(1, Math.round(v * f).toInt())
    }

    private suspend fun ProtectedAccess.fight(pit: Pit, npc: Npc, strategy: Strategy): Result {
        val need = RATS_TO_WIN.getValue(pit.kind)
        val rats = List(need + ROUND_CAP) { PIT_RATS[random.of(PIT_RATS.size)] }
        val mine = Fighter(pit.kind.stats, strategy)
        val house = Fighter(pit.kind.stats, Strategy.None)
        mes("The cats are let loose in the pit...")
        repeat(ROUND_CAP) {
            delay(ROUND_TICKS)
            round(mine, rats)
            round(house, rats)
            val myWin = mine.kills >= need
            val houseWin = house.kills >= need
            if (myWin && houseWin) return Result.Draw
            if (myWin) return Result.Won
            if (houseWin) return if (mine.dead) Result.Died else Result.Lost
            if (mine.out && house.out) return if (mine.dead) Result.Died else Result.Draw
            if (mine.out) return if (mine.dead) Result.Died else Result.Lost
            if (house.out) return Result.Won
        }
        return Result.Draw
    }

    private fun ProtectedAccess.round(cat: Fighter, rats: List<PitRat>) {
        if (cat.out) return
        val rat = rats[cat.rat]
        if (cat.ratHp < 0) cat.ratHp = rat.hp
        if (hits(cat.attack, rat.defence)) cat.ratHp -= random.of(cat.maxHit + 1)
        if (cat.ratHp <= 0) {
            cat.kills++
            cat.rat++
            cat.ratHp = -1
            return
        }
        if (hits(rat.attack, cat.defence)) cat.hp -= random.of(RAT_MAX_HIT + 1)
        when {
            cat.hp <= 0 -> {
                cat.out = true
                cat.dead = true
            }
            cat.leaveAt > 0 && cat.hp <= cat.leaveAt -> cat.out = true
        }
    }

    /** OSRS accuracy with no equipment: (A+8)*64 against (D+9)*64. */
    private fun hits(attack: Int, defence: Int): Boolean {
        val a = (attack + 8) * 64
        val d = (defence + 9) * 64
        val chance = if (a > d) 1.0 - (d + 2.0) / (2.0 * (a + 1)) else a / (2.0 * (d + 1))
        return random.of(10_000) < (chance * 10_000).toInt()
    }

    class PitRat(val hp: Int, val attack: Int, val defence: Int)

    private class Entrance(val top: CoordGrid, val pit: CoordGrid, val pitLadder: CoordGrid, val surface: CoordGrid, val opens: Int, val sarim: Boolean = false)

    companion object {
        const val MIN_BET = 100
        const val MAX_BET = 20_000
        const val ROUND_TICKS = 4
        const val ROUND_CAP = 100
        const val RAT_MAX_HIT = 1

        /** Kitten growth cycles are 90 s: fifteen minutes for a win, half for a loss. */
        const val WIN_GROWTH = 10
        const val LOSE_GROWTH = 5

        /** Authored rats to win per cat kind (manager: log the numbers in code). */
        val RATS_TO_WIN = mapOf(Kind.Kitten to 2, Kind.Cat to 3, Kind.Overgrown to 4, Kind.Wily to 5)

        /** pitrat_sarim_def / _agr / _neu (cache: hitpoints, attack, defence). */
        val PIT_RATS = listOf(PitRat(4, 1, 4), PitRat(2, 4, 1), PitRat(2, 1, 3))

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
