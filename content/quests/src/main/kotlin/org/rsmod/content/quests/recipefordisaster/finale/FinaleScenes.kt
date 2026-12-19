package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.game.entity.Npc

/** The finale's talk outside the arena: time restarting, and Aris and the Cook while the portal is open. */
internal object FinaleScenes {
    private val dialogue by lazy { QuestDialogue.load(RfdFinale::class.java, "rfd_finale") }

    private val speakers by lazy {
        mapOf(
            "Aris" to RfdNpcs.aris_base,
            "Culinaromancer" to RfdFinaleNpcs.culinaromancer_base,
            "Cook" to RfdNpcs.cook,
        )
    }

    /**
     * "Now you've freed them all, I'll restart time": main var 4, and the player stands in the castle's
     * own dining room by the portal. Closing the chat skips the rest of the scene, never its result.
     */
    suspend fun ProtectedAccess.restartTime(
        before: suspend ProtectedAccess.() -> Unit = {},
        after: ProtectedAccess.() -> Unit = {},
    ) {
        commitOnClose({
            if (player.questState(RFD_INTRO) == RecipeForDisaster.FROZEN) {
                player.setQuestState(RFD_INTRO, RfdFinale.PORTAL_OPEN)
                telejumpNear(RfdFinale.CASTLE_SIDE)
            }
            after()
        }) {
            before()
            runQuestSection(null, dialogue, "Starting off", speakers = speakers)
        }
    }

    suspend fun ProtectedAccess.arisByThePortal(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to Aris again", speakers = speakers)
    }

    suspend fun ProtectedAccess.cookDuringTheFinale(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to the Cook", speakers = speakers)
    }
}
