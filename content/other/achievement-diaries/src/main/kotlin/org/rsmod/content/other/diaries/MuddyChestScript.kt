package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The muddy chest in the centre of the Lava Maze (Wiki "Muddy chest", 3089,3859): Open, or a muddy
 * key used on it, takes one muddy key and gives the 100% loot plus, 3/40 of the time, one roll on
 * the rare table (members). Wilderness Medium: "Open the Muddy Chest in the lava maze."
 *
 * Messages are Authored (the Wiki page has none).
 */
class MuddyChestScript
@Inject
constructor(
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(MuddyLocs.chest_closed) { open(it.loc) }
        onOpLocU(MuddyLocs.chest_closed, MuddyObjs.muddy_key) { open(it.loc) }
    }

    private suspend fun ProtectedAccess.open(loc: BoundLocInfo) {
        if (MuddyObjs.muddy_key !in inv) {
            mes("The chest is locked.") // Authored (not Wiki).
            return
        }
        invDel(inv, MuddyObjs.muddy_key)
        anim(MuddySeqs.open)
        locRepo.change(loc, MuddyLocs.chest_open, OPEN_TICKS)
        mes("You unlock the chest with your key.") // Authored (not Wiki).
        delay(1)
        for ((obj, count) in ALWAYS) give(obj, count)
        give(MuddyObjs.mithril_bar, 2, noted = true)
        if (random.of(RARE_DENOM) < RARE_NUMER) {
            val roll = random.of(RARE_TOTAL)
            var acc = 0
            for (r in RARE) {
                acc += r.weight
                if (roll < acc) {
                    give(r.obj, r.count, r.noted)
                    break
                }
            }
        }
        mes("You find some treasure in the chest!") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.WildernessMuddyChest)
    }

    private fun ProtectedAccess.give(obj: ObjType, count: Int, noted: Boolean = false) {
        val type = if (noted) ocCert(obj) else obj
        invAddOrDrop(objRepo, type, count)
    }

    private class Rare(val obj: ObjType, val count: Int, val noted: Boolean, val weight: Int)

    private companion object {
        const val OPEN_TICKS = 3
        /** Wiki: a 3/40 chance of one extra drop from the rare table. */
        const val RARE_NUMER = 3
        const val RARE_DENOM = 40

        /** Wiki 100% loot (2 mithril bars noted). */
        val ALWAYS: List<Pair<ObjType, Int>> by lazy {
            listOf(
                MuddyObjs.uncut_ruby to 1,
                MuddyObjs.law_rune to 5,
                MuddyObjs.death_rune to 5,
                MuddyObjs.chaos_rune to 15,
            )
        }

        /** Wiki rare table, out of 280: five blighted supplies at 3 each, Larran's key at 6. */
        val RARE: List<Rare> by lazy {
            listOf(
                Rare(MuddyObjs.blighted_manta_ray, 25, noted = true, weight = 3),
                Rare(MuddyObjs.blighted_karambwan, 25, noted = true, weight = 3),
                Rare(MuddyObjs.blighted_ice_sack, 25, noted = false, weight = 3),
                Rare(MuddyObjs.blighted_anglerfish, 15, noted = true, weight = 3),
                Rare(MuddyObjs.blighted_super_restore, 3, noted = true, weight = 3),
                Rare(MuddyObjs.larrans_key, 1, noted = false, weight = 6),
            )
        }
        val RARE_TOTAL: Int by lazy { RARE.sumOf { it.weight } }
    }
}

internal object MuddyLocs : LocReferences() {
    val chest_closed = find("muddy_chestclosed")
    val chest_open = find("muddy_chestopen")
}

internal object MuddySeqs : SeqReferences() {
    val open = find("human_openchest")
}

internal object MuddyObjs : ObjReferences() {
    val muddy_key = find("muddy_key")
    val uncut_ruby = find("uncut_ruby")
    val mithril_bar = find("mithril_bar")
    val law_rune = find("lawrune")
    val death_rune = find("deathrune")
    val chaos_rune = find("chaosrune")
    val blighted_manta_ray = find("blighted_mantaray")
    val blighted_karambwan = find("blighted_karambwan")
    val blighted_ice_sack = find("blighted_sack_icebarrage")
    val blighted_anglerfish = find("blighted_anglerfish")
    val blighted_super_restore = find("blighted_4dose2restore")
    /** Larran's key. */
    val larrans_key = find("slayer_wilderness_key")
}
