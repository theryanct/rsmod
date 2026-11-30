package org.rsmod.content.skills.herblore

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zahur, Nardah's herbalist (Transcript:Zahur): "Please clean all my herbs." cleans every grimy
 * herb carried for 200 coins each (no xp; jungle herbs refused). Desert Easy: "Have the Nardah
 * Herbalist clean a Herb for you." Not built: decanting (her decant option answers that there is
 * nothing to decant); the first-time greeting (every visit gets "Hello again").
 */
class Zahur @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isNpcOpBound(ZahurNpcs.zahur, 1)) onOpNpc1(ZahurNpcs.zahur) { talk(it.npc) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var clean = false
        startDialogue(npc) {
            chatNpc(happy, "Hello again. Do you need anything?")
            while (true) {
                when (
                    choice5(
                        "Please clean all my herbs.", 0, "Please decant my potions.", 1,
                        "Why would I pay for you to clean herbs?", 2, "Who's that kid outside your shop?", 3,
                        "Maybe another time.", 4,
                    )
                ) {
                    0 -> {
                        val grimy = HerbloreData.herbs.filter { access.invTotal(access.inv, obj(it.grimy)) > 0 }
                        when {
                            grimy.isEmpty() -> chatNpc(neutral, "I didn't find anything that I could clean.")
                            grimy.all { it.grimy in JUNGLE } ->
                                chatNpc(
                                    neutral,
                                    "I didn't find anything that I could clean. Unfortunately I'm not very good at " +
                                        "cleaning jungle herbs.",
                                )
                            else -> clean = true
                        }
                        return@startDialogue
                    }
                    1 -> {
                        chatNpc(neutral, "I don't think you've got anything that I can decant.")
                        return@startDialogue
                    }
                    2 -> {
                        chatPlayer(quiz, "Why would I pay for you to clean herbs?")
                        chatNpc(
                            neutral,
                            "Many of my customers wish to sell the herbs which they can't clean to other " +
                                "adventurers. They might hope for a better price by doing this.",
                        )
                    }
                    3 -> {
                        chatPlayer(quiz, "Who's that kid outside your shop?")
                        chatNpc(
                            neutral,
                            "I do not know where he came from. He came to Nardah recently, and said his business " +
                                "might help my customers, so I let him have some space out there.",
                        )
                        chatNpc(neutral, "He seems very lost in the world, but I hope his work will be a success for him.")
                        chatNpc(neutral, "Now, would you like me to clean your herbs or combine your potions?")
                    }
                    else -> {
                        chatPlayer(neutral, "Maybe another time.")
                        return@startDialogue
                    }
                }
            }
        }
        if (clean) cleanAll()
    }

    /** Every non-jungle grimy herb carried, 200 coins each, while the coins last. */
    private fun ProtectedAccess.cleanAll() {
        var cleaned = 0
        for (herb in HerbloreData.herbs.filter { it.grimy !in JUNGLE }) {
            val grimy = obj(herb.grimy)
            val count = minOf(invTotal(inv, grimy), invTotal(inv, objs.coins) / PRICE)
            if (count <= 0) continue
            invDel(inv, objs.coins, count * PRICE)
            invDel(inv, grimy, count)
            invAdd(inv, obj(herb.clean), count)
            cleaned += count
        }
        if (cleaned == 0) {
            mes("You don't have enough coins.") // Authored (not Wiki).
            return
        }
        mes("Zahur cleans $cleaned herb${if (cleaned == 1) "" else "s"} for you.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.DesertNardahHerb)
    }

    private fun obj(name: String) = HerbloreObjs.byName.getValue(name)

    private companion object {
        const val PRICE = 200
        val JUNGLE =
            setOf("unidentified_ardrigal", "unidentified_rogues_purse", "unidentified_sito_foil", "unidentified_snake_weed", "unidentified_volencia_moss")
    }
}

internal object ZahurNpcs : NpcReferences() {
    val zahur = find("elid_herbalist")
}
