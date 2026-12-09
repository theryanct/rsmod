package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tyss at the Dark Altar (Transcript:Tyss): the Arceuus spellbook swap (Kourend & Kebos Medium:
 * "Switch to the Necromancy Spellbook at Tyss."), the ash sanctifier for the Hard diary, and the
 * trophy-head line. "Do you sell souvenirs?" is left out: its only answers need Arceuus favour,
 * which the game removed (the transcript is marked incomplete).
 */
class TyssScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isNpcOpBound(TyssNpcs.tyss, 1)) onOpNpc1(TyssNpcs.tyss) { talk(it.npc) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            chatNpc(
                neutral,
                "Tread carefully in this hallowed place, traveller. The magicks of the Dark Altar are not to be treated lightly.",
            )
            while (true) {
                val arceuus = vars[varbits.spellbook] == ARCEUUS
                val book = if (arceuus) "I'd like to stop using your spellbook now." else "Can I try the magicks myself?"
                when (
                    choice4(
                        "What is this place?", 1,
                        book, 2,
                        "Can I have an ash sanctifier, please?", 3,
                        "Can I sacrifice trophy heads on the altar?", 4,
                    )
                ) {
                    1 -> {
                        chatPlayer(quiz, "What is this place?")
                        chatNpc(
                            neutral,
                            "The Dark Altar is the treasure of Arceuus. Our forebears spent their lives - literally, in " +
                                "some cases - learning to unlock its secrets and wield its power.",
                        )
                        chatNpc(
                            neutral,
                            "The power of the Dark Altar, reflected in these great crystals, can twist dimensions, warp " +
                                "minds, and even bridge the gulf between life and death.",
                        )
                    }
                    2 -> {
                        if (arceuus) {
                            chatPlayer(neutral, "I'd like to stop using your spellbook now.")
                            VarPlayerIntMapSetter.set(player, varbits.spellbook, STANDARD)
                            chatNpc(neutral, "Very well, the magicks of the Dark Altar have been lifted from your mind.")
                        } else {
                            chatPlayer(quiz, "Can I try the magicks myself?")
                            VarPlayerIntMapSetter.set(player, varbits.spellbook, ARCEUUS)
                            diaries.complete(player, DiaryTask.KourendSpellbook)
                            chatNpc(
                                neutral,
                                "Very well. If you find an ensouled cadaver in your travels, you may attempted to " +
                                    "reanimate it with the magicks I have placed in your mind.",
                            )
                            chatPlayer(happy, "Thanks.")
                        }
                        return@startDialogue
                    }
                    3 -> {
                        chatPlayer(quiz, "Can I have an ash sanctifier, please?")
                        when {
                            !diaries.tierComplete(player, DiaryRegion.Kourend, DiaryTier.Hard) ->
                                chatNpc(
                                    neutral,
                                    "No. You need to complete all of the hard tasks in your Kourend & Kebos Achievement Diary.",
                                )
                            access.invTotal(access.inv, TyssObjs.ash_sanctifier) > 0 ||
                                access.invTotal(access.bank, TyssObjs.ash_sanctifier) > 0 ->
                                chatNpc(neutral, "You already appear to own such a device, traveller.")
                            access.inv.isFull() -> chatNpc(neutral, "Not unless you make space to carry it, traveller.")
                            else -> {
                                chatNpc(neutral, "Thanks for your efforts throughout the tasks set. Here, you may have this.")
                                access.invAdd(access.inv, TyssObjs.ash_sanctifier)
                            }
                        }
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(quiz, "Can I sacrifice my trophy heads on the altar?")
                        chatNpc(neutral, "Yes, I believe the Dark Altar may even reward you for such a sacrifice.")
                        chatPlayer(happy, "Thanks.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    private companion object {
        /** api combat-commons Spellbook: Standard 0, Arceuus 3. */
        const val STANDARD = 0
        const val ARCEUUS = 3
    }
}

internal object TyssNpcs : NpcReferences() {
    val tyss = find("arceuus_darkguardian")
}

internal object TyssObjs : ObjReferences() {
    val ash_sanctifier = find("ash_sanctifier")
}
