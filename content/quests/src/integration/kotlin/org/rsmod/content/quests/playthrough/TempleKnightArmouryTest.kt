package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.generic.shops.HarnessPacks
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE

/**
 * Sir Tiffy's armouries opened empty (world's find via manager, 12-07): the cache invs carry no
 * stock. manual_shops.tsv now stocks them from the Wiki stores: the Initiate armoury (after
 * Recruitment Drive) sells the four Initiate pieces, the Proselyte one (after The Slug Menace) the
 * Proselyte pieces as well.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleKnightArmouryTest {
    @Test
    fun GameTestState.`after recruitment drive tiffy sells initiate armour`() {
        val initiate = objId("basic_tk_helm")
        val proselyte = objId("basic_tk_rank2_helm")
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                RecruitmentDrive::class,
                GenericShopsScript::class,
            ) {
                completeOtherQuest(RECRUITMENT_DRIVE)
                talk("rd_teleporter_guy", at = TIFFY, options = listOf(BUY))
                server("the Initiate armoury is stocked") {
                    val shop = checkNotNull(it.openedShop) { "no shop open" }
                    val ids = shop.inv.mapNotNull { obj -> obj?.id }
                    check(initiate in ids) { "no Initiate sallet: $ids" }
                    check(proselyte !in ids) { "Proselyte stock too early: $ids" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`after the slug menace tiffy sells proselyte armour`() {
        val proselyte = objId("basic_tk_rank2_helm")
        val harnessF = objId("basic_tk_pack_female")
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                RecruitmentDrive::class,
                GenericShopsScript::class,
            ) {
                completeOtherQuest(RECRUITMENT_DRIVE)
                completeOtherQuest(SLUG_MENACE)
                talk("rd_teleporter_guy", at = TIFFY, options = listOf(BUY))
                server("the Proselyte armoury is stocked") {
                    val shop = checkNotNull(it.openedShop) { "no shop open" }
                    val ids = shop.inv.mapNotNull { obj -> obj?.id }
                    check(proselyte in ids) { "no Proselyte sallet: $ids" }
                    check(harnessF in ids) { "no Proselyte harness f: $ids" }
                }
            }
        )
    }

    /** The harness packs Tiffy sells Unpack into their armour (cache iop1=Unpack; Wiki pack pages' components). */
    @Test
    fun GameTestState.`the harness packs unpack into their armour`() {
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, HarnessPacks::class) {
                for ((pack, pieces) in HARNESSES) {
                    give(pack)
                    heldOp(pack, "Unpack", expectDialogue = false)
                    expectNotCarrying(pack)
                    for (piece in pieces) expectCarrying(piece)
                }
            }
        )
    }

    private fun GameTestState.objId(name: String): Int =
        cacheTypes.objs.values.first { it.internalName == name }.id

    private companion object {
        const val BUY = "Can I buy some armour?"
        val TIFFY = coords("0_46_52_53_45")

        /** Initiate harness m, Proselyte harness m, Proselyte harness f (Wiki components). */
        val HARNESSES =
            listOf(
                "basic_tk_pack_yellow" to listOf("basic_tk_helm", "basic_tk_body", "basic_tk_legs"),
                "basic_tk_pack_orange" to listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_legs"),
                "basic_tk_pack_female" to
                    listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_plateskirt"),
            )
    }
}
