package org.rsmod.content.quests.enakhraslament

import jakarta.inject.Inject
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Enakhra's Lament (OSRS Wiki): Lazim and the statue. Progress lives in the cache quest varbit
 * `enakh_quest` (db end state 70); the stages are ours, on the ladder the cache's own multis use
 * (the first Boneguard turns into a bone pile from 50):
 * - 1 Lazim wants 32 kg of sandstone (tally in `enakh_lazim_carrying_stone`); 2 he gave the 32 kg
 *   block (chisel it into the base); 3 the base is on the flat ground, he wants 20 kg; 4 he gave the
 *   20 kg block; 5 the body is on the statue; 6 the statue chiselled; 7 a head chosen
 *   (`enakh_choose_statue_head`); 8 Lazim approved the carved head;
 * - 10 the head is on and the statue fell through (Lazim pushed you; `enakh_where_is_lazim` 1);
 * - 20 Lazim told you about the limb doors ([ElTemple]: limbs, sigils, the pedestal);
 * - 40 the granite camel head is in the pedestal (Lazim moves up, `enakh_where_is_lazim` 2); the
 *   four room globes (`enakh_*_room`) open the magic barrier;
 * - 50 the first Boneguard crumbled; 60 helping Akthanakos (the wall); 65 the wall built;
 * - 70 Akthanakos freed and gave the Camulet: 2 QP, 7,000 Crafting, Mining, Firemaking and Magic XP
 *   (cache db 70000 tenths each; Wiki 7,000).
 *
 * Simplified: Lazim's Keldagrim option (The Giant Dwarf) is left out; the statue falls without the
 * crack animation delays of OSRS and lands you beside the fallen statue.
 */
