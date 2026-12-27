package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's first wave: its start is the one sender of its first dragon. Part III's four killed set the
 * checkpoint (190, Wiki "There is a checkpoint after killing these four dragons"); the first wave's start
 * (Ds2Battle.startFight, on the deck only) moves it to 191 (the cache's: the deck debris shows Escape from 191) and its
 * round sends the black dragon. The battle's watch runs at the start of each cycle (QuestTicks, StartCycle), the kill
 * later in one, so the wave starts the cycle after the fourth kill.
 *
 * - Left at 190 and back by the rope, then Torfinn, then a login: 191 once, never two black dragons.
 * - The fourth kill on the deck: a cycle on, 191 and the black dragon.
 * - The fourth kill, a teleport the cycle after: the watch ran first (191, the black dragon), the teleport ends the fight
 *   (none left, 191 kept); back by Torfinn, one black dragon.
 * - Must fail without the deck check: the fourth kill, the player moved off the deck before the next cycle: 190 and no
 *   dragon; back on the deck, 191 and one.
 * - The debris's Escape at 191: the battle's Escape (a confirmation, Torfinn's dock, the stage kept).
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WaveOneStartTest {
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
        DeckWorld.live = null
    }

    @Test
    fun GameTestState.`dragon slayer ii left at 190, back by the rope, torfinn and a login give 191 once and one black dragon`() =
        play { world ->
            setUp(Ds2Battle.WAVE_ONE)
            standAt(ROPE.from, teleport = true)
            expectState(Ds2Battle.WAVE_ONE)
            locOp(ROPE.loc, ROPE.op, near = ROPE.at, radius = 0)
            server("back by the rope at 190: the wave under way, one black dragon") { player -> oneBlack(world(), player, "the rope") }
            standAt(TORFINN_FRONT, teleport = true)
            talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
            expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
            server("then Torfinn at 191: nothing written again, still one black dragon") { player -> oneBlack(world(), player, "Torfinn") }
            relog()
            server("then a login on the deck: still one black dragon") { player -> oneBlack(world(), player, "a login") }
        }

    @Test
    fun GameTestState.`dragon slayer ii the fourth kill on the deck starts the first wave a cycle on`() =
        play { world ->
            setUp(Ds2Voyage.GRAND_SHIP)
            toDeck()
            server("the four killed: 190 at the kill, 191 and the black dragon the cycle after") { player ->
                val scope = world()
                killFour(scope, player)
                check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE) { "at the kill: ${player.questState(DRAGON_SLAYER_II)}" }
                check(blacks(scope).isEmpty()) { "the black dragon came with the kill: ${blacks(scope).size}" }
                hold(scope, player)
                oneBlack(scope, player, "a cycle after the kill")
            }
        }

    @Test
    fun GameTestState.`dragon slayer ii a teleport the cycle after the fourth kill ends the wave that ran`() =
        play { world ->
            setUp(Ds2Voyage.GRAND_SHIP)
            toDeck()
            server("the four killed, the cycle after: 191 and the black dragon, then a teleport ends the fight") { player ->
                val scope = world()
                killFour(scope, player)
                hold(scope, player)
                oneBlack(scope, player, "before the teleport")
                with(scope) { player.teleport(OFF_DECK) }
                hold(scope, player)
                hold(scope, player)
                check(blacks(scope).isEmpty()) { "left on the deck after the teleport: ${blacks(scope).size}" }
                check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "after the teleport: ${player.questState(DRAGON_SLAYER_II)}" }
            }
            toDeck()
            server("back by Torfinn: one black dragon") { player -> oneBlack(world(), player, "back by Torfinn") }
        }

    @Test
    fun GameTestState.`dragon slayer ii off the deck before the cycle after the fourth kill keeps 190 and sends no dragon`() =
        play { world ->
            setUp(Ds2Voyage.GRAND_SHIP)
            toDeck()
            server("the four killed, the player off the deck before the next cycle: the checkpoint only") { player ->
                val scope = world()
                killFour(scope, player)
                // Between cycles: the watch hasn't seen 190 yet. Must fail without startFight's deck check.
                with(scope) { player.teleport(OFF_DECK) }
                hold(scope, player)
                hold(scope, player)
                check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE) { "off the deck: ${player.questState(DRAGON_SLAYER_II)}" }
                check(blacks(scope).isEmpty()) { "a black dragon was sent to a player off the deck: ${blacks(scope).size}" }
            }
            toDeck()
            server("back on the deck: 191 and one black dragon") { player -> oneBlack(world(), player, "back on the deck") }
        }

    @Test
    fun GameTestState.`dragon slayer ii the deck debris's escape at 191`() =
        play { world ->
            setUp(Ds2Battle.WAVE_ONE)
            toDeck()
            server("on the deck at 191") { player -> oneBlack(world(), player, "by Torfinn") }
            locOp(DEBRIS, "Escape", near = DEBRIS_AT, radius = 1, expectDialogue = true, options = listOf(Ds2VoyageHooks.ESCAPE_YES))
            expectNear(Ds2Ungael.RELLEKKA, radius = 0)
            expectState(Ds2Battle.WAVE_ONE_FIGHTING)
            server("off the deck by the Escape: the fight ended") { _ -> check(blacks(world()).isEmpty()) { "left on the deck: ${blacks(world()).size}" } }
        }

    @Test
    fun GameTestState.`dragon slayer ii at 190 the deck debris has no escape`() =
        play { world ->
            // Must fail if the Escape form showed at 190: the cache shows the Climb form up to 190.
            setUp(Ds2Battle.WAVE_ONE)
            standAt(Ds2Battle.GRAND_SHIP_DECK, teleport = true)
            server("at 190 the debris shows its Climb form") { player ->
                val shown = shownDebris(world(), player)
                check(shown == CLIMB_FORM) { "at 190 the debris shows $shown" }
            }
            setVarbit("ds2", Ds2Battle.WAVE_ONE_FIGHTING)
            server("at 191 its Escape form") { player ->
                val shown = shownDebris(world(), player)
                check(shown == DEBRIS) { "at 191 the debris shows $shown" }
            }
        }

    private fun GameTestState.play(steps: PlaythroughBuilder.(() -> GameTestScope) -> Unit) {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                steps { checkNotNull(world) }
            }
        ) {
            world = this
        }
    }

    /**
     * The requirements, Ungael's lab door opened (as the battle needs) and [stage], the player off the deck. 190 is
     * written after the setup's relog (a server step): set as setup, the strict warm-up's login puts the player on the
     * deck at 190, which starts the wave (191).
     */
    private fun PlaythroughBuilder.setUp(stage: Int) {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        setVarbit("ds2", if (stage == Ds2Battle.WAVE_ONE) Ds2Voyage.GRAND_SHIP else stage)
        server("no npc block left over on the grand ship's deck") { _ ->
            val deck = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
            clearDeckLeftovers(deck.flags, deck.npcs.toList(), deck.players.map { it.coords })
        }
        if (stage == Ds2Battle.WAVE_ONE) {
            standAt(TORFINN_FRONT, teleport = true)
            server("the checkpoint (190), off the deck") { player -> player.setQuestState(DRAGON_SLAYER_II, Ds2Battle.WAVE_ONE) }
        }
    }

    private fun PlaythroughBuilder.toDeck() {
        standAt(TORFINN_FRONT, teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
        expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
    }

    /** The form of the debris by the rope that [player] is shown (ds2_battle_entry's child for their ds2). */
    private fun shownDebris(scope: GameTestScope, player: Player): String? =
        with(scope) {
            val info = findLocs(DEBRIS_AT).first { locTypes[it].internalName == DEBRIS_MULTI }
            shownLocType(locTypes, PlaythroughTypes.deps.locInteractions, player, BoundLocInfo(info, locTypes[info])).internalName
        }

    private fun battle(): Ds2Battle = checkNotNull(Ds2Battle.live) { "the battle's script isn't running" }

    @Suppress("UNUSED_PARAMETER")
    private fun blacks(scope: GameTestScope): List<Npc> =
        battle().grandShipDragons().filter { it.isSlotAssigned && it.type.internalName == BLACK }

    private fun oneBlack(scope: GameTestScope, player: Player, how: String) {
        hold(scope, player)
        check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "$how: stage ${player.questState(DRAGON_SLAYER_II)}" }
        check(blacks(scope).size == 1) { "$how: ${blacks(scope).size} black dragons" }
    }

    /** Part III's four killed in one tick with the player's damage on them; returns at the cycle their kill landed (190). */
    private fun killFour(scope: GameTestScope, player: Player) {
        hold(scope, player)
        val four = battle().grandShipDragons().filter { it.isSlotAssigned && it.type.internalName in FOUR }
        check(four.size == FOUR_COUNT) { "the four on the deck: ${four.map { it.type.internalName }}" }
        for (npc in four) {
            npc.heroPoints(player, KILL_DAMAGE)
            npc.queueDeath()
        }
        var t = 0
        while (player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP && t++ < KILL_TICKS) hold(scope, player)
        check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE) { "after the four: ${player.questState(DRAGON_SLAYER_II)}" }
    }

    private fun hold(scope: GameTestScope, player: Player) {
        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
        scope.advance()
    }

    private companion object {
        val ROPE: Ds2Battle.Step = Ds2Battle.ROUTE.first { it.index == Ds2Battle.GATE_STEPS.last() }
        val TORFINN_FRONT: CoordGrid = DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1)
        /**
         * Off the deck and out of the battle's squares (Rellekka, by Torfinn): a teleport's landing. The wreck won't do:
         * it is in the squares, where a login at 185+ puts the player back on the deck (Ds2Battle's checkpoint), so the
         * strict relog found them on it (probe 52149855221).
         */
        val OFF_DECK: CoordGrid = TORFINN_FRONT
        const val DEBRIS_MULTI = "ds2_battle_entry"
        const val DEBRIS = "ds2_battle_entry_escape"
        const val CLIMB_FORM = "ds2_battle_entry_climb"
        /** The debris by the grand ship's rope (GalvekArenaTest: ds2_battle_entry at 1635,5710, level 2). */
        val DEBRIS_AT = CoordGrid(1635, 5710, 2)
        const val BLACK = "ds2_black_dragon"
        /** Part III's four: two of each. */
        val FOUR = setOf("ds2_green_dragon", "ds2_blue_dragon")
        const val FOUR_COUNT = 4
        const val HELD_HP = 250
        const val KILL_DAMAGE = 10
        const val KILL_TICKS = 12
    }
}
