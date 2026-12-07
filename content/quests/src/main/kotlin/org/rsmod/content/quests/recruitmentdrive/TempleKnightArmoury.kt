package org.rsmod.content.quests.recruitmentdrive

import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.slugmenace.SlugMenace
import org.rsmod.content.quests.wanted.Wanted
import org.rsmod.game.entity.Npc

/**
 * Sir Tiffy Cashien once Recruitment Drive is done (Transcript:Sir Tiffy Cashien, "After Recruitment
 * Drive" / "After Wanted!" / "After Slug Menace"): his menu and the two Temple Knight Armouries
 * (Wiki stores: Initiate after Recruitment Drive, Proselyte after The Slug Menace; sell at value,
 * buy at 50%, no delta). Wanted! and The Slug Menace claim his talk while they run.
 *
 * Simplified: "Can I switch respawns please?" (no respawn-point system yet: one authored line).
 */
internal object TempleKnightArmoury {
    suspend fun ProtectedAccess.tiffyMenu(npc: Npc, shops: Shops) {
        val proselyte = player.isQuestComplete(SlugMenace.SLUG_MENACE)
        val wanted = player.isQuestComplete(Wanted.WANTED)
        var shop = false
        startDialogue(npc) {
            val female = player.appearance.bodyType != constants.bodytype_a
            val sirrah = if (female) "milady" else "sirrah"
            when {
                proselyte -> chatNpc(happy, "Good day Proselyte. Is there anything I can do for you?")
                wanted -> {
                    chatNpc(happy, "Jolly good show on getting into the White Knights, what?")
                    chatNpc(happy, "Now how can I help you old ${if (female) "girl" else "boy"}?")
                }
                else ->
                    if (female) chatNpc(happy, "What ho, milady. Jolly good show on the old training grounds thingy, what?")
                    else chatNpc(happy, "What ho, sir. Jolly good show on the old training grounds thingy, what?")
            }
            while (true) {
                val pick =
                    choice5(
                        "Do you have any jobs for me yet?", 1,
                        "Can you explain the Gaze of Saradomin to me?", 2,
                        "Can I buy some armour?", 3,
                        "Can I switch respawns please?", 4,
                        "Goodbye.", 5,
                        title = "Select an option",
                    )
                when (pick) {
                    1 -> {
                        chatPlayer(quiz, "Do you have any jobs for me yet?")
                        chatNpc(neutral, "Sorry old bean but we are still in the process of organising.")
                        chatNpc(
                            neutral,
                            "I'm sure that we will have something for you soon, so please feel free to check " +
                                "back later. Anything else I can do for you in the meantime?",
                        )
                    }
                    2 -> gaze(sirrah)
                    3 -> {
                        chatPlayer(quiz, "Can I buy some armour?")
                        val rank = if (proselyte) "Proselyte" else "Initiate"
                        chatNpc(happy, "Of course old bean. I can sell you up to $rank level items only I'm afraid.")
                        shop = true
                        return@startDialogue
                    }
                    4 -> {
                        chatPlayer(quiz, "Can I switch respawns, please?")
                        // Authored (not Wiki): no respawn-point choice yet.
                        chatNpc(neutral, "Ah, the respawn ledgers are being rewritten just now, old bean. Do ask again later, what?")
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "Well, see you around Tiffy.")
                        chatNpc(happy, "Ta-ta for now, old bean!")
                        return@startDialogue
                    }
                }
            }
        }
        if (shop) open(shops, proselyte)
    }

    /** The Initiate or (after The Slug Menace) the Proselyte Temple Knight Armoury. */
    fun ProtectedAccess.open(shops: Shops, proselyte: Boolean) {
        shops.open(
            player = player,
            title = if (proselyte) "Proselyte Temple Knight Armoury" else "Initiate Temple Knight Armoury",
            shopInv = if (proselyte) TkInvs.proselyte else TkInvs.initiate,
            buyPercentage = 100.0,
            sellPercentage = 50.0,
            changePercentage = 0.0,
        )
    }

    private suspend fun Dialogue.gaze(sirrah: String) {
        chatPlayer(
            quiz,
            "I don't really understand this 'Gaze of Saradomin' thing... Do you think you could explain " +
                "what it does for me?",
        )
        chatNpc(happy, "Certainly $sirrah! As you know, we Temple Knights are personally favoured by Saradomin himself.")
        chatNpc(
            happy,
            "And when I say personally favoured, I don't mean that sometime off in the future he's going to " +
                "buy us all a drink!",
        )
        chatNpc(
            neutral,
            "He watches over each of us, and when we die he catches us as we fall, and ensures we arrive " +
                "back at Falador castle safe and sound.",
        )
        chatNpc(
            neutral,
            "We usually lose some equipment when he does so, but it's a small price to pay to be hale and " +
                "hearty again, what?",
        )
        chatNpc(
            neutral,
            "Some lucky fellows have a similar system going already, but when they die they spawn in that " +
                "squalid little swamp village Lumbridge.",
        )
        chatPlayer(
            neutral,
            "Yeah, what kind of person would want to spawn there... Certainly not me, and I never have! Honest!",
        )
        chatNpc(
            happy,
            "Well, you should be glad that we offer you a step up then! Falador is clearly a far superior " +
                "town to spend your time in!",
        )
        chatNpc(happy, "Was there something else you wanted to ask good old Tiffy, $sirrah?")
    }
}

internal object TkInvs : InvReferences() {
    val initiate = find("templeknight_armoury1")
    val proselyte = find("templeknight_armoury2")
}
