package org.rsmod.content.quests.taleoftherighteous

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onApNpc2
import org.rsmod.api.script.onApNpcT
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.CLEANSED
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.COMPLETE
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.PRISON
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.SKELETON
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.STARTED
import org.rsmod.content.quests.taleoftherighteous.TaleOfTheRighteous.Companion.TALE_OF_THE_RIGHTEOUS
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.WeaponCategory
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Tale of the Righteous: the Library Historical Archive and the Tower of Magic prison.
 * - Archeio (Arceuus Library) teleports you to the archive (his "Yes please!" and his Teleport
 *   op); Istoria takes you back (her "How do I get out of here?" and her Teleport op). Their
 *   standard dialogue is from their Wiki pages; Pagida's quest branch teleports you to the prison.
 * - The prison (OSRS Wiki crystal, gate and skeleton pins): the strange device (one per player,
 *   spawned on arrival) slides along the lit cross in the floor when pushed (all the way, as the
 *   Quick guide says); attacking it fires its energy away from you. A crystal in that line is
 *   cleansed by the right style: yellow (1574,10196) magic, cyan (1574,10203) melee, magenta
 *   (1581,10203) ranged. All three open the cell gates (state 3); the carving by the skeleton in
 *   the cell is state 4. Leaving (the portal) or logging out resets the puzzle, as the Wiki warns.
 *
 * Authored (not Wiki): the puzzle's feedback messages and the device's limits. Simplified: no
 * beam graphics, ranged ammo isn't used up, an ice spell doesn't freeze the device; a cleansed
 * crystal shows white for a while to everyone (the prison isn't an instance here).
 */
class TotrPrison
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "tale_of_the_righteous") }
    private val archeioPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "archeio") }
    private val istoriaPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "istoria") }
    private val pagidaPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "pagida") }

    /** Each player's prison run: their device and the crystals they've cleansed. */
    private val puzzles = HashMap<Int, Puzzle>()

    private class Puzzle(val device: Npc) {
        val cleansed = HashSet<Crystal>()
    }

    private enum class Style {
        Melee,
        Ranged,
        Magic,
    }

    private class Crystal(val name: String, val coords: CoordGrid, val style: Style, val loc: () -> LocType)

    private val crystals =
        listOf(
            Crystal("yellow", CoordGrid(1574, 10196, 0), Style.Magic) { TotrLocs.crystal_yellow },
            Crystal("cyan", CoordGrid(1574, 10203, 0), Style.Melee) { TotrLocs.crystal_cyan },
            Crystal("magenta", CoordGrid(1581, 10203, 0), Style.Ranged) { TotrLocs.crystal_magenta },
        )

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, TotrNpcs.archeio) { talkArcheio(it) }
            forwardBase(npcTypes, TotrNpcs.istoria, TotrNpcs.istoria_vis)
            register(npcTypes, TotrNpcs.istoria_vis, TALE_OF_THE_RIGHTEOUS, wants = { inQuest() }) {
                talkIstoria(it, "During Tale of the Righteous")
            }
            default(npcTypes, TotrNpcs.istoria_vis) { talkIstoria(it, "Standard dialogue") }
            // The multinpc's 3-op form (akd 30-32) talks the same way.
            register(npcTypes, TotrNpcs.istoria_3op, TALE_OF_THE_RIGHTEOUS, wants = { inQuest() }) {
                talkIstoria(it, "During Tale of the Righteous")
            }
            default(npcTypes, TotrNpcs.istoria_3op) { talkIstoria(it, "Standard dialogue") }
            register(npcTypes, TotrNpcs.pagida, TALE_OF_THE_RIGHTEOUS, wants = { inQuest() }) { talkPagida(it) }
            default(npcTypes, TotrNpcs.pagida) { section(it, pagidaPage, "Standard dialogue") }
        }
        onOpNpc2(TotrNpcs.archeio) { toArchive() }
        // Istoria's base multinpc carries no ops: its Teleport (the 2op child's op 2) arrives here.
        onOpNpc2(TotrNpcs.istoria) { toLibrary() }

        onOpNpc1(TotrNpcs.device) { push(it.npc) }
        // Ranged attacks from a distance; melee walks up first (Ap -> Op), like combat.
        onApNpc2(TotrNpcs.device) {
            val style = attackStyle()
            if (style == Style.Ranged) attack(it.npc, style) else apRange(-1)
        }
        onOpNpc2(TotrNpcs.device) { attackStyle()?.let { style -> attack(it.npc, style) } }
        // The standard book's elemental combat spells (bound by component: the spell registry is
        // read at cast time, not at startup).
        for (component in TotrComponents.spells) {
            onApNpcT(TotrNpcs.device, component) {
                val spell = combatSpell(component)
                // The registry is always filled on the server (MagicSpellModule); a harness
                // without it casts without the rune check.
                if (spell != null && runes.attemptCast(player, spell) is CastResult.Failure) return@onApNpcT
                attack(it.npc, Style.Magic)
            }
        }

        for (gate in listOf(TotrLocs.gate_west, TotrLocs.gate_east)) {
            onLocOpLabel(locTypes, gate, "Open") { openGate(it) }
        }
        for (crystal in crystals) {
            onLocOpLabel(locTypes, crystal.loc(), "Inspect") { inspectCrystal(crystal) }
        }
        onLocOpLabel(locTypes, TotrLocs.crystal_white, "Inspect") {
            mes("The crystal has been cleansed.") // Authored (not Wiki).
        }
        onLocOpLabel(locTypes, TotrLocs.skeleton_hint, "Search") { searchSkeleton() }
        onLocOpLabel(locTypes, TotrLocs.skeleton, "Investigate") { investigateSkeleton() }
        onLocOpLabel(locTypes, TotrLocs.portal, "Enter") { leavePrison() }
        onHeldOpLabel(objTypes, TotrObjs.dusty_note, "Read") {
            startDialogue {
                // wiki: Transcript:Dusty note
                mesbox(
                    "Of all the traps in the Tower of Magic, this one has got to be the strangest. It's used " +
                        "to keep the cell gates locked, but it's like no lock I've ever seen. The crystals are the " +
                        "key. When all of them are cleansed, the gates will open. The strange device can be used to " +
                        "cleanse them, provided it is powered with the right kind of energy."
                )
            }
        }

        onPlayerLogin {
            placePrisonLocs()
            if (inPrison(player.coords)) setUpPuzzle(player)
        }
        onPlayerLogout { clearPuzzle(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.totrState

    private fun combatSpell(component: ComponentType): MagicSpell? =
        runCatching { spells.combatSpells() }.getOrNull()?.firstOrNull { it.component.packed == component.packed }

    private fun ProtectedAccess.inQuest(): Boolean = state in STARTED until COMPLETE

    /* Dialogue */

    private suspend fun ProtectedAccess.section(
        npc: Npc,
        source: QuestDialogue,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        val nodes = source.section(title)
        startDialogue(npc) { QuestDialogueRunner(hooks, TOTR_SPEAKERS).run(this, nodes) }
    }

    /* The archive */

    private suspend fun ProtectedAccess.talkArcheio(npc: Npc) {
        var go = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes please!" to { go = true }))
        commitOnClose({ if (go) toArchive() }) { section(npc, archeioPage, "Standard dialogue", hooks) }
    }

    // istoria.dialogue: the transcript marks "Goodbye." {{tact|above}}, but in-game it ends the chat
    // (the loop back to her menu was a bug): those options are `action end`.
    private suspend fun ProtectedAccess.talkIstoria(npc: Npc, title: String) {
        var leave = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes please." to { leave = true }))
        commitOnClose({ if (leave) toLibrary() }) { section(npc, istoriaPage, title, hooks) }
    }

    private suspend fun ProtectedAccess.talkPagida(npc: Npc) {
        var go = false
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is not an ironman:" to { true },
                        "If the player is an ironman:" to { false },
                    ),
                options = mapOf("Yes please." to { go = true }),
            )
        // "I don't know, what can you do for me?" -> above: his standard answer (after its
        // greeting, which this conversation already showed).
        val hooks =
            object : QuestDialogueHooks by base {
                override fun takesOver(tag: String): Boolean = tag == "above" || base.takesOver(tag)

                override suspend fun Dialogue.onAction(tag: String) {
                    if (tag == "above") {
                        QuestDialogueRunner(base, TOTR_SPEAKERS).run(this, pagidaPage.section("Standard dialogue").drop(1))
                    } else {
                        with(base) { onAction(tag) }
                    }
                }
            }
        commitOnClose({ if (go) toPrison() }) { section(npc, pagidaPage, "During Tale of the Righteous", hooks) }
    }

    private fun ProtectedAccess.toArchive() {
        clearPuzzle(player)
        telejumpNear(ARCHIVE_ARRIVAL, radius = 1)
    }

    private fun ProtectedAccess.toLibrary() {
        telejumpNear(LIBRARY_ARRIVAL, radius = 1)
    }

    /* The prison */

    private fun ProtectedAccess.toPrison() {
        if (state == STARTED) player.setTotrState(PRISON)
        telejumpNear(PRISON_ARRIVAL, radius = 1)
        placePrisonLocs()
        setUpPuzzle(player)
    }

    private fun ProtectedAccess.leavePrison() {
        clearPuzzle(player)
        telejumpNear(ARCHIVE_ARRIVAL, radius = 1)
    }

    private fun inPrison(coords: CoordGrid): Boolean =
        coords.level == 0 && coords.x in PRISON_X && coords.z in PRISON_Z

    /** The cell gates and the crystals aren't in the map (the prison is an instance in OSRS). */
    private fun placePrisonLocs() {
        place(GATE_WEST, TotrLocs.gate_west, LocShape.WallStraight, LocAngle.South)
        place(GATE_EAST, TotrLocs.gate_east, LocShape.WallStraight, LocAngle.South)
        for (crystal in crystals) {
            if (locRepo.findExact(crystal.coords, TotrLocs.crystal_white) != null) continue
            place(crystal.coords, crystal.loc(), LocShape.CentrepieceStraight, LocAngle.West)
        }
    }

    private fun place(at: CoordGrid, type: LocType, shape: LocShape, angle: LocAngle) {
        if (locRepo.findExact(at, type) != null) return
        locRepo.add(at, type, Int.MAX_VALUE, angle, shape)
    }

    private fun setUpPuzzle(player: Player) {
        clearPuzzle(player)
        val device = Npc(npcTypes[TotrNpcs.device], DEVICE_START)
        npcRepo.add(device, DEVICE_TICKS)
        puzzles[player.uid.packed] = Puzzle(device)
    }

    private fun clearPuzzle(player: Player) {
        val puzzle = puzzles.remove(player.uid.packed) ?: return
        if (puzzle.device.isSlotAssigned) npcRepo.del(puzzle.device, Int.MAX_VALUE)
    }

    /** Which side of the 2x2 [device] [from] is on, as a step from the device towards it. */
    private fun sideOf(device: Npc, from: CoordGrid): Pair<Int, Int> {
        val x = device.coords.x
        val z = device.coords.z
        return when {
            from.z > z + 1 -> 0 to 1
            from.z < z -> 0 to -1
            from.x < x -> -1 to 0
            else -> 1 to 0
        }
    }

    /** The lit cross: along z 10199 for x 1574-1580, along x 1577 for z 10196-10202 (sw tile). */
    private fun onTrack(coords: CoordGrid): Boolean =
        (coords.z == DEVICE_START.z && coords.x in TRACK_X) || (coords.x == DEVICE_START.x && coords.z in TRACK_Z)

    private suspend fun ProtectedAccess.push(device: Npc) {
        val puzzle = puzzles[player.uid.packed]
        if (puzzle == null || puzzle.device !== device) {
            mes("The device won't budge.") // Authored (not Wiki).
            return
        }
        val (sx, sz) = sideOf(device, player.coords)
        var dest = device.coords
        while (onTrack(dest.translate(-sx, -sz))) dest = dest.translate(-sx, -sz)
        if (dest == device.coords) {
            mes("The device won't move any further that way.") // Authored (not Wiki).
            return
        }
        anim(TotrSeqs.push)
        delay(1)
        device.teleport(collision, dest)
        device.spawnCoords = dest
    }

    /** The player's weapon's combat style for the device (fists don't work). */
    private fun ProtectedAccess.attackStyle(): Style? {
        val weapon = objTypes.getOrNull(player.righthand)
        val category = WeaponCategory.getOrUnarmed(weapon?.weaponCategory)
        return when (category) {
            WeaponCategory.Unarmed -> {
                mes("You need a weapon to attack the device.") // Authored (not Wiki).
                null
            }
            WeaponCategory.Bow,
            WeaponCategory.Crossbow -> {
                if (player.quiver == null) {
                    mes("There is no ammo left in your quiver.") // Authored (not Wiki).
                    null
                } else {
                    Style.Ranged
                }
            }
            WeaponCategory.Thrown,
            WeaponCategory.Chinchompas -> Style.Ranged
            else -> Style.Melee
        }
    }

    private fun ProtectedAccess.attack(device: Npc, style: Style) {
        val puzzle = puzzles[player.uid.packed]
        if (puzzle == null || puzzle.device !== device) return
        faceSquare(device.coords)
        val (sx, sz) = sideOf(device, player.coords)
        // The energy leaves the device on the side away from you.
        val dx = -sx
        val dz = -sz
        val x = device.coords.x
        val z = device.coords.z
        val hit =
            crystals.firstOrNull { c ->
                when {
                    dz > 0 -> c.coords.z > z + 1 && c.coords.x in x..x + 1
                    dz < 0 -> c.coords.z < z && c.coords.x in x..x + 1
                    dx > 0 -> c.coords.x > x + 1 && c.coords.z in z..z + 1
                    else -> c.coords.x < x && c.coords.z in z..z + 1
                }
            }
        when {
            hit == null -> mes("The device's energy fizzles out.") // Authored (not Wiki).
            hit in puzzle.cleansed -> mes("The ${hit.name} crystal has already been cleansed.") // Authored (not Wiki).
            hit.style != style -> mes("The ${hit.name} crystal doesn't react to that kind of energy.") // Authored (not Wiki).
            else -> cleanse(puzzle, hit)
        }
    }

    private fun ProtectedAccess.cleanse(puzzle: Puzzle, crystal: Crystal) {
        puzzle.cleansed += crystal
        val loc = locRepo.findExact(crystal.coords, crystal.loc())
        if (loc != null) locRepo.change(loc, TotrLocs.crystal_white, CRYSTAL_WHITE_TICKS)
        mes("The ${crystal.name} crystal turns white.") // Authored (not Wiki).
        if (puzzle.cleansed.size == crystals.size) {
            if (state == PRISON) player.setTotrState(CLEANSED)
            mes("You hear the cell gates unlock.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.inspectCrystal(crystal: Crystal) {
        val puzzle = puzzles[player.uid.packed]
        if (puzzle != null && crystal in puzzle.cleansed) {
            mes("The crystal has been cleansed.") // Authored (not Wiki).
        } else {
            mes("The ${crystal.name} crystal pulses with a strange power.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.openGate(gate: org.rsmod.game.loc.BoundLocInfo) {
        val inCell = player.coords.z >= GATE_WEST.z
        val unlocked = state >= CLEANSED || puzzles[player.uid.packed]?.cleansed?.size == crystals.size
        if (!inCell && !unlocked) {
            mes("The cell gates just won't budge. They seem to be bound by a strange power.")
            return
        }
        passThroughWall(gate)
    }

    private fun ProtectedAccess.searchSkeleton() {
        if (state >= SKELETON || invTotal(inv, TotrObjs.dusty_note) > 0 || inv.isFull()) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        invAdd(inv, TotrObjs.dusty_note)
        mes("You find a dusty note.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.investigateSkeleton() {
        if (state < CLEANSED) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        if (state == CLEANSED) player.setTotrState(SKELETON)
        startDialogue {
            QuestDialogueRunner(SimpleQuestHooks(), TOTR_SPEAKERS).run(this, dialogue.section("Investigating the skeleton"))
        }
    }

    private companion object {
        /** Archeio's arrival in the archive (its south passage) and back by Archeio. */
        val ARCHIVE_ARRIVAL = CoordGrid(1551, 10214, 0)
        val LIBRARY_ARRIVAL = CoordGrid(1625, 3807, 0)
        /** By the portal in the prison's east arm. */
        val PRISON_ARRIVAL = CoordGrid(1588, 10200, 0)
        /** OSRS Wiki pin x:1578,y:10200 for the 2x2 device (its south-west tile). */
        val DEVICE_START = CoordGrid(1577, 10199, 0)
        val TRACK_X = 1574..1580
        val TRACK_Z = 10196..10202
        val GATE_WEST = CoordGrid(1577, 10209, 0)
        val GATE_EAST = CoordGrid(1578, 10209, 0)
        val PRISON_X = 1563..1592
        val PRISON_Z = 10185..10215
        const val DEVICE_TICKS = 6000
        const val CRYSTAL_WHITE_TICKS = 500
    }
}
