package org.rsmod.content.bosses.zulrah

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zul-Andra: Zulrah's entry (specs/zulrah.toml's arena, key "zulrah"; Wiki "Zulrah", "Transcript:High Priestess
 * Zul-Harcinqa", "Transcript:Priestess Zul-Gwenwynig"). Regicide "to the point of reaching Port Tyras" (Tyras' camp
 * found), then High Priestess Zul-Harcinqa accepts the player as the sacrifice in the gnome child's place, once (cache
 * varbit `snakeboss_info`; the boat and the priestess are multis on it). Then Priestess Zul-Gwenwynig takes the player to
 * the shrine: her "Yes, let's go." or the boat's "Return to Zulrah's shrine?" enter the arena (BossEntryOverrides).
 * No cost per trip (our boss rule): the unlock is one-time.
 * `snakeboss_info` here: 0 not offered, [OFFERED] offered, [VISITED] been to the shrine (values authored: the cache's 3+
 * is the item-retrieval multi, not built).
 * Not built: Zul-Gwenwynig's item retrieval (Collect), the fairy ring/stepping-stone route checks.
 */
public class ZulAndraScript : PluginScript() {
    /** Her shrine (the arena's area). */
    private val shrine: BossSpec by lazy { BossSpecLoader.load(BOSS_KEY) }

    override fun ScriptContext.startup() {
        onOpNpc1(ZulAndraNpcs.harcinqa) { startDialogue(it.npc) { harcinqa() } }
        onOpNpc1(ZulAndraNpcs.gwenwynig) { startDialogue(it.npc) { gwenwynig() } }
        BossEntryOverrides[BOSS_KEY] = { board() }
    }

    private val ProtectedAccess.info: Int
        get() = player.vars[ZulAndraVarBits.info]

    private fun ProtectedAccess.setInfo(value: Int) {
        if (info < value) VarPlayerIntMapSetter.set(player, ZulAndraVarBits.info, value)
    }

    private val ProtectedAccess.reachedTyras: Boolean
        get() = player.vars[ZulAndraVarps.regicide] >= REGICIDE_CAMP_FOUND

    private val ProtectedAccess.killedZulrah: Boolean
        get() = (player.collectionLog.kills[KC_NAME] ?: 0) > 0

    /* High Priestess Zul-Harcinqa */

    private suspend fun Dialogue.harcinqa() {
        when (access.info) {
            0 -> {
                // "Current dialogue".
                chatNpc(neutral, "Do you wish me to tell you more of Zulrah, human?")
                when (choice4(HOW_CHOSEN, 1, ABOUT, 2, WHO, 3, OFF, 4)) {
                    1 -> howChosen()
                    2 -> about()
                    3 -> who()
                    4 -> off()
                }
            }
            OFFERED ->
                chatNpc(
                    neutral,
                    "I see you have not yet offered yourself as a sacrifice to Zulrah, human. Climb into the boat, and " +
                        "the priestess will deliver you to the shrine.",
                )
            else -> {
                // "Standard dialogue".
                chatNpc(neutral, "You offered yourself to Zulrah as a sacrifice, yet here you stand before me. Did Zulrah reject you?")
                when (choice5("I kinda left the shrine.", 1, "I killed Zulrah.", 2, ADVICE, 3, ABOUT, 4, WHO, 5)) {
                    1 -> {
                        chatPlayer(neutral, "I kinda left the shrine.")
                        chatNpc(neutral, "Perhaps you should try offering yourself again, before the mighty Zulrah grows impatient.")
                    }
                    2 -> {
                        chatPlayer(neutral, "I killed Zulrah.")
                        chatNpc(
                            neutral,
                            "Very funny, human, but I find that hard to believe. Go and offer yourself as a sacrifice again, " +
                                "before the mighty Zulrah grows impatient.",
                        )
                    }
                    3 -> advice()
                    4 -> about()
                    5 -> who()
                }
            }
        }
    }

    private suspend fun Dialogue.howChosen() {
        chatPlayer(quiz, HOW_CHOSEN)
        chatNpc(
            neutral,
            "Volunteers offer themselves gladly, knowing that their sacrifice is for the good of the tribe. Also, I grant " +
                "their families extra rations of food.",
        )
        chatNpc(neutral, "The next sacrifice is a brave gnome who has just come of age. He waits by the boat now.")
        when (choice4(TAKE_ME, 1, ABOUT, 2, WHO, 3, OFF, 4)) {
            1 -> {
                chatPlayer(neutral, TAKE_ME)
                access.setInfo(OFFERED)
                chatNpc(
                    neutral,
                    "You would offer yourself as a sacrifice in his place? Your dedication to Zulrah must be truly " +
                        "profound to make such an offer...",
                )
                chatNpc(
                    neutral,
                    "... and I accept. You shall be our next sacrifice. Board the boat when you are ready, and give glory " +
                        "to Zulrah through your death.",
                )
                when (choice2(ADVICE, 1, OFF, 2)) {
                    1 -> advice()
                    2 -> off()
                }
            }
            2 -> about()
            3 -> who()
            4 -> off()
        }
    }

