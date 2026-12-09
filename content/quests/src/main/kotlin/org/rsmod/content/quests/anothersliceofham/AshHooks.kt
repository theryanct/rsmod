package org.rsmod.content.quests.anothersliceofham

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.content.quests.framework.spec.QuestSpecHooks

/**
 * Another Slice of H.A.M.'s Kotlin hooks (spec `[quest] hooks`), owned by world. The anchor passes
 * them to the runner: `with(spec) { bind(ANOTHER_SLICE_OF_H_A_M, SPEC, AnotherSliceOfHAM::class.java, ash.hooks()) }`
 * with `private val ash: AshHooks` injected.
 *
 * Scenes (OSRS Wiki walkthrough; the Wiki's instances run on their static template regions, the
 * Quest Helper zones): `ham_bush` the Goblin Village tower (2434..2459, 5409..5438), `swamp_sneak`
 * the H.A.M. base under Lumbridge Swamp (2393..2414, 5525..5560), `sigmund` the railway showdown
 * (2532..2553, 5509..5520). Quest Helper stages: 6 H.A.M.-bush, 9 base + Sigmund, 10 untie Zanik.
 *
 * STUBS (manager 12-09, so the spec loop can register its hooks): each logs and does nothing yet;
 * the bodies land on this branch before it merges.
 */
class AshHooks @Inject constructor() {
    private val logger = InlineLogger()

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(HAM_BUSH) { logger.warn { "ASH hook $HAM_BUSH is a stub (player ${player.username})" } }
            action(SWAMP_SNEAK) { logger.warn { "ASH hook $SWAMP_SNEAK is a stub (player ${player.username})" } }
            action(SIGMUND) { logger.warn { "ASH hook $SIGMUND is a stub (player ${player.username})" } }
        }

    companion object {
        const val HAM_BUSH = "ham_bush"
        const val SWAMP_SNEAK = "swamp_sneak"
        const val SIGMUND = "sigmund"
    }
}
