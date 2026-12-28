package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.galvek.GalvekScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Finale
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Dragon Slayer II's Part V on the real map with every live script (Ds2Finale): Galvek on his live boss script, started
 * by Sir Tiffy at 200 (201 in it); every way out of the fight loses it (200) and frees the deck; his kill ends at 205 by
 * Bob's grave, a death as it lands included, and "End of the Battle" plays there, and again on each login there at 205 (it
 * writes no stage: Alec's is next); one Galvek in the world, the dream's or the quest's, both ways round.
 *
 * Same-thread: the quest framework's registries are global. Lean: no world or player is kept past a case.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2FinaleTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    /**
     * Sir Tiffy starts the fight (201) and Galvek comes; his kill: 205, by Bob's grave, his fight over. A logout with the
     * ending open: the login plays it again from its start, played to its end it closes, still 205, and Alec then
     * completes the quest.
     */
    @Test
    fun GameTestState.`dragon slayer ii galvek's kill ends by bob's grave and the ending plays again after a relog`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("Galvek's fight: a relog in it loses it, by design") {
                    startFight()
                    server("his kill: 205 and by the grave") { player ->
                        val scope = checkNotNull(world)
                        win(scope, player, galvek(scope))
                        hold(scope, player, MOVE_TICKS)
                        println("DS2-FINALE won: state ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}")
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING) { "after his kill: ${player.questState(DRAGON_SLAYER_II)}" }
                        check(byGrave(player)) { "not by the grave after his kill: ${player.coords}" }
                        freed(scope, player)
                    }
                    // The ending is open: a logout now leaves it unseen.
                    relogHere(restart = false)
                    // Checked inside the step that keeps it open: a step closing it would leave it unseen again.
                    server("the ending opens again by the grave, at 205", keepModal = true) { player ->
                        check(byGrave(player) && player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING) {
                            "after the login: ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}"
                        }
                        waitOpen(checkNotNull(world), player)
                    }
                    ending()
                }
                server("the ending played to its end, still 205 for Alec", keepModal = true) { player -> endingOver(player) }
                // The logout during the ending left nothing in the way: Alec finishes the quest.
                standAt(DragonSlayerIIPlaythroughTest.ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = DragonSlayerIIPlaythroughTest.ALEC, options = listOf("Let's talk about my quest."))
                expectComplete()
            }
        ) {
            world = this
        }
    }

    /**
     * Every way out of his fight loses it (200) and frees the deck, nobody keeping it: Sir Tiffy's Escape, a teleport, a
     * death and a logout (its login on the deck at 200, never stuck); each time the fight starts again, and the win last.
     */
    @Test
    fun GameTestState.`dragon slayer ii every way out of galvek's fight frees the deck and the fight starts again`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                // battle_checkpoint: a login on the deck is at its landing.
                expectLoginRelocation(Ds2Battle.GRAND_SHIP_X, Ds2Battle.GRAND_SHIP_Z, Ds2Battle.GRAND_SHIP_DECK, "battle_checkpoint: the grand ship's landing", level = DECK_LEVEL)
                ready()
                give(TABLET)
                // Sir Tiffy's Escape.
                timedRun("the fight, then Sir Tiffy's Escape") {
                    startFight()
                    server("Galvek out") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "Sir Tiffy's Escape") }
                }
                backByTorfinn()
                // A teleport.
                timedRun("the fight, then a teleport") {
                    startFight()
                    server("Galvek out") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    heldOp(TABLET, "Break")
                    idle(TABLET_TICKS)
                    server("after the teleport") { player -> lostAndFreed(checkNotNull(world), player, "a teleport") }
                }
                backByTorfinn()
                // A death.
                timedRun("the fight, then a death") {
                    startFight()
                    server("Galvek out, and a hit nobody survives") { player ->
                        galvek(checkNotNull(world))
                        player.queueHit(1, HitType.Typeless, FATAL)
                    }
                    idle(DEATH_TICKS)
                    server("after the death") { player -> lostAndFreed(checkNotNull(world), player, "a death") }
                }
                backByTorfinn()
                // A logout: the login is on the deck at 200, and Sir Tiffy starts it again.
                timedRun("the fight, then a logout") {
                    startFight()
                    server("Galvek out") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    relogHere(restart = false)
                    // Saved at 201: the login is on the deck at 201, and back to 200 a tick on (Ds2Finale.leave).
                    idle(LOGIN_TICKS)
                    server("after the logout") { player ->
                        lostAndFreed(checkNotNull(world), player, "a logout")
                        check(Ds2Battle.onGrandShip(player.coords)) { "the login at 200 isn't on the deck: ${player.coords}" }
                    }
                    // The win, after all of them.
                    startFight()
                    server("his kill after every way out") { player ->
                        val scope = checkNotNull(world)
                        win(scope, player, galvek(scope))
                        hold(scope, player, MOVE_TICKS)
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING && byGrave(player)) {
                            "after his kill: ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}"
                        }
                        freed(scope, player)
                    }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * A death as his kill lands (the player's fatal hit in, then his death): 205, the respawn by the grave and only there
     * (alive, and still there ticks on); a second death there at 205 respawns by the grave again; the ending, after a
     * relog, played to its end.
     */
    @Test
    fun GameTestState.`dragon slayer ii a death as galvek dies ends by bob's grave alive and once`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("the fight, then a death and his kill together") {
                    startFight()
                    server("the player's fatal hit and his kill") { player ->
                        val scope = checkNotNull(world)
                        val npc = galvek(scope)
                        player.queueHit(1, HitType.Typeless, FATAL)
                        var t = 0
                        while (player.hitpoints > 0 && t++ < DEATH_TICKS) scope.advance()
                        check(player.hitpoints <= 0) { "the fatal hit didn't land: ${player.hitpoints}" }
                        npc.heroPoints(player, npc.baseHitpointsLvl)
                        npc.hitpoints = 0
                        npc.queueDeath()
                        t = 0
                        while ((player.hitpoints <= 0 || !byGrave(player, RESPAWN_SPREAD)) && t++ < DEATH_TICKS * 2) scope.advance()
                        println("DS2-FINALE dying as he died: state ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}, hp ${player.hitpoints}")
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING) { "dying as he died: ${player.questState(DRAGON_SLAYER_II)}" }
                        check(byGrave(player, RESPAWN_SPREAD) && player.hitpoints > 0) { "dying as he died: at ${player.coords}, hp ${player.hitpoints}" }
                        // Once: still by the grave, no second respawn moving them.
                        val at = player.coords
                        repeat(DEATH_TICKS) { scope.advance() }
                        check(player.coords == at || byGrave(player, RESPAWN_SPREAD)) { "moved after the respawn: $at to ${player.coords}" }
                        freed(scope, player)
                        // A second death there at 205: by the grave again.
                        player.queueHit(1, HitType.Typeless, FATAL)
                        t = 0
                        while (player.hitpoints > 0 && t++ < DEATH_TICKS) scope.advance()
                        t = 0
                        while ((player.hitpoints <= 0) && t++ < DEATH_TICKS * 2) scope.advance()
                        check(byGrave(player, RESPAWN_SPREAD) && player.hitpoints > 0) { "the second death at 205: at ${player.coords}, hp ${player.hitpoints}" }
                    }
                    relogHere(restart = false)
                    server("the ending opens", keepModal = true) { player -> waitOpen(checkNotNull(world), player) }
                    ending()
                }
                server("the ending played to its end, still 205 for Alec", keepModal = true) { player -> endingOver(player) }
            }
        ) {
            world = this
        }
    }

    /**
     * One Galvek: with a quester at 200 on the deck the dream is refused at the pool (his line), nothing spawned; with the
     * dream on, the quester (off the deck by the Escape) is refused by Torfinn, still at 200 and off the deck; the dream
     * over, Torfinn takes them on and Sir Tiffy starts their fight.
     */
    @Test
    fun GameTestState.`dragon slayer ii a dream and the quest's galvek fight never share the deck`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var dreamer: Player? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                // The dreamer's pool: the test world has the real locs only where a step loaded them.
                preloadZone(POOL_AT)
                server("a finished player at the pool, the quester on the deck: refused") { _ ->
                    val scope = checkNotNull(world)
                    val other = dreamOf(scope)
                    dreamer = other
                    repeat(WAIT_TICKS) { scope.advance() }
                    println("DS2-FINALE the dream with a quester on the deck: at ${other.coords}, Galvek out ${script().isOut()}")
                    check(other.coords.level == 0 && !script().isOut()) { "the dream let them in: ${other.coords}, out ${script().isOut()}" }
                }
                npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                server("the quester off the deck: the dream lets them in") { _ ->
                    val scope = checkNotNull(world)
                    val other = checkNotNull(dreamer)
                    reminisce(scope, other)
                    var t = 0
                    while (other.coords.level != DECK_LEVEL && t++ < WAIT_TICKS) scope.advance()
                    check(script().inDream(other)) { "the dream didn't let them in: ${other.coords}" }
                    galvek(scope)
                }
                toTorfinn()
                server("Torfinn refuses while the dream is on") { player ->
                    val scope = checkNotNull(world)
                    with(scope) { checkNotNull(dreamer).setCurrentLevel(stats.hitpoints, HELD_HP) }
                    scope.advance()
                    check(!Ds2Battle.onGrandShip(player.coords) && player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) {
                        "with the dream on the quester got to ${player.coords} at ${player.questState(DRAGON_SLAYER_II)}"
                    }
                    // The dream over (a relog: by the pool); his fight goes.
                    dreamer = scope.relog(checkNotNull(dreamer))
                    freed(scope, player)
                }
                backByTorfinn()
                timedRun("their fight, the dream over") {
                    startFight()
                    server("Galvek out for the quester") { player ->
                        val scope = checkNotNull(world)
                        galvek(scope)
                        check(!script().inDream(checkNotNull(dreamer)) && script().inFight(player)) { "not the quester's fight" }
                        hold(scope, player, 1)
                    }
                    // The test's own end: the fight lost by the Escape, the deck freed.
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Sir Tiffy's "The Final Fight Begins" closed on its first page: still 200, no Galvek, the deck free; talked to again
     * and heard to its end, the fight starts (201), and his kill ends it as ever.
     */
    @Test
    fun GameTestState.`dragon slayer ii sir tiffy's chat closed early starts no fight and the next one does`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER, closeAt = CloseAt.AfterPages(0))
                expectState(Ds2Finale.READY)
                server("the chat closed early: no Galvek, the deck free") { player ->
                    val scope = checkNotNull(world)
                    repeat(SPAWN_TICKS) { hold(scope, player, 1) }
                    check(!script().isOut() && Ds2Finale.live?.busy(player) == false) { "a closed chat started his fight: out ${script().isOut()}" }
                }
                timedRun("the chat again, to his kill") {
                    startFight()
                    server("his kill: 205 and by the grave") { player ->
                        val scope = checkNotNull(world)
                        win(scope, player, galvek(scope))
                        hold(scope, player, MOVE_TICKS)
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING && byGrave(player)) {
                            "after his kill: ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}"
                        }
                    }
                    server("the ending open by the grave", keepModal = true) { player -> waitOpen(checkNotNull(world), player) }
                    ending()
                }
                server("the ending played to its end", keepModal = true) { player -> endingOver(player) }
            }
        ) {
            world = this
        }
    }

    /**
     * A logout at 201 with another player's battle (190) on the deck: the login lands at Torfinn's dock, back at 200 a
     * tick on; the battle gone, Torfinn takes them to the deck and Sir Tiffy starts the fight again.
     */
    @Test
    fun GameTestState.`dragon slayer ii a logout in galvek's fight with the deck taken logs in at rellekka at 200`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var battler: Player? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("the fight, another's battle on the deck, a logout") {
                    startFight()
                    server("Galvek out; another player's battle at 190 on the deck") { player ->
                        val scope = checkNotNull(world)
                        galvek(scope)
                        battler = otherAt(scope, DECK_MIDDLE, BATTLER_UUID, Ds2Battle.WAVE_ONE)
                        hold(scope, player, 1)
                    }
                    relogHere(restart = false)
                    idle(LOGIN_TICKS)
                    server("the login: at Rellekka, 200") { player ->
                        println("DS2-FINALE a login at 201 with the deck taken: ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}")
                        check(player.coords == Ds2Ungael.RELLEKKA && player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) {
                            "the login: ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}"
                        }
                        checkNotNull(world).unregisterPlayer(checkNotNull(battler))
                        freed(checkNotNull(world), player)
                    }
                }
                backByTorfinn()
                timedRun("the fight again") {
                    startFight()
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Off the deck and logged out before the arena's leave check: the logout resets his empty arena, so Galvek is not left
     * out with nobody there (the deck, Torfinn and the dream all refused); Torfinn takes them back and the fight starts.
     */
    @Test
    fun GameTestState.`dragon slayer ii off the deck and logged out at once leaves galvek's arena free`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("the fight, off the deck, a logout before the leave check") {
                    startFight()
                    // A server step doesn't tick: off the deck and logged out with no tick between, so the arena's leave
                    // check (every 4 ticks) can't come first; without BossArena's logout reset Galvek stays out.
                    server("Galvek out, the player put off the deck, the logout next with no tick") { player ->
                        val scope = checkNotNull(world)
                        galvek(scope)
                        with(scope) { player.telejump(Ds2Ungael.RELLEKKA) }
                        println("DS2-FINALE off the deck at ${player.coords}: Galvek out ${script().isOut()}")
                        check(!Ds2Battle.onGrandShip(player.coords)) { "still on the deck: ${player.coords}" }
                        check(script().isOut()) { "Galvek not out as they log out" }
                    }
                    relogHere(restart = false)
                    idle(LOGIN_TICKS)
                    server("after the logout: Galvek gone, 200") { player ->
                        println("DS2-FINALE off the deck and logged out: out ${script().isOut()}, ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}")
                        check(!script().isOut()) { "Galvek still out with nobody in his arena" }
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the login: ${player.questState(DRAGON_SLAYER_II)}" }
                        freed(checkNotNull(world), player)
                    }
                }
                backByTorfinn()
                timedRun("the fight again") {
                    startFight()
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Nobody else gets into the quester's fight. Before it, another player's battle on the deck (190) keeps the
     * quester's start off it. While it is on, a player at 195 who logs in on the deck lands at Torfinn's dock, and a
     * player at 200 who was never at 201 in it gets nothing from his kill, though they did most of the damage.
     */
    @Test
    fun GameTestState.`dragon slayer ii nobody else gets into the quester's galvek fight or its kill`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                server("another player's battle at 190 on the deck: no start for the quester") { player ->
                    val scope = checkNotNull(world)
                    val battler = otherAt(scope, DECK_MIDDLE, BATTLER_UUID, Ds2Battle.WAVE_ONE)
                    println("DS2-FINALE a battle at ${Ds2Battle.WAVE_ONE} at ${battler.coords}: busy ${Ds2Finale.live?.busy(player)}")
                    check(Ds2Battle.onGrandShip(battler.coords) && !script().isOut()) { "the battle isn't on the deck: ${battler.coords}" }
                    check(Ds2Finale.live?.busy(player) == true) { "the quester could start with another's battle on the deck" }
                    scope.unregisterPlayer(battler)
                    check(Ds2Finale.live?.busy(player) == false) { "the deck still busy with the battle gone" }
                }
                timedRun("the quester's fight, a bystander at 200 as his kill's hero") {
                    startFight()
                    server("a login at 195 on the deck; the bystander's kill credits nobody") { player ->
                        val scope = checkNotNull(world)
                        val npc = galvek(scope)
                        val late = scope.relog(otherAt(scope, Ds2Battle.GRAND_SHIP_DECK, LATE_UUID, Ds2Battle.WAVE_TWO))
                        println("DS2-FINALE a login at ${Ds2Battle.WAVE_TWO} on the deck with Galvek out: at ${late.coords}")
                        check(late.coords == Ds2Ungael.RELLEKKA) { "a login at ${Ds2Battle.WAVE_TWO} got onto the deck with Galvek out: ${late.coords}" }
                        scope.unregisterPlayer(late)
                        val bystander = otherAt(scope, DECK_MIDDLE, BYSTANDER_UUID, Ds2Finale.READY)
                        // The hero alone is credited: the bystander, never at 201 in this fight, gets nothing.
                        kill(scope, player, npc, hero = bystander, other = player)
                        println("DS2-FINALE the bystander as hero: quester ${player.questState(DRAGON_SLAYER_II)}, bystander ${bystander.questState(DRAGON_SLAYER_II)}")
                        check(bystander.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "the bystander got his kill: ${bystander.questState(DRAGON_SLAYER_II)}" }
                        check(player.questState(DRAGON_SLAYER_II) != Ds2Finale.FINISHING) { "the quester got a kill they weren't the hero of" }
                        scope.unregisterPlayer(bystander)
                    }
                    // His fight over, uncredited: Sir Tiffy's Escape loses it (200).
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
                backByTorfinn()
                timedRun("the quester's fight again, the quester as his kill's hero") {
                    startFight()
                    server("the quester's kill: 205, the bystander at 200 still 200") { player ->
                        val scope = checkNotNull(world)
                        val npc = galvek(scope)
                        val bystander = otherAt(scope, DECK_MIDDLE, BYSTANDER_UUID, Ds2Finale.READY)
                        kill(scope, player, npc, hero = player, other = bystander)
                        println("DS2-FINALE the quester as hero: quester ${player.questState(DRAGON_SLAYER_II)}, bystander ${bystander.questState(DRAGON_SLAYER_II)}")
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING) { "the quester's kill not credited: ${player.questState(DRAGON_SLAYER_II)}" }
                        check(bystander.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "the bystander got the quester's kill: ${bystander.questState(DRAGON_SLAYER_II)}" }
                        scope.unregisterPlayer(bystander)
                    }
                    server("the ending open by the grave", keepModal = true) { player -> waitOpen(checkNotNull(world), player) }
                    ending()
                }
                server("the ending played to its end", keepModal = true) { player -> endingOver(player) }
            }
        ) {
            world = this
        }
    }

    /**
     * His kill frees the deck only once his body is gone: while it is still in the world after his fight ended, he is
     * out and a second quester's start is refused (a start then would be 201 with no Galvek to come).
     */
    @Test
    fun GameTestState.`dragon slayer ii galvek's body keeps the deck until it is gone`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("the fight to his kill") {
                    startFight()
                    server("after his kill, his body on the deck") { player ->
                        val scope = checkNotNull(world)
                        val npc = galvek(scope)
                        val next = otherAt(scope, DECK_MIDDLE, NEXT_UUID, Ds2Finale.READY)
                        npc.heroPoints(player, npc.baseHitpointsLvl)
                        npc.hitpoints = 0
                        npc.queueDeath()
                        var bodyTicks = 0
                        var t = 0
                        while (npc.isSlotAssigned && t++ < DEATH_TICKS) {
                            if (script().fightOf(npc) == null) {
                                bodyTicks++
                                // Out, not only busy: the quester may still stand on the deck these ticks.
                                check(script().isOut() && Ds2Finale.live?.galvekOut() == true) { "his fight over, his body on the deck: not out" }
                            }
                            hold(scope, player, 1)
                        }
                        println("DS2-FINALE his body stayed $bodyTicks tick(s) after his fight ended")
                        check(bodyTicks > 0) { "his body never outlived his fight: nothing to keep the deck for" }
                        check(!npc.isSlotAssigned) { "his body still there after $DEATH_TICKS ticks" }
                        freed(scope, next)
                        scope.unregisterPlayer(next)
                    }
                    server("the ending open by the grave", keepModal = true) { player -> waitOpen(checkNotNull(world), player) }
                    ending()
                }
                server("the ending played to its end", keepModal = true) { player -> endingOver(player) }
            }
        ) {
            world = this
        }
    }

    /**
     * Sir Tiffy's Escape always answers after the fight, the stage kept: at 205 on the deck (no dream before the quest's
     * end) the battle's escape to Rellekka; at the quest's end the deck is the pool's dream, and it ends by the pool.
     */
    @Test
    fun GameTestState.`dragon slayer ii sir tiffy's escape answers after galvek, by rellekka and in the dream`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                with(DragonSlayerIIPlaythroughTest) { requirements() }
                // Regicide done, as for a player who did it: else its King's Messenger walks up 100 ticks after each login
                // (RegicideScenes: Underground Pass done, Regicide at 0) and his chat lands in a case's checks.
                completeOtherQuest(REGICIDE)
                setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
                setVarbit("ds2", Ds2Finale.FINISHING)
                standAt(Ds2Battle.GRAND_SHIP_DECK, teleport = true)
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Finale.FINISHING)
                setVarbit("ds2", GalvekScript.QUEST_COMPLETE)
                standAt(Ds2Battle.GRAND_SHIP_DECK, teleport = true)
                server("on the deck at the quest's end: the dream") { player -> check(script().inDream(player)) { "not in the dream at ${player.coords}" } }
                npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", at = Ds2Battle.GRAND_SHIP_LEADER, expectDialogue = false)
                expectNear(GalvekScript.POOL, radius = 0)
                expectComplete()
            }
        )
    }

    /**
     * "The Final Fight Begins" with Galvek on the deck from Zorgoth's second line: at 200 he is scenery (nothing may
     * target him, not the boss, nobody in his fight), and the deck is the scene's: a login at 195 onto it lands at
     * Torfinn's dock and the dream is refused. The chat closed early takes him away, 200 kept, the deck free; Sir Tiffy
     * then starts the scene again and its end the fight (201, his boss out).
     */
    @Test
    fun GameTestState.`dragon slayer ii galvek is scenery through the final fight's scene and a closed scene leaves 200`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                preloadZone(POOL_AT)
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                // A logout ends the scene (Galvek gone, 200 kept: the next case), as it ends his fight: no auto relog in it.
                timedRun(SCENE_RUN) {
                    server("Sir Tiffy's scene opens", keepModal = true) { player -> sceneOpen(checkNotNull(world), player) }
                    // Zorgoth's first line: Galvek comes for the rest of it.
                    pauseButton("chat_left:continue", -1)
                    server("Galvek on the deck as scenery; the deck and the dream refused", keepModal = true) { player ->
                        val scope = checkNotNull(world)
                        val npc = checkNotNull(sceneGalvek(scope)) { "no Galvek on the deck during the scene" }
                        println("DS2-FINALE the scene's Galvek at ${npc.coords}: targetable ${npc.isTargetable}, out ${script().isOut()}")
                        check(!npc.isTargetable && !npc.isValidTarget()) { "the scene's Galvek can be targeted" }
                        check(!script().isOut() && !script().inFight(player)) { "the scene's Galvek is a fight: out ${script().isOut()}" }
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "in the scene: ${player.questState(DRAGON_SLAYER_II)}" }
                        val late = scope.relog(otherAt(scope, Ds2Battle.GRAND_SHIP_DECK, LATE_UUID, Ds2Battle.WAVE_TWO))
                        println("DS2-FINALE a login at ${Ds2Battle.WAVE_TWO} on the deck during the scene: at ${late.coords}")
                        check(late.coords == Ds2Ungael.RELLEKKA) { "a login at ${Ds2Battle.WAVE_TWO} got onto the deck during the scene: ${late.coords}" }
                        scope.unregisterPlayer(late)
                        val other = dreamOf(scope)
                        repeat(WAIT_TICKS) { scope.advance() }
                        check(other.coords.level == 0 && !script().isOut()) { "the dream let them in during the scene: ${other.coords}" }
                        scope.unregisterPlayer(other)
                        check(player.ui.modals.isNotEmpty() && sceneGalvek(scope) === npc) { "the scene didn't wait" }
                    }
                    server("the scene closed early: Galvek gone, 200, the deck free") { player ->
                        val scope = checkNotNull(world)
                        with(scope) { player.ifClose() }
                        sceneOver(scope, player)
                    }
                }
                timedRun("the scene again, then the fight") {
                    startFight()
                    server("the scene again, to its end: his fight") { player ->
                        val scope = checkNotNull(world)
                        galvek(scope)
                        check(script().inFight(player)) { "the scene's end didn't start the quester's fight" }
                        hold(scope, player, 1)
                    }
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
            }
        ) {
            world = this
        }
    }

    /** A logout in "The Final Fight Begins": Galvek gone, the login on the deck at 200, and Sir Tiffy starts it again. */
    @Test
    fun GameTestState.`dragon slayer ii a logout in the final fight's scene takes galvek away and leaves 200`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                // battle_checkpoint: a login on the deck is at its landing.
                expectLoginRelocation(Ds2Battle.GRAND_SHIP_X, Ds2Battle.GRAND_SHIP_Z, Ds2Battle.GRAND_SHIP_DECK, "battle_checkpoint: the grand ship's landing", level = DECK_LEVEL)
                ready()
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                // The logout here is the test's own: no auto relog before it.
                timedRun(SCENE_RUN) {
                    server("Sir Tiffy's scene opens", keepModal = true) { player -> sceneOpen(checkNotNull(world), player) }
                    pauseButton("chat_left:continue", -1)
                    server("Galvek on the deck", keepModal = true) { _ -> checkNotNull(sceneGalvek(checkNotNull(world))) { "no Galvek on the deck during the scene" } }
                    relogHere(restart = false)
                    idle(LOGIN_TICKS)
                    server("after the logout: Galvek gone, 200 on the deck") { player ->
                        sceneOver(checkNotNull(world), player)
                        check(Ds2Battle.onGrandShip(player.coords)) { "the login at 200 isn't on the deck: ${player.coords}" }
                    }
                }
                timedRun("the scene again, then the fight") {
                    startFight()
                    server("his fight") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * A fight's players are its own ([Ds2Finale]'s fighters, cleared once it is over): a quester who lost their fight
     * (the Escape, 200), Galvek gone [Ds2Finale.OUT_WAIT] ticks, gets nothing from a later kill of his (a dream's) though
     * they are its hero.
     */
    @Test
    fun GameTestState.`dragon slayer ii a lost galvek fight's player gets nothing from a later dream's kill`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                preloadZone(POOL_AT)
                timedRun("the fight, then Sir Tiffy's Escape") {
                    startFight()
                    server("Galvek out") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    server("after the Escape") { player -> lostAndFreed(checkNotNull(world), player, "the Escape") }
                }
                server("his fight over: a dream's kill with the quester as its hero credits them nothing") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player, Ds2Finale.OUT_WAIT + 1)
                    val dreamer = dreamOf(scope)
                    var t = 0
                    while (!script().inDream(dreamer) && t++ < WAIT_TICKS) scope.advance()
                    check(script().inDream(dreamer)) { "the dream didn't let them in: ${dreamer.coords}" }
                    kill(scope, player, galvek(scope), hero = player, other = dreamer)
                    println("DS2-FINALE a dream's kill with the last fight's quester as hero: quester ${player.questState(DRAGON_SLAYER_II)}")
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "a lost fight's quester got a dream's kill: ${player.questState(DRAGON_SLAYER_II)}" }
                    scope.unregisterPlayer(dreamer)
                }
            }
        ) {
            world = this
        }
    }

    /**
     * A new fight's players are its own from its start: a second quester's fight started at once after the first one's
     * Galvek went (within [Ds2Finale.OUT_WAIT] ticks, before the first fight's own end clears it), and his kill there with
     * the first quester (200, off the deck) as its hero credits them nothing.
     */
    @Test
    fun GameTestState.`dragon slayer ii a new galvek fight at once leaves the last one's player out of its kill`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                ready()
                timedRun("the fight, then Sir Tiffy's Escape") {
                    startFight()
                    server("Galvek out") { player -> galvek(checkNotNull(world)).also { hold(checkNotNull(world), player, 1) } }
                    npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                }
                server("a second quester's fight at once: its kill with the first quester as its hero credits them nothing") { player ->
                    val scope = checkNotNull(world)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the Escape: ${player.questState(DRAGON_SLAYER_II)}" }
                    var t = 0
                    while (script().isOut() && t++ < FREED_TICKS) hold(scope, player, 1)
                    check(!script().isOut()) { "Galvek still out $FREED_TICKS ticks after the Escape" }
                    val next = otherAt(scope, Ds2Battle.GRAND_SHIP_DECK, NEXT_UUID, Ds2Finale.READY)
                    val ticks = startFor(scope, next)
                    println("DS2-FINALE the second quester at ${Ds2Finale.FIGHTING} $ticks tick(s) after the first fight's Galvek went")
                    check(ticks < Ds2Finale.OUT_WAIT) { "the second fight started $ticks ticks on: the first one's own end came first, this tests nothing" }
                    kill(scope, player, galvek(scope), hero = player, other = next)
                    println("DS2-FINALE the second fight's kill with the first quester as hero: quester ${player.questState(DRAGON_SLAYER_II)}")
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "the last fight's quester got the new fight's kill: ${player.questState(DRAGON_SLAYER_II)}" }
                    scope.unregisterPlayer(next)
                }
            }
        ) {
            world = this
        }
    }

    /** Sir Tiffy's Talk-to by the player's own click, until the scene's first page is open. */
    private fun sceneOpen(scope: GameTestScope, player: Player) {
        talkToTiffy(scope, player)
        waitOpen(scope, player)
        check(sceneGalvek(scope) == null) { "Galvek on the deck before Zorgoth's first line" }
    }

    /**
     * [other]'s fight started by their own clicks: Sir Tiffy's Talk-to, then each of the scene's pages continued (the
     * client's pause-button packet), until 201; the ticks it took.
     */
    private fun GameTestState.startFor(scope: GameTestScope, other: Player): Int {
        val resume = ResumePauseButtonHandler(cacheTypes.interfaces, cacheTypes.components)
        talkToTiffy(scope, other)
        var t = 0
        while (other.questState(DRAGON_SLAYER_II) != Ds2Finale.FIGHTING && t < SCENE_TICKS) {
            val button =
                when {
                    other.ui.containsModal(interfaces.chat_left) -> components.chat_left_pbutton
                    other.ui.containsModal(interfaces.chat_right) -> components.chat_right_pbutton
                    other.ui.containsModal(interfaces.messagebox) -> components.messagebox_pbutton
                    else -> null
                }
            if (button != null) {
                (other.client as CaptureClient).queue(resume, ResumePauseButton(CombinedId(button.interfaceId, button.component), -1))
            }
            with(scope) { other.setCurrentLevel(stats.hitpoints, HELD_HP) }
            hold(scope, scope.player, 1)
            t++
        }
        check(other.questState(DRAGON_SLAYER_II) == Ds2Finale.FIGHTING) { "the second quester's scene never started a fight: at ${other.coords}" }
        return t
    }

    private fun talkToTiffy(scope: GameTestScope, player: Player) {
        val tiffy =
            checkNotNull(
                scope.npcRepo.findAll(ZoneKey.from(Ds2Battle.GRAND_SHIP_LEADER), ZONE_RADIUS).firstOrNull {
                    it.type.internalName == Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC && it.isSlotAssigned
                }
            ) { "no Sir Tiffy on the deck" }
        with(scope) {
            when (tiffy.visType.op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) }) {
                0 -> player.opNpc1(tiffy)
                1 -> player.opNpc2(tiffy)
                2 -> player.opNpc3(tiffy)
                3 -> player.opNpc4(tiffy)
                4 -> player.opNpc5(tiffy)
                else -> error("no Talk-to on Sir Tiffy: ${tiffy.visType.op.toList()}")
            }
        }
    }

    /** The scene's Galvek on the deck, if any (no boss of his arena: not out). */
    private fun sceneGalvek(scope: GameTestScope): Npc? =
        scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), ZONE_RADIUS).firstOrNull { it.type.internalName == GALVEK && it.isSlotAssigned }

    /** The scene over before its end: Galvek gone within [SCENE_GONE_TICKS], 200 kept, the deck free. */
    private fun sceneOver(scope: GameTestScope, player: Player) {
        var t = 0
        while (sceneGalvek(scope) != null && t++ < SCENE_GONE_TICKS) scope.advance()
        println("DS2-FINALE the scene over early: Galvek ${sceneGalvek(scope)?.coords}, ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}")
        check(sceneGalvek(scope) == null) { "Galvek still on the deck $SCENE_GONE_TICKS ticks after the scene" }
        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the scene: ${player.questState(DRAGON_SLAYER_II)}" }
        check(!script().isOut() && Ds2Finale.live?.busy(player) == false) { "the deck still taken after the scene" }
    }

    /** The quest at 200 on the grand ship's deck, the second wave done (requirements, the door open). */
    private fun PlaythroughBuilder.ready() {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        // Regicide done, as for a player who did it: else its King's Messenger walks up 100 ticks after each login
        // (RegicideScenes: Underground Pass done, Regicide at 0) and his chat lands in a case's checks.
        completeOtherQuest(REGICIDE)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        setVarbit("ds2", Ds2Finale.READY)
        // No auto-retaliate: the player stays where they stand.
        setVarp("option_nodef", 1)
        setLevel("hitpoints", BASE_HP)
        standAt(Ds2Battle.GRAND_SHIP_DECK, teleport = true)
        expectState(Ds2Finale.READY)
    }

    /** Sir Tiffy's "The Final Fight Begins": 201. */
    private fun PlaythroughBuilder.startFight() {
        worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
        talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER)
        expectState(Ds2Finale.FIGHTING)
    }

    private fun PlaythroughBuilder.toTorfinn() {
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
    }

    /** Torfinn at 200: back on the deck. */
    private fun PlaythroughBuilder.backByTorfinn() {
        toTorfinn()
        expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
        expectState(Ds2Finale.READY)
    }

    /** "End of the Battle"'s pages: Zorgoth, the player, then six of the heroes. */
    private fun PlaythroughBuilder.ending() {
        pauseButton("chat_left:continue", -1)
        pauseButton("chat_right:continue", -1)
        repeat(HEROES) { pauseButton("chat_left:continue", -1) }
    }

    private fun script(): GalvekScript = checkNotNull(GalvekScript.live) { "Galvek's script isn't running" }

    /** Galvek on the deck once he has come. */
    private fun galvek(scope: GameTestScope): Npc {
        var found: Npc? = null
        var t = 0
        while (found == null && t++ < SPAWN_TICKS) {
            found = scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), ZONE_RADIUS).firstOrNull { it.type.internalName == GALVEK && it.isSlotAssigned }
            if (found == null) scope.advance()
        }
        val npc = checkNotNull(found) { "Galvek never came on the deck" }
        check(script().isOut()) { "Galvek on the deck but not out" }
        return npc
    }

    /** His kill by [player], their health held: until the stage moves on. */
    private fun win(scope: GameTestScope, player: Player, npc: Npc) {
        npc.heroPoints(player, npc.baseHitpointsLvl)
        npc.hitpoints = 0
        npc.queueDeath()
        var t = 0
        while (player.questState(DRAGON_SLAYER_II) < Ds2Finale.FINISHING && t++ < DEATH_TICKS) hold(scope, player, 1)
    }

    /** His death with [hero] as its hero (all the damage) and [other] a point: until his body is gone, then a little. */
    private fun kill(scope: GameTestScope, player: Player, npc: Npc, hero: Player, other: Player) {
        npc.heroPoints(other, 1)
        npc.heroPoints(hero, npc.baseHitpointsLvl)
        npc.hitpoints = 0
        npc.queueDeath()
        var t = 0
        while ((script().fightOf(npc) != null || npc.isSlotAssigned) && t++ < DEATH_TICKS) hold(scope, player, 1)
        repeat(MOVE_TICKS) { hold(scope, player, 1) }
    }

    /** Galvek gone within [FREED_TICKS]: the deck is nobody's. */
    private fun freed(scope: GameTestScope, player: Player) {
        var t = 0
        while (script().isOut() && t++ < FREED_TICKS) hold(scope, player, 1)
        check(!script().isOut()) { "Galvek still out $FREED_TICKS ticks on" }
        check(Ds2Finale.live?.busy(player) == false) { "the deck still busy for the quester" }
    }

    /** After a way out of the fight: 200, and the deck freed. */
    private fun lostAndFreed(scope: GameTestScope, player: Player, how: String) {
        println("DS2-FINALE after $how: state ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}")
        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after $how: ${player.questState(DRAGON_SLAYER_II)}" }
        freed(scope, player)
    }

    private fun hold(scope: GameTestScope, player: Player, ticks: Int) {
        repeat(ticks) {
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            scope.advance()
        }
    }

    /** By the grave: on its tile after his kill (the kill's tele), within [spread] after a death (the respawn's spread). */
    private fun byGrave(player: Player, spread: Int = 0): Boolean = player.coords.level == Ds2Finale.GRAVESIDE.level && player.coords.chebyshevDistance(Ds2Finale.GRAVESIDE) <= spread

    /** The ending's first page open, within [WAIT_TICKS]. */
    private fun waitOpen(scope: GameTestScope, player: Player) {
        var t = 0
        while (player.ui.modals.isEmpty() && t++ < WAIT_TICKS) scope.advance()
        check(player.ui.modals.isNotEmpty()) { "the ending never opened after the login" }
    }

    /** "End of the Battle" closed by its last page, the stage left for Alec. */
    private fun endingOver(player: Player) {
        check(player.ui.modals.isEmpty()) { "the ending still open after its pages: ${player.ui.modals.values}" }
        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.FINISHING) { "after the ending: ${player.questState(DRAGON_SLAYER_II)}" }
    }

    /** A second player who finished the quest, at the pool, Reminisce on it. */
    private fun GameTestState.dreamOf(scope: GameTestScope): Player {
        val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
        val other = scope.registerPlayer(GalvekScript.POOL, uuid = DREAMER_UUID)
        VarPlayerIntMapSetter.set(other, quest, GalvekScript.QUEST_COMPLETE)
        with(scope) {
            other.setBaseLevel(stats.hitpoints, BASE_HP)
            other.setCurrentLevel(stats.hitpoints, HELD_HP)
        }
        reminisce(scope, other)
        return other
    }

    /** Another player at [at] with Dragon Slayer II at [stage], the quest's levels. */
    private fun GameTestState.otherAt(scope: GameTestScope, at: CoordGrid, uuid: Long, stage: Int): Player {
        val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
        val other = scope.registerPlayer(at, uuid = uuid)
        VarPlayerIntMapSetter.set(other, quest, stage)
        with(scope) {
            other.setBaseLevel(stats.hitpoints, BASE_HP)
            other.setCurrentLevel(stats.hitpoints, HELD_HP)
        }
        return other
    }

    private fun reminisce(scope: GameTestScope, player: Player) {
        val pool = checkNotNull(scope.findLocs(POOL_AT).firstOrNull { it.coords == POOL_AT && scope.locTypes[it].internalName == POOL_LOC }) { "no pool" }
        val type = scope.locTypes[pool]
        val bound = BoundLocInfo(pool, type)
        with(scope) {
            when (type.op.indexOfFirst { it.equals("Reminisce", ignoreCase = true) }) {
                0 -> player.opLoc1(bound)
                1 -> player.opLoc2(bound)
                2 -> player.opLoc3(bound)
                3 -> player.opLoc4(bound)
                4 -> player.opLoc5(bound)
                else -> error("no Reminisce on the pool: ${type.op.toList()}")
            }
        }
    }

    companion object {
        const val QUEST = "ds2"
        const val GALVEK = "galvek_fire"
        const val POOL_LOC = "ds2_guild_dream_pool"
        val POOL_AT = CoordGrid(2466, 2846, 0)
        val DECK_MIDDLE = CoordGrid(1631, 5721, 2)
        const val DECK_LEVEL = 2
        const val ZONE_RADIUS = 3
        const val TABLET = "poh_tablet_varrockteleport"
        const val TABLET_TICKS = 10
        const val FATAL = 1000
        const val DEATH_TICKS = 30
        const val SPAWN_TICKS = 10
        /** His death and the arena's reset (his on_leave/on_death), with room. */
        const val FREED_TICKS = 30
        const val WAIT_TICKS = 20
        /** The kill's tele and the ending's launch. */
        const val MOVE_TICKS = 3
        const val HEROES = 6
        const val BASE_HP = 99
        /** Above any one of his hits. */
        const val HELD_HP = 250
        const val DREAMER_UUID = 792L
        /** A login's tick, and the one after it that loses a fight saved at 201. */
        const val LOGIN_TICKS = 2
        /** The scene's Galvek gone after it ends early: within a few ticks. */
        const val SCENE_GONE_TICKS = 3
        /** "The Final Fight Begins" is a timed run: a logout ends it, Galvek gone and 200 kept (Ds2Finale.finalFight). */
        const val SCENE_RUN = "the final fight's scene: a logout ends it, by design"
        /** A second quester's walk to Sir Tiffy and the scene's pages, with room. */
        const val SCENE_TICKS = 20
        /** A respawn's spread round its tile (PlayerDeath: a walkable square up to 2 away). */
        const val RESPAWN_SPREAD = 2

        /** The other players round the quester's fight. */
        const val BATTLER_UUID = 793L
        const val LATE_UUID = 794L
        const val BYSTANDER_UUID = 795L
        const val NEXT_UUID = 796L
    }
}
