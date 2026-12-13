package org.rsmod.content.quests.grimtales

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.grimtales.GrimTales.Companion.COMPLETE
import org.rsmod.content.quests.grimtales.GrimTales.Companion.ITEMS
import org.rsmod.content.quests.grimtales.GrimTalesTower.Companion.TOLD
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Grim Tales part 3: Miazrqa's pendant and Rupert's helmet (Wiki walkthrough, Transcript; Quest
 * Helper `grim_dwarfquest` 20 / 25, `grim_pianotrack`, `grim_piano_used`, `grim_head_found`,
 * `grim_have_pendant`, `grim_dwarf_vis`).
 *
 * Miazrqa (guess "second-cousin, twice removed") sends you for the pendant (20) and gives a spare
 * witch's door key. The basement grand piano opens to upper E-F-E-D-C, lower A-E-G-A; its
 * compartment holds the to-do list, the recipe and two shrunk ogleroots (Wiki). Ogleroot + tarromin
 * (unf) makes Shrink-me-quick; drunk in the house's south room it shrinks you into the mouse hole.
 * Five sets of nails lead to the pendant; the north-east grate grows you back (needs a new potion).
 * Miazrqa takes the pendant (25) and frees Rupert (`grim_dwarf_vis`), who gives his helmet.
 *
 * Authored: a wrong piano note restarts the tune; taking the pendant grows you back in the south
 * room (the Wiki does not say how you leave the hole); landing tiles beside each set of nails.
 */
