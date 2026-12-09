package org.rsmod.content.quests.dreammentor

// HOOK-owned (one op handler per id; the spec binds none of these):
//   dream_cave_wall_entrance  Crawl-through (both ends of the passage to Cyrisus' cave)
//   dream_cyrisus_unconscious, dream_cyrisus_barely_conscious, dream_cyrisus_sitting, dream_cyrisus
//     Inspect (his status screen) and item-on-npc (feeding)

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dream Mentor's scenes. The anchor wires them in:
 * ```
 * with(dream) { bindScenes(DREAM_MENTOR) }
 * with(spec) { bind(DREAM_MENTOR, SPEC, DreamMentor::class.java, dream.hooks()) }
 * ```
 *
 * Stage 1, Cyrisus in the Lunar Isle mine (Wiki walkthrough, Quest Helper stages 0..16): feed him
 * (health), talk him round (spirit), then send the player to 'Bird's-Eye' Jack for his armour.
 * His three meters are 7-bit percents on varp dream_main: dream_health, dream_spirit and
 * dream_armament; his status screen (Inspect) is the cache's interface dream_cyrisus, which reads
 * them. His form follows the stage: a personal spawn ([TempSpawns]) made when the player crawls into
 * the cave (or logs in there) and swapped at each stage change. The spec runs his Talk-to openers.
 */
