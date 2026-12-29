package org.rsmod.content.quests.godwars

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.trollstronghold.TrollStronghold
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The God Wars Dungeon's way in and its four god wings (OSRS Wiki "God Wars Dungeon", "Hole (God
 * Wars Dungeon)", "Boulder (God Wars Dungeon)", "Little crack", "Knight (Sir Gerry)", "Big door
 * (Bandos' Stronghold)", "Pillar (God Wars Dungeon)", "Rock (God Wars Dungeon)", "Ice bridge",
 * "Altar (God Wars Dungeon)", "Crate (Armadyl's Eyrie)", "Big door (God Wars Dungeon)").
 *
 * - Entrance: the boulder (60 Strength) or the little crack (60 Agility); then Sir Gerry must be
 *   spoken to once (he hands over his notes and dies: `godwars_palladin2`), and a rope tied to the
 *   hole once (`godwars_entrance_rope`).
 * - Wings (requirements not boostable unless stated): Bandos' big door, 70 Strength + a hammer
 *   (leaving needs neither); Armadyl's pillar, 70 Ranged + a crossbow and mith grapple equipped
 *   (the crate inside gives a spare); Saradomin's two rocks, 70 Agility each use and a rope tied
 *   once each (`godwars_saradomin_rope1/2`); Zamorak's ice bridge, 70 Hitpoints (boostable),
 *   prayer drained to 0 on the way in.
 * - The generals' big doors: no kill-count essence (Ryan's boss rule: no per-entry cost), the
 *   chambers are shared (no private instances; the private door variant is never shown).
 * - Altars: Pray restores prayer to its base plus one per worn item of that god, once every 10
 *   minutes and not in combat; Teleport puts the player outside the chamber's door, in combat too.
 * - [GodWarsTolerance]: a god's followers leave alone a player wearing one of the god's items.
 *
 * Not built: Sir Tiffy taking the notes, kill-count essence (not needed with no door cost), Nex.
 */
