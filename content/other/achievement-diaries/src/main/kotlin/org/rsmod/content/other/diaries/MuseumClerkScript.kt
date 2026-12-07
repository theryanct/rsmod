package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Varrock Museum information clerk and booth (Ryan b142: "is kudos all set up?").
 *
 * - Information clerk (Transcript:Information clerk): the kudos rewards first, when one is due (Wiki
 *   Information clerk / Kudos: 51+ 1,000 Mining; 101+ 2,500 Crafting and Mining; 151+ 4,000
 *   Crafting, Hunter, Prayer, Slayer and Smithing), each claimed once on the cache's
 *   `vm_reward_50/100/150`; then the menu: a museum map, the Dig Site / Timeline / Natural History
 *   exhibits (their progress lines) and Kudos ("Would I qualify": 100 kudos and The Dig Site, the
 *   Bone Voyage requirement).
 * - Information booth: Check Kudos opens the cache's kudos list (`vm_kudos_info`, filled by its own
 *   clientscripts from the vm varps); Look at opens the museum map (`vm_museum_map`).
 *
 * Simplified: a reward tier skipped (e.g. 101+ before claiming 51+) is paid with the higher one, as
 * the transcript's "has not claimed any of the previous rewards" line does for 151+; the 101-150
 * box keeps the transcript's "Mining and Crafting" either way. The XP is fixed like a lamp's (rate
 * 1). "Completed the timeline exhibit" is every timeline flag set; the quests not built here keep
 * it out of reach, as their kudos are. "Maximum Kudos" is the Wiki's 243. Crack the Clue III's
 * line isn't built (no clue). Booth Look at: Authored (the Wiki lists the map among the booth's
 * uses; no transcript).
 */
