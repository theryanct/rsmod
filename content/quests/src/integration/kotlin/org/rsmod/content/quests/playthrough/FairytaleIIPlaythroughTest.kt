package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.fairytale2.FairytaleII
import org.rsmod.content.quests.fairytale2.FairytaleII.Companion.FAIRYTALE_II
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.travel.fairyrings.FairyRingScript
import org.rsmod.game.entity.NpcList
import org.rsmod.game.type.timer.TimerType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid

/**
 * Fairytale II - Cure a Queen, one step per OSRS Wiki Quick guide step, with the QuestGates toggle
 * on so the fairy rings stay shut until the Godfather's permission. The rings are dialled through
 * their real interface (fairy-rings' FairyRingScript: Configure, the dial buttons, Confirm), the
 * Godfather is pickpocketed through the quest's Pick-pocket op (Thieving's roll; 99 Thieving makes
 * it certain), the potion is made through Herblore's own recipes (the skillmulti "Make" box), and
 * the gorak dies to a real hit.
 *
 * Also: the one-time ring-access migration at login (an account with Fairytale I already done
 * keeps the rings; a new one doesn't get them from Fairytale I).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FairytaleIIPlaythroughTest {
    @Test
    fun GameTestState.`fairytale ii playthrough`() =
        runPlaythrough(
            playthrough(FAIRYTALE_II, *SCRIPTS) {
                questGates(true)
                completeOtherQuest(FAIRYTALE_I)
                completeOtherQuest(DRUIDIC_RITUAL)

                // Martin: come back once the crops have grown (5 minutes of logged-in time).
                talk("martin_the_master_farmer", at = MARTIN, options = listOf(QUEST))
                expectState(FairytaleII.SENT_AWAY)
                talk("martin_the_master_farmer", options = listOf(QUEST))
                expectState(FairytaleII.SENT_AWAY)
                setVarp("playtime", FairytaleII.CROP_TICKS * 4)
                talk("martin_the_master_farmer", options = listOf(QUEST, "Yes."))
                expectState(FairytaleII.STARTED)
                expectVarbit("fairy2_nuffvisible", 1)

                // Fairy Nuff's grotto: the certificate on the floor; study it; the Rune temple sign.
                locOp("fairytale2_cert_large_broken_a", "Take", near = GROTTO_CERT)
                expectState(FairytaleII.GROTTO)
                expectCarrying("fairytale2_nuffs_certificate")
                heldOp("fairytale2_nuffs_certificate", "Study")
                expectVarbit("fairy2_certificute_examined", 1)
                useOnNpc("fairytale2_nuffs_certificate", "fairy_chef", at = CHEF)
                expectVarbit("fairy2_chefchat", 1)
                locOp("fairy2_runetemple_sign", "Read", near = SIGN)
                expectVarbit("fairy2_sign_read", 1)

                // The rings are still shut (QuestGates): Configure opens nothing.
                give("dramen_staff")
                wear("dramen_staff")
                locOp("fairyring_homehub", "Configure", near = ZANARIS_RING)
                server("the dial interface stayed shut") { check(it.ui.modals.isEmpty()) { "rings opened before permission" } }

                // The Godfather's permission, the Co-ordinator, Fairy Fixit.
                talk(
                    "fairy_godfather_multi",
                    at = GODFATHER,
                    options = listOf("Where is the Fairy Queen?", "Where could she have been taken to?", "Yes, okay."),
                )
                expectState(FairytaleII.PERMISSION)
                expectVarbit("fairyring_permission", 1)
                talk("fairy_coordinator", at = COORDINATOR, options = listOf("The fairy rings."))
                expectVarbit("fairyring_use", 1)
                talk("fairy2_repair_2ops", at = FIXIT, options = listOf("Why are you carrying that toolbox?"))

                // AIR, DLR, DJQ, AJS with the certificate: the Fairy Resistance Hideout.
                toHideout("fairyring_homehub", ZANARIS_RING)
                // Logged out in the hideout: back in it.
                relog()
                expectNear(HIDEOUT_RING)
                talk("fairy_nuff", at = NUFF)
                expectState(FairytaleII.MET_NUFF)
                expectVarbit("fairy_godfather_check", 2)

                // Back in Zanaris: the Godfather's pockets.
                locOp("fairyring_minorhub", "Zanaris", near = HIDEOUT_RING)
                expectNear(ZANARIS_RING)
                setLevel("thieving", 99)
                npcOp("fairy_godfather_multi", "Pick-pocket", at = GODFATHER)
                expectState(FairytaleII.SECATEURS)
                expectCarrying("fairy_queen_secateurs2")

                // The secateurs to Fairy Nuff.
                toHideout("fairyring_homehub", ZANARIS_RING)
                // Interruption: closed before the hand-over box, Nuff still wants them.
                talkAndClose("fairy_nuff", closeAfter = 2, at = NUFF)
                expectState(FairytaleII.SECATEURS)
                expectCarrying("fairy_queen_secateurs2")
                talk("fairy_nuff", at = NUFF)
                expectState(FairytaleII.SECATEURS_GIVEN)
                expectNotCarrying("fairy_queen_secateurs2")

                // CKP: the cosmic plane's star flower.
                dial("fairyring_minorhub", HIDEOUT_RING, "CKP")
                expectNear(CKP_RING)
                expectVarbit("fairyring_cosmic_plane", 1)
                talk("fairytale2_cosmic_entity", at = COSMIC_BEING, options = listOf("I'm looking for a Star Flower."))
                setLevel("farming", 49)
                npcOp("fairy2_starflower_fullgrown", "Pick", at = FairytaleII.STARFLOWER_SPOT, expectDialogue = false)
                expectCarrying("fairytale2_flower_herbs")

                // DIR: a gorak's claws.
                dial("fairyring_minorhub", CKP_RING, "DIR")
                expectNear(DIR_RING)
                expectVarbit("fairyring_gorack_plane", 1)
                kill("fairytale2_gorak", at = GORAK)
                pickUp("fairytale2_gorak_claws", near = GORAK)
                expectCarrying("fairytale2_gorak_claws")

                // Back to Nuff (both planes seen), then the potion: Herblore's own recipes.
                toHideout("fairyring_minorhub", DIR_RING)
                talk("fairy_nuff", at = NUFF)
                expectState(FairytaleII.INGREDIENTS)
                setLevel("herblore", 57)
                give("vial_water")
                give("pestle_and_mortar")
                useOnHeld("fairytale2_flower_herbs", "vial_water", expectDialogue = true)
                expectCarrying("fairytale2_starflowervial")
                useOnHeld("pestle_and_mortar", "fairytale2_gorak_claws")
                expectCarrying("fairytale2_ground_gorak_claws")
                useOnHeld("fairytale2_ground_gorak_claws", "fairytale2_starflowervial", expectDialogue = true)
                expectCarrying("3dosemagicess")
                talk("fairy_nuff", at = NUFF)

                // A dose on the Queen: she wakes; the lamp. Closed mid-scene first: the dose and the
                // stage commit together at the lamp, so nothing is used up.
                useOnLoc(
                    "3dosemagicess",
                    "fairy2_stretcher_queen2",
                    near = STRETCHER,
                    expectDialogue = true,
                    closeAt = CloseAt.AfterPages(3),
                )
                expectState(FairytaleII.INGREDIENTS)
                expectCarrying("3dosemagicess")
                expectNotCarrying("twocats_rewardlamp")
                useOnLoc("3dosemagicess", "fairy2_stretcher_queen2", near = STRETCHER, expectDialogue = true)
                expectComplete()
                expectCarrying("2dosemagicess")
                expectCarrying("twocats_rewardlamp")
                expectVarbit("fairy2_rewardgiven", 1)
            }
        )

    /** B2-12: the certificate shown to a Zanaris cow and a sheep plays their Wiki lines. */
    @Test
    fun GameTestState.`fairytale ii certificate on a zanaris cow and sheep`() =
        runPlaythrough(
            playthrough(FAIRYTALE_II, FairytaleII::class) {
                forceState(30)
                give("fairytale2_nuffs_certificate")
                useOnNpc("fairytale2_nuffs_certificate", "fairy_cow")
                expectHeard("Can't the human take a hint?")
                useOnNpc("fairytale2_nuffs_certificate", "sheepunsheered", at = CoordGrid(2410, 4456, 0))
                expectHeard("The human found some symbols")
            }
        )

    /** Rings opened on Fairytale I before Fairytale II was built: such accounts keep them. */
    @Test
    fun GameTestState.`an account with fairytale i done keeps the rings after login`() {
        // QuestTalk's registries are JVM-global: clear them before this scope's scripts start.
        resetQuestTalk()
        runInjectedGameTest(MigrationDeps::class, null, FairytaleII::class) { deps ->
            val marker = deps.varbit("fairy2_varbits_changed")
            val permission = deps.varbit("fairyring_permission")
            player.setVarBit(marker, 0)
            player.setVarBit(deps.varbit("fairy_farmers_quest"), FAIRYTALE_I.complete)
            val loaded = relog()
            assertEquals(1, loaded.vars[permission], "fairyring_permission after the migration")
            assertEquals(1, loaded.vars[marker], "migration marker")
            // Once only: a cleared permission isn't granted again.
            loaded.setVarBit(permission, 0)
            val again = relog()
            assertEquals(0, again.vars[permission], "the migration ran twice")
        }
    }

    /** A new account: Fairytale I done later doesn't open the rings (OSRS: Fairytale II's stage). */
    @Test
    fun GameTestState.`a new account gets no rings from fairytale i`() {
        // QuestTalk's registries are JVM-global: clear them before this scope's scripts start.
        resetQuestTalk()
        runInjectedGameTest(MigrationDeps::class, null, FairytaleII::class) { deps ->
            val marker = deps.varbit("fairy2_varbits_changed")
            val permission = deps.varbit("fairyring_permission")
            player.setVarBit(marker, 0)
            val first = relog()
            assertEquals(1, first.vars[marker], "first login marks the account")
            assertEquals(0, first.vars[permission])
            first.setVarBit(deps.varbit("fairy_farmers_quest"), FAIRYTALE_I.complete)
            val later = relog()
            assertEquals(0, later.vars[permission], "Fairytale I alone must not open the rings")
        }
    }

    /** The cosmic plane's star flower grows from the timer CKP starts (the runner spawns its own). */
    @Test
    fun GameTestState.`a star flower grows on the cosmic plane`() {
        resetQuestTalk()
        runInjectedGameTest(GrowDeps::class, null, FairytaleII::class) { deps ->
            player.teleport(CKP_RING)
            // timer.sym 65590: the soft timer the CKP dial starts (2-5 minutes; 1 tick here).
            player.softTimer(TimerType(STARFLOWER_TIMER, "fairy2_starflower"), 1)
            advance(ticks = 3)
            val type = PlaythroughNames.npc("fairy2_starflower_fullgrown")
            val grown = deps.npcs.any { it.type.id == type && it.coords == FairytaleII.STARFLOWER_SPOT }
            assertTrue(grown, "no star flower at ${FairytaleII.STARFLOWER_SPOT}")
        }
    }

    class GrowDeps @Inject constructor(val npcs: NpcList)

    class MigrationDeps @Inject constructor(private val varbits: VarBitTypeList) {
        fun varbit(name: String) = varbits.types.getValue(PlaythroughNames.varbit(name))
    }

    /** Dials [code] on [ring] (Configure, the dials from A-I-P, Confirm). */
    private fun PlaythroughBuilder.dial(ring: String, near: CoordGrid, code: String) {
        locOp(ring, "Configure", near = near)
        // The dials keep the last code: start from A-I-P, as turning them back would.
        setVarbit("fairyring_1", 0)
        setVarbit("fairyring_2", 0)
        setVarbit("fairyring_3", 0)
        repeat(DIAL1.indexOf(code[0])) { ifButton("fairyrings:1_clockwise") }
        repeat(DIAL2.indexOf(code[1])) { ifButton("fairyrings:2_clockwise") }
        repeat(DIAL3.indexOf(code[2])) { ifButton("fairyrings:3_clockwise") }
        ifButton("fairyrings:confirm")
    }

    /** AIR, DLR, DJQ (goes nowhere), AJS: the hideout with the deciphered certificate. */
    private fun PlaythroughBuilder.toHideout(ring: String, near: CoordGrid) {
        dial(ring, near, "AIR")
        expectNear(AIR_RING)
        dial("fairyring_minorhub", AIR_RING, "DLR")
        expectNear(DLR_RING)
        dial("fairyring_minorhub", DLR_RING, "DJQ")
        expectNear(DLR_RING)
        dial("fairyring_minorhub", DLR_RING, "AJS")
        expectNear(HIDEOUT_RING)
    }

    private companion object {
        const val QUEST = "Ask about the quest."
        const val STARFLOWER_TIMER = 65590
        const val DIAL1 = "ADCB"
        const val DIAL2 = "ILKJ"
        const val DIAL3 = "PSRQ"

        val MARTIN = coords("0_48_50_6_58")
        val GROTTO_CERT = CoordGrid(2389, 4471, 0)
        val CHEF = coords("0_37_69_19_25")
        val SIGN = CoordGrid(2409, 4369, 0)
        val GODFATHER = coords("0_38_69_15_12")
        val COORDINATOR = coords("0_38_69_20_34")
        val FIXIT = coords("0_37_69_45_18")
        val NUFF = coords("0_36_69_51_40")
        val STRETCHER = CoordGrid(2351, 4457, 0)
        val COSMIC_BEING = CoordGrid(2070, 4842, 0)
        val GORAK = CoordGrid(3042, 5345, 0)

        /** Fairy rings (map loc fairyring_homehub / fairyring_minorhub; Wiki "Fairy ring" codes). */
        val ZANARIS_RING = CoordGrid(2412, 4434, 0)
        val AIR_RING = CoordGrid(2700, 3247, 0)
        val DLR_RING = CoordGrid(2213, 3099, 0)
        val HIDEOUT_RING = FairytaleII.HIDEOUT
        val CKP_RING = CoordGrid(2075, 4848, 0)
        val DIR_RING = CoordGrid(3038, 5348, 0)

        val SCRIPTS =
            arrayOf(
                FairytaleII::class,
                FairyRingScript::class,
                Herblore::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )
    }
}
