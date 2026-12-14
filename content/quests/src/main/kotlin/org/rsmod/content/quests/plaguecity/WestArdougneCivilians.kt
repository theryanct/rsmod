package org.rsmod.content.quests.plaguecity

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The West Ardougne civilians who want a cat (theryanct/rsmod-backlog#884), OSRS Wiki "Civilian"
 * and "Transcript:Civilian" (every line here is the transcript's):
 * - Talk-to: each civilian's mice opener; then with an adult cat the sale talk (the offer names
 *   100 Death Runes, or 200 with the Ardougne Easy diary: Wiki "Ardougne Diary" Easy reward "Earn
 *   twice as many death runes from trading in cats to civilians in West Ardougne"); accepting is
 *   only "Hand over the cat" (the transcript trades nothing there); with the Witch's cat the
 *   refusal; otherwise "No, you're right, you don't see many around."
 * - Using a cat on a civilian sells it: "You hand over the cat. You are given [100/200] Death
 *   Runes." Wiki "Civilian": adult, overgrown, wily, hell and lazy cats sell; "they will not
 *   accept kittens or the Witch's cat" (no handler: the server's default reply).
 *
 * Authored (not Wiki): wantcat1-3 are the transcript's Civilian 1-3 in id order; "with them" is
 * the inventory (a following cat isn't counted); a kitten counts as no cat in Talk-to; with both
 * an adult cat and the Witch's cat the sale talk comes first; the Ardougne cloak is not checked
 * (the Wiki reward names only the diary); the chat-head expressions.
 */
class WestArdougneCivilians
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, CivilianNpcs.civilian1) { talk(it, opener = 1) }
            default(npcTypes, CivilianNpcs.civilian2) { talk(it, opener = 2) }
            default(npcTypes, CivilianNpcs.civilian3) { talk(it, opener = 3) }
        }
        for (npc in CivilianNpcs.all) {
            for (cat in CivilianObjs.adultCats) onOpNpcU(npc, cat) { sell(it.npc, cat, it.invSlot) }
        }
    }

    private fun ProtectedAccess.runes(): Int =
        if (diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Easy)) DOUBLED else BASE

    private fun ProtectedAccess.adultCat(): ObjType? =
        CivilianObjs.adultCats.firstOrNull { invTotal(inv, it) > 0 }

    private suspend fun ProtectedAccess.talk(npc: Npc, opener: Int) {
        val runes = runes()
        val hasCat = adultCat() != null
        val witchsCat = invTotal(inv, CivilianObjs.witchs_cat) > 0
        startDialogue(npc) {
            when (opener) {
                1 -> {
                    chatPlayer(neutral, "Hello there.")
                    chatNpc(sad, "Oh hello, I'm sorry, I'm a bit worn out.")
                    chatPlayer(quiz, "Busy day?")
                    chatNpc(
                        sad,
                        "Oh, It's those mice! They're everywhere! What I really need is a cat. But they're hard to come by nowadays.",
                    )
                }
                2 -> {
                    chatPlayer(neutral, "Hi there.")
                    chatNpc(neutral, "Good day to you traveller.")
                    chatPlayer(quiz, "What are you up to?")
                    chatNpc(sad, "Chasing mice as usual! It's all I seem to do nowadays.")
                    chatPlayer(quiz, "You must waste a lot of time?")
                    chatNpc(sad, "Yes, but what can you do? It's not like there's many cats around here!")
                }
                else -> {
                    chatPlayer(neutral, "Hello there.")
                    chatNpc(neutral, "I'm a bit busy to talk right now, sorry.")
                    chatPlayer(quiz, "Why? What are you doing?")
                    chatNpc(sad, "Trying to kill these mice! What I really need is a cat!")
                }
            }
            when {
                hasCat -> {
                    val sell =
                        choice2(
                            "I have a cat that I could sell.",
                            true,
                            "Nope, they're not easy to get hold of.",
                            false,
                        )
                    if (!sell) {
                        chatPlayer(neutral, "Nope, they're not easy to get hold of.")
                        return@startDialogue
                    }
                    chatPlayer(happy, "I have a cat that I could sell.")
                    chatNpc(quiz, "You don't say, is that it ?")
                    chatPlayer(happy, "Say hello to a real mouse killer!")
                    chatNpc(happy, "Hmmm, not bad, not bad at all. Looks like it's a lively one.")
                    chatPlayer(neutral, "Erm...kind of...")
                    chatNpc(neutral, "I don't have much in the way of money. I do have these!")
                    mesbox("The peasant shows you a sack of Death Runes.")
                    chatNpc(
                        neutral,
                        "The dwarves bring them from the mine for us. Tell you what, I'll give you $runes Death Runes for the cat.",
                    )
                    val deal =
                        choice2(
                            "Nope, I'm not parting for that.",
                            false,
                            "Ok then, you've got a deal.",
                            true,
                        )
                    if (deal) {
                        chatPlayer(happy, "Ok then, you've got a deal.")
                        chatNpc(happy, "Great! Hand over the cat and I'll give you the runes.")
                    } else {
                        chatPlayer(neutral, "Nope, I'm not parting for that.")
                        chatNpc(sad, "Well, I'm not giving you anymore!")
                    }
                }
                witchsCat -> {
                    chatPlayer(happy, "I have a cat...look!")
                    chatNpc(
                        neutral,
                        "Hmmm...doesn't look like it's seen daylight in years. That's not going to catch any mice!",
                    )
                }
                else -> chatPlayer(neutral, "No, you're right, you don't see many around.")
            }
        }
    }

    private suspend fun ProtectedAccess.sell(npc: Npc, cat: ObjType, slot: Int) {
        val runes = runes()
        if (invDel(inv, cat, 1, slot = slot).failure) return
        invAdd(inv, CivilianObjs.death_rune, runes)
        startDialogue(npc) {
            mesbox("You hand over the cat. You are given $runes Death Runes.")
            chatNpc(happy, "Great, thanks for that!")
            chatPlayer(happy, "That's ok, take care.")
        }
    }

    private companion object {
        const val BASE = 100
        const val DOUBLED = 200
    }
}

internal object CivilianNpcs : NpcReferences() {
    val civilian1 = find("wantcat1")
    val civilian2 = find("wantcat2")
    val civilian3 = find("wantcat3")
    val all: List<NpcType> get() = listOf(civilian1, civilian2, civilian3)
}

internal object CivilianObjs : ObjReferences() {
    val death_rune = find("deathrune")
    val witchs_cat = find("cavewitchcat")

    /** Wiki "Civilian": adult, overgrown, wily, hell and lazy cats (every colour, hell included). */
    val adultCats: List<ObjType> =
        listOf(
            find("growncatobject"), find("growncatobject_light"), find("growncatobject_brown"),
            find("growncatobject_black"), find("growncatobject_browngrey"), find("growncatobject_bluegrey"),
            find("growncatobject_hell"),
            find("overgrowncatobject"), find("overgrowncatobject_light"), find("overgrowncatobject_brown"),
            find("overgrowncatobject_black"), find("overgrowncatobject_browngrey"),
            find("overgrowncatobject_bluegrey"), find("overgrowncatobject_hell"),
            find("wileycatobject"), find("wileycatobject_light"), find("wileycatobject_brown"),
            find("wileycatobject_black"), find("wileycatobject_browngrey"), find("wileycatobject_bluegrey"),
            find("wileycatobject_hell"),
            find("lazycatobject"), find("lazycatobject_light"), find("lazycatobject_brown"),
            find("lazycatobject_black"), find("lazycatobject_browngrey"), find("lazycatobject_bluegrey"),
            find("lazycatobject_hell"),
        )
}