class MuseumClerkScript
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) : PluginScript() {
    private class Tier(val kudos: Int, val claimed: VarBitType, val xp: List<Pair<StatType, Double>>)

    private lateinit var tiers: List<Tier>

    override fun ScriptContext.startup() {
        tiers =
            listOf(
                Tier(51, ClerkVarBits.reward_50, listOf(stats.mining to 1_000.0)),
                Tier(101, ClerkVarBits.reward_100, listOf(stats.crafting to 2_500.0, stats.mining to 2_500.0)),
                Tier(
                    151,
                    ClerkVarBits.reward_150,
                    listOf(stats.crafting, stats.hunter, stats.prayer, stats.slayer, stats.smithing).map { it to 4_000.0 },
                ),
            )
        with(QuestTalk) { default(npcTypes, ClerkNpcs.clerk) { clerk(it) } }
        onOpLoc1(ClerkLocs.booth) { ifOpenMainModal(ClerkInterfaces.museum_map) }
        onOpLoc2(ClerkLocs.booth) { ifOpenMainModal(ClerkInterfaces.kudos_info) }
    }

    private fun ProtectedAccess.due(): List<Tier> {
        val kudos = MuseumKudos.get(player)
        return tiers.filter { kudos >= it.kudos && player.vars[it.claimed] == 0 }
    }

    private suspend fun ProtectedAccess.clerk(npc: Npc) {
        startDialogue(npc) {
            val due = access.due()
            if (due.isNotEmpty()) {
                chatNpc(
                    happy,
                    "Ohh, hello there, I see from our records that you've helped us out a bit, and I'd love " +
                        "to give you a bit of a reward for that.",
                )
                chatNpc(
                    happy,
                    "My father knew a lot about Prayer, Mining, Crafting, Smithing, Slayer and Hunter, and I " +
                        "learnt some of his tricks... would you like me to share a little of my knowledge?",
                )
                val yes = choice2("Yes, teach me something in those skills.", true, "No", false)
                if (!yes) {
                    chatPlayer(neutral, "No.")
                    chatPlayer(neutral, "I'll come back later.")
                    chatNpc(happy, "Okay!")
                    return@startDialogue
                }
                chatPlayer(happy, "Yes, teach me something in those skills.")
                reward(due)
                chatPlayer(happy, "Wow, thanks.")
                chatNpc(happy, "You're most welcome. Now, is there anything else I can help you with?")
            } else {
                chatNpc(happy, "Welcome to Varrock Museum. How can I help you today?")
            }
            menu()
        }
    }

    private suspend fun Dialogue.reward(due: List<Tier>) {
        for (tier in due) {
            VarPlayerIntMapSetter.set(player, tier.claimed, 1)
            for ((stat, xp) in tier.xp) access.statAdvance(stat, xp, rate = 1.0, globalRate = 1.0)
        }
        val top = due.maxOf { it.kudos }
        val box =
            when {
                top < 101 -> "You feel more knowledgeable in the Mining skill."
                top < 151 -> "You feel more knowledgeable in the skills Mining and Crafting"
                due.size == 1 ->
                    "You feel more knowledgeable in the skills Crafting, Smithing, Slayer, Prayer and Hunter."
                else ->
                    "You feel more knowledgeable in the skills Mining, Crafting, Smithing, Slayer, Prayer and Hunter."
            }
        mesbox(box)
    }

    private enum class Topic {
        Map,
        DigSite,
        Timeline,
        NaturalHistory,
        Kudos,
    }

    private suspend fun Dialogue.menu() {
        while (true) {
            val topic =
                choice5(
                    "Take a map of the Museum",
                    Topic.Map,
                    "Find out about the Dig Site exhibit.",
                    Topic.DigSite,
                    "Find out about the Timeline exhibit.",
                    Topic.Timeline,
                    "Find out about the Natural History exhibit.",
                    Topic.NaturalHistory,
                    "Find out about Kudos.",
                    Topic.Kudos,
                )
            val again =
                when (topic) {
                    Topic.Map -> {
                        mesbox("You reach and take a map of the Museum.")
                        access.invAddOrDrop(objRepo, ClerkObjs.museum_map) // Full inventory: dropped (Authored).
                        false
                    }
                    Topic.DigSite -> digSite()
                    Topic.Timeline -> timeline()
                    Topic.NaturalHistory -> naturalHistory()
                    Topic.Kudos -> kudos()
                }
            if (!again) return
        }
    }

    /** "Ask about something else." (true: back to the menu) or "Bye". */
    private suspend fun Dialogue.moreOrBye(): Boolean {
        if (choice2("Ask about something else.", true, "Bye", false)) return true
        chatPlayer(neutral, "Bye.")
        chatNpc(happy, "Have a good day!")
        return false
    }

    private suspend fun Dialogue.digSite(): Boolean {
        chatPlayer(neutral, "Could you tell me about the Dig Site exhibit please?")
        chatNpc(
            happy,
            "Of course. The Dig Site exhibit has several display cases of finds discovered on the Dig Site " +
                "to the east of Varrock.",
        )
        val cases = CLEANING_CASES.count { player.vars[it] != 0 }
        when {
            !player.isQuestComplete(DIG_SITE) ->
                chatNpc(
                    neutral,
                    "Unfortunately, you haven't passed your Earth Science exams, so you aren't qualified to " +
                        "help us on the dig. If you're interested, visit the Education Centre on the Dig Site " +
                        "to the east and talk to the examiners there.",
                )
            cases == 0 -> {
                chatNpc(
                    happy,
                    "As you've passed your Earth Science exams at the Dig Site, you can go through into the " +
                        "cleaning area and clean off some finds. This will help our Dig Site display floor to " +
                        "give a more accurate view of life back in the",
                )
                chatNpc(
                    happy,
                    "3rd and 4th Ages, as well as earning you Kudos. If you'd like to know more about " +
                        "cleaning finds, just ask the archaeologists.",
                )
            }
            cases < CLEANING_CASES.size -> {
                chatNpc(
                    happy,
                    "I see you've already helped out in the Dig Site exhibit. Our picture of life back in the " +
                        "3rd and 4th Ages in that old city is really becoming clearer. There are still a few " +
                        "displays that need updating, though. If you'd like to",
                )
                chatNpc(happy, "know more about cleaning finds, just ask the archaeologists.")
            }
            else -> {
                chatNpc(
                    happy,
                    "You have really helped out a lot. I see all the nice clean finds with their information " +
                        "are in the once empty cases. I'm sure we'll get some more cases in soon for you to " +
                        "fill. For now, perhaps you should investigate the",
                )
                chatNpc(happy, "rest of the Museum.")
            }
        }
        return moreOrBye()
    }

    private suspend fun Dialogue.timeline(): Boolean {
        chatPlayer(neutral, "Could you tell me about the Timeline exhibit please?")
        chatNpc(
            happy,
            "Why, yes. The Timeline exhibit has lots of display cases showing things from the beginning of " +
                "time right up to the present day.",
        )
        val flags = TIMELINE_FLAGS.count { player.vars[it] != 0 }
        when {
            flags == 0 -> {
                chatNpc(
                    happy,
                    "You could help out in the Timeline exhibit upstairs. By providing information you may " +
                        "have gathered on your travels around the world, you can help to make our displays " +
                        "more comprehensive and earn yourself Kudos",
                )
                chatNpc(happy, "too.")
            }
            flags < TIMELINE_FLAGS.size -> {
                chatNpc(
                    happy,
                    "I know you've helped out a bit in the Timeline exhibit upstairs, but I'm sure you can " +
                        "help more. When you're out on your travels being a brave adventurer, remember that " +
                        "you can come back to the Museum",
                )
                chatNpc(
                    happy,
                    "after some quests to let us know important historical facts. This will help us to " +
                        "update the displays and make the Museum a more informative place! You'll earn " +
                        "yourself Kudos too.",
                )
            }
            else -> {
                chatNpc(
                    happy,
                    "I see you have filled up the display cases we have, and given us large amounts of " +
                        "information for the Timeline exhibit. At the moment, you have left us nothing to do " +
                        "ourselves, but I'm sure we'll be getting some new cases",
                )
                chatNpc(
                    happy,
                    "in soon for you to help us out with! For now, perhaps you should investigate the rest " +
                        "of the Museum.",
                )
            }
        }
        chatPlayer(confused, "Okay, thanks. One more question: why are the display numbers all out of sequence?")
        chatNpc(
            happy,
            "Ahh, that's due to the numbering being done as we were constructing the cases and putting the " +
                "displays in them, then shuffling them into the right places. We thought rather than " +
                "renumbering them all - such a",
        )
        chatNpc(
            happy,
            "boring job, writing labels - we'd leave it. They all have unique numbers and future displays " +
                "would mess up the consecutive numbering anyway.",
        )
        chatPlayer(neutral, "Ahhh, I see.")
        return moreOrBye()
    }

    private suspend fun Dialogue.naturalHistory(): Boolean {
        chatPlayer(neutral, "Could you tell me about the Natural History exhibit please?")
        chatNpc(
            happy,
            "Why, yes. The Natural History exhibit has displays of various creatures you can find around " +
                "Gielinor.",
        )
        while (true) {
            val done = NATURAL_HISTORY_DISPLAYS.count { player.vars[it] >= DISPLAY_DONE }
            when {
                done == 0 ->
                    chatNpc(
                        happy,
                        "Downstairs, in the Natural History exhibit, you can answer quizzes about animals to " +
                            "show us your knowledge and earn Kudos at the same time. Talk to Orlando, I'm sure " +
                            "he'd appreciate your knowledge.",
                    )
                done < NATURAL_HISTORY_DISPLAYS.size ->
                    chatNpc(
                        happy,
                        "I see you have already demonstrated some of your knowledge of the natural world in " +
                            "the Natural History exhibit, so why not pop down and do some more quizzes with " +
                            "Orlando! You can earn Kudos at the same time.",
                    )
                else ->
                    chatNpc(
                        happy,
                        "You really know your stuff when it comes to animals, don't you! Orlando tells me you " +
                            "have exceeded his teachings. For now, perhaps you should investigate the rest of " +
                            "the Museum.",
                    )
            }
            val pick =
                choice3(
                    "But what's Natural History got to do with existing animals?",
                    0,
                    "Ask about something else.",
                    1,
                    "Bye",
                    2,
                )
            when (pick) {
                0 -> {
                    chatPlayer(confused, "But what's natural history got to do with existing animals?")
                    chatNpc(
                        happy,
                        "The study of natural history is simply the study of the history of the species. The " +
                            "species doesn't necessarily need to be an extinct one.",
                    )
                }
                1 -> return true
                else -> {
                    chatPlayer(neutral, "Bye.")
                    chatNpc(happy, "Have a good day!")
                    return false
                }
            }
        }
    }

    private suspend fun Dialogue.kudos(): Boolean {
        chatPlayer(confused, "What is Kudos?")
        chatNpc(
            happy,
            "Kudos is a measure of how much you've assisted the Museum. The more information you give us, Dig " +
                "Site finds that you clean and quizzes you solve, the higher your Kudos.",
        )
        chatPlayer(confused, "But what's it for?")
        chatNpc(
            happy,
            "Well, recently we found a rather interesting island to the north of Morytania. We believe that it " +
                "may be of archaeological significance. I suspect we'll be looking for qualified " +
                "archaeologists once we have constructed our",
        )
        chatNpc(
            happy,
            "canal and barge. So, we're using Kudos as a measure of who is willing and able to help us here at " +
                "the Museum, so they can then be invited on our dig on the new island.",
        )
        chatPlayer(confused, "Would I qualify, then?")
        val kudos = MuseumKudos.get(player)
        return when {
            kudos >= MAX_KUDOS -> {
                chatNpc(
                    happy,
                    "Most definitely! You've helped us so much around the Museum that there's nothing left for " +
                        "us to do until we get new display cases. When the canal is ready, we'll let you know.",
                )
                chatPlayer(happy, "Thank you, I'll look forward to it!")
                false
            }
            kudos >= QUALIFY_KUDOS && player.isQuestComplete(DIG_SITE) -> {
                chatNpc(
                    happy,
                    "Why yes! You've helped us so much around the Museum and you have the necessary " +
                        "qualifications from the Earth Sciences exams you took. When the canal is ready, we'll " +
                        "let you know.",
                )
                chatPlayer(happy, "Thank you, I'll look forward to it!")
                false
            }
            else -> {
                chatNpc(
                    neutral,
                    "Unfortunately, you haven't earned enough Kudos yet, so you aren't qualified to help us on " +
                        "the dig. If you're interested in helping us out and getting that Kudos, simply help out " +
                        "around the Museum.",
                )
                chatPlayer(neutral, "Okay, thanks.")
                moreOrBye()
            }
        }
    }

    private companion object {
        /** Bone Voyage's requirement (Wiki Kudos: 100). */
        const val QUALIFY_KUDOS = 100
        /** Wiki Kudos: "Members can earn a total of 243 kudos". */
        const val MAX_KUDOS = 243
        /** `vm_nathis_*_display` 3 = done (NaturalHistoryQuizScript). */
        const val DISPLAY_DONE = 3

        val CLEANING_CASES =
            listOf(
                CleaningVarBits.symbol_anc,
                CleaningVarBits.symbol_old,
                CleaningVarBits.coin_senn,
                CleaningVarBits.coin_sara,
                CleaningVarBits.pottery,
            )
        val TIMELINE_FLAGS =
            listOf(
                MuseumVarBits.silverlight,
                MuseumVarBits.soa,
                MuseumVarBits.runes,
                MuseumVarBits.observatory,
                MuseumVarBits.excalibur,
                MuseumVarBits.glider,
                MuseumVarBits.salveknights,
                MuseumVarBits.lathas,
                MuseumVarBits.staff_of_armadyl,
                MuseumVarBits.ardy,
                MuseumVarBits.surok,
            )
        val NATURAL_HISTORY_DISPLAYS =
            listOf(
                QuizVarBits.dragon,
                QuizVarBits.penguin,
                QuizVarBits.snail,
                QuizVarBits.lizard,
                QuizVarBits.monkey,
                QuizVarBits.snake,
                QuizVarBits.mole,
                QuizVarBits.camel,
                QuizVarBits.tortoise,
                QuizVarBits.wyvern,
                QuizVarBits.seaslug,
                QuizVarBits.terrorbird,
                QuizVarBits.kalphite,
                QuizVarBits.leech,
            )
    }
}

internal object ClerkNpcs : NpcReferences() {
    /** Information clerk (Wiki id 1909; world-spawns npcs_infobox.toml). */
    val clerk = find("vm_info_booth_lady")
}

internal object ClerkLocs : LocReferences() {
    /** Information booth (Wiki id 24452): Look at, Check Kudos. */
    val booth = find("vm_information_booth")
}

internal object ClerkInterfaces : InterfaceReferences() {
    val museum_map = find("vm_museum_map")
    val kudos_info = find("vm_kudos_info")
}

internal object ClerkObjs : ObjReferences() {
    /** Museum map (Wiki id 11184). */
    val museum_map = find("vm_museum_map")
}

internal object ClerkVarBits : VarBitReferences() {
    val reward_50 = find("vm_reward_50")
    val reward_100 = find("vm_reward_100")
    val reward_150 = find("vm_reward_150")
}