class EnakhrasLament
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val quest
        get() = ElDialogue.quest

    override fun ScriptContext.startup() {
        // The three spawned Lazim multinpcs show `enakh_lazim` (Talk-to); his bases have no ops of their own.
        with(QuestTalk) {
            default(npcTypes, ElNpcs.lazim) { talkLazim(it) }
            for (base in listOf(ElNpcs.lazim_surface, ElNpcs.lazim_statue, ElNpcs.lazim_pedestal)) {
                forwardBase(npcTypes, base, ElNpcs.lazim)
            }
        }

        bindHeldU(ElObjs.chisel, ElObjs.block_32) { chiselBlock(ElObjs.block_32, ElObjs.base, BASE_BLOCK) }
        bindHeldU(ElObjs.chisel, ElObjs.block_20) { chiselBlock(ElObjs.block_20, ElObjs.body, BODY_BLOCK) }
        bindHeldU(ElObjs.chisel, ElObjs.sandstone_large) { split(ElObjs.sandstone_large, listOf(ElObjs.sandstone_medium, ElObjs.sandstone_medium)) }
        bindHeldU(ElObjs.chisel, ElObjs.sandstone_medium) {
            split(ElObjs.sandstone_medium, listOf(ElObjs.sandstone_small, ElObjs.sandstone_small, ElObjs.sandstone_tiny))
        }
        bindHeldU(ElObjs.chisel, ElObjs.sandstone_small) { split(ElObjs.sandstone_small, listOf(ElObjs.sandstone_tiny, ElObjs.sandstone_tiny)) }
        bindHeldU(ElObjs.chisel, ElObjs.sandstone_tiny) {
            mes("This block of sandstone is too small to be worth splitting into smaller ones.") // Wiki
        }
        bindHeldU(ElObjs.chisel, ElObjs.granite_medium) { chiselGranite() }

        // The statue multiloc: its children (flat ground, stages, heads) have no ops of their own,
        // so LocU falls back to the base.
        bindLocU(ElLocs.statue, ElObjs.base) { placeBase() }
        bindLocU(ElLocs.statue, ElObjs.body) { placeBody() }
        bindLocU(ElLocs.statue, ElObjs.chisel) { chiselStatue() }
        for ((index, head) in ElObjs.heads.withIndex()) bindLocU(ElLocs.statue, head) { headOnStatue(index) }
    }

    /* Binding helpers (duplicate binds crash boot: skip what another script already owns). */

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(LocUEvents.Op) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj, action)
    }

    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(first.id, second.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(second.id, first.id))) return
        onOpHeldU(first, second) { action() }
    }

    /* Lazim */

    private suspend fun ProtectedAccess.talkLazim(npc: Npc) {
        when (elVar(ElVarBits.where_is_lazim)) {
            0 -> talkSurface(npc)
            1 -> with(ElLazimTemple) { talkStatueRoom(npc, objRepo) }
            else -> with(ElLazimTemple) { talkUpstairs(npc, objRepo) }
        }
    }

    private suspend fun ProtectedAccess.talkSurface(npc: Npc) {
        when (elStage) {
            0 -> {
                var accepted = false
                elSection(npc, "Talking to Lazim", elHooks(options = mapOf("Of course!" to { accepted = true })))
                if (accepted && elStage == 0) setElStage(STARTED)
            }
            STARTED ->
                when {
                    elVar(ElVarBits.carrying_stone) >= BASE_KG -> blockDone(BASE_KG)
                    carriesStone() -> handIn(npc, BASE_KG, "base")
                    else -> lazimAgain(npc)
                }
            BASE_BLOCK ->
                when {
                    carries(ElObjs.block_32) -> elSection(npc, "Talking to Lazim after getting the Sandstone (32kg)")
                    carries(ElObjs.base) -> elSection(npc, "Talking to Lazim with the Sandstone base")
                    else -> regive(npc, ElObjs.block_32, BASE_DONE_LINES)
                }
            BASE_PLACED ->
                when {
                    elVar(ElVarBits.carrying_stone) >= BODY_KG -> blockDone(BODY_KG)
                    carriesStone() -> handIn(npc, BODY_KG, "body")
                    else -> afterBase(npc)
                }
            BODY_BLOCK ->
                when {
                    carries(ElObjs.block_20) -> elSection(npc, "Talking to Lazim while holding the Sandstone (20kg)")
                    carries(ElObjs.body) -> elSection(npc, "Talking to Lazim while holding the Sandstone body")
                    else -> regive(npc, ElObjs.block_20, BODY_DONE_LINES)
                }
            BODY_PLACED -> elSection(npc, "Talking to Lazim after using the body on the statue")
            CHISELLED -> chooseHead(npc, quest.section("Talking to Lazim after chiseling the statue"))
            HEAD_CHOSEN,
            HEAD_CONFIRMED ->
                if (ElObjs.heads.any { carries(it) }) {
                    checkHead(npc, viaStatue = false)
                } else {
                    chooseHead(npc, quest.section("Talking to Lazim after chiseling the statue"))
                }
        }
    }

    private val stones by lazy {
        listOf(
            Stone(ElObjs.sandstone_large, 10, "Here's a large 10 kg block.", "Thank you, adventurer."),
            Stone(ElObjs.sandstone_medium, 5, "Here's a medium 5 kg block.", "Oh, joy. I'm sure I'll treasure it."),
            Stone(ElObjs.sandstone_small, 2, "Here's a small 2 kg block.", "So generous of you, adventurer."),
            Stone(
                ElObjs.sandstone_tiny,
                1,
                "Here's a tiny 1 kg block.",
                "Either you've been splitting stone into smaller blocks, or you're worse at quarrying stone than I expected.",
            ),
        )
    }

    private fun ProtectedAccess.carriesStone(): Boolean = stones.any { carries(it.obj) }

    /** The weights branch, for the repeat sections whose option only says "above". */
    private val weights: List<Node>
        get() = quest.branch("Talking to Lazim", WEIGHTS)

    private suspend fun ProtectedAccess.lazimAgain(npc: Npc) {
        val nodes =
            quest
                .section("Talking to Lazim again before accepting the quest")
                .replaceOption(WEIGHTS, weights)
                .replaceOption(GET_ON, quest.branch("Talking to Lazim", GET_ON))
        elNodes(npc, nodes)
    }

    private suspend fun ProtectedAccess.afterBase(npc: Npc) {
        // Quest Helper's 'talked to Lazim after the base' (then: bring 20kg).
        setElVar(ElVarBits.body_blurb, 1)
        elNodes(npc, quest.section("Talking to Lazim after placing the Sandstone base").replaceOption(WEIGHTS, weights))
    }

    /** A lost 32 / 20 kg block (not in the transcript): Lazim's own hand-over lines again. */
    private suspend fun ProtectedAccess.regive(npc: Npc, block: ObjType, lines: List<String>) {
        if (inv.isFull()) return mes("You don't have enough inventory space.")
        startDialogue(npc) { for (line in lines) chatNpc(neutral, line) }
        player.invAddOrDrop(objRepo, block)
    }

    /** One sandstone block Lazim takes, with its Wiki option and his reply. */
    private class Stone(val obj: ObjType, val kg: Int, val label: String, val reply: String)

    /** The Wiki hand-in loop ("Continues above from 'I need...'"), driven here. */
    private suspend fun ProtectedAccess.handIn(npc: Npc, need: Int, part: String) {
        var carried = elVar(ElVarBits.carrying_stone)
        startDialogue(npc) {
            chatPlayer(neutral, "I have some sandstone for you!")
            if (carried == 0) chatNpc(neutral, "Well, hand it over, then.") else chatNpc(neutral, carryingLine(carried))
            while (true) {
                chatNpc(neutral, needLine(need - carried, part))
                val more = choice2("Yes, I have more stone.", true, "No, that's all for now.", false, title = "Select an Option")
                if (!more) {
                    chatPlayer(neutral, "No, that's all for now.")
                    break
                }
                chatPlayer(neutral, "Yes, I have more stone.")
                val held = stones.filter { carries(it.obj) }
                if (held.isEmpty()) break
                val why = "Why won't you take more than $need kg of stone?"
                val labels = held.map { it.label } + why
                val picked =
                    when (labels.size) {
                        2 -> choice2(labels[0], 0, labels[1], 1, title = "Select an Option")
                        3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2, title = "Select an Option")
                        4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, title = "Select an Option")
                        else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4, title = "Select an Option")
                    }
                chatPlayer(neutral, labels[picked])
                val stone = held.getOrNull(picked)
                if (stone == null || stone.kg > need - carried) {
                    chatNpc(neutral, "Because, adventurer, I'm not going to carry more of your blocks than I absolutely must.")
                    chatNpc(neutral, "If your blocks are too big, break them with a chisel or a pick.")
                    if (stone == null) break else continue
                }
                if (!carries(stone.obj)) break
                invDel(this@handIn.inv, stone.obj, 1)
                carried += stone.kg
                setElVar(ElVarBits.carrying_stone, carried)
                chatNpc(neutral, stone.reply)
                chatNpc(neutral, carryingLine(carried))
                if (carried == need) {
                    // Saved before his lines: a chat closed now keeps the block and the stage.
                    blockDone(need)
                    for (line in if (need == BASE_KG) BASE_DONE_LINES else BODY_DONE_LINES) chatNpc(neutral, line)
                    break
                }
            }
        }
    }

    /** Lazim has all [need] kg: the 32 / 20 kg block is handed over and the stage moves on. */
    private fun ProtectedAccess.blockDone(need: Int) {
        setElVar(ElVarBits.carrying_stone, 0)
        player.invAddOrDrop(objRepo, if (need == BASE_KG) ElObjs.block_32 else ElObjs.block_20)
        setElStage(if (need == BASE_KG) BASE_BLOCK else BODY_BLOCK)
    }

    private fun ProtectedAccess.carryingLine(kg: Int): String =
        when (random.of(3)) {
            0 -> "That makes $kg kg I'm carrying now."
            1 -> "I'm now carrying $kg kg of your inexpertly-quarried stone."
            else -> "That's $kg kg I have now."
        }

    private fun ProtectedAccess.needLine(kg: Int, part: String): String =
        "I need $kg kg more stone to make the $part. " +
            when (random.of(3)) {
                0 -> "Any more stone you want to burden me down with?"
                1 -> "Have you any more to make me carry?"
                else -> "Do you have any more stone you want to offload onto me?"
            }

    /** Lazim's head question; [nodes] is the whole section or just its options (a re-choice). */
    private suspend fun ProtectedAccess.chooseHead(npc: Npc?, nodes: List<Node>) {
        var chosen = -1
        val hooks =
            elHooks(
                options =
                    mapOf(
                        "I think it should have your head." to { chosen = 0 },
                        "I'll use Zamorak's head for the statue." to { chosen = 1 },
                        "I'll use Icthlarin's head for the statue." to { chosen = 2 },
                        "I think it should have a camel's head." to { chosen = 3 },
                    )
            )
        elNodes(npc, nodes.dropOptions { it == KELDAGRIM }, hooks)
        if (chosen < 0 || elStage !in CHISELLED..HEAD_CONFIRMED) return
        setElVar(ElVarBits.choose_head, chosen)
        setElStage(HEAD_CHOSEN)
    }

    /**
     * Lazim looks at the carved head ("Talking to Lazim after creating a head"); [viaStatue] when the
     * player tried the statue first (his "Hold it!" lines lead in). Returns whether he approved it.
     */
    private suspend fun ProtectedAccess.checkHead(npc: Npc?, viaStatue: Boolean): Boolean {
        val said = elVar(ElVarBits.choose_head)
        val made = carries(ElObjs.heads[said])
        var change = false
        val hooks =
            elHooks(
                conditions =
                    mapOf(
                        "If the player said they would make Lazim's head:" to { said == 0 },
                        "If the player said they would make Zamorak's head:" to { said == 1 },
                        "If the player said they would make Icthlarin's head:" to { said == 2 },
                        "If the player said they would make a camel's head:" to { said == 3 },
                        "If the player made Lazim's head:" to { made },
                        "If the player made Zamorak's head:" to { made },
                        "If the player made Icthlarin's head:" to { made },
                        "If the player made a camel head:" to { made },
                        "If the player made something else:" to { !made },
                    ),
                options = mapOf("Yes, I'd like to change my choice." to { change = true }),
            )
        val check = quest.section("Talking to Lazim after creating a head")
        val nodes =
            if (viaStatue) {
                quest.section("Using the head on the statue before talking to Lazim").filterNot { it is Node.Action } +
                    check.dropWhile { it !is Node.Cond }
            } else {
                check
            }
        elNodes(npc, nodes, hooks)
        if (made) {
            setElStage(HEAD_CONFIRMED)
            return true
        }
        if (change) {
            // "At the cost of the granite" (Wiki): the wrong head goes.
            ElObjs.heads.firstOrNull { carries(it) }?.let { invDel(inv, it, 1) }
            chooseHead(npc, quest.section("Talking to Lazim after chiseling the statue").dropWhile { it !is Node.Option })
        }
        return false
    }

    /* The blocks and the statue */

    private suspend fun ProtectedAccess.chiselBlock(block: ObjType, crafted: ObjType, stage: Int) {
        if (elStage != stage) return mes("Nothing interesting happens.")
        anim(ElSeqs.chisel)
        delay(2)
        if (!carries(block)) return
        invDel(inv, block, 1)
        invAdd(inv, crafted, 1)
        elSection(null, if (stage == BASE_BLOCK) "Using chisel on the Sandstone (32kg)" else "Using chisel on the Sandstone (20kg)")
    }

    /** Wiki: 10 kg into two 5 kg, 5 kg into two 2 kg and a 1 kg, 2 kg into two 1 kg. */
    private suspend fun ProtectedAccess.split(block: ObjType, into: List<ObjType>) {
        if (inv.freeSpace() < into.size - 1) return mes("You don't have enough inventory space.")
        anim(ElSeqs.chisel)
        delay(1)
        if (!carries(block)) return
        invDel(inv, block, 1)
        for (piece in into) invAdd(inv, piece, 1)
    }

    private fun ProtectedAccess.placeBase() {
        if (elStage != BASE_BLOCK || !carries(ElObjs.base)) return mes("Nothing interesting happens.")
        invDel(inv, ElObjs.base, 1)
        setElVar(ElVarBits.statue, STATUE_BASE)
        setElStage(BASE_PLACED)
    }

    private fun ProtectedAccess.placeBody() {
        if (elStage != BODY_BLOCK || !carries(ElObjs.body)) return mes("Nothing interesting happens.")
        invDel(inv, ElObjs.body, 1)
        setElVar(ElVarBits.statue, STATUE_BODY)
        setElStage(BODY_PLACED)
    }

    private suspend fun ProtectedAccess.chiselStatue() {
        if (elStage != BODY_PLACED) return mes("Nothing interesting happens.")
        anim(ElSeqs.chisel)
        delay(2)
        setElVar(ElVarBits.statue, STATUE_CHISELLED)
        setElStage(CHISELLED)
    }

    private suspend fun ProtectedAccess.chiselGranite() {
        val stage = elStage
        when {
            stage >= IN_TEMPLE && stage < HEAD_PLACED && carries(ElObjs.mould) -> {
                anim(ElSeqs.chisel)
                delay(2)
                if (!carries(ElObjs.granite_medium)) return
                invDel(inv, ElObjs.granite_medium, 1)
                invAdd(inv, ElObjs.akth_head, 1)
                elSection(null, "Using chisel on Granite (5kg) while holding the mould")
            }
            stage == HEAD_CHOSEN || stage == HEAD_CONFIRMED -> carveHead()
            else -> mes("Nothing interesting happens.")
        }
    }

    /** "Using chisel on the Granite (5kg)": the head the player picks is the one carved. */
    private suspend fun ProtectedAccess.carveHead() {
        val said = elVar(ElVarBits.choose_head)
        var picked = -1
        startDialogue {
            chatPlayer(neutral, "Hmm. Which head did I decide to use for the statue?")
            picked =
                choice4(
                    "The head of Lazim, the sculptor",
                    0,
                    "The head of the god Zamorak",
                    1,
                    "The head of the god Icthlarin",
                    2,
                    "The head of a camel",
                    3,
                    title = "Select an Option",
                )
            chatPlayer(neutral, if (picked == said) "There, that looks good." else "Was it supposed to look like that?")
            if (picked == 3) mesbox("You carefully chisel the granite block into the likeness of a camel.")
        }
        if (picked < 0 || !carries(ElObjs.granite_medium)) return
        anim(ElSeqs.chisel)
        invDel(inv, ElObjs.granite_medium, 1)
        invAdd(inv, ElObjs.heads[picked], 1)
    }

    private suspend fun ProtectedAccess.headOnStatue(index: Int) {
        val stage = elStage
        if (stage != HEAD_CHOSEN && stage != HEAD_CONFIRMED) return mes("Nothing interesting happens.")
        // Lazim checks the head unless he already approved this one ("Hold it!" lines: his chathead
        // from the speakers map, so no npc is needed).
        val chosen = elVar(ElVarBits.choose_head)
        if (stage == HEAD_CHOSEN || index != chosen) {
            if (!checkHead(null, viaStatue = true)) return
        }
        if (index != chosen || !carries(ElObjs.heads[index])) return
        fall(index)
    }

    private suspend fun ProtectedAccess.fall(index: Int) {
        invDel(inv, ElObjs.heads[index], 1)
        setElVar(ElVarBits.statue, STATUE_HEAD + index)
        delay(2)
        setElVar(ElVarBits.statue, STATUE_CRACK_1 + index)
        delay(1)
        setElVar(ElVarBits.statue, STATUE_CRACK_2 + index)
        delay(1)
        // The hole (fallen bits 3); the fallen statue below shows whole (no limbs taken).
        setElVar(ElVarBits.statue, STATUE_HOLE + index)
        setElVar(ElVarBits.where_is_lazim, 1)
        setElStage(FALLEN)
        telejump(collision.nearestWalkable(FALL_LANDING, 3))
        elSection(null, "Using the head on the statue after confirming it with Lazim")
    }

    companion object {
        const val STARTED = 1
        const val BASE_BLOCK = 2
        const val BASE_PLACED = 3
        const val BODY_BLOCK = 4
        const val BODY_PLACED = 5
        const val CHISELLED = 6
        const val HEAD_CHOSEN = 7
        const val HEAD_CONFIRMED = 8
        const val FALLEN = 10
        const val IN_TEMPLE = 20
        const val HEAD_PLACED = 40
        const val BONEGUARD_FREED = 50
        const val HELPING = 60
        const val WALL_BUILT = 65
        const val COMPLETE = 70

        /** Our stage -> the value stored (Quest Helper's, QH sync). */
        fun real(stage: Int): Int =
            when (stage) {
                in STARTED..HEAD_CONFIRMED -> 10
                FALLEN, IN_TEMPLE -> 20
                HEAD_PLACED -> 30
                WALL_BUILT -> HELPING
                else -> stage
            }

        /** The stored (Quest Helper) value and its sub-step vars -> our stage. */
        fun logical(real: Int, step: Int, reallyAMage: Int, largewall: Int): Int =
            when (real) {
                10 -> if (step in STARTED..HEAD_CONFIRMED) step else STARTED
                20 -> if (reallyAMage == 1) IN_TEMPLE else FALLEN
                30, 40 -> HEAD_PLACED
                HELPING -> if (largewall >= ElTemple.WALL_LOADS) WALL_BUILT else HELPING
                else -> real
            }

        const val BASE_KG = 32
        const val BODY_KG = 20

        /** `enakh_statue_multivar`: 1-3 stages, 4+ head, 12+ / 20+ cracks, 28+ the hole. */
        const val STATUE_BASE = 1
        const val STATUE_BODY = 2
        const val STATUE_CHISELLED = 3
        const val STATUE_HEAD = 4
        const val STATUE_CRACK_1 = 12
        const val STATUE_CRACK_2 = 20
        const val STATUE_HOLE = 28

        /** Beside the fallen statue (Wiki map 3129,9325) on the temple's bottom floor. */
        val FALL_LANDING = CoordGrid(3127, 9326, 0)

        const val WEIGHTS = "So, how much do different blocks of sandstone weigh?"
        const val GET_ON = "Okay, I'll get on with it."
        const val KELDAGRIM = "You know, I've done something like this before..."

        /** Wiki: "If the player has given 32 kg" / "20 kg". */
        val BASE_DONE_LINES =
            listOf(
                "That's enough for the base of the statue, certainly.",
                "Here you are, adventurer. Now, use a chisel to craft it into a base for the statue.",
            )
        val BODY_DONE_LINES =
            listOf(
                "That should be enough to use for the statue's body.",
                "All you have to do with it, adventurer, is chisel it into the body of the statue.",
            )

        val ENAKHRAS_LAMENT =
            QuestDef(
                name = "Enakhra's Lament",
                varbit = { ElVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards = listOf("7,000 Crafting XP", "7,000 Mining XP", "7,000 Firemaking XP", "7,000 Magic XP", "Camulet"),
                scrollObj = { ElObjs.camulet },
            )
    }
}
