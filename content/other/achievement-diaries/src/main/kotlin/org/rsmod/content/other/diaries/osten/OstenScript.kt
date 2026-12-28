package org.rsmod.content.other.diaries.osten

import jakarta.inject.Inject
import org.rsmod.api.invtx.invTransaction
import org.rsmod.api.invtx.select
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.ascentofarceuus.AscentOfArceuus.Companion.ASCENT_OF_ARCEUUS
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair.Companion.DEPTHS_OF_DESPAIR
import org.rsmod.content.quests.forsakentower.ForsakenTower.Companion.THE_FORSAKEN_TOWER
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.queenofthieves.QueenOfThieves.Companion.QUEEN_OF_THIEVES
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Osten, the tailor east of the Shayzien bank (OSRS Wiki "Osten", "Graceful outfit",
 * Transcript:Osten). He recolours graceful into a Kourend house's colours for 15 marks of grace a
 * piece ("Each piece of graceful costs 15 marks of Grace to recolour"), and takes the colours off
 * for free ("I can remove that item's colours free of charge"). Each colour needs its house's quest
 * (Wiki "Graceful outfit" variant table, since Kourend Favour's removal on 10 January 2024):
 * Arceuus The Ascent of Arceuus, Port Piscarilius The Queen of Thieves, Lovakengj The Forsaken
 * Tower, Shayzien Tale of the Righteous, Hosidius The Depths of Despair; the Kourend colours ("I
 * want the colours you're wearing.") need all five (Mod Ash: "the 'Kourend' version of Graceful
 * requires all 5 of the Houses' quests"). Every one of the five is built here.
 *
 * Here and not in a Kourend area module: it needs the five quests' state (isQuestComplete), and
 * the quests module takes no new scripts (template gate). A content/areas/kourend module is on the
 * backlog, with Osten named to move there.
 *
 * One piece at a time, used on Osten, as the transcript's prompts are per piece. The recoloured
 * pieces are their own cache objs with the plain set's weight (cache), and api ObjEdits gives every
 * set, the Agility Arena one too, the worn form and the run-restore param, so the graceful effect is
 * the same worn, banked or reverted. Agility Arena pieces are only reverted (useArena).
 * Nothing changes until the last choice: then the piece is swapped in its own slot and the marks
 * taken in one transaction, which commits whole or not at all. A closed chat, a full inventory or a
 * piece moved meanwhile loses nothing.
 *
 * Every line and option is Transcript:Osten's, with the player's own line after each option, as
 * written there. Authored (not Wiki): the city menu's house labels (the transcript gives "[Name of
 * Zeah house]"), its "More..." page when more than five options are open, the refusal when no
 * colour is unlocked yet, and the line when the piece is gone at the last step.
 */
class OstenScript @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, OstenNpcs.osten) { talk(it) } }
        for (part in OstenObjs.parts) {
            onOpNpcU(OstenNpcs.osten, part.plain) { usePlain(it.npc, it.invSlot, part) }
            for ((colour, obj) in part.coloured) {
                onOpNpcU(OstenNpcs.osten, obj) { useColoured(it.npc, it.invSlot, part, colour) }
            }
            onOpNpcU(OstenNpcs.osten, part.arena) { useArena(it.npc, it.invSlot, part) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Welcome, traveller. Are you looking to represent one of the houses of Great Kourend?")
            val pick =
                choice4(
                    "Tell me more.", 1,
                    "I'd like to recolour my graceful clothing.", 2,
                    "Actually, I just wanted to buy some clothes.", 3,
                    "Not right now.", 4,
                )
            when (pick) {
                1 -> {
                    chatPlayer(neutral, "Tell me more.")
                    chatNpc(
                        neutral,
                        "As you are probably aware, Great Kourend is a vast kingdom. Many adventurers " +
                            "choose to wear special clothing which allows them to explore swiftly and with " +
                            "elegance.",
                    )
                    chatNpc(
                        neutral,
                        "As official tailor for Kourend, I can recolour this clothing, allowing adventurers " +
                            "to represent the city to which they are most loyal.",
                    )
                    chatNpc(
                        neutral,
                        "If you are interested, I would be more than happy to offer my tailoring " +
                            "services in exchange for Marks of Grace.",
                    )
                    val next = choice2("I'd like to recolour my graceful clothing.", true, "Not right now.", false)
                    if (next) passMe() else chatPlayer(neutral, "Not right now.")
                }
                2 -> passMe()
                3 -> {
                    chatPlayer(neutral, "Actually, I just wanted to buy some clothes.")
                    chatNpc(neutral, "Oh, certainly. My assistant over there, Robyn, will be happy to help you.")
                }
                else -> chatPlayer(neutral, "Not right now.")
            }
        }
    }

    private suspend fun Dialogue.passMe() {
        chatPlayer(neutral, "I'd like to recolour my graceful clothing.")
        chatNpc(
            happy,
            "Fantastic, simply pass me the items of clothing you would like recoloured, and we can get " +
                "started.",
        )
    }

    private suspend fun ProtectedAccess.usePlain(npc: Npc, slot: Int, part: OstenObjs.Part) {
        startDialogue(npc) {
            // Transcript:Osten, "graful" as written there.
            chatNpc(
                neutral,
                "Are you sure you want to recolour that piece of graful clothing? It will cost 15 marks " +
                    "of grace.",
            )
            if (!choice2("That seems reasonable.", true, "Not right now.", false)) {
                chatPlayer(neutral, "Not right now.")
                return@startDialogue
            }
            chatPlayer(neutral, "That seems reasonable.")
            recolour(slot, part, part.plain, current = null, cancel = "Actually, forget it.")
        }
    }

    private suspend fun ProtectedAccess.useColoured(npc: Npc, slot: Int, part: OstenObjs.Part, colour: Colour) {
        val piece = part.coloured.getValue(colour)
        startDialogue(npc) {
            chatNpc(
                neutral,
                "I can remove that item's colours free of charge. Alternatively I can recolour it to " +
                    "represent a city of Kourend for a fee of 15 Marks of Grace.",
            )
            val pick =
                choice3(
                    "I'd like to remove the colours.", 1,
                    "I'd like to represent a different city.", 2,
                    "Not right now.", 3,
                )
            when (pick) {
                1 -> {
                    chatPlayer(neutral, "I'd like to remove the colours.")
                    chatNpc(
                        neutral,
                        "Are you sure you want to revert that piece of clothing? You'll have to pay again " +
                            "if you want it recoloured.",
                    )
                    if (!choice2("Yes, I'm sure.", true, "Not right now.", false)) {
                        chatPlayer(neutral, "Not right now.")
                        return@startDialogue
                    }
                    chatPlayer(neutral, "Yes, I'm sure.")
                    if (!swap(slot, piece, part.plain, marks = 0)) gone()
                }
                2 -> {
                    chatPlayer(neutral, "I'd like to represent a different city.")
                    recolour(slot, part, piece, current = colour, cancel = "Not right now.")
                }
                else -> chatPlayer(neutral, "Not right now.")
            }
        }
    }

    /**
     * An Agility Arena (Brimhaven) piece: Osten only reverts it (Wiki "Graceful outfit": "if your
     * graceful set is the Agility Arena variant, you must first speak to Osten to revert each piece
     * before applying a different variant"). Free, and the vouchers aren't refunded. Going straight
     * to Transcript:Osten's revert question (his first line also offers a recolour) is Authored.
     */
    private suspend fun ProtectedAccess.useArena(npc: Npc, slot: Int, part: OstenObjs.Part) {
        startDialogue(npc) {
            chatNpc(
                neutral,
                "Are you sure you want to revert that piece of clothing? You'll have to pay again " +
                    "if you want it recoloured.",
            )
            if (!choice2("Yes, I'm sure.", true, "Not right now.", false)) {
                chatPlayer(neutral, "Not right now.")
                return@startDialogue
            }
            chatPlayer(neutral, "Yes, I'm sure.")
            if (!access.swap(slot, part.arena, part.plain, marks = 0)) gone()
        }
    }

    /** The marks check, "Which city...", the colour menu and the swap; [current] isn't offered. */
    private suspend fun Dialogue.recolour(
        slot: Int,
        part: OstenObjs.Part,
        piece: ObjType,
        current: Colour?,
        cancel: String,
    ) {
        if (access.invTotal(access.inv, OstenObjs.marks) < PRICE) {
            chatNpc(neutral, "Sorry, you don't appear to have enough Marks of Grace. I charge 15 for my services.")
            return
        }
        val open = Colour.entries.filter { it != current && it.unlocked(access) }
        if (open.isEmpty()) {
            // Authored (not Wiki): the transcript has no line for a player with no house quest done.
            chatNpc(neutral, "I'm afraid you haven't done enough for any of the houses to wear their colours.")
            return
        }
        chatNpc(neutral, "Which city would you like to represent?")
        val index = menu(open.map { it.label } + cancel)
        if (index >= open.size) {
            chatPlayer(neutral, cancel)
            return
        }
        val colour = open[index]
        chatPlayer(neutral, if (colour == Colour.Kourend) colour.label else "${colour.label}.")
        if (!access.swap(slot, piece, part.coloured.getValue(colour), marks = PRICE)) gone()
    }

    /** Authored (not Wiki): the piece or the marks left the inventory before the last choice. */
    private suspend fun Dialogue.gone() {
        chatNpc(neutral, "You seem to have put that away. Hand it to me again if you still want it done.")
    }

    /** Up to five options; more go on a second page behind "More..." (Authored). */
    private suspend fun Dialogue.menu(labels: List<String>): Int {
        if (labels.size > MENU_MAX) {
            val first = menu(labels.take(MENU_MAX - 1) + MORE)
            if (first < MENU_MAX - 1) return first
            return MENU_MAX - 1 + menu(labels.drop(MENU_MAX - 1))
        }
        return when (labels.size) {
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }
    }

    /**
     * Swaps [piece] in [slot] for [to] in the same slot and takes [marks] marks of grace, in one
     * transaction: nothing changes unless all of it can.
     */
    private fun ProtectedAccess.swap(slot: Int, piece: ObjType, to: ObjType, marks: Int): Boolean {
        if (!inv[slot].isType(piece)) return false
        val result =
            player.invTransaction(inv) {
                val bag = select(inv)
                if (marks > 0) {
                    delete {
                        this.from = bag
                        this.obj = OstenObjs.marks.id
                        this.strictCount = marks
                    }
                }
                delete {
                    this.from = bag
                    this.obj = piece.id
                    this.strictCount = 1
                    this.strictSlot = slot
                }
                insert {
                    this.into = bag
                    this.obj = to.id
                    this.strictCount = 1
                    this.strictSlot = slot
                }
            }
        return result.success
    }

    private companion object {
        const val PRICE = 15
        const val MENU_MAX = 5
        const val MORE = "More..."
    }
}

