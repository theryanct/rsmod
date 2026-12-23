package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.isQuestStarted
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.content.quests.observatory.ObservatoryQuest.Companion.OBSERVATORY_QUEST
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Museum kudos (Ryan 2026-11-30, for Varrock Easy task 11), on the real cache vars: varp
 * `vm` (`vm_kudos`, bits 0-10) and the timeline display flags of varp `vm_displays`.
 *
 * - Historian Minas (Transcript:Historian Minas): "I have some information which might be of use in
 *   your displays." tells him every completed quest whose display flag is still 0, in transcript
 *   order: its lines, the flag, +5 kudos (Wiki Kudos "Quests that grant rewards") and, for Shield of
 *   Arrav, Merlin's Crystal and Making History, the Varrock Museum antique lamp (1,000 XP, skill 20+;
 *   XpLampScript). Nothing untold: the transcript's "no new quests" lines. No login retro-credit:
 *   players tell him, as in OSRS. No entries yet for In Aid of the Myreque (`vm_salveknights`
 *   bit 1), Curse of the Empty Lord (`vm_staff_of_armadyl` bit 1: 10 kudos and a 10,000 XP lamp;
 *   the miniquest is built, its entry is on the backlog) and Defender of Varrock (`vm_dov`).
 * - Curator Haig Halen: his Talk-to (whichever conversation runs) at 50+ kudos completes the diary
 *   task (Wiki Curator Haig Halen: "You may speak to him after gaining 50 Kudos"). The transcript
 *   has no kudos line; his conversation stays Shield of Arrav's default / the quests' entries.
 *
 * Simplified: the two-quest displays (`vm_staff_of_armadyl` Ikov + Curse of the Empty Lord,
 * `vm_salveknights` Priest in Peril + In Aid of the Myreque) are 2-bit fields. Their encoding is in
 * cs2 1968 `vm_kudos_get_status`: the first quest's entry is value > 0, the second's value == 2;
 * telling the first sets 1 (the second quests aren't built). Temple of Ikov keeps no side after
 * completion, so Minas hears the Guardians' version. The Dagon'hai history stays with the player
 * (the Wiki doesn't say it's taken).
 * The information clerk's 51/101/151 kudos rewards: MuseumClerkScript.
 * Kudos from the cleaning area and the natural history quiz: MuseumCleaningScript /
 * NaturalHistoryQuizScript, through [MuseumKudos].
 */
class VarrockMuseumScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val diaries: AchievementDiaries,
    private val objRepo: ObjRepository,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, MuseumNpcs.minas) { minas(it) }
            onTalk(npcTypes, MuseumNpcs.curator) { haigKudos() }
        }
    }

    /* Curator Haig Halen */

    private fun ProtectedAccess.haigKudos() {
        if (player.vars[MuseumVarBits.kudos] >= HAIG_KUDOS) diaries.complete(player, DiaryTask.VarrockKudos)
    }

    /* Historian Minas */

    private suspend fun ProtectedAccess.minas(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(happy, "Hello!")
            chatNpc(happy, "Hello there, welcome to Varrock Museum! Can I help you?")
            when (choice3(MUSEUM, 1, INFORMATION, 2, OTHER_SECTIONS, 3)) {
                1 -> aboutMuseum()
                2 -> information()
                else -> otherSections()
            }
        }
    }

    private suspend fun Dialogue.aboutMuseum() {
        chatPlayer(neutral, MUSEUM)
        chatNpc(
            neutral,
            "Well, as you can see we have recently expanded a great deal to cope with the influx of " +
                "finds from the Dig Site. Also, of course, to prepare for the new dig we're opening soon.",
        )
        while (true) {
            when (choice3("Tell me about the new dig.", 1, INFORMATION, 2, OTHER_SECTIONS, 3)) {
                1 -> newDig()
                2 -> return information()
                else -> return otherSections()
            }
        }
    }

    private suspend fun Dialogue.newDig() {
        chatPlayer(neutral, "Tell me about the new dig.")
        chatNpc(
            neutral,
            "Well, we recently had a large chunk of funds donated to us, so we sent out all sorts of " +
                "explorers - I'm sure you'll meet them as you go around the world. People like Simon " +
                "down in the desert near the pyramid as well",
        )
        chatNpc(
            neutral,
            "as Aristarchus in Pollnivneach, Varmen and, of course, Anna Jones. Anyway, we think we " +
                "have discovered an island that has massive archaeological significance. We can't say " +
                "much beyond that at this point, as we haven't",
        )
        chatNpc(
            neutral,
            "researched it. If you have the qualifications and help us out around the museum, I'm " +
                "sure we could offer you a place on the dig when we're ready to go.",
        )
        chatPlayer(happy, "That would be very nice.")
    }

    private suspend fun Dialogue.otherSections() {
        chatPlayer(neutral, OTHER_SECTIONS)
        chatNpc(happy, "I'd be delighted to; which areas are you interested in?")
        while (true) {
            when (
                choice4(
                    "Natural History exhibit", 1,
                    "Dig Site exhibit", 2,
                    "Dig Site find cleaning area", 3,
                    "Timeline exhibit", 4,
                )
            ) {
                1 -> naturalHistory()
                2 -> {
                    chatPlayer(neutral, "Tell me about the Dig Site exhibit.")
                    chatNpc(
                        neutral,
                        "Ahh, those. We're slowly filling them up with the help of people who have " +
                            "their Earth Sciences exams completed at the Dig Site. If you have, feel free " +
                            "to give us a hand. We'd appreciate it.",
                    )
                }
                3 -> cleaningArea()
                else -> timeline()
            }
        }
    }

    private suspend fun Dialogue.naturalHistory() {
        chatPlayer(neutral, "Tell me about the Natural History exhibit.")
        chatNpc(
            neutral,
            "Ahh, our newest expansion. The Natural History exhibit in the basement was set up to " +
                "inform our citizens of the weird and wonderful diversity in our environment today. " +
                "Indeed, I am sure you will recognise some of",
        )
        chatNpc(
            neutral,
            "the creatures down there. Hopefully, our lectures will teach you some things you didn't " +
                "know about them!",
        )
        chatPlayer(confused, "So where does the 'history' bit come in?")
        chatNpc(
            neutral,
            "Ahh, I see. The 'history' refers to that of the species - it doesn't necessarily mean " +
                "it's died out. After all, we have human history and we're still here!",
        )
        chatPlayer(neutral, "I guess that makes sense.")
    }

    private suspend fun Dialogue.cleaningArea() {
        chatPlayer(neutral, "Tell me about the Dig Site find cleaning area.")
        chatNpc(
            neutral,
            "The cleaning area, yes. Well, we have some really good archaeologists on site right now. " +
                "They're cleaning up the finds that are shipped over from the Dig Site to the east of " +
                "here. If you have the right qualifications, you can help them clean the finds.",
        )
        chatPlayer(confused, "What qualifications?")
        chatNpc(
            neutral,
            "Level 3 Earth Science exams. You can take them over at the Exam Centre on the Dig Site.",
        )
        // Simplified: "passed" = The Dig Site complete, "working towards" = started.
        when {
            player.isQuestComplete(DIG_SITE) -> {
                chatPlayer(happy, "Oh, I already have those!")
                chatNpc(
                    happy,
                    "That's excellent. If you feel like helping us out, pop downstairs and clean up " +
                        "some finds for us.",
                )
            }
            player.isQuestStarted(DIG_SITE) -> {
                chatPlayer(happy, "Oh, I'm already working towards those!")
                chatNpc(
                    happy,
                    "That's excellent. Keep up the good work and soon you'll be cleaning finds with " +
                        "the best of them.",
                )
            }
            else -> {
                chatPlayer(neutral, "Oh, I don't have those.")
                chatNpc(
                    neutral,
                    "I'm sure you can get them easily enough. Just pop over to the Exam Centre on the " +
                        "Dig Site and speak to one of the examiners there.",
                )
            }
        }
    }

    private suspend fun Dialogue.timeline() {
        chatPlayer(neutral, "Tell me about the Timeline exhibit.")
        chatNpc(
            happy,
            "Ahh, my speciality. Being a historian, matters of the past are my passion. Collated on " +
                "this floor and the one above are just part of my life's work. I am still working on " +
                "updating and finding out more everyday, so if you find",
        )
        chatNpc(neutral, "any information on your travels that may be useful, please do let me know.")
        chatNpc(
            happy,
            "You can follow the timeline of the history of Gielinor from the creation of the world to " +
                "the present day, simply by walking around this display. A wondrous journey, I think " +
                "you'll agree!",
        )
        chatPlayer(
            happy,
            "Wow, that's a lot of information. I'm sure in my travels and quests I'll pick up a few " +
                "bits of information for you.",
        )
    }

    /* "I have some information which might be of use in your displays." */

    private suspend fun Dialogue.information() {
        chatPlayer(neutral, "I have some information that might be of use in your displays.")
        chatNpc(happy, "That's grand! We're always glad to have more facts. Now, tell me what you know...")
        var told = false
        for (display in DISPLAYS) {
            if (!player.isQuestComplete(display.quest) || isTold(display)) continue
            told = true
            display.tell.invoke(this) { credit(display) }
        }
        if (told) return
        chatPlayer(neutral, "On second thoughts, you seem to have everything I know covered here!")
        chatNpc(
            neutral,
            "No matter. I'm sure you'll find more. Look around the Museum, explore the city and maybe " +
                "do some quests, and I'm sure you'll find out something worth telling.",
        )
        chatPlayer(neutral, "Yes, I'll go do some quests or something...")
    }

    private fun Dialogue.isTold(display: Display): Boolean = player.vars[display.flag] and display.bit != 0

    /** The display-number line: the flag and the kudos (Wiki Kudos: 5 per quest). */
    private fun Dialogue.credit(display: Display) {
        if (isTold(display)) return
        VarPlayerIntMapSetter.set(player, display.flag, player.vars[display.flag] or display.bit)
        MuseumKudos.add(player, display.kudos)
    }

    /** The transcript's lamp lines after a display (Shield of Arrav, Merlin's Crystal, Making History). */
    private suspend fun Dialogue.oldLamp(lamp: ObjType) {
        chatNpc(
            happy,
            "Oh, and before I forget, we found this old lamp lying around...and since you've done such " +
                "a sterling job, we'd like you to have it.",
        )
        chatPlayer(happy, "Oh, random bits of tat, thank you very much.")
        chatNpc(happy, "You're welcome!")
        access.invAddOrDrop(objRepo, lamp) // Full inventory: dropped (Authored, not Wiki).
        objbox(lamp, "You receive an old lamp.")
    }

    /**
     * One timeline entry: [quest]'s display flag ([bit] of varbit [flag]) and its lines; [tell]
     * calls `credit` at the display-number line (What Lies Below only with the Dagon'hai history).
     */
    private class Display(
        val quest: QuestDef,
        val flag: VarBitType,
        val bit: Int = 1,
        val kudos: Int = KUDOS_PER_QUEST,
        val tell: suspend Dialogue.(credit: () -> Unit) -> Unit,
    )

    private val DISPLAYS: List<Display> by lazy {
        listOf(
            Display(DEMON_SLAYER, MuseumVarBits.silverlight) { credit ->
                chatPlayer(
                    happy,
                    "Well, I recently defeated Delrith, a demon! I did it by using a sword called " +
                        "Silverlight, which is apparently the only sword that could do it. I can give you " +
                        "a description if you want?",
                )
                credit()
                chatNpc(
                    shocked,
                    "Delrith! Incredible! I am grateful to you for letting me know. Please tell me more " +
                        "about Silverlight and I'll get a display erected. Display number 25, 5th Age, " +
                        "year 20.",
                )
            },
            Display(SHIELD_OF_ARRAV, MuseumVarBits.soa) { credit ->
                chatPlayer(neutral, "Well, I infiltrated one of the gangs here in Varrock...")
                chatNpc(shocked, "We have gangs?")
                chatPlayer(neutral, "Erm, yes...anyway, I managed to get half the shield back.")
                chatNpc(confused, "Only half?")
                chatPlayer(
                    neutral,
                    "Yes. The gangs had a bit of a tiff, you see. A friend helped me get the other half " +
                        "and I returned it here to get my reward.",
                )
                credit()
                // The shield goes into display case 24 now (Transcript:Historian Minas "I shall
                // make sure the display is updated at once! Display number 24"; Wiki Shield of
                // Arrav trivia: on display "after you speak to the curator on the second floor
                // and tell him how you recovered the shield"): `vm_soa_vis` is case 24's multiloc.
                VarPlayerIntMapSetter.set(player, MuseumVarBits.soa_vis, 1)
                chatNpc(
                    happy,
                    "Yes, yes, we were most pleased to have the shield returned - as was the King, I " +
                        "imagine. This is wonderful news, I shall make sure the display is updated at " +
                        "once! Display number 24, 5th Age, year 700-800.",
                )
                oldLamp(MuseumObjs.lamp_arrav)
            },
            Display(RUNE_MYSTERIES, MuseumVarBits.runes) { credit ->
                chatPlayer(
                    neutral,
                    "I helped the Order of Wizards rediscover how to access the Rune Essence Mine.",
                )
                chatNpc(neutral, "Ah, I heard about that. Tell me more.")
                chatPlayer(
                    neutral,
                    "Hmm. I can't tell you much, but I do know that this mine is hidden away. You can " +
                        "only get there by teleportation.",
                )
                credit()
                chatNpc(
                    happy,
                    "Sounds like magic to me! I'll get a display put up immediately. Display number 21, " +
                        "the first display of the 5th Age.",
                )
            },
            Display(OBSERVATORY_QUEST, MuseumVarBits.observatory) { credit ->
                chatPlayer(
                    neutral,
                    "I helped to rebuild the Observatory near Ardougne. I had to fight to do it, and " +
                        "learn how to use the telescope too. I can draw you a diagram of the Observatory " +
                        "if it would help.",
                )
                credit()
                chatNpc(
                    happy,
                    "That would help immensely. Restored it, eh? And it works, you say? Excellent, " +
                        "perhaps we can get to some real stargazing now! Display number 17, 5th Age, " +
                        "year 70.",
                )
            },
            Display(MERLINS_CRYSTAL, MuseumVarBits.excalibur) { credit ->
                chatPlayer(neutral, "I helped to free the wizard, Merlin, by using Excalibur...")
                chatNpc(confused, "Is that some kind of spell?")
                chatPlayer(neutral, "No, it's a sword. King Arthur's sword.")
                chatNpc(confused, "What kingdom does he rule then?")
                chatPlayer(neutral, "Britain...")
                chatNpc(confused, "Where on Gielinor is that?")
                chatPlayer(
                    neutral,
                    "It's not! That's what I've been trying to tell you. I found that King Arthur and " +
                        "his knights are really biding their time here in Gielinor until they are called " +
                        "back to their own world, when they are needed!",
                )
                credit()
                chatNpc(
                    shocked,
                    "That's amazing! So he's really from another world! Well, this is interesting, I'll " +
                        "make sure a display is put up immediately. Well done, ${player.displayName}! " +
                        "Display number 9, 5th Age, year 132.",
                )
                oldLamp(MuseumObjs.lamp_merlin)
            },
            Display(GRAND_TREE, MuseumVarBits.glider) { credit ->
                chatPlayer(happy, "I helped to save the gnomes' Grand Tree!")
                chatNpc(confused, "Oh? You mean those little green fellows with their gliders?")
                chatPlayer(
                    neutral,
                    "Yes. I uncovered this nasty character called Glough and ended up being ambushed by " +
                        "a black demon...",
                )
                chatNpc(shocked, "A black demon! How did you survive!?")
                chatPlayer(
                    happy,
                    "Oh, I was fine. After the demon it was downhill all the way, and King Narnode " +
                        "allowed me to use the mine under the Tree, and free passage on gnome gliders.",
                )
                credit()
                chatNpc(
                    shocked,
                    "You mean that those flimsy things can fly with more than a gnome in? That is " +
                        "unexpected. I shall update the display immediately. Display number 10, upstairs " +
                        "in the middle of the room!",
                )
            },
            Display(PRIEST_IN_PERIL, MuseumVarBits.salveknights) { credit ->
                chatPlayer(
                    neutral,
                    "Some disturbing and heroic news from Morytania, concerning the River Salve and the " +
                        "Temple Knights.",
                )
                chatNpc(neutral, "Ahh, the Temple Knights...little is known of them.")
                chatPlayer(
                    neutral,
                    "Yes, it seems that these seven knights drove back the nasty things coming out of " +
                        "Morytania, and Saradomin blessed the Salve to stop them getting back.",
                )
                credit()
                chatNpc(
                    worried,
                    "Quite worrying that it's just a bit of water keeping them there, but Saradomin will " +
                        "protect us I've no doubt. Thank you for the information, I'll get a display put " +
                        "up. Display number 23, 4th Age, year 1100-1200.",
                )
            },
            Display(TOTC, MuseumVarBits.robert) { credit ->
                chatPlayer(neutral, "You know Bob the Cat?")
                chatNpc(neutral, "The little black cat that used to wander around sometimes? Sure, I remember him.")
                chatPlayer(
                    happy,
                    "I found out a lot about his background...turns out he was once human and helped to " +
                        "defeat a dragonkin once!",
                )
                chatNpc(confused, "Dragonkin?")
                chatNpc(happy, "Tell me more!")
                chatPlayer(
                    neutral,
                    "Well, you see, it started when Bob went missing...and involved a big sphinx in " +
                        "Sophanem, the City of the Dead, and me taking care of Unferth...",
                )
                chatNpc(confused, "This is starting to sound familiar...")
                chatPlayer(neutral, "It must...you know Reldo, the Varrock librarian - he knows all about Robert the Strong.")
                credit()
                chatNpc(
                    shocked,
                    "You mean that was Bob? Wow... I will get a display erected immediately about the " +
                        "history of this brave warrior. Display number 20, 4th Age, year 1-100.",
                )
            },
            Display(MAKING_HISTORY, MuseumVarBits.lathas) { credit ->
                chatPlayer(neutral, "I found out more about King Lathas's ancestors.")
                chatNpc(neutral, "Oh? I'd be interested to hear this, we have a painting of him upstairs.")
                chatPlayer(
                    neutral,
                    "Indeed, it turns out that there was a big battle in the year 98 of the 5th Age. One " +
                        "of his ancestors became king because he survived it...",
                )
                chatNpc(confused, "Ahh, is this relating to that small museum near Ardougne?")
                chatPlayer(happy, "Yes!")
                credit()
                chatNpc(
                    happy,
                    "Ahh yes, we've been meaning to make a display on that for some time. They sent us " +
                        "some information, too; I'm glad you reminded me, I'll get that done now. Display " +
                        "number 46, 5th Age, year 98.",
                )
                oldLamp(MuseumObjs.lamp_history)
            },
            Display(TEMPLE_OF_IKOV, MuseumVarBits.staff_of_armadyl) { credit ->
                // The Guardians' side (the side isn't kept after completion).
                chatPlayer(
                    neutral,
                    "Well, I was asked to retrieve the Staff of Armadyl, from the Temple of Ikov, by " +
                        "Lucien, but instead, I helped the guardians of the staff and banished Lucien from " +
                        "this plane of existence, so that he could never again return.",
                )
                chatPlayer(neutral, "I saw the staff and can describe it to you if you want?")
                chatNpc(happy, "Yes! Please do!")
                mesbox("You describe the staff in detail while the historian takes notes.")
                credit()
                chatNpc(
                    happy,
                    "That's excellent, I'll get a display put up straight away! Display number 28, end " +
                        "of the 2nd Age.",
                )
            },
            Display(HAZEEL_CULT, MuseumVarBits.ardy) { credit ->
                chatPlayer(happy, "I discovered the truth behind the Carnillean family fortune!")
                chatNpc(confused, "Oh? Is that the family over near Ardougne?")
                chatPlayer(neutral, "Yes. I got a bit involved in family business...")
                chatNpc(confused, "And?")
                chatPlayer(
                    neutral,
                    "I found a secret cult in Ardougne and found that the Carnillean family started " +
                        "building the city of Ardougne from a house they'd captured from a Zamorkian lord.",
                )
                mesbox(
                    "The historian pulls out his writing implements and listens while you explain the " +
                        "whole story....",
                )
                credit()
                chatNpc(
                    happy,
                    "How exciting, I'll get a display put up immediately. Display number 7, 5th Age, year 7.",
                )
            },
            Display(WHAT_LIES_BELOW, MuseumVarBits.surok) { credit ->
                chatPlayer(shocked, "I discovered a tunnel and a cult of chaos mages here in Varrock!")
                chatNpc(shocked, "Oh! Whatever can we do!")
                chatPlayer(neutral, "Calm down, I have arrested the ringleader.")
                chatNpc(happy, "Oh, thank Saradomin for that. So, tell me the story!")
                chatPlayer(
                    neutral,
                    "Well, I met Rat and he asked me to fill his folder, and I got mixed up with Surok....",
                )
                chatNpc(confused, "A rat asked you to fill a folder?")
                chatPlayer(
                    neutral,
                    "No, no, no - Rat Burgiss. But anyway, it turns out that this cult has been trying to " +
                        "get to the King, but I stopped them.",
                )
                if (access.invTotal(access.inv, MuseumObjs.dagonhai_history) == 0) {
                    mesbox("The historian looks a little overwhelmed, but also skeptical.")
                    chatNpc(confused, "I don't suppose you have any evidence of this cult?")
                    chatPlayer(neutral, "Not with me, but there is a book I can get you from the library.")
                    chatNpc(neutral, "That sounds good - bring me that and we'll create a display.")
                } else {
                    mesbox("The historian is scribbling furiously on his pad, and finally turns to you.")
                    chatPlayer(
                        neutral,
                        "Actually, to save you some writing, I have this book here that has lots of " +
                            "information. You can have it if you want...",
                    )
                    credit()
                    chatNpc(
                        happy,
                        "Why, thank you... Yes, this is a bit of a revelation! I'll get a display put up " +
                            "immediately. Display number 3, 5th Age, year 70.",
                    )
                }
            },
        )
    }

    private companion object {
        const val MUSEUM = "Tell me about the Museum."
        const val INFORMATION = "I have some information which might be of use in your displays."
        const val OTHER_SECTIONS = "Tell me about other sections of the Museum."

        /** Wiki Kudos ("Quests that grant rewards"): 5 per quest (10 for Curse of the Empty Lord). */
        const val KUDOS_PER_QUEST = 5
        /** Varrock Easy task 11: "Speak to Haig Halen after obtaining at least 50 Kudos." */
        const val HAIG_KUDOS = 50
    }
}

