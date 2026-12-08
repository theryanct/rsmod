package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The crystal chest in Taverley (Wiki "Crystal chest", 2914,3452): a crystal key (the loop and
 * tooth halves used together) opens it for an uncut dragonstone plus one roll on the Wiki table.
 * The key is used up.
 *
 * Falador Medium: "Unlock the Crystal chest in Taverley."
 *
 * Simplified: the Wiki weights sum to 138, not 128; they are rolled as given, out of their own sum
 * (Authored). The halves combine with no Wiki message. Other messages are Authored except the
 * keyless line.
 */
class CrystalChestScript
@Inject
constructor(
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(CrystalLocs.chest_closed) { open(it.loc) }
        onOpLocU(CrystalLocs.chest_closed, CrystalObjs.crystal_key) { open(it.loc) }
        onOpHeldU(CrystalObjs.loop_half, CrystalObjs.tooth_half) { joinHalves() }
    }

    private fun ProtectedAccess.joinHalves() {
        if (CrystalObjs.loop_half !in inv || CrystalObjs.tooth_half !in inv) return
        invDel(inv, CrystalObjs.loop_half)
        invDel(inv, CrystalObjs.tooth_half)
        invAdd(inv, CrystalObjs.crystal_key)
        mes("You join the two halves of the key together.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.open(loc: BoundLocInfo) {
        if (CrystalObjs.crystal_key !in inv) {
            mes("This chest is securely locked shut.")
            return
        }
        invDel(inv, CrystalObjs.crystal_key)
        locRepo.change(loc, CrystalLocs.chest_open, OPEN_TICKS)
        mes("You unlock the chest with your key.") // Authored (not Wiki).
        delay(1)
        give(CrystalObjs.uncut_dragonstone, 1)
        val total = TABLE.sumOf { it.weight }
        val roll = random.of(total)
        var acc = 0
        for (row in TABLE) {
            acc += row.weight
            if (roll < acc) {
                for ((obj, count, noted) in row.items) give(obj, count, noted)
                break
            }
        }
        mes("You find some treasure in the chest!") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.FaladorCrystalChest)
    }

    private fun ProtectedAccess.give(obj: ObjType, count: Int, noted: Boolean = false) {
        invAddOrDrop(objRepo, if (noted) ocCert(obj) else obj, count)
    }

    private data class Item(val obj: ObjType, val count: Int, val noted: Boolean = false)

    private class Row(val weight: Int, val items: List<Item>)

    private companion object {
        const val OPEN_TICKS = 3

        /** Wiki table, weights as printed (out of 128 there, summing to 138); empty = nothing. */
        val TABLE: List<Row> by lazy {
            val o = CrystalObjs
            listOf(
                Row(34, listOf(Item(o.spinach_roll, 1), Item(o.coins, 2000))),
                Row(
                    12,
                    listOf(o.airrune, o.waterrune, o.earthrune, o.firerune, o.bodyrune, o.mindrune).map { Item(it, 50) } +
                        listOf(o.chaosrune, o.deathrune, o.cosmicrune, o.naturerune, o.lawrune).map { Item(it, 10) },
                ),
                Row(12, listOf(Item(o.ruby, 2), Item(o.diamond, 2))),
                Row(12, listOf(Item(o.runite_bar, 3))),
                Row(10, listOf(Item(o.coins, 750))),
                Row(5, listOf(Item(o.loop_half, 1))),
                Row(5, listOf(Item(o.tooth_half, 1))),
                Row(10, listOf(Item(o.iron_ore, 150, noted = true))),
                Row(10, listOf(Item(o.coal, 100, noted = true))),
                Row(8, listOf(Item(o.raw_swordfish, 5), Item(o.coins, 1000))),
                Row(2, listOf(Item(o.adamant_sq_shield, 1))),
                Row(1, listOf(Item(o.rune_platelegs, 1))),
                Row(1, listOf(Item(o.rune_plateskirt, 1))),
                Row(17, emptyList()),
            )
        }
    }
}

internal object CrystalLocs : LocReferences() {
    val chest_closed = find("crystal_chestclosed")
    val chest_open = find("crystal_chestopen")
}

internal object CrystalObjs : ObjReferences() {
    val crystal_key = find("crystal_key")
    val loop_half = find("keyhalf2")
    val tooth_half = find("keyhalf1")
    val uncut_dragonstone = find("uncut_dragonstone")
    val spinach_roll = find("spinach_roll")
    val coins = find("coins")
    val airrune = find("airrune")
    val waterrune = find("waterrune")
    val earthrune = find("earthrune")
    val firerune = find("firerune")
    val bodyrune = find("bodyrune")
    val mindrune = find("mindrune")
    val chaosrune = find("chaosrune")
    val deathrune = find("deathrune")
    val cosmicrune = find("cosmicrune")
    val naturerune = find("naturerune")
    val lawrune = find("lawrune")
    val ruby = find("ruby")
    val diamond = find("diamond")
    val runite_bar = find("runite_bar")
    val iron_ore = find("iron_ore")
    val coal = find("coal")
    val raw_swordfish = find("raw_swordfish")
    val adamant_sq_shield = find("adamant_sq_shield")
    val rune_platelegs = find("rune_platelegs")
    val rune_plateskirt = find("rune_plateskirt")
}
