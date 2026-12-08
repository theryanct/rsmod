package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The taxidermist in Canifis (OSRS Wiki "Taxidermist", Transcript:Taxidermist): she stuffs big
 * fish and monster heads for the Skill Hall's trophy displays, at the Wiki's prices; items go to
 * her with use-on. Also the mounted Kalphite Queen head's Talk-to (Transcript:Kalphite Queen head
 * (mounted), the house owner's lines; guests can't visit on this server): Desert Elite "Speak to
 * the KQ head in your POH."
 */
class Taxidermist
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Trophy(val item: ObjType, val stuffed: ObjType, val price: Int, val lines: List<String>)

    private val trophies by lazy {
        val o = TaxidermistObjs
        listOf(
            Trophy(o.bass, o.bass_stuffed, 1_000, listOf("That's a mighty fine sea bass you've caught there.")),
            Trophy(o.swordfish, o.swordfish_stuffed, 2_500, listOf("Don't point that thing at me!")),
            Trophy(o.harpoonfish, o.harpoonfish_stuffed, 3_500, listOf("Goodness me! That thing's more of a weapon than a fish!")),
            Trophy(o.shark, o.shark_stuffed, 5_000, listOf("That's quite a fearsome shark! You've done everyone a service by removing it from the sea!")),
            Trophy(o.krill, o.krill_stuffed, 5_000, emptyList()),
            Trophy(o.haddock, o.haddock_stuffed, 5_000, emptyList()),
            Trophy(o.orangefin, o.orangefin_stuffed, 5_000, emptyList()),
            Trophy(o.halibut, o.halibut_stuffed, 5_500, emptyList()),
            Trophy(o.purplefin, o.purplefin_stuffed, 6_000, emptyList()),
            Trophy(o.marlin, o.marlin_stuffed, 6_500, emptyList()),
            Trophy(o.crawling_hand, o.crawling_hand_stuffed, 1_000, listOf("That's a very fine crawling hand.")),
            Trophy(o.cockatrice, o.cockatrice_stuffed, 2_000, listOf("A cockatrice! Beautiful, isn't it? Look at the plumage!")),
            Trophy(o.basilisk, o.basilisk_stuffed, 4_000, listOf("My, he's a scary-looking fellow, isn't he? He'll look good on your wall!")),
            Trophy(o.kurask, o.kurask_stuffed, 6_000, listOf("A kurask? Splendid! Look at those horns!")),
            Trophy(
                o.abyssal,
                o.abyssal_stuffed,
                12_000,
                listOf("Goodness, an abyssal demon!", "See how it's still glowing? I'll have to use some magic to preserve that."),
            ),
            Trophy(
                o.kbd,
                o.kbd_stuffed,
                50_000,
                listOf("Three?! This must be a King Black Dragon!", "I'll have to get out my heavy duty tools -- this skin's as tough as iron!"),
            ),
            Trophy(
                o.kq,
                o.kq_stuffed,
                50_000,
                listOf("That must be the biggest kalphite I've ever seen!", "Preserving insects is always tricky. I'll have to be careful..."),
            ),
            Trophy(
                o.kq_tattered,
                o.kq_tattered_stuffed,
                50_000,
                listOf(
                    "That's not the most impressive head I've seen but I think I can just about manage this one.",
                    "Preserving insects is always tricky. I'll have to be careful...",
                ),
            ),
            Trophy(
                o.vorkath,
                o.vorkath_stuffed,
                50_000,
                listOf("This blue dragon smells like it's been dead for a remarkably long time. Even by my standards, it smells awful."),
            ),
            Trophy(
                o.hydra,
                o.hydra_stuffed,
                50_000,
                listOf("This hydra looks like it might fall to pieces soon. I'll have to be careful to preserve it properly."),
            ),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, TaxidermistNpcs.taxidermist) { talkTo(it) } }
        onOpNpcU(TaxidermistNpcs.taxidermist) { useOn(it.npc, it.objType) }
        onLocOpLabel(locTypes, TaxidermistLocs.kq_head, "Talk-to") { talkKqHead() }
    }

    private suspend fun ProtectedAccess.talkTo(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Oh, hello. Have you got something you want preserving?")
            when (choice3("Yes please", 0, "Not right now", 1, "What?", 2)) {
                0 -> {
                    chatPlayer(neutral, "Yes please.")
                    chatNpc(neutral, "Give it to me to look at then.")
                }
                1 -> {
                    chatPlayer(neutral, "Not right now.")
                    chatNpc(neutral, "Well, you go kill things so I can stuff them, eh?")
                }
                else -> {
                    chatPlayer(neutral, "What?")
                    chatNpc(
                        neutral,
                        "If you bring me a monster head or a very big fish, I can preserve it for you so you can mount it in your house.",
                    )
                    chatNpc(
                        neutral,
                        "I hear there are all sorts of exotic creatures in the Slayer Tower -- I'd like a chance to stuff one of them!",
                    )
                }
            }
        }
    }

    private suspend fun ProtectedAccess.useOn(npc: Npc, item: ObjType) {
        val trophy = trophies.firstOrNull { it.item.id == item.id }
        if (trophy == null) {
            startDialogue(npc) {
                if (item.id == TaxidermistObjs.raw_chicken.id) {
                    chatNpc(neutral, "Killing a chicken is hardly worth boasting about!")
                } else {
                    chatNpc(neutral, "Don't be silly, I can't preserve that!")
                }
            }
            return
        }
        val affordable = invTotal(inv, TaxidermistObjs.coins) >= trophy.price
        var stuff = false
        startDialogue(npc) {
            for (line in trophy.lines) chatNpc(neutral, line)
            chatNpc(neutral, "I can preserve that for you for ${"%,d".format(trophy.price)} coins.")
            if (!affordable) {
                chatPlayer(neutral, "Maybe another time.")
                return@startDialogue
            }
            stuff = choice2("Yes please", true, "No thanks", false)
            if (stuff) {
                chatPlayer(neutral, "Yes please.")
            } else {
                chatPlayer(neutral, "No thanks.")
                chatNpc(neutral, "All right, come back if you change your mind, eh?")
            }
        }
        if (!stuff) return
        if (invTotal(inv, trophy.item) == 0 || invTotal(inv, TaxidermistObjs.coins) < trophy.price) return
        invDel(inv, TaxidermistObjs.coins, trophy.price)
        invDel(inv, trophy.item, 1)
        invAdd(inv, trophy.stuffed, 1)
        startDialogue(npc) { chatNpc(neutral, "There you go!") }
    }

    /* The mounted Kalphite Queen head (Skill Hall gilded display) */

    private suspend fun ProtectedAccess.talkKqHead() {
        val kq = npcTypes[TaxidermistNpcs.mounted_kq]
        diaries.complete(player, DiaryTask.DesertKqHead)
        startDialogue {
            chatNpcSpecific(KQ, kq, angry, "Soft-thing! How dare you approach the queen of the kalphite?")
            chatPlayer(neutral, "I killed you, remember?")
            chatNpcSpecific(KQ, kq, angry, "Yes, you killed this queen, but by now another will have risen up! One kalphite may die but the hive goes on!")
            chatNpcSpecific(
                KQ,
                kq,
                angry,
                "The kalphite race grows stronger every day, and our young feed on the blood of the soft-things that invade from above!",
            )
            chatNpcSpecific(
                KQ,
                kq,
                angry,
                "Someday we will overrun the world again and all soft creatures will die. But we will reserve the worst fate for those who have killed a queen and hung her head in their house.",
            )
            chatNpcSpecific(
                KQ,
                kq,
                angry,
                "We will lay our eggs in your brain and you will not die until it explodes and a million kalphite emerge to make a grand hive of all the world!",
            )
            if (choice2("You don't scare me!", true, "Please don't kill me!", false, title = "Select an Option")) {
                chatPlayer(neutral, "You don't scare me!")
                chatNpcSpecific(KQ, kq, angry, "Your pitiful misplaced confidence is irrelevant. You will all die!")
            } else {
                chatPlayer(neutral, "Please don't kill me!")
                chatNpcSpecific(KQ, kq, angry, "Ha ha ha! It is too late for pleading now, pathetic mammal! Your fate is sealed!")
            }
        }
    }

    private companion object {
        const val KQ = "Kalphite Queen"
    }
}

object TaxidermistNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<Taxidermist>("taxidermist_npcs.toml")
    }
}

internal object TaxidermistNpcs : NpcReferences() {
    val taxidermist = find("poh_taxidermist")
    /** The chathead npc of the mounted Kalphite Queen head. */
    val mounted_kq = find("poh_mounted_kq")
}

internal object TaxidermistLocs : LocReferences() {
    val kq_head = find("poh_trophy_kalphitequeen_gilded")
}

internal object TaxidermistObjs : ObjReferences() {
    val coins = find("coins")
    val raw_chicken = find("raw_chicken")
    val bass = find("poh_trophydrop_bass")
    val bass_stuffed = find("poh_trophydrop_bass_stuffed")
    val swordfish = find("poh_trophydrop_swordfish")
    val swordfish_stuffed = find("poh_trophydrop_swordfish_stuffed")
    val harpoonfish = find("poh_trophydrop_harpoonfish")
    val harpoonfish_stuffed = find("poh_trophydrop_harpoonfish_stuffed")
    val shark = find("poh_trophydrop_shark")
    val shark_stuffed = find("poh_trophydrop_shark_stuffed")
    val krill = find("poh_trophydrop_giant_krill")
    val krill_stuffed = find("poh_trophydrop_giant_krill_stuffed")
    val haddock = find("poh_trophydrop_haddock")
    val haddock_stuffed = find("poh_trophydrop_haddock_stuffed")
    /** Orangefin (cache: yellowfin). */
    val orangefin = find("poh_trophydrop_yellowfin")
    val orangefin_stuffed = find("poh_trophydrop_yellowfin_stuffed")
    val halibut = find("poh_trophydrop_halibut")
    val halibut_stuffed = find("poh_trophydrop_halibut_stuffed")
    /** Purplefin (cache: bluefin). */
    val purplefin = find("poh_trophydrop_bluefin")
    val purplefin_stuffed = find("poh_trophydrop_bluefin_stuffed")
    val marlin = find("poh_trophydrop_marlin")
    val marlin_stuffed = find("poh_trophydrop_marlin_stuffed")
    val crawling_hand = find("poh_trophydrop_crawlinghand")
    val crawling_hand_stuffed = find("poh_trophydrop_crawlinghand_stuffed")
    val cockatrice = find("poh_trophydrop_cockatrice")
    val cockatrice_stuffed = find("poh_trophydrop_cockatrice_stuffed")
    val basilisk = find("poh_trophydrop_basilisk")
    val basilisk_stuffed = find("poh_trophydrop_basilisk_stuffed")
    val kurask = find("poh_trophydrop_kurask")
    val kurask_stuffed = find("poh_trophydrop_kurask_stuffed")
    val abyssal = find("poh_trophydrop_abyssaldemon")
    val abyssal_stuffed = find("poh_trophydrop_abyssaldemon_stuffed")
    val kbd = find("poh_trophydrop_kbd")
    val kbd_stuffed = find("poh_trophydrop_kbd_stuffed")
    val kq = find("poh_trophydrop_kalphitequeen")
    val kq_stuffed = find("poh_trophydrop_kalphitequeen_stuffed")
    val kq_tattered = find("poh_pitydrop_kalphitequeen")
    val kq_tattered_stuffed = find("poh_pitydrop_kalphitequeen_stuffed")
    val vorkath = find("vorkath_head")
    val vorkath_stuffed = find("vorkath_head_stuffed")
    val hydra = find("poh_alchemical_hydra_head")
    val hydra_stuffed = find("poh_alchemical_hydra_head_stuffed")
}
