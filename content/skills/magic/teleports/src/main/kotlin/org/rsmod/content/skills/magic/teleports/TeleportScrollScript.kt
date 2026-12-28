package org.rsmod.content.skills.magic.teleports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Teleport scrolls (OSRS Wiki "Teleport scrolls" and each scroll's page): the eleven Treasure Trails
 * scrolls and the drops with one destination (Zul-andra, Key master, Watson, Spider cave, Guthixian
 * temple, Chasm). "Teleport" uses one scroll up and lands on the page's {{Map}}: within its square's
 * r (2), within 1 of a polygon's middle (Spider cave, Guthixian temple), on a pin (Chasm). The quest
 * scrolls refuse with the Wiki's message and keep the scroll, behind [Feature.QuestGates].
 *
 * The animation is the cache's scroll teleport (seq teleport_scroll_open, spotanim
 * telescroll_teleport); its timing is the tablets' (3 ticks), authored. Above level 20 Wilderness
 * refused, as every teleport ([WildernessLevel]). Not here: Revenant cave (three destinations and a
 * Config op), Colossal wyrm (needs a Varlamore visit flag nothing keeps yet), Ardeaglais, and the
 * master scroll book.
 */
class TeleportScrollScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        for (scroll in ScrollData.all) {
            if (!onOpHeldLabel(objTypes, scroll.obj, TELEPORT) { read(scroll) }) {
                logger.warn { "Teleport scrolls: ${scroll.obj.internalName} has no \"$TELEPORT\" op." }
            }
        }
    }

    private suspend fun ProtectedAccess.read(scroll: Scroll) {
        if (AreaBlocks.teleportBlocked(player)) return
        // Wiki "Wilderness": no scroll above level 20; refused before the scroll is used up.
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        val gate = scroll.gate
        if (gate != null && player.isFeatureOn(Feature.QuestGates) && !gate.done(player)) {
            mes(gate.message)
            return
        }
        val slot = inv.indices.firstOrNull { inv[it]?.id == scroll.obj.id } ?: return
        if (!invDel(inv, scroll.obj, count = 1, slot = slot).success) return
        anim(ScrollSeqs.read)
        spotanim(ScrollSpots.teleport)
        delay(TELEPORT_DELAY)
        resetAnim()
        spotanim(null)
        telejumpNear(scroll.dest, radius = scroll.radius)
    }

    private companion object {
        const val TELEPORT = "Teleport"
        const val TELEPORT_DELAY = 3
    }
}

internal class ScrollGate(val message: String, val done: (Player) -> Boolean)

internal class Scroll(val obj: ObjType, val dest: CoordGrid, val gate: ScrollGate? = null, val radius: Int = 2)

internal object ScrollData {
    // The quests' completion (tools/quest-check/quest_end_states.tsv): Lunar Diplomacy 190, Priest in
    // Peril 60, Tai Bwo Wannai Trio 6, Regicide 15, Cabin Fever 140, While Guthix Sleeps 900.
    private val lunar = ScrollGate("You need to complete the Lunar Diplomacy quest before you can reach the island.") {
        it.vars[ScrollVarBits.lunar_diplomacy] >= 190
    }
    private val mortton =
        ScrollGate("You must speak to Drezel after completing the Priest in Peril quest before you can teleport to Mort'ton") {
            it.vars[ScrollVarps.priest_in_peril] >= 60
        }
    private val taibwo = ScrollGate("You need to complete the Tai Bwo Wannai Trio quest before you can teleport to the jungle.") {
        it.vars[ScrollVarps.tai_bwo_wannai_trio] >= 6
    }
    private val tirannwn = ScrollGate("You need to complete the Regicide quest before you can teleport to Tirannwn.") {
        it.vars[ScrollVarps.regicide] >= 15
    }
    private val mosles = ScrollGate("You need to complete the Cabin Fever quest before you can teleport to Mos Le'harmless.") {
        it.vars[ScrollVarps.cabin_fever] >= 140
    }
    private val zulandra = ScrollGate("You need to complete the Regicide quest before you can teleport to Zul-Andra.") {
        it.vars[ScrollVarps.regicide] >= 15
    }
    private val spider_cave =
        ScrollGate("You must speak to Drezel after completing the Priest in Peril quest before you can teleport to the Spider Cave.") {
            it.vars[ScrollVarps.priest_in_peril] >= 60
        }
    private val guthixian_temple =
        ScrollGate("You need to complete the While Guthix Sleeps quest before you can teleport to Ancient Guthixian Temple.") {
            it.vars[ScrollVarBits.while_guthix_sleeps] >= 900
        }