@Singleton
class DreamMentorHooks @Inject constructor(private val spawns: TempSpawns) {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DreamMentorHooks::class.java, DIALOGUE) }

    private lateinit var quest: QuestDef

    /** The last two foods each player fed him. Transient: Wiki "logging out after each piece" resets it. */
    // transient: the Wiki says a relog clears it ("logging out after using each piece").
    private val recentFood = WeakHashMap<Player, ArrayDeque<Int>>()

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(INSPECT) { inspect() }
            action(SPIRIT) { npc -> if (npc != null) spirit(npc) }
        }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@DreamMentorHooks.quest = quest
        onOpLoc1(DreamLocs.cave_wall_entrance) { crawl(it.loc.coords) }
        onPlayerLogin { if (inCave(player.coords)) showCyrisus(player) }
        for (form in listOf(DreamNpcs.unconscious, DreamNpcs.barely_conscious, DreamNpcs.sitting, DreamNpcs.cyrisus)) {
            onOpNpc3(form) { inspect() }
            onOpNpcU(form) { feed(it.npc, it.objType, it.invSlot) }
        }
    }

    // ------------------------------------------------------------------ the cave

    /**
     * The crawl between the mine and Cyrisus' cave: two wall entrances (cache map, 2335,10346 on
     * the mine side and 2341,10355 in the cave). Quest Helper: "Enter the cave entrance on the
     * north wall." The Wiki's cave is an instance; it is the static cave here (no instances).
     */
    private fun ProtectedAccess.crawl(entrance: CoordGrid) {
        val toCave = entrance.chebyshevDistance(MINE_ENTRANCE) <= 1
        telejump(if (toCave) CAVE_SIDE else MINE_SIDE)
        if (toCave) showCyrisus(player) else spawns.despawn(player, CYRISUS_KEY)
    }

    // Authored bounds (the Wiki gives none): the small cave east of the passage.
    private fun inCave(c: CoordGrid): Boolean = c.level == 2 && c.x in 2338..2354 && c.z in 10356..10368

    /** His form for the player's stage (Quest Helper: unconscious 0-4, barely conscious 10, sitting 12-14, standing 16-18). */
    private fun form(state: Int): NpcType? =
        when {
            state < AWAKE -> DreamNpcs.unconscious
            state < SITTING -> DreamNpcs.barely_conscious
            state < ARMAMENT -> DreamNpcs.sitting
            state < LEFT_CAVE -> DreamNpcs.cyrisus
            else -> null
        }

    private fun showCyrisus(player: Player) {
        val want = form(player.questState(quest))
        val live = spawns.active(player, CYRISUS_KEY)
        if (live != null && want != null && live.type.isType(want)) return
        spawns.despawn(player, CYRISUS_KEY)
        if (want != null) spawns.spawn(player, CYRISUS_KEY, want, CYRISUS_AT, SPAWN_LIFETIME)
    }

    private fun ProtectedAccess.stage(state: Int) {
        player.setQuestState(quest, state)
        showCyrisus(player)
    }

    // ------------------------------------------------------------------ his status screen

    /** Wiki: "The following screen will show you the man's stats." (Inspect; also on starting.) */
    private fun ProtectedAccess.inspect() {
        if (player.questState(quest) < STARTED) return
        ifOpenMainModal(DreamInterfaces.cyrisus)
    }

    // ------------------------------------------------------------------ health: feeding

    /**
     * Any edible food (Wiki: "beverages other than wine and Guthix Rest will not work"), a type he
     * hasn't had in the last two pieces ("If you feed him a type you used recently, he will reject
     * it"). 20 pieces fill his health (Wiki), 5% each.
     */
    private suspend fun ProtectedAccess.feed(npc: Npc, obj: ObjType, slot: Int) {
        val state = player.questState(quest)
        if (state < STARTED || state > ARMAMENT) return mes("Nothing interesting happens.")
        val named = state >= NAMED
        if (!edible(obj)) return runQuestSection(npc, dialogue, "Using inedible items on him")
        if (player.vars[DreamVarbits.health] >= FULL) {
            return runQuestSection(npc, dialogue, "Using food on him after reaching food threshold")
        }
        val recent = recentFood.getOrPut(player) { ArrayDeque() }
        if (obj.id in recent) {
            val section =
                if (named) "Feeding him something he recently ate after learning his name"
                else "Feeding him something he recently ate"
            return runQuestSection(npc, dialogue, section)
        }
        invDel(inv, obj, count = 1, slot = slot)
        recent.addLast(obj.id)
        while (recent.size > 2) recent.removeFirst()
        set(DreamVarbits.health, (player.vars[DreamVarbits.health] + HEALTH_PER_FOOD).coerceAtMost(FULL))
        if (state == STARTED) stage(FEEDING)
        val section = if (named) "Using edible items on him after learning his name" else "Using edible items on him"
        runQuestSection(npc, dialogue, section)
        advance(npc)
    }

    private fun edible(obj: ObjType): Boolean {
        val ops = obj.iop.filterNotNull()
        if (ops.any { it.equals("Eat", ignoreCase = true) }) return true
        val drink = ops.any { it.equals("Drink", ignoreCase = true) }
        return drink && (obj.name.contains("wine", ignoreCase = true) || obj.name.startsWith("Guthix rest", ignoreCase = true))
    }

    // ------------------------------------------------------------------ spirit: talking

    /**
     * Talk-to from stage 10, after the spec's opener for the stage: the next of the transcript's 14
     * conversations (dream_spirit_ques, 4 bits, holds which). Wiki: "choose the most positive things
     * ... no dire consequences if you get it wrong", so a positive answer raises his spirit and the
     * others do nothing.
     */
    private suspend fun ProtectedAccess.spirit(npc: Npc) {
        conversation(npc)
        advance(npc)
    }

    /** One of the transcript's conversations: a menu of four openers, some with a follow-up menu. */
    private suspend fun ProtectedAccess.conversation(npc: Npc) {
        val sets = conversations()
        val index = player.vars[DreamVarbits.spirit_ques] % sets.size
        var positive = false
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    if (label in POSITIVE) positive = true
                }
            }
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, sets[index]) }
        set(DreamVarbits.spirit_ques, (index + 1) % sets.size)
        if (positive) {
            set(DreamVarbits.spirit, (player.vars[DreamVarbits.spirit] + SPIRIT_PER_ANSWER).coerceAtMost(FULL))
        }
    }

    private fun conversations(): List<List<Node>> = conversations(dialogue)

    // ------------------------------------------------------------------ stage changes

    /**
     * The four feeding dialogues (Wiki: "There will be four lots of dialogue to complete while
     * feeding him"), each when health and spirit reach the stage's marks. Wiki marks: 70% health
     * and 72% spirit before he sends the player to the bank; the earlier marks are authored.
     */
    private suspend fun ProtectedAccess.advance(npc: Npc) {
        val health = player.vars[DreamVarbits.health]
        val spirit = player.vars[DreamVarbits.spirit]
        when (player.questState(quest)) {
            FEEDING ->
                if (health >= WAKE_HEALTH) {
                    stage(AWAKE)
                    runQuestSection(npc, dialogue, "Waking up")
                }
            AWAKE ->
                if (health >= SIT_HEALTH && spirit >= SIT_SPIRIT) {
                    stage(SITTING)
                    runQuestSection(npc, dialogue, "Reaching the first spirit checkpoint")
                    conversation(npc)
                }
            SITTING ->
                if (health >= NAME_HEALTH && spirit >= NAME_SPIRIT) {
                    stage(NAMED)
                    runQuestSection(npc, dialogue, "Reaching food and spirit threshold")
                }
            NAMED ->
                if (health >= BANK_HEALTH && spirit >= BANK_SPIRIT) {
                    stage(ARMAMENT)
                    runQuestSection(npc, dialogue, "Reaching both thresholds again")
                }
        }
    }

    private fun ProtectedAccess.set(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    companion object {
        const val DIALOGUE = "dream_mentor"
        const val INSPECT = "dream_inspect"
        const val SPIRIT = "dream_spirit"
        const val CYRISUS_KEY = "cyrisus"
        const val SPAWN_LIFETIME = 100_000 // ticks: he stays while the player is in the cave
        const val CONVERSATIONS = "Possible conversations"

        /** "Possible conversations" split at each top-level menu title: one node list per conversation. */
        fun conversations(dialogue: QuestDialogue): List<List<Node>> {
            val sets = mutableListOf<MutableList<Node>>()
            for (node in dialogue.section(CONVERSATIONS)) {
                if (node is Node.Select) sets += mutableListOf<Node>()
                sets.lastOrNull()?.add(node) // the leading stage note (an action) belongs to no set
            }
            return sets
        }

        // Quest Helper stages (varbit dream_prog).
        const val STARTED = 2
        const val FEEDING = 4
        const val AWAKE = 10
        const val SITTING = 12
        const val NAMED = 14
        const val ARMAMENT = 16
        const val LEFT_CAVE = 20 // Quest Helper 20: he waits by the Oneiromancer

        const val FULL = 100
        const val HEALTH_PER_FOOD = 5 // Wiki: 20 pieces of food
        const val SPIRIT_PER_ANSWER = 8 // Authored (not Wiki): 13 positive answers from 0 to 100
        const val WAKE_HEALTH = 20 // Quest Helper: feed 4 food, then talk (stage 4)
        const val SIT_HEALTH = 40 // Quest Helper: feed 4 more (stage 10)
        const val SIT_SPIRIT = 24 // Authored (not Wiki)
        const val NAME_HEALTH = 55 // Authored (not Wiki)
        const val NAME_SPIRIT = 48 // Authored (not Wiki)
        const val BANK_HEALTH = 70 // Wiki: "at least at 70 and 72% respectively"
        const val BANK_SPIRIT = 72

        val MINE_ENTRANCE = CoordGrid(2335, 10346, 2)
        val MINE_SIDE = CoordGrid(2335, 10346, 2)
        val CAVE_SIDE = CoordGrid(2341, 10356, 2)
        val CYRISUS_AT = CoordGrid(2346, 10360, 2) // Quest Helper

        /** Each conversation's positive answer (one per conversation: the hopeful, reassuring choice). */
        val POSITIVE =
            setOf(
                "Of course.",
                "Well, you look and sound more lively.",
                "That's the spirit!",
                "Just being honest.",
                "Whatever and wherever you want - my treat.",
                "I would have given up personally.",
                "Think of all the places you can visit when you get out!",
                "That's up to you. You could travel with me!",
                "Not that I'm bragging or anything.",
                "On whether you mind me helping you further.",
                "If you need anything, just let me know.",
                "The perfect environment for getting back on your feet!",
                "The suqah will never fit through that tunnel.",
                "Fishing!",
            )
    }
}

internal object DreamLocs : LocReferences() {
    val cave_wall_entrance = find("dream_cave_wall_entrance")
}

internal object DreamNpcs : NpcReferences() {
    val unconscious = find("dream_cyrisus_unconscious")
    val barely_conscious = find("dream_cyrisus_barely_conscious")
    val sitting = find("dream_cyrisus_sitting")
    val cyrisus = find("dream_cyrisus")
}

internal object DreamInterfaces : InterfaceReferences() {
    val cyrisus = find("dream_cyrisus")
}

internal object DreamVarbits : VarBitReferences() {
    val health = find("dream_health")
    val spirit = find("dream_spirit")
    val spirit_ques = find("dream_spirit_ques")
}
