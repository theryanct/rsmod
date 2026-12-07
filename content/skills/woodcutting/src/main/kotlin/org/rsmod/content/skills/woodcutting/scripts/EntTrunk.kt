package org.rsmod.content.skills.woodcutting.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.findAxe
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ent trunks (Wiki "Ent"): when a Wilderness ent dies its trunk (npc ent_trunk, op Chop) lies where it
 * fell for 101 ticks, choppable only by its killer, with an axe the player can use. Each 4-tick roll
 * (25 rolls over the trunk's life) that succeeds on the current Woodcutting level gives 1-2 noted
 * logs and 25 xp. The log tier follows the base Woodcutting level.
 *
 * Wilderness Medium: "Chop some yew logs from a fallen Ent."
 *
 * Simplified: the Wiki's per-axe log distribution isn't published as a table, so a success gives the
 * best tier the base level allows half the time and the tier below otherwise (Authored); the
 * success rate is Authored (no Wiki numbers); no bird nests (1/256) or Medium-diary 15% bonus yet.
 * Messages are Authored.
 */
class EntTrunk
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
) : PluginScript() {
    private val owners = HashMap<Npc, Player>()

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onOpNpc1(EntNpcs.trunk) { chop(it.npc) }
    }

    private fun killed(npc: Npc, hero: Player) {
        println("ENT-DIAG killed type=${npc.type.internalName} id=${npc.type.id} entId=${EntNpcs.ent.id} at=${npc.coords} hero=${hero.username}")
        if (npc.type.id != EntNpcs.ent.id) return
        owners.keys.removeAll { !it.isSlotAssigned }
        val trunk = Npc(npcTypes[EntNpcs.trunk], npc.coords)
        npcRepo.add(trunk, TRUNK_TICKS)
        owners[trunk] = hero
        println("ENT-DIAG trunk slot=${trunk.slotId} assigned=${trunk.isSlotAssigned} at=${trunk.coords}")
    }

    private suspend fun ProtectedAccess.chop(trunk: Npc) {
        println("ENT-DIAG chop trunk slot=${trunk.slotId} at=${trunk.coords} owner=${owners[trunk]?.username} me=${player.username} owners=${owners.size}")
        if (owners[trunk] !== player) {
            mes("This isn't your ent to chop.") // Authored (not Wiki).
            return
        }
        val axe = findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            return
        }
        mes("You swing your axe at the trunk.")
        while (trunk.isSlotAssigned) {
            anim(objTypes[axe].axeWoodcuttingAnim)
            delay(ROLL_TICKS)
            if (!trunk.isSlotAssigned) break
            if (!statRandom(stats.woodcutting, LOW, HIGH, invisibleLvls)) continue
            val logs = rollLogs()
            invAddOrDrop(objRepo, ocCert(logs), random.of(1..2))
            statAdvance(stats.woodcutting, XP * xpMods.get(player, stats.woodcutting))
            mes("You get some ${objTypes[logs].name.lowercase()}.")
            if (logs == EntObjs.yew_logs) diaries.complete(player, DiaryTask.WildernessEntYew)
        }
        mes("The ent trunk has rotted away.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.rollLogs(): ObjType {
        val base = statBase(stats.woodcutting)
        val best = TIERS.indexOfLast { base >= it.first }.coerceAtLeast(0)
        val tier = if (best > 0 && random.of(2) == 0) best - 1 else best
        return TIERS[tier].second
    }

    private companion object {
        /** Wiki: the trunk lasts 101 ticks; 25 chances = one per 4 ticks. */
        const val TRUNK_TICKS = 101
        const val ROLL_TICKS = 4
        const val XP = 25.0
        /** Authored success curve (no Wiki numbers): roughly a yew tree's. */
        const val LOW = 32
        const val HIGH = 160

        /** Base Woodcutting level for each log tier (the tree levels). */
        val TIERS: List<Pair<Int, ObjType>> by lazy {
            listOf(
                1 to EntObjs.logs,
                15 to EntObjs.oak_logs,
                30 to EntObjs.willow_logs,
                45 to EntObjs.maple_logs,
                60 to EntObjs.yew_logs,
                75 to EntObjs.magic_logs,
            )
        }
    }
}

internal object EntNpcs : NpcReferences() {
    val ent = find("wilderness_ent")
    val trunk = find("ent_trunk")
}

internal object EntObjs : ObjReferences() {
    val logs = find("logs")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val maple_logs = find("maple_logs")
    val yew_logs = find("yew_logs")
    val magic_logs = find("magic_logs")
}