    private suspend fun Dialogue.advice() {
        chatPlayer(quiz, ADVICE)
        chatNpc(
            neutral,
            "I think you have misunderstood the nature of the sacrifice, human. Never mind, the mighty Zulrah will make " +
                "the matter clear to you.",
        )
    }

    private suspend fun Dialogue.about() {
        chatPlayer(quiz, ABOUT)
        for (line in ABOUT_LINES) chatNpc(neutral, line)
        when (choice3(ADVICE, 1, WHO, 2, OFF, 3)) {
            1 -> advice()
            2 -> who()
            3 -> off()
        }
    }

    private suspend fun Dialogue.who() {
        chatPlayer(quiz, WHO)
        for (line in WHO_LINES) chatNpc(neutral, line)
        when (choice3(ADVICE, 1, ABOUT, 2, OFF, 3)) {
            1 -> advice()
            2 -> about()
            3 -> off()
        }
    }

    private suspend fun Dialogue.off() {
        chatPlayer(neutral, OFF)
    }

    /* Priestess Zul-Gwenwynig and the sacrificial boat */

    private suspend fun Dialogue.gwenwynig() {
        when {
            access.info == 0 ->
                chatNpc(neutral, "Leave me, human, I have a sacrifice to prepare. If you wish for information, go and see the High Priestess.")
            access.info == OFFERED -> if (ritual { chatNpc(neutral, it) }) toShrine()
            killedZulrah() -> {
                // "Standard dialogue".
                chatNpc(neutral, LEFT)
                when (choice3("I killed Zulrah.", 1, REMIND, 2, OFF, 3)) {
                    1 -> {
                        chatPlayer(neutral, "I killed Zulrah.")
                        chatNpc(
                            neutral,
                            "Is that what you think? Board the boat again, and I am sure you will find Zulrah has overcome " +
                                "whatever pitiful attacks you used against him.",
                        )
                    }
                    2 -> {
                        chatPlayer(quiz, REMIND)
                        for (line in RITUAL) chatNpc(neutral, line)
                        chatNpc(neutral, "Now board the boat and prepare to be sacrificed.")
                    }
                    3 -> off()
                }
            }
            else -> {
                chatNpc(neutral, LEFT)
                when (choice3("I've been there, but I left.", 1, REMIND, 2, OFF, 3)) {
                    1 -> {
                        chatPlayer(neutral, "I've been there, but I left.")
                        chatNpc(neutral, "Well, board the boat and let me take you there again quickly, before Zulrah becomes impatient!")
                        if (choice2("Yes.", true, "No.", false, title = RETURN)) toShrine()
                    }
                    2 -> chatNpc(neutral, RITUAL[0])
                    3 -> off()
                }
            }
        }
    }

    private fun Dialogue.killedZulrah(): Boolean = access.killedZulrah

    /**
     * "Talking to her after offering yourself as a sacrifice": the ritual and "Are you ready to face Zulrah?"; true on
     * "Yes, let's go.". [say]: her line, beside her or from the boat.
     */
    private suspend fun Dialogue.ritual(say: suspend (String) -> Unit): Boolean {
        chatPlayer(neutral, "The High Priestess said I could offer myself as a sacrifice to Zulrah.")
        say("It is rare for a traveller to make such an offer! Very well, I shall explain the ritual to you...")
        for (line in RITUAL) say(line)
        say("Are you ready to face Zulrah?")
        if (!choice2(GO, true, "No, I've changed my mind.", false)) {
            chatPlayer(neutral, "No, I've changed my mind.")
            return false
        }
        chatPlayer(neutral, GO)
        say("I shall now transport you to Zulrah's shrine and offer your life on behalf of our tribe.")
        return true
    }

    /** The boat's Board (the arena entry op): true when handled here, false to let the arena take the player in. */
    private suspend fun ProtectedAccess.board(): Boolean {
        if (!reachedTyras) {
            // Authored (not Wiki): the Wiki only says every way here needs Regicide.
            mes("You need to have made your way to Port Tyras during Regicide to board this boat.")
            return true
        }
        when (info) {
            0 -> {
                startDialogue {
                    priestess("The sacrificial boat is not for you! Begone, and do not meddle in our sacred rites.")
                    when (choice2("But I really want to ride the boat!", 1, OFF, 2)) {
                        1 -> {
                            chatPlayer(neutral, "But I really want to ride the boat!")
                            priestess("You display complete ignorance of our sacred rites. Perhaps the High Priestess will consent to enlighten you.")
                        }
                        2 -> off()
                    }
                }
                return true
            }
            OFFERED -> {
                var go = false
                startDialogue { go = ritual { priestess(it) } }
                if (go) enterShrine()
                return true
            }
        }
        // The Wiki transcript's prompt for a return trip.
        return !choice2("Yes.", true, "No.", false, title = RETURN)
    }

