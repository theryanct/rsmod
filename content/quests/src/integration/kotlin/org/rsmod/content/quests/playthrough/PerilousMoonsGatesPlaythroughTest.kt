package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.area.checker.AreaChecker
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varns
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.mapMultiway
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.npc.vars.intVarn
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.queueDeath as queuePlayerDeath
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.content.quests.perilousmoon.PerilousMoonsHooks
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons at the gates of Cam Torum (0 -> 5), strict (every live script), on the real map, no stage set: the
 * builders' chat, Attala and Zuma's refusal without the requirements and the start with them, the reminder at 2, the
 * quest's Sulphur Nagua fought to death at 2, and the return to Attala. A start chat closed before "Yes." stays 0;
 * a return closed before the builder's line on Jess stays 4 and plays again; a relog keeps each stage.
 * The cast's world spawns (the quests' npcs.toml) are staged, as playthroughs load no world spawns.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsGatesPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the gates played from the start to cam torum`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                combat = true
                atTheGates()
                meetRequirements()
                talk(BUILDERS_VIS, at = BUILDERS, options = listOf("Goodbye."))
                expectState(0)
                // "Talking to Zuma or Attala": the scene's opening, then closed before "Yes.".
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(0)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
                expectState(PerilousMoons.STARTED)
                relogHere()
                expectState(PerilousMoons.STARTED)
                talk(ZUMA_VIS, at = ZUMA)
                expectState(PerilousMoons.STARTED)
                // No world spawn: their own Sulphur Nagua is there as they come near the spring.
                standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
                // A relog beside her: she is back at once, and the fight below finds the game's own one or goes red.
                expectNpc(NAGUA, NAGUA_SPAWN, radius = 2)
                relogHere()
                fightToDeath(NAGUA, CombatStats.END_GAME, at = NAGUA_SPAWN, spawned = true)
                expectState(PerilousMoons.NAGUA_DEAD)
                relogHere()
                expectState(PerilousMoons.NAGUA_DEAD)
                standAt(ATTALA.translate(0, -1), teleport = true)
                // "Returning to Attala" closed before the builder's line on Jess: still 4, and it plays again.
                talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
                expectState(PerilousMoons.NAGUA_DEAD)
                talk(ATTALA_VIS, at = ATTALA)
                expectState(PerilousMoons.CAM_TORUM)
                relogHere()
                expectState(PerilousMoons.CAM_TORUM)
                talk(BUILDERS_VIS, at = BUILDERS)
                expectState(PerilousMoons.CAM_TORUM)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons attala refuses a player without the requirements`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                atTheGates()
                // "If the player does not meet the quest requirements:" (Twilight's Promise not done).
                talk(ATTALA_VIS, at = ATTALA)
                expectState(0)
            }
        )
    }

    /**
     * A second player, at stage 0, is shown no nagua (its multinpc child is none for them) but the server falls back
     * to the base, which has Attack: nothing of theirs lands, whatever kind of hit (melee, ranged, magic, typeless: a
     * cannon's or a multi-target attack's splash is one of these, from the player), a real swing of theirs neither,
     * and it doesn't go after them (the spec's owner_only spawn). The first player's hits, at stage 2, land.
     */
    @Test
    fun GameTestState.`perilous moons the quest nagua is only for players at stage 2`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                atTheGates()
                meetRequirements()
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
                expectState(PerilousMoons.STARTED)
                standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
                server("a second player at stage 0 can't hurt the nagua; the first player at 2 can") { player ->
                    val scope = checkNotNull(world)
                    val nagua = waitOwn(scope, player)
                    val other = stageZero(scope)
                    val full = nagua.hitpoints
                    for (type in HitType.entries) {
                        nagua.queueHit(other, 1, type, HIT, NaguaProbe.modifier())
                        scope.advance(ticks = 2)
                        check(nagua.hitpoints == full) { "a $type hit from a player at 0 landed: ${nagua.hitpoints}/$full" }
                    }
                    var t = 0
                    while (t++ < SWING_TICKS) {
                        if (other.interaction == null) with(scope) { other.opNpc2(nagua) }
                        scope.advance(ticks = 1)
                    }
                    check(nagua.hitpoints == full) { "a real swing from a player at 0 landed: ${nagua.hitpoints}/$full" }
                    check(other.hitpoints == OTHER_HP) { "the nagua went after the player at 0: ${other.hitpoints}/$OTHER_HP" }
                    scope.unregisterPlayer(other)
                    nagua.queueHit(player, 1, HitType.Melee, HIT, NaguaProbe.modifier())
                    scope.advance(ticks = 2)
                    check(nagua.hitpoints == full - HIT) { "the stage 2 player's hit: ${nagua.hitpoints}/$full" }
                }
                expectState(PerilousMoons.STARTED)
            }
        ) {
            world = this
        }
    }

    /**
     * Another player and the owner's nagua: at 0 the cache shows it as nothing (no click to make); a second player at 2,
     * who sees every nagua, swings and casts on it: nothing lands, no Magic xp (casts cost no runes in the test world).
     * Single combat tells them "Someone else is fighting that." Afterwards the owner's own real Attack still lands (they
     * are not kept off it).
     */
    @Test
    fun GameTestState.`perilous moons another player's swings and spell on the owner's nagua are refused, the owner still fights it`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                toStageTwo()
                server("a player at 0 shown nothing, swings and a spell from one at 2, then the owner's Attack") { player ->
                    val scope = checkNotNull(world)
                    val nagua = waitOwn(scope, player)
                    val full = nagua.hitpoints
                    val windStrike = cacheTypes.components.values.first { it.internalName == WIND_STRIKE }
                    val air = scope.objTypes.values.first { it.internalName == "airrune" }
                    val mind = scope.objTypes.values.first { it.internalName == "mindrune" }
                    val multi = NaguaProbe.multiway(nagua)
                    val failures = mutableListOf<String>()
                    // At 0 the cache shows the nagua as nothing: a player there has nothing to click.
                    val zero = besideAt(scope, 0, OTHER_UUID)
                    NaguaProbe.shownTo(zero, nagua)?.let { failures += "a player at 0 is shown $it" }
                    scope.unregisterPlayer(zero)
                    // A second player at 2 sees every nagua: theirs and the owner's.
                    for ((stage, uuid) in listOf(PerilousMoons.STARTED to SECOND_UUID)) {
                        val other = besideAt(scope, stage, uuid)
                        other.inv[0] = InvObj(air, RUNES)
                        other.inv[1] = InvObj(mind, RUNES)
                        with(scope) {
                            other.setBaseLevel(stats.magic, 99)
                            other.setCurrentLevel(stats.magic, 99)
                        }
                        var t = 0
                        while (t++ < SWING_TICKS) {
                            if (other.interaction == null) with(scope) { other.opNpc2(nagua) }
                            scope.advance(ticks = 1)
                        }
                        val swingMessages = messagesOf(other)
                        val magicXp = other.statMap.getFineXP(stats.magic)
                        println(
                            "PM-NAGUA before the spell: interaction ${other.interaction}, delayed ${other.isDelayed}, " +
                                "aggressive_npc ${other.vars[varps.aggressive_npc]}, spellbook ${other.vars[varbits.spellbook]}, " +
                                "own nagua ${NaguaProbe.own(other)?.coords}, owner's at ${nagua.coords}, other at ${other.coords}"
                        )
                        // Where a refused cast can stop: the single-combat claim (PvNCombatScript.canAttack) or the
                        // attack delay (PvNCombat: a delayed player only continues, silently).
                        println(
                            "PM-NAGUA claim: owner's nagua lastcombat ${nagua.diagLastCombat}, clock ${other.currentMapClock}, " +
                                "aggressive_player ${nagua.diagAggressive} (owner ${player.uid}, other ${other.uid}), " +
                                "other's action delay ${other.actionDelay}"
                        )
                        with(scope) { other.castOnNpc(nagua, windStrike) }
                        repeat(SWING_TICKS) { tick ->
                            scope.advance(ticks = 1)
                            println("PM-NAGUA spell tick $tick: interaction ${other.interaction}, delayed ${other.isDelayed}, other at ${other.coords}")
                        }
                        val runes = with(scope) { other.inv.count(air) to other.inv.count(mind) }
                        val messages = messagesOf(other)
                        println("PM-NAGUA another player at $stage: multiway $multi, swings told $swingMessages, after the spell $messages, runes $runes, magic xp $magicXp -> ${other.statMap.getFineXP(stats.magic)}, nagua ${nagua.hitpoints}/$full")
                        val refusedXp = other.statMap.getFineXP(stats.magic)
                        val ownerHpAfterSpell = nagua.hitpoints
                        // Control: the same cast on their own nagua must land (xp, runes, its hp), else the cast never fired.
                        val ownNagua = NaguaProbe.own(other)
                        if (ownNagua == null) {
                            failures += "control: the player at $stage has no nagua of their own"
                        } else {
                            val ownFull = ownNagua.hitpoints
                            val xpBefore = other.statMap.getFineXP(stats.magic)
                            with(scope) { other.castOnNpc(ownNagua, windStrike) }
                            scope.advance(ticks = SWING_TICKS)
                            val ownRunes = with(scope) { other.inv.count(air) to other.inv.count(mind) }
                            val ownMessages = messagesOf(other)
                            println(
                                "PM-NAGUA control, own nagua: magic xp $xpBefore -> ${other.statMap.getFineXP(stats.magic)}, " +
                                    "runes $ownRunes, own nagua ${ownNagua.hitpoints}/$ownFull, told $ownMessages"
                            )
                            if (other.statMap.getFineXP(stats.magic) == xpBefore && ownNagua.hitpoints == ownFull) {
                                failures += "control: the cast on their own nagua did nothing either (told $ownMessages): the test's cast never fires"
                            }
                        }
                        if (refusedXp != magicXp) failures += "a spell from a player at $stage gave Magic xp: $magicXp -> $refusedXp"
                        if (ownerHpAfterSpell != full) failures += "a player at $stage landed on it: $ownerHpAfterSpell/$full"
                        if (!multi && SOMEONE_ELSE !in messages) failures += "a player at $stage wasn't told \"$SOMEONE_ELSE\" after the spell: $messages"
                        scope.unregisterPlayer(other)
                    }
                    with(scope) {
                        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                            player.setBaseLevel(stat, 99)
                            player.setCurrentLevel(stat, 99)
                        }
                    }
                    var waited = 0
                    while (nagua.hitpoints == full && waited++ < OWNER_TICKS) {
                        if (player.interaction == null) with(scope) { player.opNpc2(nagua) }
                        scope.advance(ticks = 1)
                    }
                    check(nagua.hitpoints < full) { "the owner's Attack landed nothing in $OWNER_TICKS ticks after the other player left" }
                    check(runCatching { scope.assertMessagesSent(SOMEONE_ELSE, player = player) }.isFailure) { "the owner was told \"$SOMEONE_ELSE\"" }
                    check(failures.isEmpty()) { failures.joinToString("; ") }
                }
                expectState(PerilousMoons.STARTED)
            }
        ) {
            world = this
        }
    }

    /**
     * A player at 2 finds their own nagua on the spring's tile by coming near, nothing else; a second player at 2 finds
     * theirs on the same tile, and neither lands anything on the other's (owner_only).
     */
    @Test
    fun GameTestState.`perilous moons each player at stage 2 finds their own nagua by the spring`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                toStageTwo()
                server("their own nagua, and a second player's on the same tile") { player ->
                    val scope = checkNotNull(world)
                    val mine = waitOwn(scope, player)
                    val second = besideAt(scope, PerilousMoons.STARTED, SECOND_UUID)
                    val theirs = waitOwn(scope, second)
                    check(theirs !== mine) { "the second player was given the first one's nagua" }
                    check(NaguaProbe.all().size == 2) { "naguas: ${NaguaProbe.all().size}, not one each" }
                    for ((striker, target) in listOf(second to mine, player to theirs)) {
                        val full = target.hitpoints
                        target.queueHit(striker, 1, HitType.Melee, HIT, NaguaProbe.modifier())
                        scope.advance(ticks = 2)
                        check(target.hitpoints == full) { "a hit on another player's nagua landed: ${target.hitpoints}/$full" }
                    }
                    scope.unregisterPlayer(second)
                }
                expectState(PerilousMoons.STARTED)
            }
        ) {
            world = this
        }
    }

    /**
     * Their nagua is there whatever happens at 2: a walk away and back (the same one), a death and the walk back, a relog
     * and a restart (the world without it, then the login): each time one, never two.
     */
    @Test
    fun GameTestState.`perilous moons the nagua comes back after a walk away a death a relog and a restart never two`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                toStageTwo()
                server("a walk away and back: the same one") { player ->
                    val scope = checkNotNull(world)
                    val first = waitOwn(scope, player)
                    with(scope) { player.teleport(FAR) }
                    scope.advance(ticks = AWAY_TICKS)
                    with(scope) { player.teleport(NAGUA_SPAWN.translate(-1, -1)) }
                    scope.advance(ticks = SPAWN_TICKS)
                    check(NaguaProbe.own(player) === first) { "after a walk away: not the same nagua" }
                    check(NaguaProbe.all().size == 1) { "after a walk away: ${NaguaProbe.all().size} naguas" }
                }
                server("a death and the walk back: one") { player ->
                    val scope = checkNotNull(world)
                    with(scope) { player.setCurrentLevel(stats.hitpoints, 0) }
                    player.queuePlayerDeath()
                    var t = 0
                    while ((player.coords.chebyshevDistance(NAGUA_SPAWN) <= NEAR || player.isAccessProtected) && t++ < DEATH_TICKS) scope.advance()
                    check(player.coords.chebyshevDistance(NAGUA_SPAWN) > NEAR) { "no respawn away from the spring: ${player.coords}" }
                    with(scope) { player.teleport(NAGUA_SPAWN.translate(-1, -1)) }
                    waitOwn(scope, player)
                    check(NaguaProbe.all().size == 1) { "after a death: ${NaguaProbe.all().size} naguas" }
                }
                relogHere()
                expectState(PerilousMoons.STARTED)
                server("after the relog: one") { player ->
                    waitOwn(checkNotNull(world), player)
                    check(NaguaProbe.all().size == 1) { "after a relog: ${NaguaProbe.all().size} naguas" }
                }
                server("a restart (the world without it, then the login): one") { player ->
                    val scope = checkNotNull(world)
                    val back = scope.relog(player) { check(NaguaProbe.all().isEmpty()) { "a nagua left after the logout" } }
                    waitOwn(scope, back)
                    check(NaguaProbe.all().size == 1) { "after a restart: ${NaguaProbe.all().size} naguas" }
                }
            }
        ) {
            world = this
        }
    }

    /** The kill gives 4 once, also with the player's death queued in the same tick; no nagua comes back at 4. */
    @Test
    fun GameTestState.`perilous moons the nagua's kill gives stage 4 once also with a death in the same tick`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                toStageTwo()
                server("the kill and the player's death in the same tick: 4, and no nagua again") { player ->
                    val scope = checkNotNull(world)
                    val nagua = waitOwn(scope, player)
                    nagua.heroPoints(player, KILL_DAMAGE)
                    nagua.queueDeath()
                    with(scope) { player.setCurrentLevel(stats.hitpoints, 0) }
                    player.queuePlayerDeath()
                    var t = 0
                    while ((player.questState(PERILOUS_MOONS) != PerilousMoons.NAGUA_DEAD || player.isAccessProtected) && t++ < DEATH_TICKS) scope.advance()
                    check(player.questState(PERILOUS_MOONS) == PerilousMoons.NAGUA_DEAD) { "after the kill: ${player.questState(PERILOUS_MOONS)}" }
                    with(scope) { player.teleport(NAGUA_SPAWN.translate(-1, -1)) }
                    scope.advance(ticks = AWAY_TICKS)
                    check(NaguaProbe.all().isEmpty()) { "a nagua at 4: ${NaguaProbe.all().size}" }
                }
                expectState(PerilousMoons.NAGUA_DEAD)
            }
        ) {
            world = this
        }
    }

    /**
     * A logout in the kill's tick: either the kill counted (4, no nagua again) or the logout took the nagua first
     * (still 2, and one fresh one there at the login, whose kill then gives 4). Never 4 with a nagua, never two.
     */
    @Test
    fun GameTestState.`perilous moons a logout in the nagua's kill tick gives stage 4 once`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, NaguaProbe::class) {
                combat = true
                toStageTwo()
                server("the kill and a logout in the same tick") { player ->
                    val scope = checkNotNull(world)
                    val nagua = waitOwn(scope, player)
                    nagua.heroPoints(player, KILL_DAMAGE)
                    nagua.queueDeath()
                    val back = scope.relog(player)
                    scope.advance(ticks = AWAY_TICKS)
                    val stage = back.questState(PERILOUS_MOONS)
                    println("PM-NAGUA logout in the kill's tick: stage $stage, naguas ${NaguaProbe.all().size}")
                    if (stage == PerilousMoons.STARTED) {
                        val again = waitOwn(scope, back)
                        check(NaguaProbe.all().size == 1) { "after the login: ${NaguaProbe.all().size} naguas" }
                        again.heroPoints(back, KILL_DAMAGE)
                        again.queueDeath()
                        scope.advance(ticks = KILL_TICKS)
                    }
                    check(back.questState(PERILOUS_MOONS) == PerilousMoons.NAGUA_DEAD) { "after the kill: ${back.questState(PERILOUS_MOONS)}" }
                    scope.advance(ticks = AWAY_TICKS)
                    check(NaguaProbe.all().isEmpty()) { "a nagua at 4: ${NaguaProbe.all().size}" }
                }
            }
        ) {
            world = this
        }
    }

    /** The start (0 -> 2) with the requirements, then near the spring. */
    private fun PlaythroughBuilder.toStageTwo() {
        atTheGates()
        meetRequirements()
        talk(ATTALA_VIS, at = ATTALA, options = listOf("Yes."))
        expectState(PerilousMoons.STARTED)
        standAt(NAGUA_SPAWN.translate(-1, -1), teleport = true)
    }

    /** [player]'s own nagua, there within [SPAWN_TICKS] (nothing done but standing near the spring). */
    private fun waitOwn(scope: GameTestScope, player: Player): Npc {
        var t = 0
        while (NaguaProbe.own(player) == null && t++ < SPAWN_TICKS) scope.advance()
        val nagua = checkNotNull(NaguaProbe.own(player)) { "no nagua of their own $SPAWN_TICKS ticks by the spring (at ${player.coords})" }
        check(nagua.coords == NAGUA_SPAWN) { "their nagua at ${nagua.coords}, not $NAGUA_SPAWN" }
        return nagua
    }

    /** Every game message [player] was sent so far. */
    private fun messagesOf(player: Player): List<String> = (player.client as CaptureClient).mapOf(MessageGame::message)

    /** A second player next to the nagua at stage 0, with the stats to hit it. */
    private fun GameTestState.stageZero(scope: GameTestScope): Player = besideAt(scope, 0, OTHER_UUID)

    /** A second player next to the spring at [stage], with the stats to hit a nagua. */
    private fun GameTestState.besideAt(scope: GameTestScope, stage: Int, uuid: Long): Player {
        val quest = cacheTypes.varbits.values.first { it.internalName == "pmoon_quest" }
        val other = scope.registerPlayer(NAGUA_SPAWN.translate(1, -1), uuid = uuid)
        VarPlayerIntMapSetter.set(other, quest, stage)
        with(scope) {
            for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.slayer)) {
                other.setBaseLevel(stat, 99)
                other.setCurrentLevel(stat, 99)
            }
            other.setBaseLevel(stats.hitpoints, OTHER_HP)
            other.setCurrentLevel(stats.hitpoints, OTHER_HP)
        }
        return other
    }

    private fun PlaythroughBuilder.atTheGates() {
        worldNpc(ATTALA_BASE, ATTALA)
        worldNpc(ZUMA_BASE, ZUMA)
        worldNpc(BUILDERS_BASE, BUILDERS)
        standAt(ATTALA.translate(0, -1), teleport = true)
    }

    private fun PlaythroughBuilder.meetRequirements() {
        completeOtherQuest(TWILIGHTS_PROMISE)
        setLevel("slayer", 48)
        setLevel("hunter", 20)
        setLevel("fishing", 20)
        setLevel("runecrafting", 20)
        setLevel("construction", 10)
    }

    private companion object {
        const val ATTALA_BASE = "pmoon_attala_gates"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_BASE = "pmoon_zuma_gates"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val BUILDERS_BASE = "pmoon_digsite_workers_plank"
        const val BUILDERS_VIS = "pmoon_digsite_workers_plank_vis"
        const val NAGUA = "pmoon_quest_nagua"

        /** The quests' npcs.toml spawns. */
        val ATTALA = CoordGrid(1435, 3124, 0)
        val ZUMA = CoordGrid(1434, 3124, 0)
        val BUILDERS = CoordGrid(1436, 3122, 0)
        val NAGUA_SPAWN = CoordGrid(1453, 3129, 0)

        const val HIT = 10
        const val SWING_TICKS = 12
        const val OTHER_HP = 99
        const val OTHER_UUID = 7_301_000_001L
        const val SECOND_UUID = 7_301_000_002L

        /** Attala's tile south: past PerilousMoonsHooks.NAGUA_NEAR from the spring. */
        val FAR = CoordGrid(1435, 3123, 0)
        val NEAR = PerilousMoonsHooks.NAGUA_NEAR
        const val SPAWN_TICKS = 5
        const val AWAY_TICKS = 20
        const val DEATH_TICKS = 30
        const val KILL_TICKS = 10
        /** More than its 100 hitpoints: the kill is the player's. */
        const val KILL_DAMAGE = 150
        const val WIND_STRIKE = "magic_spellbook:wind_strike"
        const val SOMEONE_ELSE = "Someone else is fighting that."
        const val RUNES = 100
        const val OWNER_TICKS = 30
    }
}

