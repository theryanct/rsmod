package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Finale
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.BANK_STOCK
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.DECK_RADIUS
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.ELECTRIC_SPOTANIM
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.MAGIC_REACH
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.MYSTIC_MIGHT
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.RANGING
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.REACH
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SCRIPTS
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.WAVE_ONE
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.WAVE_TWO
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.WAVE_TWO_BREWS
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.byTorfinn
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.fightFour
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.fightWave
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.restock
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.start

/**
 * Dragon Slayer II's grand ship chapter played for real, strict (every live script), on the real map, no stage set past
 * its start: the grand ship's three fights (185 to 200), each dragon fought to its death, with the restock at 195. A
 * relog inside a fight is a leave (the Wiki: no checkpoint mid-fight), so each fight is one timed run. Its own class so
 * the strict report (one test a class) plays it; the kits and fights are Ds2GrandShipPlaythroughTest's companion's,
 * shared with Part V.
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2GrandShipWavesPlaythroughTest {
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

    /**
     * 185 to 200: Torfinn takes the player to the grand ship's deck; Part III's four (two blue, two green), then the first
     * wave (black, steel, brutal red) and the second (mithril, adamant, rune), one at a time, each to its death.
     */
    @Test
    fun GameTestState.`dragon slayer ii chapter the grand ship`() {
        PlaythroughMode.strict = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
        var world: GameTestScope? = null
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val deck = GalvekFightTest.fill(flags, GalvekFightTest.LANDING)
        val vortex = cacheTypes.spotanims.values.first { it.internalName == ELECTRIC_SPOTANIM }.id
        val bank = KitBank(BANK_STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                start(Ds2Voyage.GRAND_SHIP, bank = bank)
                byTorfinn()
                expectState(Ds2Voyage.GRAND_SHIP)
                timedRun("Part III's four: a relog mid-fight is a leave") {
                    // All four at once on a single-combat deck: the one on the player is the one they can attack.
                    server("Part III's four, the one on the player first each time") { _ -> fightFour(checkNotNull(world), flags) }
                }
                expectState(Ds2Battle.WAVE_ONE_FIGHTING)
                timedRun("the first wave: a relog mid-wave is a leave") {
                    server("the first wave, off each fireball's tile") { _ ->
                        fightWave(checkNotNull(world), flags, deck, vortex, REACH, WAVE_ONE, Ds2Battle.WAVE_TWO, brews = null, boost = RANGING)
                    }
                }
                expectState(Ds2Battle.WAVE_TWO)
                restock(bank) { checkNotNull(world) }
                timedRun("the second wave: a relog mid-wave is a leave") {
                    server("the second wave, off each fireball's tile and out of the electric bolts") { _ ->
                        fightWave(checkNotNull(world), flags, deck, vortex, MAGIC_REACH, WAVE_TWO, Ds2Finale.READY, WAVE_TWO_BREWS, boost = null, alsoPray = listOf(MYSTIC_MIGHT))
                    }
                }
                expectState(Ds2Finale.READY)
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = DECK_RADIUS)
            }
        ) {
            world = this
        }
    }

    /**
     * At 185 Torfinn's chat closed after "Yes please.": still on the dock, no fight started; asked again he takes the
     * player to the deck and Part III's four come. Sir Tiffy's word on the deck, closed at once, changes nothing.
     */
    @Test
    fun GameTestState.`dragon slayer ii the grand ship's chats closed early`() {
        PlaythroughMode.strict = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
        var world: GameTestScope? = null
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                start(Ds2Voyage.GRAND_SHIP)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."), closeAt = CloseAt.AfterPages(0))
                expectState(Ds2Voyage.GRAND_SHIP)
                expectNear(DragonSlayerIIPlaythroughTest.TORFINN, radius = 2)
                server("still on the dock: no fight") { player ->
                    check(Ds2Battle.live?.watched(player) == false) { "a closed chat started the grand ship's fight" }
                }
                byTorfinn()
                expectState(Ds2Voyage.GRAND_SHIP)
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER, closeAt = CloseAt.AfterPages(0))
                expectState(Ds2Voyage.GRAND_SHIP)
                timedRun("Part III's four after the closed chats") {
                    server("Part III's four, the one on the player first each time") { _ -> fightFour(checkNotNull(world), flags) }
                }
                expectState(Ds2Battle.WAVE_ONE_FIGHTING)
            }
        ) {
            world = this
        }
    }
}