    /** Each scroll's Wiki page {{Map}}. */
    val all: List<Scroll> by lazy {
        val o = ScrollObjs
        listOf(
            Scroll(o.nardah, CoordGrid(3419, 2917, 0)),
            Scroll(o.digsite, CoordGrid(3325, 3412, 0)),
            Scroll(o.feldip, CoordGrid(2541, 2925, 0)),
            Scroll(o.lunar_isle, CoordGrid(2094, 3913, 0), lunar),
            Scroll(o.mortton, CoordGrid(3488, 3288, 0), mortton),
            Scroll(o.pest_control, CoordGrid(2658, 2659, 0)),
            Scroll(o.piscatoris, CoordGrid(2339, 3649, 0)),
            Scroll(o.tai_bwo_wannai, CoordGrid(2789, 3066, 0), taibwo),
            Scroll(o.iorwerth_camp, CoordGrid(2194, 3258, 0), tirannwn),
            Scroll(o.mos_le_harmless, CoordGrid(3701, 2996, 0), mosles),
            Scroll(o.lumberyard, CoordGrid(3302, 3487, 0)),
            Scroll(o.zul_andra, CoordGrid(2196, 3056, 0), zulandra),
            Scroll(o.key_master, CoordGrid(1310, 1250, 0)),
            Scroll(o.watson, CoordGrid(1645, 3580, 0)),
            // Polygons 3657..3660 x 3402..3405 and 4062..4065 x 4556..4559: their middle, radius 1.
            Scroll(o.spider_cave, CoordGrid(3658, 3403, 0), spider_cave, radius = 1),
            Scroll(o.guthixian_temple, CoordGrid(4063, 4557, 0), guthixian_temple, radius = 1),
            Scroll(o.chasm, CoordGrid(1439, 10076, 0), radius = 0),
        )
    }
}

internal object ScrollObjs : ObjReferences() {
    val nardah = find("teleportscroll_nardah")
    val digsite = find("teleportscroll_digsite")
    val feldip = find("teleportscroll_feldip")
    val lunar_isle = find("teleportscroll_lunarisle")
    val mortton = find("teleportscroll_mortton")
    val pest_control = find("teleportscroll_pestcontrol")
    val piscatoris = find("teleportscroll_piscatoris")
    val tai_bwo_wannai = find("teleportscroll_taibwo")
    val iorwerth_camp = find("teleportscroll_elf")
    val mos_le_harmless = find("teleportscroll_mosles")
    val lumberyard = find("teleportscroll_lumberyard")
    val zul_andra = find("teleportscroll_zulandra")
    val key_master = find("teleportscroll_cerberus")
    val watson = find("teleportscroll_watson")
    val spider_cave = find("teleportscroll_spidercave")
    val guthixian_temple = find("teleportscroll_guthixian_temple")
    val chasm = find("teleportscroll_chasmoffire")
}

internal object ScrollSeqs : SeqReferences() {
    val read = find("teleport_scroll_open")
}

internal object ScrollSpots : SpotanimReferences() {
    val teleport = find("telescroll_teleport")
}

internal object ScrollVarps : VarpReferences() {
    val priest_in_peril = find("priestperil")
    val tai_bwo_wannai_trio = find("tbwt_main")
    val regicide = find("regicide_quest")
    val cabin_fever = find("fever_quest")
}

internal object ScrollVarBits : VarBitReferences() {
    val lunar_diplomacy = find("lunar_quest_main")
    val while_guthix_sleeps = find("wgs")
}