class GrimTalesPendant
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GrimTales::class.java, "grimtales") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, GtpNpcs.miazrqa, GRIM_TALES, wants = { state in ITEMS until COMPLETE }) { talkMiazrqa(it) }
            register(npcTypes, GtpNpcs.rupert, GRIM_TALES, wants = { state in ITEMS until COMPLETE }) { talkRupertFreed(it) }
        }
        GrimTalesHooks.rupertInTower = { rupertInTower() }
        onLocOpLabel(locTypes, GtpLocs.piano_closed, "Play") { openPiano() }
        onLocOpLabel(locTypes, GtpLocs.piano_open, "Play") { openPiano() }
        onLocOpLabel(locTypes, GtpLocs.piano_open, "Search") { searchPiano() }
        for ((i, key) in GtpComponents.keys.withIndex()) onIfModalButton(key) { pressKey(i) }
        onOpHeldU(GtpObjs.tarromin_unf, GtpObjs.ogleroot) { mixPotion() }
        onOpHeld1(GtpObjs.shrink_potion) { drinkPotion() }
        for (nails in GtpLocs.nails_up) onLocOpLabel(locTypes, nails, "Climb-up") { climbNails(it.coords, +1) }
        for (nails in GtpLocs.nails_down) onLocOpLabel(locTypes, nails, "Climb-down") { climbNails(it.coords, -1) }
        for (grate in GtpLocs.grates) onLocOpLabel(locTypes, grate, "Enter") { growBack() }
        onLocOpLabel(locTypes, GtpLocs.pendant, "Take") { takePendant() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(GRIM_TALES)

    private fun speakers() =
        mapOf(
            "Miazrqa" to npcTypes[GtpNpcs.miazrqa],
            "Rupert the Beard" to npcTypes[GtpNpcs.rupert_visible],
            "Rupert" to npcTypes[GtpNpcs.rupert_visible],
        )

    /* Miazrqa */

    private suspend fun ProtectedAccess.talkMiazrqa(npc: Npc) {
        restorePendant()
        val quest = vars[GtpVarBits.dwarfquest]
        when {
            state > ITEMS || quest >= PENDANT_GIVEN -> runQuestSection(npc, dialogue, "Talking to Miazrqa again", speakers = speakers())
            quest >= ASKED && GtpObjs.pendant in inv -> returnPendant(npc)
            quest >= ASKED -> runQuestSection(npc, dialogue, "Talking to Miazrqa again before leaving", keyHooks(), speakers())
            quest >= TOLD -> runQuestSection(npc, dialogue, "Looking for Miazrqa's pendant", keyHooks(), speakers())
            else -> GrimTalesHooks.miazrqaEarly(this, npc)
        }
    }

    private fun ProtectedAccess.keyHooks(): SimpleQuestHooks {
        val access = this
        var hadKey = false
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player doesn't own the Door key" to { !hadKey },
                    "If the player already has the key" to { hadKey },
                ),
            options =
                mapOf(
                    "Your first-cousin, once removed?" to { access.asked() },
                    "Your second-cousin, once removed?" to { access.asked() },
                    "Your first-cousin, twice removed?" to { access.asked() },
                    "Your second-cousin, twice removed?" to { access.asked() },
                    "I need a key for the house." to {
                        hadKey = GtpObjs.door_key in access.inv || GtpObjs.door_key in access.bank
                        if (!hadKey) access.invAddOrDrop(objRepo, GtpObjs.door_key)
                    },
                ),
        )
    }

    /** Every cousin guess leads into the pendant request (the wrong ones are corrected first). */
    private fun ProtectedAccess.asked() {
        if (vars[GtpVarBits.dwarfquest] < ASKED) vars[GtpVarBits.dwarfquest] = ASKED
    }

    /** A destroyed or lost pendant can be fetched again (the nook shows it while this is 0). */
    private fun ProtectedAccess.restorePendant() {
        val lost = GtpObjs.pendant !in inv && GtpObjs.pendant !in bank
        if (vars[GtpVarBits.have_pendant] == 1 && lost && vars[GtpVarBits.dwarfquest] < PENDANT_GIVEN) {
            vars[GtpVarBits.have_pendant] = 0
        }
    }

    private suspend fun ProtectedAccess.returnPendant(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "You hand over the pendant." to {
                            if (GtpObjs.pendant in inv) invDel(inv, GtpObjs.pendant, 1)
                            vars[GtpVarBits.dwarfquest] = PENDANT_GIVEN
                            false
                        }
                    ),
                actions = mapOf("(Rupert comes out of the tower.)" to { vars[GtpVarBits.dwarf_vis] = 1 }),
            )
        // The pendant is gone at its box, so Rupert's come-out follows even if the chat is closed.
        commitOnClose({
            if (vars[GtpVarBits.dwarfquest] == PENDANT_GIVEN) {
                vars[GtpVarBits.dwarf_vis] = 1
                vars[GtpVarBits.dwarf_vis_tower] = 0
                vars[GtpVarBits.beard_climb] = 0
            }
        }) {
            runQuestSection(npc, dialogue, "Returning Miazrqa's pendant", hooks, speakers())
        }
    }

    /* Rupert */

    private suspend fun ProtectedAccess.rupertInTower() {
        val section =
            when {
                vars[GtpVarBits.dwarfquest] < ASKED -> "Speaking to Rupert again (2)"
                GtpObjs.pendant in inv -> "Talking to Rupert the Beard before handing the pendant"
                else -> "Talking to Rupert before looking for Miazrqa's pendant"
            }
        runQuestSection(null, dialogue, section, speakers = speakers())
    }

    private suspend fun ProtectedAccess.talkRupertFreed(npc: Npc) {
        val owned = GtpObjs.helmet in inv || GtpObjs.helmet in bank || vars[GtpVarBits.given_helmet] == 1
        if (owned || state > ITEMS) {
            runQuestSection(npc, dialogue, "Rupert's response", speakers = speakers())
            return
        }
        val hooks = SimpleQuestHooks(actions = mapOf("(Player automatically walks up to Rupert after the cutscene.)" to {}))
        runQuestSection(npc, dialogue, "Speaking with Rupert", hooks, speakers())
        if (GtpObjs.helmet !in inv) invAddOrDrop(objRepo, GtpObjs.helmet)
    }

    /* The piano */

    private fun ProtectedAccess.openPiano() {
        vars[GtpVarBits.pianotrack] = 0
        ifOpenMainModal(GtpInterfaces.piano)
    }

    private suspend fun ProtectedAccess.pressKey(key: Int) {
        if (vars[GtpVarBits.piano_used] == 1) return
        val track = vars[GtpVarBits.pianotrack]
        if (vars[GtpVarBits.dwarfquest] < ASKED || TUNE[track] != key) {
            vars[GtpVarBits.pianotrack] = if (TUNE[0] == key) 1 else 0
            return
        }
        if (track + 1 < TUNE.size) {
            vars[GtpVarBits.pianotrack] = track + 1
            return
        }
        vars[GtpVarBits.pianotrack] = 0
        vars[GtpVarBits.piano_used] = 1
        ifClose()
        mesbox("A compartment opens in the piano. It looks like you found the right tune.")
    }

    private suspend fun ProtectedAccess.searchPiano() {
        if (vars[GtpVarBits.head_found] == 0) {
            runQuestSection(null, dialogue, "Searching the piano", SimpleQuestHooks(actions = mapOf("" to {})))
            invAddOrDrop(objRepo, GtpObjs.todo_list)
            invAddOrDrop(objRepo, GtpObjs.recipe)
            invAddOrDrop(objRepo, GtpObjs.ogleroot, OGLEROOTS)
            vars[GtpVarBits.head_found] = 1
            return
        }
        runQuestSection(null, dialogue, "Searching the piano again")
    }

    /* The potion and the mouse hole */

    private suspend fun ProtectedAccess.mixPotion() {
        if (GtpObjs.tarromin_unf !in inv || GtpObjs.ogleroot !in inv) return
        invDel(inv, GtpObjs.tarromin_unf, 1)
        invDel(inv, GtpObjs.ogleroot, 1)
        invAddOrDrop(objRepo, GtpObjs.shrink_potion)
        runQuestSection(null, dialogue, "Mixing the potions")
    }

    private suspend fun ProtectedAccess.drinkPotion() {
        val c = player.coords
        val inSouthRoom = c.level == 0 && c.x in SOUTH_ROOM_X && c.z in SOUTH_ROOM_Z
        if (!inSouthRoom || state != ITEMS || vars[GtpVarBits.dwarfquest] < ASKED) {
            // Authored (not Wiki).
            mes("You'd better not drink that here; it's for getting into the mouse hole in the witch's house.")
            return
        }
        restorePendant()
        runQuestSection(null, dialogue, "Drinking the shrink potion")
        invDel(inv, GtpObjs.shrink_potion, 1)
        telejump(walkableNear(MAZE_START))
    }

    private fun ProtectedAccess.climbNails(at: CoordGrid, dir: Int) {
        telejump(walkableNear(CoordGrid(at.x, at.z, at.level + dir)))
    }

    private suspend fun ProtectedAccess.growBack() {
        // Authored (not Wiki).
        mesbox("You squeeze through the grate and feel yourself growing back to full size!")
        telejump(SOUTH_ROOM)
    }

    private suspend fun ProtectedAccess.takePendant() {
        if (vars[GtpVarBits.have_pendant] == 1) return
        runQuestSection(null, dialogue, "Taking the pendant")
        invAddOrDrop(objRepo, GtpObjs.pendant)
        vars[GtpVarBits.have_pendant] = 1
        // Authored (not Wiki).
        mesbox("The shrinking potion wears off and you find yourself back in the witch's house.")
        telejump(SOUTH_ROOM)
    }

    private fun walkableNear(c: CoordGrid): CoordGrid {
        for (r in 0..3) {
            for (dx in -r..r) for (dz in -r..r) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                val x = c.x + dx
                val z = c.z + dz
                if (!collision.isZoneAllocated(x, z, c.level)) continue
                if (collision[x, z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0) {
                    return CoordGrid(x, z, c.level)
                }
            }
        }
        return c
    }

    companion object {
        const val ASKED = 20
        const val PENDANT_GIVEN = 25
        const val OGLEROOTS = 2

        /** Upper E-F-E-D-C, lower A-E-G-A, as indices into [GtpComponents.keys]. */
        val TUNE = intArrayOf(0, 1, 0, 2, 3, 4, 5, 6, 4)

        val SOUTH_ROOM_X = 2901..2907
        val SOUTH_ROOM_Z = 3466..3468
        val SOUTH_ROOM = CoordGrid(2903, 3467, 0)
        /** Beside the mouse hole (2275,5527-5529) in the first mouse room. */
        val MAZE_START = CoordGrid(2276, 5528, 0)
    }
}