/** The live quest naguas (each player's own: the spec's spawn pm_nagua) and the hit modifier, for the nagua's cases. */
internal class NaguaProbe
@Inject
constructor(
    private val npcs: NpcList,
    private val hitModifier: NpcHitModifier,
    private val spawns: TempSpawns,
    private val areas: AreaChecker,
    private val interactions: NpcInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@NaguaProbe
    }

    companion object {
        private lateinit var current: NaguaProbe

        /** Every live quest nagua, whoever's. */
        fun all(): List<Npc> = current.npcs.filter { it.isSlotAssigned && it.type.internalName == "pmoon_quest_nagua" && it.hitpoints > 0 }

        /** The one live quest nagua (one player in the world). */
        fun nagua(): Npc = all().singleOrNull() ?: error("wanted one quest nagua: ${all().map { it.coords }}")

        /** [player]'s own nagua, or null. */
        fun own(player: Player): Npc? = current.spawns.active(player, "pm_nagua")

        fun modifier(): NpcHitModifier = current.hitModifier

        /** [npc]'s tile is in multi combat (no single-combat refusal there). */
        fun multiway(npc: Npc): Boolean = npc.mapMultiway(current.areas)

        /** The form of [npc] [player]'s client shows (null: none, nothing to click). */
        fun shownTo(player: Player, npc: Npc): String? =
            current.interactions.multiNpc(npc.visType, player.vars)?.internalName
    }
}

/** The npc's single-combat claim, as PvNCombatScript.canAttack reads it (for the refused cast's print). */
private val Npc.diagLastCombat: Int by intVarn(varns.lastcombat)
private val Npc.diagAggressive by typePlayerUidVarn(varns.aggressive_player)