    /** Her line with no priestess beside the player (the boat). */
    private suspend fun Dialogue.priestess(text: String) {
        chatNpcSpecific(PRIESTESS, ZulAndraNpcs.gwenwynig, neutral, text)
    }

    private suspend fun Dialogue.toShrine() {
        if (!access.reachedTyras) return
        access.enterShrine()
    }

    /** The arena's own entry; [VISITED] is saved only once it has taken the player in (it may refuse). */
    private suspend fun ProtectedAccess.enterShrine() {
        BossEntryOverrides.enter(BOSS_KEY, this)
        if (shrine.contains(player.coords)) setInfo(VISITED)
    }

    public companion object {
        /** specs/zulrah.toml's key: her arena. */
        public const val BOSS_KEY: String = "zulrah"
        /** The collection log's kill count key (BossToolkit kcName). */
        public const val KC_NAME: String = "zulrah"
        public const val OFFERED: Int = 1
        public const val VISITED: Int = 2
        /** Regicide's progress at Tyras' camp found (quests regicide/Regicide.kt CAMP_FOUND; a test keeps them equal). */
        public const val REGICIDE_CAMP_FOUND: Int = 10

        private const val PRIESTESS = "Priestess Zul-Gwenwynig"
        private const val HOW_CHOSEN = "How do people get chosen as a sacrifice to Zulrah?"
        private const val TAKE_ME = "I won't let you sacrifice him - take me instead!"
        private const val ABOUT = "Tell me about Zulrah."
        private const val WHO = "Who are you all?"
        private const val ADVICE = "Have you any advice for surviving against Zulrah?"
        private const val OFF = "I'm off."
        private const val GO = "Yes, let's go."
        private const val REMIND = "Remind me how this ritual works."
        private const val RETURN = "Return to Zulrah's shrine?"
        private const val LEFT = "You left the shrine. Did Zulrah reject your sacrifice?"

        private val RITUAL =
            listOf(
                "Once I have brought you to the shrine, I will leave you there as an offering to Zulrah. You cannot use " +
                    "the boat to return.",
                "You can use your magical powers to flee from Zulrah's grasp, though that would defeat the point of the " +
                    "sacrifice, and you'll have to try again.",
                "When Zulrah inevitably kills you, I may be able to retrieve your dropped possessions. If so, I will hold " +
                    "them here.",
            )

        private val ABOUT_LINES =
            listOf(
                "Zulrah is the all-powerful snake god of the southern wastes. He rises from the swamp to show his divine " +
                    "majesty and to accept our homage.",
                "Long ago, our forebears came to this place, not realising that they were trespassing in Zulrah's domain. " +
                    "He arose from the swamp in wrath, and many were slain.",
                "But Zulrah, in his mercy, allowed some of those transgressors to live, sparing them the punishment they " +
                    "deserved, and allowing them the chance to repent.",
                "Then my mother, oldest and wisest of the tribe, dared to intercede with the mighty Zulrah on behalf of " +
                    "her people, and thus a sacred contract was declared.",
                "Zulrah granted us the right to dwell in his lands, and to eat of their bounty. None shall ever drive us " +
                    "out, for Zulrah protects us.",
                "All he asks in return is a periodic sacrifice at his sacred shrine. As long as the sacrifices continue, " +
                    "Zulrah will let us live peacefully in his lands.",
                "Willing volunteers are never hard to find, for their sacrifice buys peace for the tribe, and I grant " +
                    "their families extra rations of food.",
            )

        private val WHO_LINES =
            listOf(
                "The southern wastes are a perilous place where travellers often become lost. Elves from the woodland " +
                    "villages, gnomes from the eastern caves, and many others.",
                "Some find their way here, like my forebears did. They eat of the sacred swamp eels that Zulrah sends, " +
                    "and become one with the tribe.",
                "Their original families and tribes shun them as unclean creatures once they have tasted of the sacred " +
                    "swamp eels, so they remain here to worship Zulrah.",
            )
    }
}

internal object ZulAndraNpcs : NpcReferences() {
    val harcinqa = find("snakeboss_highpriest")
    val gwenwynig = find("snakeboss_priest_1op")
}

internal object ZulAndraVarBits : VarBitReferences() {
    val info = find("snakeboss_info")
}

internal object ZulAndraVarps : VarpReferences() {
    val regicide = find("regicide_quest")
}