public class GodWarsDungeon
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val gerryDialogue by lazy { QuestDialogue.load(GodWarsDungeon::class.java, "sir_gerry") }

    private val speakers: Map<String, NpcType> by lazy { mapOf("Knight" to GodWarsNpcs.dying_knight) }

    // transient: the altars' 10-minute recharge, per player (uuid); a restart resets it (Authored).
    private val altarUsed = HashMap<Long, Int>()

    override fun ScriptContext.startup() {
        GodWarsTolerance.register(npcTypes, objTypes)

        onLocOpLabel(locTypes, GodWarsLocs.boulder, "Move") { boulder() }
        onLocOpLabel(locTypes, GodWarsLocs.little_crack, "Crawl-through") { crack(it) }
        onNpcOpLabel(npcTypes, GodWarsNpcs.dying_knight, "Talk-to") { gerry(it) }
        onLocOpLabel(locTypes, GodWarsLocs.dead_knight, "Search") { searchKnight() }
        onLocOpLabel(locTypes, GodWarsLocs.hole_tie, "Tie-rope") { tieHole() }
        onLocOpLabel(locTypes, GodWarsLocs.hole_down, "Climb-down") { telejump(ROPE_BOTTOM) }
        onLocOpLabel(locTypes, GodWarsLocs.entrance_rope, "Climb") { telejump(HOLE_TOP) }

        onLocOpLabel(locTypes, GodWarsLocs.bandos_door, "Open") { bandosDoor() }
        onLocOpLabel(locTypes, GodWarsLocs.grapple_pillar, "Grapple") { grapple() }
        // The pillar stands across the gap: the grapple fires from the ledge, out of op reach (the
        // op alone never fired; GodWarsDungeonTest step 23, CI 48157777568).
        onApLoc1(GodWarsLocs.grapple_pillar) { if (isWithinApRange(it.loc, GRAPPLE_REACH)) grapple() }
        onLocOpLabel(locTypes, GodWarsLocs.crate, "Search") { crate() }
        onLocOpLabel(locTypes, GodWarsLocs.rock_tie1, "Tie-rope") { tieRock(GodWarsVarBits.saradomin_rope1) }
        onLocOpLabel(locTypes, GodWarsLocs.rock_tie2, "Tie-rope") { tieRock(GodWarsVarBits.saradomin_rope2) }
        onLocOpLabel(locTypes, GodWarsLocs.rock_down1, "Climb-down") { rock(ROCK1_BOTTOM) }
        onLocOpLabel(locTypes, GodWarsLocs.rock_down2, "Climb-down") { rock(ROCK2_BOTTOM) }
        onLocOpLabel(locTypes, GodWarsLocs.rock_up1, "Climb-up") { rock(ROCK1_TOP) }
        onLocOpLabel(locTypes, GodWarsLocs.rock_up2, "Climb-up") { rock(ROCK2_TOP) }
        onLocOpLabel(locTypes, GodWarsLocs.ice_bridge, "Climb-off") { iceBridge(it) }

        onLocOpLabel(locTypes, GodWarsLocs.general_door, "Open") { generalDoor(it) }
        onLocOpLabel(locTypes, GodWarsLocs.general_door, "Peek") { peek(it) }
        for (chamber in Chamber.entries) {
            val altar = chamber.altar()
            onLocOpLabel(locTypes, altar, "Pray") { pray(chamber) }
            onLocOpLabel(locTypes, altar, "Teleport") { telejump(chamber.outside) }
        }
    }

    /* The way in */

    private suspend fun ProtectedAccess.boulder() {
        if (!entranceUnlocked()) return
        if (player.statBase(stats.strength) < 60) {
            // Authored (not Wiki): the Wiki gives the level, not the message.
            mes("You need a Strength level of 60 to move this boulder.")
            return
        }
        delay(1)
        telejump(if (player.coords.z <= BOULDER.z) BOULDER_NORTH else BOULDER_SOUTH)
    }

    /**
     * Wiki: the entrance (the boulder's Strength route and the crack's Agility route alike) needs
     * Troll Stronghold partly done: Dad beaten (Ryan 12-08: quest unlocks stay locked).
     * TODO(CAs): "or the Easy Combat Achievements" once Combat Achievements exist.
     */
    private fun ProtectedAccess.entranceUnlocked(): Boolean {
        if (player.questState(TROLL_STRONGHOLD) >= TrollStronghold.DAD) return true
        mes("You need to beat Dad in Troll Stronghold to get past here.") // Authored (not Wiki).
        return false
    }

    private suspend fun ProtectedAccess.crack(loc: BoundLocInfo) {
        if (!entranceUnlocked()) return
        if (player.statBase(stats.agility) < 60) {
            // Authored (not Wiki).
            mes("You need an Agility level of 60 to squeeze through the crack.")
            return
        }
        delay(1)
        telejump(if (loc.coords == CRACK_SOUTH) CRACK_NORTH_LAND else CRACK_SOUTH_LAND)
    }

    private val ProtectedAccess.metGerry: Boolean
        get() = player.vars[GodWarsVarBits.palladin2] != 0

    private suspend fun ProtectedAccess.gerry(npc: Npc) {
        if (metGerry) {
            runQuestSection(npc, gerryDialogue, "Trying to talk to the knight after receiving his notes", speakers = speakers)
            return
        }
        val recruited = player.isQuestComplete(RECRUITMENT_DRIVE)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not completed Recruitment Drive:" to { !recruited },
                        "If the player has completed Recruitment Drive:" to { recruited },
                    ),
                boxes = mapOf("The knight hands you a scroll." to { giveNotes(); false }),
            )
        runQuestSection(npc, gerryDialogue, "Standard dialogue", hooks, speakers)
    }

    private fun ProtectedAccess.giveNotes() {
        if (!metGerry) VarPlayerIntMapSetter.set(player, GodWarsVarBits.palladin2, 1)
        invAddOrDrop(objRepo, GodWarsObjs.notes)
    }

    /** His body: another copy of the notes (Wiki "Dying knight": "obtain another set of notes from his corpse"). */
    private fun ProtectedAccess.searchKnight() {
        if (GodWarsObjs.notes in player.inv || GodWarsObjs.notes_open in player.inv) {
            // Authored (not Wiki).
            mes("You find nothing else on the knight.")
            return
        }
        invAddOrDrop(objRepo, GodWarsObjs.notes)
        // Authored (not Wiki).
        mes("You find a scroll on the knight's body.")
    }

    private suspend fun ProtectedAccess.tieHole() {
        if (!metGerry) {
            runQuestSection(null, gerryDialogue, "If the player attempts to enter hole before speaking to the Knight", speakers = speakers)
            return
        }
        if (GodWarsObjs.rope !in player.inv) {
            // Authored (not Wiki).
            mes("You need a rope to tie to the pillar before you can climb down.")
            return
        }
        invDel(player.inv, GodWarsObjs.rope)
        VarPlayerIntMapSetter.set(player, GodWarsVarBits.entrance_rope, 1)
        // Authored (not Wiki).
        mes("You tie the rope to the pillar.")
    }

    /* The wings */

    private suspend fun ProtectedAccess.bandosDoor() {
        val leaving = player.coords.x < BANDOS_DOOR.x
        if (!leaving) {
            if (player.statBase(stats.strength) < 70) {
                // Authored (not Wiki).
                mes("You need a Strength level of 70 to bang the gong.")
                return
            }
            if (!hasHammer(player)) {
                // Authored (not Wiki).
                mes("You need a suitable hammer to ring the gong.")
                return
            }
        }
        delay(1)
        telejump(if (leaving) BANDOS_OUTSIDE else BANDOS_INSIDE)
    }

    /** A hammer: the tool, any warhammer, the elder maul or the Imcando hammer (Wiki). */
    private fun hasHammer(player: Player): Boolean {
        if (GodWarsObjs.hammer in player.inv || GodWarsObjs.imcando_hammer in player.inv) return true
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] } ?: return false
        val held = player.worn[Wearpos.RightHand.slot]
        if (held.isType(GodWarsObjs.elder_maul) || held.isType(GodWarsObjs.imcando_hammer)) return true
        return weapon.name.contains("warhammer", ignoreCase = true)
    }

    private suspend fun ProtectedAccess.grapple() {
        if (player.statBase(stats.ranged) < 70) {
            // Authored (not Wiki).
            mes("You need a Ranged level of 70 to grapple across.")
            return
        }
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(GodWarsObjs.mith_grapple)
        if (weapon == null || !weapon.isCategoryType(categories.crossbow) || !grapple) {
            // Authored (not Wiki).
            mes("You need a crossbow and a mith grapple equipped to grapple across.")
            return
        }
        val inEyrie = player.coords.z <= PILLAR.z
        anim(GodWarsSeqs.fire_grapple)
        delay(2)
        telejump(if (inEyrie) EYRIE_OUTSIDE else EYRIE_INSIDE)
    }

    private fun ProtectedAccess.crate() {
        var found = false
        val hasCrossbow =
            player.inv.any { it != null && objTypes[it].isCategoryType(categories.crossbow) } ||
                player.worn[Wearpos.RightHand.slot]?.let { objTypes[it].isCategoryType(categories.crossbow) } == true
        if (!hasCrossbow) {
            invAddOrDrop(objRepo, GodWarsObjs.bronze_crossbow)
            found = true
        }
        val hasGrapple = GodWarsObjs.mith_grapple in player.inv || player.worn[Wearpos.Quiver.slot].isType(GodWarsObjs.mith_grapple)
        if (!hasGrapple) {
            invAddOrDrop(objRepo, GodWarsObjs.mith_grapple)
            found = true
        }
        // Authored (not Wiki).
        mes(if (found) "You search the crate and find some equipment." else "You search the crate but find nothing you need.")
    }

    private fun ProtectedAccess.tieRock(rope: VarBitType) {
        if (player.statBase(stats.agility) < 70) {
            // Authored (not Wiki).
            mes("You need an Agility level of 70 to climb here.")
            return
        }
        if (GodWarsObjs.rope !in player.inv) {
            // Authored (not Wiki).
            mes("You need a rope to tie to this rock.")
            return
        }
        invDel(player.inv, GodWarsObjs.rope)
        VarPlayerIntMapSetter.set(player, rope, 1)
        // Authored (not Wiki).
        mes("You tie the rope to the rock.")
    }

    private suspend fun ProtectedAccess.rock(dest: CoordGrid) {
        if (player.statBase(stats.agility) < 70) {
            // Authored (not Wiki).
            mes("You need an Agility level of 70 to climb here.")
            return
        }
        delay(1)
        telejump(dest)
    }

    private suspend fun ProtectedAccess.iceBridge(loc: BoundLocInfo) {
        val entering = loc.coords.z < ICE_BRIDGE_MID_Z
        if (player.hitpoints < 70) {
            // Authored (not Wiki).
            mes("You need a Hitpoints level of 70 to swim across.")
            return
        }
        delay(2)
        telejump(if (entering) ZAMORAK_BANK else MAIN_BANK)
        if (entering) {
            val prayer = player.prayerLvl
            if (prayer > 0) player.statSub(stats.prayer, prayer, percent = 0)
        }
        mes("Dripping, you climb out of the water.")
    }

    /* The generals' chambers */

    private fun chamberAt(door: CoordGrid): Chamber? = Chamber.entries.firstOrNull { it.door == door }

    private suspend fun ProtectedAccess.generalDoor(loc: BoundLocInfo) {
        val chamber = chamberAt(loc.coords) ?: return
        val inside = chamber.isInside(player.coords)
        delay(1)
        telejump(if (inside) chamber.outside else chamber.inside)
        // In: the general's arena (specs/<boss>.toml) checks from now on whether they are still inside, and resets him
        // and his guards once its last player is out (`on_leave`), whichever way they leave.
        if (!inside) BossArenas.enter(player, chamber.boss)
    }

    private fun ProtectedAccess.peek(loc: BoundLocInfo) {
        // Authored (not Wiki): the Wiki doesn't give Peek's message.
        mes("You peek inside the chamber.")
    }

    private fun ProtectedAccess.pray(chamber: Chamber) {
        val now = mapClock
        val key = player.uuid ?: return
        val last = altarUsed[key]
        if (last != null && now - last < ALTAR_RECHARGE_TICKS) {
            // Authored (not Wiki).
            mes("The altar is still recharging.")
            return
        }
        if (player.vars[varps.lastcombat] + constants.combat_activecombat_delay > now) {
            // Authored (not Wiki).
            mes("You can't pray at the altar while you're in combat.")
            return
        }
        val bonus = GodWarsTolerance.wornCount(player, chamber.god)
        val target = player.statBase(stats.prayer) + bonus
        val missing = target - player.prayerLvl
        if (missing > 0) player.statHeal(stats.prayer, missing, percent = 0)
        altarUsed[key] = now
        anim(GodWarsSeqs.pray)
        // Authored (not Wiki).
        mes("You recharge your Prayer points at the altar.")
    }

    internal enum class Chamber(
        val god: String,
        /** The general's boss spec (content/bosses/specs). */
        val boss: String,
        val door: CoordGrid,
        val outside: CoordGrid,
        val inside: CoordGrid,
        val isInside: (CoordGrid) -> Boolean,
    ) {
        Bandos("bandos", "general_graardor", CoordGrid(2863, 5354, 2), CoordGrid(2862, 5354, 2), CoordGrid(2864, 5354, 2), { it.x > 2863 }),
        Armadyl("armadyl", "kreearra", CoordGrid(2839, 5295, 2), CoordGrid(2839, 5294, 2), CoordGrid(2839, 5296, 2), { it.z > 5295 }),
        Saradomin("saradomin", "commander_zilyana", CoordGrid(2908, 5265, 0), CoordGrid(2909, 5265, 0), CoordGrid(2907, 5265, 0), { it.x < 2908 }),
        Zamorak("zamorak", "kril_tsutsaroth", CoordGrid(2925, 5332, 2), CoordGrid(2925, 5333, 2), CoordGrid(2925, 5331, 2), { it.z < 5332 });

        fun altar() =
            when (this) {
                Bandos -> GodWarsLocs.altar_bandos
                Armadyl -> GodWarsLocs.altar_armadyl
                Saradomin -> GodWarsLocs.altar_saradomin
                Zamorak -> GodWarsLocs.altar_zamorak
            }
    }

    public companion object {
        /** Wiki: "This altar can only be used once every 10 minutes". */
        public const val ALTAR_RECHARGE_TICKS: Int = 1000

        /* Landing tiles: beside each loc on the walkable side (cache map; the Wiki gives no tiles). */
        public val BOULDER: CoordGrid = CoordGrid(2898, 3716, 0)
        public val BOULDER_SOUTH: CoordGrid = CoordGrid(2898, 3715, 0)
        /* North of the boulder's 3-tile footprint (z 3716-3718); 3717 was inside it (strict walk test). */
        public val BOULDER_NORTH: CoordGrid = CoordGrid(2898, 3719, 0)
        public val CRACK_SOUTH: CoordGrid = CoordGrid(2900, 3713, 0)
        public val CRACK_SOUTH_LAND: CoordGrid = CoordGrid(2899, 3713, 0)
        public val CRACK_NORTH_LAND: CoordGrid = CoordGrid(2904, 3720, 0)
        public val HOLE: CoordGrid = CoordGrid(2917, 3745, 0)
        public val HOLE_TOP: CoordGrid = CoordGrid(2916, 3745, 0)
        public val ROPE_BOTTOM: CoordGrid = CoordGrid(2882, 5311, 2)
        public val KNIGHT: CoordGrid = CoordGrid(2912, 3749, 0)

        public val BANDOS_DOOR: CoordGrid = CoordGrid(2851, 5333, 2)
        public val BANDOS_OUTSIDE: CoordGrid = CoordGrid(2852, 5333, 2)
        public val BANDOS_INSIDE: CoordGrid = CoordGrid(2850, 5333, 2)
        public val PILLAR: CoordGrid = CoordGrid(2871, 5270, 2)
        /** From the north ledge (EYRIE_OUTSIDE, 9 tiles off) to the pillar. */
        public const val GRAPPLE_REACH: Int = 10
        public val EYRIE_OUTSIDE: CoordGrid = CoordGrid(2871, 5279, 2)
        public val EYRIE_INSIDE: CoordGrid = CoordGrid(2872, 5269, 2)
        public val ROCK1_TOP: CoordGrid = CoordGrid(2912, 5300, 2)
        public val ROCK1_BOTTOM: CoordGrid = CoordGrid(2915, 5300, 1)
        public val ROCK2_TOP: CoordGrid = CoordGrid(2920, 5276, 1)
        public val ROCK2_BOTTOM: CoordGrid = CoordGrid(2919, 5274, 0)
        /** The bridge click zones are at z 5333 (main side) and 5344 (Zamorak side). */
        public const val ICE_BRIDGE_MID_Z: Int = 5338
        public val MAIN_BANK: CoordGrid = CoordGrid(2885, 5332, 2)
        public val ZAMORAK_BANK: CoordGrid = CoordGrid(2885, 5345, 2)
    }
}

