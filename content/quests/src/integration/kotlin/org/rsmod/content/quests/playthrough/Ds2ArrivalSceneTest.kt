package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.queueDeath as queuePlayerDeath
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.levelup.LevelUpScript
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
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dragon Slayer II's arrival scene (Wiki Transcript "Arrival of Zorgoth and Galvek" and "The Heroes Arrive"): the rune
 * dragon's kill, the second wave's last, moves the quest to 200 and then plays both sections once, as dialogue. Closing
 * it early, a relog in it, a death as the kill lands and an interface open at the kill all keep 200, and nothing is left
 * in the way: Sir Tiffy's "The Final Fight Begins" still starts the fight. Another player on the deck gets nothing.
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2ArrivalSceneTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    /** The scene's pages played to the end: 200, closed, it doesn't open again; the other player saw nothing. */
    @Test
    fun GameTestState.`dragon slayer ii the arrival scene plays once after the second wave`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var other: Player? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                onDeckAtWaveTwo()
                server("a second player on the deck, mid-wave themselves") { _ ->
                    other = otherOnDeck(checkNotNull(world))
                }
                timedRun("the second wave and its scene: a relog in the wave starts it again, by design") {
                    server("the second wave's three kills: the scene opens at 200") { player ->
                        val scope = checkNotNull(world)
                        wave(scope, player)
                        waitOpen(scope, player)
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "stage at the scene: ${player.questState(DRAGON_SLAYER_II)}" }
                        noGalvek("the scene's first page", other)
                    }
                    scene { page -> noGalvek("after the scene's page $page", other) }
                }
                server("the scene over, and not again", keepModal = true) { player ->
                    val scope = checkNotNull(world)
                    check(player.ui.modals.isEmpty()) { "the scene still open after its pages: ${player.ui.modals.values}" }
                    noGalvek("the scene over", other)
                    hold(scope, player, WAIT_TICKS)
                    check(player.ui.modals.isEmpty()) { "something opened again after the scene: ${player.ui.modals.values}" }
                    noGalvek("$WAIT_TICKS ticks after the scene", other)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the scene: ${player.questState(DRAGON_SLAYER_II)}" }
                    val o = checkNotNull(other)
                    check(o.ui.modals.isEmpty()) { "the other player got a chat: ${o.ui.modals.values}" }
                    check(o.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_TWO) { "the other player's stage moved: ${o.questState(DRAGON_SLAYER_II)}" }
                    // The second player goes, and with them their npc block on the deck (the world's map outlives the case).
                    scope.unregisterPlayer(o)
                    other = null
                    clearDeckLeftovers()
                    noGalvek("the deck cleared, before Sir Tiffy's talk", null)
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /** Closed after its first two pages (a walk click): 200 kept, and Sir Tiffy starts the fight. */
    @Test
    fun GameTestState.`dragon slayer ii the arrival scene closed early keeps the step and the fight`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                onDeckAtWaveTwo()
                timedRun("the second wave and its scene: a relog in the wave starts it again, by design") {
                    server("the second wave's three kills") { player ->
                        val scope = checkNotNull(world)
                        wave(scope, player)
                        waitOpen(scope, player)
                    }
                    page(NPC_PAGE)
                    page(PLAYER_PAGE)
                }
                // Closed as a player closes a chat: a walk click (on their own tile: no step taken). The runner's
                // server step can't close a chat that waits for its click (the player's script is suspended in it).
                server("closed early: a walk click, then 200, nothing open, free", keepModal = true) { player ->
                    val scope = checkNotNull(world)
                    check(player.ui.modals.isNotEmpty()) { "the scene's third page isn't open to close" }
                    with(scope) { player.moveGameClick(player.coords) }
                    freeAtReady(scope, player, "closed early")
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /** A logout with the scene open: the login is at 200, nothing open, free; Sir Tiffy starts the fight. */
    @Test
    fun GameTestState.`dragon slayer ii a relog in the arrival scene traps nobody`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                // battle_checkpoint: a login on the deck is at its landing.
                expectLoginRelocation(Ds2Battle.GRAND_SHIP_X, Ds2Battle.GRAND_SHIP_Z, Ds2Battle.GRAND_SHIP_DECK, "battle_checkpoint: the grand ship's landing", level = DECK_LEVEL)
                onDeckAtWaveTwo()
                timedRun("the second wave and its scene: a relog in the wave starts it again, by design") {
                    server("the second wave's three kills") { player ->
                        val scope = checkNotNull(world)
                        wave(scope, player)
                        waitOpen(scope, player)
                    }
                    page(NPC_PAGE)
                    relogHere(restart = false)
                    server("after the login: 200, nothing open, free", keepModal = true) { player ->
                        freeAtReady(checkNotNull(world), player, "the relog")
                    }
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /**
     * The player's death queued in the same tick as the rune dragon's: the kill still counts (200), and after the respawn
     * nothing is open and nothing holds them; back by Torfinn, Sir Tiffy starts the fight.
     */
    @Test
    fun GameTestState.`dragon slayer ii a death as the rune dragon dies leaves no scene in the way`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                onDeckAtWaveTwo()
                timedRun("the second wave, its last kill and a death together") {
                    server("the mithril and adamant dragons, then the rune dragon's death and the player's in one tick") { player ->
                        val scope = checkNotNull(world)
                        for (name in listOf(MITHRIL, ADAMANT)) kill(scope, player, next(scope, player, name))
                        val rune = next(scope, player, RUNE)
                        rune.heroPoints(player, KILL_DAMAGE)
                        rune.queueDeath()
                        with(scope) { player.setCurrentLevel(stats.hitpoints, 0) }
                        player.queuePlayerDeath()
                        var t = 0
                        while ((player.questState(DRAGON_SLAYER_II) != Ds2Finale.READY || player.isAccessProtected) && t++ < DEATH_TICKS) scope.advance()
                        println("DS2-ARRIVAL after the death: state ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}, modals ${player.ui.modals.values}")
                    }
                }
                server("after the respawn: 200, nothing open, free", keepModal = true) { player ->
                    freeAtReady(checkNotNull(world), player, "the death")
                }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                expectState(Ds2Finale.READY)
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /**
     * An interface open at the kill (the collection log): the kill still counts (200), the interface isn't taken over,
     * and once it is closed the scene plays (the kill's wait), then nothing holds them; Sir Tiffy starts the fight.
     */
    @Test
    fun GameTestState.`dragon slayer ii an interface open at the rune dragon's kill leaves no scene in the way`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                onDeckAtWaveTwo()
                timedRun("the second wave, its last kill with an interface open") {
                    server("the mithril and adamant dragons, then the collection log open at the rune dragon's kill") { player ->
                        val scope = checkNotNull(world)
                        for (name in listOf(MITHRIL, ADAMANT)) kill(scope, player, next(scope, player, name))
                        val rune = next(scope, player, RUNE)
                        with(scope) { player.ifOpenMain(interfaces.collection) }
                        check(player.ui.modals.isNotEmpty()) { "the collection log didn't open" }
                        kill(scope, player, rune)
                        println("DS2-ARRIVAL kill with an interface open: state ${player.questState(DRAGON_SLAYER_II)}, modals ${player.ui.modals.values}")
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the kill: ${player.questState(DRAGON_SLAYER_II)}" }
                    }
                }
                // A server step closes the open interface first, as Esc does.
                timedRun("the scene, once the interface is closed") {
                    server("the interface closed: the scene opens") { player -> waitOpen(checkNotNull(world), player) }
                    scene()
                }
                server("the scene over: 200, nothing open, free", keepModal = true) { player ->
                    freeAtReady(checkNotNull(world), player, "the interface and the scene")
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /**
     * Busy at the kill (the collection log), then free but at 0 hitpoints (a death on its way, no queue yet): the waiting
     * scene holds off while they are at 0, and plays once they have hitpoints again.
     */
    @Test
    fun GameTestState.`dragon slayer ii the waiting arrival scene holds off at 0 hitpoints`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                onDeckAtWaveTwo()
                timedRun("the second wave's last kill busy, then free at 0 hitpoints") {
                    server("the mithril and adamant dragons, then the collection log open at the rune dragon's kill") { player ->
                        val scope = checkNotNull(world)
                        for (name in listOf(MITHRIL, ADAMANT)) kill(scope, player, next(scope, player, name))
                        val rune = next(scope, player, RUNE)
                        with(scope) { player.ifOpenMain(interfaces.collection) }
                        kill(scope, player, rune)
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the kill: ${player.questState(DRAGON_SLAYER_II)}" }
                    }
                    // A server step closes the interface first, as Esc does: free, but at 0 hitpoints in the same tick.
                    server("free at 0 hitpoints: no scene") { player ->
                        val scope = checkNotNull(world)
                        // Each tick at 0 again: health regen lifts 0 to 1 on its own timer.
                        repeat(WAIT_TICKS) {
                            with(scope) { player.setCurrentLevel(stats.hitpoints, 0) }
                            scope.advance()
                        }
                        check(player.ui.modals.isEmpty()) { "the scene opened at 0 hitpoints: ${player.ui.modals.values}" }
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "at 0 hitpoints: ${player.questState(DRAGON_SLAYER_II)}" }
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        waitOpen(scope, player)
                    }
                    scene()
                }
                server("the scene over: 200, nothing open, free", keepModal = true) { player ->
                    freeAtReady(checkNotNull(world), player, "0 hitpoints and the scene")
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /**
     * A level-up as the rune dragon dies (its box open at the kill, through the real level-up script): 200 at once, the
     * box not taken over; once it is closed the scene plays, then nothing holds them; Sir Tiffy starts the fight.
     */
    @Test
    fun GameTestState.`dragon slayer ii a level-up at the rune dragon's kill plays the scene after it`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS, LevelUpScript::class) {
                combat = true
                onDeckAtWaveTwo()
                setLevel("cooking", LEVEL_BEFORE)
                timedRun("the second wave, its last kill with a level-up's box open") {
                    server("the mithril and adamant dragons, then a level-up's box open at the rune dragon's kill") { player ->
                        val scope = checkNotNull(world)
                        for (name in listOf(MITHRIL, ADAMANT)) kill(scope, player, next(scope, player, name))
                        val rune = next(scope, player, RUNE)
                        player.statMap.setXP(stats.cooking, PlayerSkillXPTable.getXPFromLevel(LEVEL_BEFORE + 1) - XP_SHORT)
                        player.statAdvance(stats.cooking, (2 * XP_SHORT).toDouble(), rate = 1.0, globalRate = 1.0)
                        var t = 0
                        while (player.ui.modals.isEmpty() && t++ < WAIT_TICKS) hold(scope, player, 1)
                        check(player.ui.modals.isNotEmpty()) { "the level-up's box never opened" }
                        val box = player.ui.modals.values.toList()
                        kill(scope, player, rune)
                        println("DS2-ARRIVAL kill with a level-up's box open: state ${player.questState(DRAGON_SLAYER_II)}, modals ${player.ui.modals.values}")
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after the kill: ${player.questState(DRAGON_SLAYER_II)}" }
                        check(player.ui.modals.values.toList() == box) { "the level-up's box was taken over: $box, now ${player.ui.modals.values}" }
                    }
                    // The level-up's box clicked away, as a player does (the runner's server step can't close a box
                    // that waits for its click).
                    page(LEVELUP_PAGE)
                    server("the box clicked away: the scene opens", keepModal = true) { player ->
                        waitOpen(checkNotNull(world), player)
                        check(LEVELUP_ID !in player.ui.modals.values) { "the level-up's box still open: ${player.ui.modals.values}" }
                    }
                    scene()
                }
                server("the scene over: 200, nothing open, free", keepModal = true) { player ->
                    freeAtReady(checkNotNull(world), player, "the level-up and the scene")
                }
                fightStillStarts()
            }
        ) {
            world = this
        }
    }

    /** The quest's start to the wreck, then 195 on the grand ship's deck by Torfinn: the second wave's fight starts. */
    private fun PlaythroughBuilder.onDeckAtWaveTwo() {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        // Regicide done, as for a player who did it: with Underground Pass done and Regicide at 0, its King's Messenger walks
        // up 100 ticks after every login (RegicideScenes) and his chat comes in the middle of a case's checks.
        completeOtherQuest(REGICIDE)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        setVarbit("ds2", Ds2Battle.WAVE_TWO)
        // No auto-retaliate: the player stays where they stand.
        setVarp("option_nodef", 1)
        // Before anyone comes on the deck (an earlier case's player can leave theirs behind).
        server("no npc block left over on the grand ship's deck") { clearDeckLeftovers() }
        toTorfinn()
        expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
        expectState(Ds2Battle.WAVE_TWO)
    }

    private fun PlaythroughBuilder.toTorfinn() {
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
    }

    /** Clicks [component]'s continue, once a page of its kind is really open (a scene with fewer pages goes red). */
    private fun PlaythroughBuilder.page(component: String) {
        server("a $component page open", keepModal = true) { player ->
            val id = PAGE_IDS.getValue(component)
            check(id in player.ui.modals.values) { "no $component page open to click: ${player.ui.modals.values}" }
        }
        pauseButton(component, -1)
    }

    /**
     * The scene's pages (dragon_slayer_ii.dialogue): "Arrival of Zorgoth and Galvek", 14 (Zorgoth's and Bob's on the left,
     * the player's on the right), then "The Heroes Arrive", 3.
     */
    private fun PlaythroughBuilder.scene(afterPage: ((Int) -> Unit)? = null) {
        for ((i, p) in (ARRIVAL_PAGES + HEROES_PAGES).withIndex()) {
            page(p)
            if (afterPage != null) server("Galvek not out after page ${i + 1}", keepModal = true) { _ -> afterPage(i + 1) }
        }
    }

    /**
     * Galvek isn't out [where]: not his boss (that comes only at 201, Sir Tiffy's fight), and not the scene's Galvek on
     * the bow (Sir Tiffy's "The Final Fight Begins" only), which would show as the deck taken for [other].
     */
    private fun noGalvek(where: String, other: Player?) {
        val finale = checkNotNull(Ds2Finale.live) { "the finale's script isn't running" }
        check(!finale.galvekOut()) { "Galvek out at $where" }
        if (other != null) check(!finale.deckTaken(other)) { "the scene's Galvek on the deck at $where" }
    }

    /** Sir Tiffy at 200 starts the fight (201); his Escape ends it again (200, at Rellekka). */
    private fun PlaythroughBuilder.fightStillStarts() {
        timedRun("Galvek's fight: a relog in it loses it, by design") {
            worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
            talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER)
            expectState(Ds2Finale.FIGHTING)
            npcOp(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
            expectNear(Ds2Ungael.RELLEKKA, radius = 0)
        }
        expectState(Ds2Finale.READY)
    }

    /** The second wave's three dragons, each killed as it comes. */
    private fun wave(scope: GameTestScope, player: Player) {
        for (name in listOf(MITHRIL, ADAMANT, RUNE)) kill(scope, player, next(scope, player, name))
    }

    /** [player]'s next dragon, [name], alone (it comes some ticks after the kill before). */
    private fun next(scope: GameTestScope, player: Player, name: String): Npc {
        var waited = 0
        while (own(player).map { it.type.internalName } != listOf(name) && waited++ < NEXT_TICKS) hold(scope, player, 1)
        val dragon = own(player).singleOrNull() ?: error("wanted $name alone: ${own(player).map { it.type.internalName }}")
        check(dragon.type.internalName == name) { "wanted $name $NEXT_TICKS ticks after the kill before: ${dragon.type.internalName}" }
        return dragon
    }

    /** [dragon] killed, [player]'s damage on it, until it is gone. */
    private fun kill(scope: GameTestScope, player: Player, dragon: Npc) {
        dragon.heroPoints(player, KILL_DAMAGE)
        dragon.queueDeath()
        hold(scope, player, KILL_TICKS)
        check(!dragon.isSlotAssigned || dragon.hitpoints <= 0) { "${dragon.type.internalName} still alive" }
    }

    /**
     * Takes off the npc blocks on the grand ship's deck that nobody stands on: the test world's map is the JVM's one, and
     * a player dropped without PlayerRegistry.del leaves theirs behind (as Ds2GrandShipTest does).
     */
    private fun clearDeckLeftovers() {
        val world = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
        val level = Ds2Battle.GRAND_SHIP_DECK.level
        fun covered(x: Int, z: Int): Boolean =
            world.npcs.any { it.isVisible && it.coords.level == level && x in it.coords.x until it.coords.x + it.size && z in it.coords.z until it.coords.z + it.size } ||
                world.players.any { it.coords.level == level && it.coords.x == x && it.coords.z == z }
        for (x in Ds2Battle.GRAND_SHIP_X) for (z in Ds2Battle.GRAND_SHIP_Z) {
            if (!world.flags.isZoneValid(CoordGrid(x, z, level)) || covered(x, z)) continue
            world.flags.remove(x, z, level, CollisionFlag.BLOCK_NPCS)
        }
    }

    private val Npc.lastAttacker: PlayerUid? by typePlayerUidVarn(varns.aggressive_player)

    /** [player]'s own grand ship dragons (owner_only spawns: their last attacker). */
    private fun own(player: Player): List<Npc> = battle().grandShipDragons().filter { it.lastAttacker == player.uid }

    private fun battle(): Ds2Battle = checkNotNull(Ds2Battle.live) { "the battle's script isn't running" }

    /** A second player on the deck at 195 (their own wave, if it starts, is theirs: owner_only). */
    private fun GameTestState.otherOnDeck(scope: GameTestScope): Player {
        val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
        val other = scope.registerPlayer(OTHER_AT, uuid = OTHER_UUID)
        VarPlayerIntMapSetter.set(other, quest, Ds2Battle.WAVE_TWO)
        with(scope) {
            other.setBaseLevel(stats.hitpoints, BASE_HP)
            other.setCurrentLevel(stats.hitpoints, HELD_HP)
        }
        return other
    }

    /** The scene's first page open, within [WAIT_TICKS]. */
    private fun waitOpen(scope: GameTestScope, player: Player) {
        var t = 0
        while (player.ui.modals.isEmpty() && t++ < WAIT_TICKS) hold(scope, player, 1)
        check(player.ui.modals.isNotEmpty()) { "the scene never opened after the rune dragon's kill" }
    }

    /** At 200 with nothing open and nothing holding [player], [WAIT_TICKS] on ([how]: what came before). */
    private fun freeAtReady(scope: GameTestScope, player: Player, how: String) {
        hold(scope, player, WAIT_TICKS)
        println("DS2-ARRIVAL after $how: state ${player.questState(DRAGON_SLAYER_II)} at ${player.coords}, modals ${player.ui.modals.values}")
        check(player.questState(DRAGON_SLAYER_II) == Ds2Finale.READY) { "after $how: ${player.questState(DRAGON_SLAYER_II)}" }
        check(player.ui.modals.isEmpty()) { "something open after $how: ${player.ui.modals.values}" }
        check(!player.isAccessProtected) { "held after $how: delayed ${player.isDelayed}" }
    }

    /** One tick at a time, [player]'s health held above any one hit, and the second player's too (the fireballs fall on both). */
    private fun hold(scope: GameTestScope, player: Player, ticks: Int) {
        repeat(ticks) {
            with(scope) {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                for (other in players.filter { it.uuid == OTHER_UUID }) other.setCurrentLevel(stats.hitpoints, HELD_HP)
            }
            scope.advance()
        }
    }

    companion object {
        const val QUEST = "ds2"
        const val MITHRIL = "ds2_mithril_dragon"
        const val ADAMANT = "ds2_adamant_dragon"
        const val RUNE = "ds2_rune_dragon"
        const val NPC_PAGE = "chat_left:continue"
        const val PLAYER_PAGE = "chat_right:continue"
        const val LEVELUP_PAGE = "levelup_display:continue"
        /** levelup_display's interface id, as the modals hold it. */
        const val LEVELUP_ID = 233

        /** Each page's interface id, as the modals hold it (chat_left 231, chat_right 217, levelup_display). */
        val PAGE_IDS = mapOf(NPC_PAGE to 231, PLAYER_PAGE to 217, LEVELUP_PAGE to LEVELUP_ID)
        /** Zorgoth, the player, Zorgoth x3, Bob, Zorgoth, Bob, the player, Zorgoth, the player, Zorgoth, the player, Zorgoth. */
        val ARRIVAL_PAGES =
            listOf(
                NPC_PAGE, PLAYER_PAGE, NPC_PAGE, NPC_PAGE, NPC_PAGE, NPC_PAGE, NPC_PAGE,
                NPC_PAGE, PLAYER_PAGE, NPC_PAGE, PLAYER_PAGE, NPC_PAGE, PLAYER_PAGE, NPC_PAGE,
            )
        /** Zorgoth x2, the Wise Old Man. */
        val HEROES_PAGES = listOf(NPC_PAGE, NPC_PAGE, NPC_PAGE)
        const val DECK_LEVEL = 2
        val OTHER_AT = CoordGrid(1633, 5716, 2)
        const val OTHER_UUID = 793L
        const val BASE_HP = 99
        /** Above any one hit here, so no death ends a case meant for something else. */
        const val HELD_HP = 250
        const val KILL_DAMAGE = 10
        const val KILL_TICKS = 6
        /** Ticks after a death for the next dragon (the wave's own spawn delay is inside it). */
        const val NEXT_TICKS = 60
        /** The player's death: 1 tick queued, 6 to the respawn, and some over. */
        const val DEATH_TICKS = 30
        const val WAIT_TICKS = 20
        /** The level-up case: cooking from this level, [XP_SHORT] short of the next, then twice that gained. */
        const val LEVEL_BEFORE = 50
        const val XP_SHORT = 10
    }
}
