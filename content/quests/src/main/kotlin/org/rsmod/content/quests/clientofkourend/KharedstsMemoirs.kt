package org.rsmod.content.quests.clientofkourend

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.WornObjEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.script.onOpWorn6
import org.rsmod.api.script.onOpWorn7
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.events.EventBus
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kharedst's memoirs (Client of Kourend's reward; OSRS Wiki item page): each torn page from a
 * Kourend house quest, used on the book, unlocks a teleport to that city's lancalliums and adds
 * 20 charges (the cache's `<house>_page` bits and `veos_memoir_charges` on `veos_quest`; at most 20
 * per page added). Reminisce picks a page's teleport (the cache's sub-op menu as a choice),
 * the worn ops name the pages, Check shows the charges. Teleport spots: the Wiki's table pins.
 *
 * Pages handed out so far: History and Hearsay (Tale of the Righteous). Not built: recharging at
 * the Old Memorial, Read (the book interface) and the secret page. Authored (not Wiki): the
 * messages.
 */
class KharedstsMemoirs
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    /** [diary]: the city's Kourend Medium "teleported here with the memoirs" varbit (Quest Helper). */
    private class Page(
        val obj: () -> ObjType,
        val bit: () -> VarBitType,
        val title: String,
        val dest: CoordGrid,
        val diary: () -> VarBitType,
    )

    private val pages =
        listOf(
            Page({ MemoirObjs.hos_page }, { MemoirVarBits.hosidius }, "Lunch by the Lancalliums", CoordGrid(1713, 3612, 0), { MemoirVarBits.diary_hos }),
            Page({ MemoirObjs.pisc_page }, { MemoirVarBits.piscarilius }, "The Fisher's Flute", CoordGrid(1804, 3748, 0), { MemoirVarBits.diary_pisc }),
            Page({ MemoirObjs.shay_page }, { MemoirVarBits.shayzien }, "History and Hearsay", CoordGrid(1478, 3576, 0), { MemoirVarBits.diary_shay }),
            Page({ MemoirObjs.lova_page }, { MemoirVarBits.lovakengj }, "Jewellery of Jubilation", CoordGrid(1545, 3761, 0), { MemoirVarBits.diary_lova }),
            Page({ MemoirObjs.arc_page }, { MemoirVarBits.arceuus }, "A Dark Disposition", CoordGrid(1681, 3747, 0), { MemoirVarBits.diary_arc }),
        )

    override fun ScriptContext.startup() {
        val book = MemoirObjs.memoirs
        onHeldOpLabel(objTypes, book, "Reminisce") { reminisce() }
        onHeldOpLabel(objTypes, book, "Check") { check() }
        for (page in pages) {
            val type = HeldUEvents.Type::class.java
            if (eventBus.isClaimed(type, EventBus.composeLongKey(page.obj().id, book.id))) continue
            if (eventBus.isClaimed(type, EventBus.composeLongKey(book.id, page.obj().id))) continue
            onOpHeldU(page.obj(), book) { addPage(page) }
        }
        // Worn ops: wear_op1-5 are the five pages (worn ops 2-6), wear_op6 Check (worn op 7).
        for ((index, page) in pages.withIndex()) {
            val op = index + 2
            if (eventBus.isClaimed(WORN[op]!!, book.id)) continue
            val action: suspend ProtectedAccess.() -> Unit = { teleport(page) }
            when (op) {
                2 -> onOpWorn2(book) { action() }
                3 -> onOpWorn3(book) { action() }
                4 -> onOpWorn4(book) { action() }
                5 -> onOpWorn5(book) { action() }
                6 -> onOpWorn6(book) { action() }
            }
        }
        if (!eventBus.isClaimed(WORN[CHECK_OP]!!, book.id)) onOpWorn7(book) { check() }
    }

    private fun ProtectedAccess.has(page: Page): Boolean = player.vars[page.bit()] != 0

    private val ProtectedAccess.charges: Int
        get() = player.vars[MemoirVarBits.charges]

    private fun ProtectedAccess.addPage(page: Page) {
        if (has(page)) {
            mes("That page is already in the memoirs.") // Authored (not Wiki).
            return
        }
        invDel(inv, page.obj(), 1)
        VarPlayerIntMapSetter.set(player, page.bit(), 1)
        val max = pages.count { has(it) } * CHARGES_PER_PAGE
        VarPlayerIntMapSetter.set(player, MemoirVarBits.charges, (charges + CHARGES_PER_PAGE).coerceAtMost(max))
        mes("You add the page to Kharedst's memoirs.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.check() {
        val count = charges
        mes("Kharedst's memoirs have $count charge${if (count == 1) "" else "s"} left.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.reminisce() {
        val unlocked = pages.filter { has(it) }
        if (unlocked.isEmpty()) {
            mes("There are no pages in the memoirs to reminisce about.") // Authored (not Wiki).
            return
        }
        val page =
            if (unlocked.size == 1) {
                unlocked.single()
            } else {
                var picked: Page? = null
                startDialogue {
                    val labels = unlocked.map { it.title }
                    val index =
                        when (labels.size) {
                            2 -> choice2(labels[0], 0, labels[1], 1)
                            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
                            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
                            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
                        }
                    picked = unlocked[index]
                }
                picked ?: return
            }
        teleport(page)
    }

    private suspend fun ProtectedAccess.teleport(page: Page) {
        if (!has(page)) {
            mes("You haven't added that page to the memoirs.") // Authored (not Wiki).
            return
        }
        if (charges <= 0) {
            mes("Kharedst's memoirs have no charges left.") // Authored (not Wiki).
            return
        }
        if (AreaBlocks.teleportBlocked(player)) return
        // Wiki "Kharedst's memoirs": "Players cannot teleport past level 20 Wilderness."
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        VarPlayerIntMapSetter.set(player, MemoirVarBits.charges, charges - 1)
        anim(MemoirSeqs.teleport)
        spotanim(MemoirSpots.teleport, height = SPOT_HEIGHT)
        delay(TELEPORT_DELAY)
        telejumpNear(page.dest)
        resetAnim()
        spotanim(null)
        // Kourend & Kebos Medium: "Use Kharedst's memoirs to teleport to all five cities".
        vars[page.diary()] = 1
        if (pages.all { vars[it.diary()] != 0 }) diaries.complete(player, DiaryTask.KourendMemoirs)
    }

    private companion object {
        const val CHARGES_PER_PAGE = 20
        const val CHECK_OP = 7
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        val WORN =
            mapOf(
                2 to WornObjEvents.Op2::class.java,
                3 to WornObjEvents.Op3::class.java,
                4 to WornObjEvents.Op4::class.java,
                5 to WornObjEvents.Op5::class.java,
                6 to WornObjEvents.Op6::class.java,
                7 to WornObjEvents.Op7::class.java,
            )
    }
}

internal object MemoirObjs : ObjReferences() {
    val memoirs = find("veos_kharedsts_memoirs")
    val hos_page = find("veos_memoirs_hos_page")
    val pisc_page = find("veos_memoirs_pisc_page")
    val shay_page = find("veos_memoirs_shay_page")
    val lova_page = find("veos_memoirs_lova_page")
    val arc_page = find("veos_memoirs_arc_page")
}

internal object MemoirVarBits : VarBitReferences() {
    val charges = find("veos_memoir_charges")
    val hosidius = find("hosidius_page")
    val piscarilius = find("piscarilius_page")
    val shayzien = find("shayzien_page")
    val lovakengj = find("lovakengj_page")
    val arceuus = find("arceuus_page")
    val diary_hos = find("kourend_diary_hos_teleport")
    val diary_pisc = find("kourend_diary_pisc_teleport")
    val diary_shay = find("kourend_diary_shay_teleport")
    val diary_lova = find("kourend_diary_lova_teleport")
    val diary_arc = find("kourend_diary_arc_teleport")
}

internal object MemoirSeqs : SeqReferences() {
    val teleport = find("human_castteleport")
}

internal object MemoirSpots : SpotanimReferences() {
    val teleport = find("teleport_casting")
}