internal object GodWarsLocs : LocReferences() {
    val boulder = find("godwars_entrance_boulder_moverock01")
    val little_crack = find("godwars_little_hole")
    val dead_knight = find("godwars_dead_paladin")
    val hole_tie = find("godwars_entrance_groundhole01")
    val hole_down = find("godwars_entrance_groundhole02")
    val entrance_rope = find("godwars_entrance_rope_bottom")
    val bandos_door = find("godwars_icecave_bandos_door")
    val grapple_pillar = find("godwars_grapple_pillar")
    val crate = find("godwars_crate")
    val rock_tie1 = find("godwars_rock_no_rope1")
    val rock_tie2 = find("godwars_rock_no_rope2")
    val rock_down1 = find("godwars_rock_rope1")
    val rock_down2 = find("godwars_rock_rope2")
    val rock_up1 = find("godwars_rock_rope_bottom1")
    val rock_up2 = find("godwars_rock_rope_bottom2")
    val ice_bridge = find("godwars_bridge_clickzone")
    val general_door = find("godwars_dungeon_door_normal")
    val altar_bandos = find("godwars_dungeon_bandos_altar01")
    val altar_armadyl = find("godwars_dungeon_armadyl_altar01")
    val altar_saradomin = find("godwars_dungeon_saradomin_altar01")
    val altar_zamorak = find("godwars_dungeon_zamorak_altar01")
}

internal object GodWarsNpcs : NpcReferences() {
    val dying_knight = find("godwars_dying_paladin")
}

internal object GodWarsObjs : ObjReferences() {
    val rope = find("rope")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val elder_maul = find("elder_maul")
    val mith_grapple = find("xbows_grapple_tip_bolt_mithril_rope")
    val bronze_crossbow = find("xbows_crossbow_bronze")
    val notes = find("godwars_knights_scroll_closed")
    val notes_open = find("godwars_knights_scroll_open")
}

internal object GodWarsSeqs : SeqReferences() {
    val fire_grapple = find("xbows_human_fire_and_climb_grapple_fast")
    val pray = find("human_pray")
}

internal object GodWarsVarBits : VarBitReferences() {
    val palladin2 = find("godwars_palladin2")
    val entrance_rope = find("godwars_entrance_rope")
    val saradomin_rope1 = find("godwars_saradomin_rope1")
    val saradomin_rope2 = find("godwars_saradomin_rope2")
}