internal object GtpNpcs : NpcReferences() {
    val miazrqa = find("grim_miazrqa")
    val rupert = find("grim_rupert")
    val rupert_visible = find("grim_rupert_visible")
}

internal object GtpObjs : ObjReferences() {
    val pendant = find("grim_pendant")
    val helmet = find("grim_helmet")
    val door_key = find("witches_doorkey")
    val todo_list = find("grim_witch_todolist")
    val recipe = find("grim_shrink_recipe")
    val ogleroot = find("grim_turnip")
    val tarromin_unf = find("tarrominvial")
    val shrink_potion = find("grim_shrinking_potion")
}

internal object GtpLocs : LocReferences() {
    val piano_closed = find("grim_piano_closed")
    val piano_open = find("grim_piano_open")
    val nails_up = listOf(find("grim_mouse_hole_wall_climb_up"))
    val nails_down = listOf(find("grim_mouse_hole_wall_climb_down"))
    val grates = listOf(find("grim_mouse_grate_left"), find("grim_mouse_grate_mid"), find("grim_mouse_grate_right"))
    val pendant = find("grim_pendant")
}

internal object GtpInterfaces : InterfaceReferences() {
    val piano = find("grim_piano")
}

internal object GtpComponents : ComponentReferences() {
    /** E, F, D, C (upper) then A, E, G (lower): the notes the tune uses. */
    val keys = listOf("ue", "uf", "ud", "uc", "la", "le", "lg").map { find("grim_piano:$it") }
}

internal object GtpVarBits : VarBitReferences() {
    val dwarfquest = find("grim_dwarfquest")
    val dwarf_vis = find("grim_dwarf_vis")
    val dwarf_vis_tower = find("grim_dwarf_vis_tower")
    val pianotrack = find("grim_pianotrack")
    val piano_used = find("grim_piano_used")
    val head_found = find("grim_head_found")
    val have_pendant = find("grim_have_pendant")
    val given_helmet = find("grim_given_helmet")
    val beard_climb = find("grim_beard_climb")
}
