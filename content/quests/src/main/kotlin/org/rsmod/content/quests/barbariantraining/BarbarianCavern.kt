package org.rsmod.content.quests.barbariantraining

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ancient Cavern's barbarian skeletons (Wiki "Skeleton (Ancient Cavern)"): "Rummage".
 * - 8/11: damage of 4 + 0-19% of current Hitpoints (Mod Ash).
 * - Then, per 202: 24 bones, 11 mangled bones (needs 2 free slots, else they crumble), 16 one of
 *   the 26 ancient pages (each equally likely), 50 nothing, 101 a skeleton heavy (8/11) or hero
 *   (3/11) rises and attacks.
 * The pile is gone for 2 minutes; a risen skeleton goes with it when it returns.
 * The pages are kept as items (My notes' page recording is not built yet).
 */
class BarbarianCavern
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, CavernLocs.skeleton, "Rummage") { rummage(it) }
    }

    private suspend fun ProtectedAccess.rummage(pile: BoundLocInfo) {
        anim(CavernSeqs.pickup)
        mes("You rummage in the sharp, slimy pile of bones in search of something useful...")
        delay(2)
        if (!locRepo.del(pile, RESPAWN_TICKS)) return
        if (random.of(1, 11) <= 8) {
            val hp = stat(stats.hitpoints)
            val damage = 4 + hp * random.of(0, 19) / 100
            player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
        }
        val roll = random.of(0, ROLL_TOTAL - 1)
        when {
            roll < BONES -> stow(CavernObjs.bones)
            roll < BONES + MANGLED -> {
                if (inv.freeSpace() < 2) {
                    mes("...you find some bones, but they crumble to dust in your hands.") // Authored (not Wiki)
                } else {
                    stow(CavernObjs.mangled_bones)
                }
            }
            roll < BONES + MANGLED + PAGE -> stow(CavernObjs.pages[random.of(0, CavernObjs.pages.size - 1)])
            roll < BONES + MANGLED + PAGE + NOTHING -> mes("...but there's nothing remotely valuable.")
            else -> rise(pile)
        }
    }

    private fun ProtectedAccess.stow(obj: ObjType) {
        if (invAddOrDrop(objRepo, obj)) {
            mes("...you find something and stow it in your pack.")
        } else {
            mes("...you find something, but it drops to the floor.")
        }
    }

    private fun ProtectedAccess.rise(pile: BoundLocInfo) {
        mes("... the bones object.")
        val type = if (random.of(1, 11) <= 8) CavernNpcs.skeleton_heavy else CavernNpcs.skeleton_hero
        val npc = Npc(npcTypes[type], pile.coords)
        npcRepo.add(npc, RESPAWN_TICKS)
        npc.opPlayer2(player, aiInteractions)
    }

    private companion object {
        /** Wiki: the pile respawns after 2 minutes. */
        const val RESPAWN_TICKS = 200
        const val ROLL_TOTAL = 202
        const val BONES = 24
        const val MANGLED = 11
        const val PAGE = 16
        const val NOTHING = 50
    }
}

internal object CavernLocs : LocReferences() {
    val skeleton = find("brut_skel_floor1")
}

internal object CavernNpcs : NpcReferences() {
    /** Wiki ids 1540 and 1537. */
    val skeleton_heavy = find("brut_skeleton5")
    val skeleton_hero = find("brut_skeleton1")
}

internal object CavernObjs : ObjReferences() {
    val bones = find("bones")
    val mangled_bones = find("brut_barbarian_bones_bad")
    /** Ancient pages 1-26 (Wiki ids 11341-11366). */
    val pages = (0..25).map { find("brut_document_$it") }
}

internal object CavernSeqs : SeqReferences() {
    val pickup = find("human_pickupfloor")
}
