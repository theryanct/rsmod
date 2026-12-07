package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Sawmill operator (Wiki "Sawmill operator" / "Sawmill"): Buy-plank turns logs into planks for a
 * fee per plank (plank 100, oak 250, teak 500, mahogany 1,500; camphor 2,500, ironwood 5,000,
 * rosewood 7,500 coins: the Sailing woods). Unnoted logs only. Spawned
 * at the Varrock Lumber Yard and the Woodcutting Guild by [SawmillNpcSpawns]. Talk-to offers the
 * same; Trade opens the Construction supplies shop (generic-shops `shops.tsv`). He stands behind
 * the hut counter, so every op runs across it (quests framework NpcBarriers,
 * `npc_barriers.tsv`). Not yet: Plank Make.
 */
class Sawmill
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    private class Plank(val log: ObjType, val plank: ObjType, val fee: Int, val name: String)

    private val planks by lazy {
        listOf(
            Plank(SawmillObjs.logs, SawmillObjs.plank, 100, "Plank"),
            Plank(SawmillObjs.oak_logs, SawmillObjs.plank_oak, 250, "Oak plank"),
            Plank(SawmillObjs.teak_logs, SawmillObjs.plank_teak, 500, "Teak plank"),
            Plank(SawmillObjs.mahogany_logs, SawmillObjs.plank_mahogany, 1500, "Mahogany plank"),
            // Sailing woods (Wiki "Sawmill operator": 2,500 / 5,000 / 7,500 coins).
            Plank(SawmillObjs.camphor_logs, SawmillObjs.plank_camphor, 2500, "Camphor plank"),
            Plank(SawmillObjs.ironwood_logs, SawmillObjs.plank_ironwood, 5000, "Ironwood plank"),
            Plank(SawmillObjs.rosewood_logs, SawmillObjs.plank_rosewood, 7500, "Rosewood plank"),
        )
    }

    override fun ScriptContext.startup() {
        val ops = npcTypes[SawmillNpcs.operator].op
        val talk = ops.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1
        val buy = ops.indexOfFirst { it.equals("Buy-plank", ignoreCase = true) } + 1
        // QuestTalk: quests (Daddy's Home's waxwood planks) can claim the conversation.
        if (talk > 0) with(QuestTalk) { default(npcTypes, SawmillNpcs.operator) { talkTo(it) } }
        bind(buy) { buyPlanks(it) }
    }

    private fun ScriptContext.bind(op: Int, action: suspend ProtectedAccess.(Npc) -> Unit) {
        val npc = SawmillNpcs.operator
        // A quest (e.g. Dragon Slayer's Lady Lumbridge planks) may own the op; boot order must not matter.
        if (op <= 0 || isNpcOpBound(npc, op)) return
        when (op) {
            1 -> onOpNpc1(npc) { action(it.npc) }
            2 -> onOpNpc2(npc) { action(it.npc) }
            3 -> onOpNpc3(npc) { action(it.npc) }
        }
        // He stands behind the hut counter (blockwalk, not blockrange): no tile reaches him by
        // walking, so every op runs from range with line of sight, as OSRS does (Ryan, live):
        // npc_barriers.tsv, not an ap per op.
    }

    private suspend fun ProtectedAccess.talkTo(npc: Npc) {
        var wants = false
        // Authored (not Wiki): short greeting in the operator's voice.
        startDialogue(npc) {
            chatNpc(neutral, "Do you want me to make some planks for you? Or would you be interested in some other housing supplies?")
            wants = choice2("Planks please!", true, "No thanks.", false)
        }
        if (wants) buyPlanks(npc)
    }

    private suspend fun ProtectedAccess.buyPlanks(npc: Npc) {
        val carried = planks.filter { invTotal(inv, it.log) > 0 }
        if (carried.isEmpty()) {
            startDialogue(npc) {
                chatNpc(neutral, "You'll need to bring me some logs to make planks. Not noted ones, mind.")
            }
            return
        }
        var chosen: Plank? = null
        if (carried.size <= 4) startDialogue(npc) {
            chosen =
                when (carried.size) {
                    1 -> carried[0]
                    2 -> choice2(label(carried[0]), carried[0], label(carried[1]), carried[1])
                    3 ->
                        choice3(
                            label(carried[0]), carried[0],
                            label(carried[1]), carried[1],
                            label(carried[2]), carried[2],
                        )
                    4 ->
                        choice4(
                            label(carried[0]), carried[0],
                            label(carried[1]), carried[1],
                            label(carried[2]), carried[2],
                            label(carried[3]), carried[3],
                        )
                    else -> null
                }
        }
        // Authored (not Wiki): more than four kinds carried get a menu (OSRS's plank interface).
        if (carried.size > 4) {
            chosen = carried.getOrNull(menu("Which planks?", hotkeys = true, choices = carried.map { label(it) } + "Cancel"))
        }
        val plank = chosen ?: return
        val logs = invTotal(inv, plank.log)
        val wanted = if (logs == 1) 1 else countDialog("How many ${plank.name.lowercase()}s? (max $logs)")
        val affordable = invTotal(inv, SawmillObjs.coins) / plank.fee
        val count = minOf(wanted, logs, affordable)
        if (count <= 0) {
            if (affordable <= 0) {
                startDialogue(npc) { chatNpc(neutral, "You'll need ${plank.fee} coins a plank, I'm afraid.") }
            }
            return
        }
        invDel(inv, SawmillObjs.coins, count * plank.fee)
        invDel(inv, plank.log, count)
        invAdd(inv, plank.plank, count)
        // Varrock Easy: "Make a normal plank at the Sawmill." (the Lumber Yard's operator at
        // 3302,3492, not the Woodcutting Guild's).
        val at = npc.coords
        if (plank.plank == SawmillObjs.plank && at.x in 3290..3315 && at.z in 3480..3505) {
            diaries.complete(player, DiaryTask.VarrockPlank)
        }
        // Varrock Medium: "Make 20 Mahogany Planks in one go." (the Lumber Yard's operator).
        if (plank.plank == SawmillObjs.plank_mahogany && count >= 20 && at.x in 3290..3315 && at.z in 3480..3505) {
            diaries.complete(player, DiaryTask.VarrockMahoganyPlanks)
        }
        mes(
            if (count < wanted && count == affordable) {
                "You can only afford $count ${plank.name.lowercase()}${if (count == 1) "" else "s"}."
            } else {
                "The sawmill operator makes you $count ${plank.name.lowercase()}${if (count == 1) "" else "s"}."
            }
        )
    }

    private fun label(plank: Plank): String = "${plank.name} - ${"%,d".format(plank.fee)}gp"
}

internal object SawmillNpcs : NpcReferences() {
    val operator = find("poh_sawmill_opp")
}

internal object SawmillObjs : ObjReferences() {
    val coins = find("coins")
    val logs = find("logs")
    val oak_logs = find("oak_logs")
    val teak_logs = find("teak_logs")
    val mahogany_logs = find("mahogany_logs")
    val plank = find("woodplank")
    val plank_oak = find("plank_oak")
    val plank_teak = find("plank_teak")
    val plank_mahogany = find("plank_mahogany")
    val camphor_logs = find("camphor_logs")
    val ironwood_logs = find("ironwood_logs")
    val rosewood_logs = find("rosewood_logs")
    val plank_camphor = find("plank_camphor")
    val plank_ironwood = find("plank_ironwood")
    val plank_rosewood = find("plank_rosewood")
}

/** Varrock Lumber Yard (3302, 3492) and the Woodcutting Guild (1623, 3500), Wiki map coords. */
object SawmillNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<Sawmill>("sawmill_npcs.toml")
    }
}