/** The six colours Osten offers, with the quests that unlock each (Wiki "Graceful outfit"). */
internal enum class Colour(val label: String, val key: String, private val quests: () -> List<QuestDef>) {
    Arceuus("Arceuus", "arceuus", { listOf(ASCENT_OF_ARCEUUS) }),
    Hosidius("Hosidius", "hosidius", { listOf(DEPTHS_OF_DESPAIR) }),
    Lovakengj("Lovakengj", "lovakengj", { listOf(THE_FORSAKEN_TOWER) }),
    Piscarilius("Port Piscarilius", "piscarilius", { listOf(QUEEN_OF_THIEVES) }),
    Shayzien("Shayzien", "shayzien", { listOf(TALE_OF_THE_RIGHTEOUS) }),
    Kourend(
        "I want the colours you're wearing.",
        "kourend",
        { listOf(ASCENT_OF_ARCEUUS, DEPTHS_OF_DESPAIR, THE_FORSAKEN_TOWER, QUEEN_OF_THIEVES, TALE_OF_THE_RIGHTEOUS) },
    );

    fun unlocked(access: ProtectedAccess): Boolean = quests().all { access.player.isQuestComplete(it) }
}

internal object OstenNpcs : NpcReferences() {
    val osten = find("osten")
}

internal object OstenObjs : ObjReferences() {
    /** [arena]: the Brimhaven Agility Arena colour (skills/agility BrimhavenArena sells it). */
    class Part(val plain: ObjType, val coloured: Map<Colour, ObjType>, val arena: ObjType)

    val marks = find("grace")

    val parts: List<Part> =
        listOf("hood", "cape", "top", "legs", "gloves", "boots").map { part ->
            Part(
                plain = find("graceful_$part"),
                coloured = Colour.entries.associateWith { find("zeah_graceful_${part}_${it.key}") },
                arena = find("graceful_${part}_skillcapecolour"),
            )
        }
}