/**
 * The one kudos store (`vm_kudos`, varp `vm` bits 0-10): Historian Minas's timeline displays, the
 * cleaning area's display cases (MuseumCleaningScript) and the natural history quiz
 * (NaturalHistoryQuizScript) all credit through here.
 */
internal object MuseumKudos {
    /** `vm_kudos` is 11 bits. */
    const val KUDOS_MAX = 2047

    fun get(player: Player): Int = player.vars[MuseumVarBits.kudos]

    fun add(player: Player, amount: Int) {
        val kudos = (player.vars[MuseumVarBits.kudos] + amount).coerceAtMost(KUDOS_MAX)
        VarPlayerIntMapSetter.set(player, MuseumVarBits.kudos, kudos)
    }
}

internal object MuseumNpcs : NpcReferences() {
    /** Historian Minas (world-spawns 1_51_53_1_62 = Wiki 3265,3454, plane 1). */
    val minas = find("vm_timeline_historian")
    /** Curator Haig Halen (quests npcs.toml 0_50_53_56_56). */
    val curator = find("curator")
}

internal object MuseumObjs : ObjReferences() {
    /** Antique lamp (Varrock Museum): Wiki ids 11186 / 11185 / 11187. */
    val lamp_arrav = find("vm_reward_arrav")
    val lamp_merlin = find("vm_reward_merlin")
    val lamp_history = find("vm_reward_history")
    /** Dagon'hai history (Wiki id 11001). */
    val dagonhai_history = find("surok_tome")
}

internal object MuseumVarBits : VarBitReferences() {
    val kudos = find("vm_kudos")
    val silverlight = find("vm_silverlight")
    val soa = find("vm_soa")
    /** Display case 24's multiloc: 0 the empty case, 1 the shield. */
    val soa_vis = find("vm_soa_vis")
    val runes = find("vm_runes")
    val observatory = find("vm_observatory")
    val excalibur = find("vm_excalibur")
    val robert = find("vm_robert")
    val glider = find("vm_glider")
    val salveknights = find("vm_salveknights")
    val lathas = find("vm_lathas")
    val staff_of_armadyl = find("vm_staff_of_armadyl")
    val ardy = find("vm_ardy")
    val surok = find("vm_surok")
}
