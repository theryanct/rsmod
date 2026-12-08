package org.rsmod.content.skills.agility.dorgesh

import jakarta.inject.Inject
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.agility.agilityCross
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Wiki "Dorgesh-Kaan Agility Course" (70 Agility, Death to the Dorgeshuun): Turgall, in the
 * power station north-east of the course (plane 2), asks for one heavy and one delicate part and
 * hands over a spanner; the spanner used on the old generator's boiler (heavy: powerbox, lever,
 * cog) or console (delicate: capacitor, fuse, meter) in the south-west gives the part he asked
 * for. Heavy parts can only come back by the Agility route (the agility.tsv `dorgesh_*` rows),
 * delicate ones only by the grapple route (three pylons; crossbow + mith grapple, 70 Agility,
 * Ranged and Strength; 18 xp in each per pylon). Delivery bonus per leg (Wiki totals: 2,432
 * Agility both ways by Agility, 1,142 Ranged both ways by grapple, 1,216 + 571 mixed): an Agility
 * leg gives 1,216 Agility, a grapple leg 571 Ranged. The way out is the route of the last
 * obstacle crossed without a part; the way back is the part's route.
 *
 * Not built (deferred): falls on the cables / monkey bars (and part breaking), teleporting breaking
 * parts, the light-source requirement. Landing / grapple tiles follow the cache locs and the Wiki
 * route map (confirm in game).
 */
class DorgeshCourse
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(DorgeshNpcs.turgall) { talk(it.npc) }
        onOpNpcU(DorgeshNpcs.turgall) { talk(it.npc, used = it.objType) }
        onOpLocU(DorgeshLocs.old_boiler, DorgeshObjs.spanner) { disassemble(heavy = true) }
        onOpLocU(DorgeshLocs.old_console, DorgeshObjs.spanner) { disassemble(heavy = false) }
        // Grapple (op1) is fired from range, as at Karamja's strong tree.
        onApLoc1(DorgeshLocs.pylon) { if (isWithinApRange(it.loc, GRAPPLE_RANGE)) grapple(it.loc) }
        onOpLoc1(DorgeshLocs.pylon) { grapple(it.loc) }
        onOpLoc1(DorgeshLocs.steps_up) { steps(it.loc, up = true, old = false) }
        onOpLoc1(DorgeshLocs.steps_down) { steps(it.loc, up = false, old = false) }
        onOpLoc1(DorgeshLocs.old_steps_up) { steps(it.loc, up = true, old = true) }
        onOpLoc1(DorgeshLocs.old_steps_down) { steps(it.loc, up = false, old = true) }
    }

    // --- Turgall -------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.talk(npc: Npc, used: ObjType? = null) {
        val part = DorgeshParts.all.firstOrNull { it.obj in inv }
        if (used != null && DorgeshParts.byObj(used) == null && DorgeshParts.brokenObjs.none { it.id == used.id }) {
            mes("Nothing interesting happens.")
            return
        }
        startDialogue(npc) {
            takeBroken()
            if (part != null && DorgeshState.requested(player, part)) {
                deliver(part)
            } else if (part != null) {
                chatNpc(
                    neutral,
                    "Thanks, but I've got plenty of those. At the moment I need ${wanted(player)}.",
                )
                return@startDialogue
            } else {
                chatNpc(happy, "Oh! Hello, surface-dweller. Do you think you could help me?")
            }
            menu()
        }
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.takeBroken() {
        val broken = DorgeshParts.brokenObjs.filter { it in access.inv }
        if (broken.isEmpty()) return
        val count = broken.sumOf { obj -> access.inv.count { it?.id == obj.id } }
        if (count == 1) {
            chatNpc(neutral, "Oh, look at that broken part. Let me take it off you.")
        } else {
            chatNpc(neutral, "Oh, look at those broken parts. Let me take them off you.")
        }
        for (obj in broken) access.invDel(access.inv, obj, access.inv.count { it?.id == obj.id })
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.menu() {
        while (true) {
            when (
                choice4(
                    "What help?",
                    1,
                    "What is this place?",
                    2,
                    "Why are there cables all over the cavern?",
                    3,
                    "Goodbye.",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "What help?")
                    chatNpc(
                        neutral,
                        "This power station keeps breaking. I can fix it easily with parts from the old power " +
                            "generator on the other side of the cavern, but that's not easy to get to.",
                    )
                    chatNpc(quiz, "Do you think you could get something from there for me?")
                    if (choice2("Okay", true, "Get it yourself!", false)) {
                        chatPlayer(happy, "Okay!")
                        offerHelp()
                    } else {
                        chatPlayer(angry, "Get it youself!")
                        chatNpc(sad, "Alright, I'm sure someone else will help me.")
                    }
                    return
                }
                2 -> whatIsThisPlace()
                3 -> whyCables()
                else -> {
                    chatPlayer(neutral, "Goodbye.")
                    chatNpc(neutral, "Oh, er, bye.")
                    return
                }
            }
        }
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.offerHelp() {
        if (DorgeshState.heavy(player) == null) pickParts(player)
        chatNpc(happy, "Excellent! Now, at the moment, I need ${wanted(player)}. If you could get either one I'd appreciate it.")
        giveSpanner()
    }

    private fun org.rsmod.api.player.dialogue.Dialogue.giveSpanner() {
        if (DorgeshObjs.spanner in access.inv) return
        access.invAdd(access.inv, DorgeshObjs.spanner)
        access.mes("Turgall hands you a spanner.") // Authored (not Wiki).
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.whatIsThisPlace() {
        chatPlayer(quiz, "What is this place?")
        chatNpc(
            neutral,
            "Oh, this is, um, the power station. It converts heat from the lava into magical energy, which " +
                "powers the lights in the city.",
        )
        while (true) {
            when (
                choice4(
                    "How does it work?",
                    1,
                    "Why is it outside the city?",
                    2,
                    "Why are there cables all over the cavern?",
                    3,
                    "Goodbye.",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "How does it work?")
                    chatNpc(happy, "By magic!")
                    chatNpc(neutral, "The lava heats water into steam, which drives a turbine around. The turbine contains magical stones.")
                    chatNpc(
                        neutral,
                        "As the magical stones rotate they generate a magical current in the conductor cables, and " +
                            "that powers the light!",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "Why is it outside the city?")
                    chatNpc(neutral, "We're hardly going to let flowing lava inside the city, are we?")
                    chatNpc(neutral, "But don't worry, it's quite safe. The creatures on the cavern floor can't get up here.")
                }
                3 -> {
                    whyCables()
                    return
                }
                else -> return
            }
        }
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.whyCables() {
        chatPlayer(quiz, "Why are there cables all over the cavern?")
        chatNpc(neutral, "Oh...they deliver power from the old power station.")
        chatNpc(
            neutral,
            "There was an accident with that power station and it stopped working, so we set this one up instead.",
        )
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.deliver(part: DorgeshParts.Part) {
        val name = objTypes[part.obj].name
        chatPlayer(happy, "I've got the ${name.lowercase()}!")
        chatNpc(quiz, "Oh? How did you get across the cavern?")
        if (part.heavy) {
            chatPlayer(neutral, "I got there and back by balancing on cables and things.")
        } else {
            chatPlayer(neutral, "I got there and back by swinging across the cavern with a crossbow.")
        }
        chatNpc(happy, "Oh, well, I'll give you a few tips about how to do that more easily.")
        if (!access.invDel(access.inv, part.obj, 1).success) return
        val out = DorgeshState.outLeg(player) ?: if (part.heavy) Leg.Agility else Leg.Grapple
        val back = if (part.heavy) Leg.Agility else Leg.Grapple
        for (leg in listOf(out, back)) {
            when (leg) {
                Leg.Agility -> access.statAdvance(stats.agility, AGILITY_LEG_XP * xpMods.get(player, stats.agility))
                Leg.Grapple -> access.statAdvance(stats.ranged, GRAPPLE_LEG_XP * xpMods.get(player, stats.ranged))
            }
        }
        pickParts(player)
        while (true) {
            when (
                choice4(
                    "Do you need any more help?",
                    1,
                    "What is this place?",
                    2,
                    "Why are there cables all over the cavern?",
                    3,
                    "Goodbye.",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "Do you need any more help?")
                    chatNpc(neutral, "I always need more help. This power station is always breaking.")
                    chatNpc(
                        neutral,
                        "At the moment, I need ${wanted(player)}. If you could get either one I'd appreciate it.",
                    )
                    giveSpanner()
                }
                2 -> whatIsThisPlace()
                3 -> whyCables()
                else -> {
                    chatPlayer(neutral, "Goodbye.")
                    chatNpc(neutral, "Oh, er, bye.")
                    return
                }
            }
        }
    }

    private fun pickParts(player: Player) {
        val heavy = DorgeshParts.heavy[random.of(DorgeshParts.heavy.indices)]
        val delicate = DorgeshParts.delicate[random.of(DorgeshParts.delicate.indices)]
        DorgeshState.request(player, heavy, delicate)
    }

    private fun wanted(player: Player): String {
        val heavy = DorgeshState.heavy(player) ?: return "nothing"
        val delicate = DorgeshState.delicate(player) ?: return "nothing"
        return "a ${objTypes[heavy.obj].name.lowercase()} and a ${objTypes[delicate.obj].name.lowercase()}"
    }

    // --- The old generator ---------------------------------------------------------------------

    private fun ProtectedAccess.disassemble(heavy: Boolean) {
        val part = if (heavy) DorgeshState.heavy(player) else DorgeshState.delicate(player)
        if (part == null) {
            mes("You should ask Turgall which part he needs first.") // Authored (not Wiki).
            return
        }
        if (DorgeshParts.all.any { it.obj in inv }) {
            mes("You're already carrying a part for Turgall.") // Authored (not Wiki).
            return
        }
        if (!invAdd(inv, part.obj).success) {
            mes("You don't have enough inventory space.")
            return
        }
        mes("You remove the ${objTypes[part.obj].name.lowercase()}.") // Authored (not Wiki).
    }

    // --- Grapple route -------------------------------------------------------------------------

    private suspend fun ProtectedAccess.grapple(loc: BoundLocInfo) {
        val here = player.coords
        val crossing =
            PYLONS.filter { it.a.level == here.level }.minByOrNull { minOf(it.a.chebyshevDistance(here), it.b.chebyshevDistance(here)) }
        if (crossing == null || minOf(crossing.a.chebyshevDistance(here), crossing.b.chebyshevDistance(here)) > GRAPPLE_RANGE) {
            mes("I can't do that from here, get closer.")
            return
        }
        if (!DorgeshState.dttdDone(player)) {
            mes("You need to complete Death to the Dorgeshuun to use this course.") // Authored (not Wiki).
            return
        }
        if (player.agilityLvl < LEVEL || player.rangedLvl < LEVEL || player.strengthLvl < LEVEL) {
            mes("You need 70 Agility, Ranged and Strength to grapple across.") // Authored (not Wiki).
            return
        }
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(DorgeshObjs.mith_grapple)
        if (weapon == null || !weapon.isCategoryType(categories.crossbow) || !grapple) {
            mes("You need a crossbow and a mith grapple equipped to do that.") // Authored (not Wiki).
            return
        }
        val carrying = DorgeshParts.all.firstOrNull { it.obj in inv }
        if (carrying != null && carrying.heavy) {
            mes("The ${objTypes[carrying.obj].name.lowercase()} is too heavy to grapple across with.") // Authored (not Wiki).
            return
        }
        val end = if (crossing.a.chebyshevDistance(here) <= crossing.b.chebyshevDistance(here)) crossing.b else crossing.a
        val start = if (end == crossing.b) crossing.a else crossing.b
        agilityCross(collision, DorgeshSeqs.grapple, DorgeshSeqs.GRAPPLE_ANIM, GRAPPLE_TICKS, end, start)
        statAdvance(stats.agility, PYLON_XP * xpMods.get(player, stats.agility))
        statAdvance(stats.ranged, PYLON_XP * xpMods.get(player, stats.ranged))
        statAdvance(stats.strength, PYLON_XP * xpMods.get(player, stats.strength))
        DorgeshState.crossed(player, Leg.Grapple, carrying != null)
        // Lumbridge & Draynor Elite: "Grapple across a pylon on the Dorgesh-Kaan Agility Course."
        diaries.complete(player, DiaryTask.LumbGrapplePylon)
        DorgeshHooks.pylonGrappled.forEach { it(player) }
    }

    // --- Steps between the generators (plane 2) and the course (plane 3) -----------------------

    private suspend fun ProtectedAccess.steps(loc: BoundLocInfo, up: Boolean, old: Boolean) {
        if (up && !old) {
            if (!DorgeshState.dttdDone(player)) {
                mes("You need to complete Death to the Dorgeshuun to use this course.") // Authored (not Wiki).
                return
            }
            if (player.agilityLvl < LEVEL) {
                mes("You need an Agility level of 70 to use this course.") // Authored (not Wiki).
                return
            }
        }
        val x = loc.coords.x
        val dest =
            when {
                !old && up -> CoordGrid(x, STEPS_UP_Z, 3)
                !old -> CoordGrid(x, STEPS_DOWN_Z, 2)
                up -> CoordGrid(x, OLD_STEPS_UP_Z, 3)
                else -> CoordGrid(x, OLD_STEPS_DOWN_Z, 2)
            }
        delay(1)
        telejump(dest)
    }

    public enum class Leg {
        Agility,
        Grapple,
    }

    public data class Crossing(val a: CoordGrid, val b: CoordGrid)

    public companion object {
        public const val LEVEL: Int = 70
        public const val PYLON_XP: Double = 18.0
        public const val AGILITY_LEG_XP: Double = 1216.0
        public const val GRAPPLE_LEG_XP: Double = 571.0
        public const val GRAPPLE_RANGE: Int = 10
        public const val GRAPPLE_TICKS: Int = 4

        public const val STEPS_UP_Z: Int = 5236
        public const val STEPS_DOWN_Z: Int = 5239
        public const val OLD_STEPS_UP_Z: Int = 5197
        public const val OLD_STEPS_DOWN_Z: Int = 5194

        /**
         * The three grapples (Wiki route map's grapple strips: x 2714-2720 z 5242, x 2705 z 5228-5234, x 2704
         * z 5216-5222), from the north-east (Turgall's side) to the south-west (the old generator).
         */
        public val PYLONS: List<Crossing> =
            listOf(
                // Landings: the walkable tile beside each pylon (2710,5241 / 2705,5224 / 2704,5212),
                // from DorgeshCourseTilesTest's nearest-walkable report (CI 47998981424).
                Crossing(CoordGrid(2721, 5242, 3), CoordGrid(2709, 5238, 3)),
                Crossing(CoordGrid(2705, 5235, 3), CoordGrid(2702, 5223, 3)),
                Crossing(CoordGrid(2704, 5223, 3), CoordGrid(2701, 5212, 3)),
            )

        /** Every authored tile, for the walkability test. */
        public val TILES: List<Pair<String, CoordGrid>> =
            PYLONS.flatMapIndexed { i, c -> listOf("pylon ${i + 1} a" to c.a, "pylon ${i + 1} b" to c.b) } +
                listOf(
                    "steps up 2742" to CoordGrid(2742, STEPS_UP_Z, 3),
                    "steps down 2742" to CoordGrid(2742, STEPS_DOWN_Z, 2),
                    "old steps up 2702" to CoordGrid(2702, OLD_STEPS_UP_Z, 3),
                    "old steps down 2702" to CoordGrid(2702, OLD_STEPS_DOWN_Z, 2),
                )
    }
}

/** Hooks for other modules (Lumbridge & Draynor Elite: "Grapple across a pylon on the Dorgesh-Kaan Agility Course."). */
public object DorgeshHooks {
    // transient: listeners registered at startup, no player state.
    public val pylonGrappled: MutableList<(Player) -> Unit> = mutableListOf()
}

/**
 * Per-player course state in varp `dorgesh_agility` (persisted via dorgesh_agility): bits 0-1 the
 * requested heavy part (1-3), bits 2-3 the requested delicate part (1-3), bits 4-5 the way out
 * (1 Agility, 2 grapple).
 */
public object DorgeshState {
    public fun heavy(player: Player): DorgeshParts.Part? =
        DorgeshParts.heavy.getOrNull((player.vars[DorgeshVarps.state] and 0x3) - 1)

    public fun delicate(player: Player): DorgeshParts.Part? =
        DorgeshParts.delicate.getOrNull(((player.vars[DorgeshVarps.state] shr 2) and 0x3) - 1)

    public fun requested(player: Player, part: DorgeshParts.Part): Boolean = heavy(player) == part || delicate(player) == part

    public fun outLeg(player: Player): DorgeshCourse.Leg? =
        when ((player.vars[DorgeshVarps.state] shr 4) and 0x3) {
            1 -> DorgeshCourse.Leg.Agility
            2 -> DorgeshCourse.Leg.Grapple
            else -> null
        }

    internal fun request(player: Player, heavy: DorgeshParts.Part, delicate: DorgeshParts.Part) {
        val h = DorgeshParts.heavy.indexOf(heavy) + 1
        val d = DorgeshParts.delicate.indexOf(delicate) + 1
        VarPlayerIntMapSetter.set(player, DorgeshVarps.state, h or (d shl 2))
    }

    /** An obstacle on [leg] was crossed; without a part in hand it is the way out. */
    public fun crossed(player: Player, leg: DorgeshCourse.Leg, carrying: Boolean) {
        if (carrying) return
        val bits = if (leg == DorgeshCourse.Leg.Agility) 1 else 2
        VarPlayerIntMapSetter.set(player, DorgeshVarps.state, (player.vars[DorgeshVarps.state] and 0x0F) or (bits shl 4))
    }

    public fun dttdDone(player: Player): Boolean = player.vars[DorgeshVarBits.dttd] >= DTTD_COMPLETE

    /**
     * The agility.tsv `dorgesh_*` rows: delicate parts can't be carried across. Returns false (with
     * the message) to stop the crossing.
     */
    public fun ProtectedAccess.agilityLegAllowed(): Boolean {
        if (DorgeshParts.delicate.none { it.obj in inv }) return true
        mes("You can't carry something so delicate across here; it needs to go by the grapple route.") // Authored (not Wiki).
        return false
    }

    public fun ProtectedAccess.agilityLegCrossed() {
        crossed(player, DorgeshCourse.Leg.Agility, DorgeshParts.all.any { it.obj in inv })
    }

    public val COURSE_LOCS: Set<String> =
        setOf(
            "dorgesh_cablebalance_start",
            "dorgesh_caves_rope_swing",
            "dorgesh_caves_monkeybars_end",
            "dorgesh_cave_juttingwall",
            "dorgesh_caves_pipe_agility2",
        )

    private const val DTTD_COMPLETE = 13
}

public object DorgeshParts {
    public data class Part(val obj: ObjType, val heavy: Boolean)

    public val heavy: List<Part> =
        listOf(DorgeshObjs.powerbox, DorgeshObjs.lever, DorgeshObjs.cog).map { Part(it, heavy = true) }
    public val delicate: List<Part> =
        listOf(DorgeshObjs.capacitor, DorgeshObjs.fuse, DorgeshObjs.meter).map { Part(it, heavy = false) }
    public val all: List<Part> = heavy + delicate
    public val brokenObjs: List<ObjType> =
        listOf(
            DorgeshObjs.powerbox_broken,
            DorgeshObjs.lever_broken,
            DorgeshObjs.cog_broken,
            DorgeshObjs.capacitor_broken,
            DorgeshObjs.fuse_broken,
            DorgeshObjs.meter_broken,
        )

    public fun byObj(obj: ObjType): Part? = all.firstOrNull { it.obj.id == obj.id }
}

internal object DorgeshNpcs : NpcReferences() {
    val turgall = find("dorgesh_male_engineer")
}

internal object DorgeshLocs : LocReferences() {
    val pylon = find("dorgesh_pylon_grapple_base")
    val old_boiler = find("dorgesh_old_generator_boiler")
    val old_console = find("dorgesh_old_generator_console")
    val steps_up = find("dorgesh_generator_steps2")
    val steps_down = find("dorgesh_generator_steps_blank_top")
    val old_steps_up = find("dorgesh_old_generator_steps2")
    val old_steps_down = find("dorgesh_old_generator_steps_blank_top")
}

public object DorgeshObjs : ObjReferences() {
    public val spanner: ObjType = find("dorgesh_spanner")
    public val mith_grapple: ObjType = find("xbows_grapple_tip_bolt_mithril_rope")
    public val powerbox: ObjType = find("dorgesh_powerstation_powerbox")
    public val lever: ObjType = find("dorgesh_powerstation_lever")
    public val cog: ObjType = find("dorgesh_powerstation_cog")
    public val capacitor: ObjType = find("dorgesh_powerstation_battery")
    public val fuse: ObjType = find("dorgesh_powerstation_fuse")
    public val meter: ObjType = find("dorgesh_powerstation_meter")
    public val powerbox_broken: ObjType = find("dorgesh_powerstation_powerbox_broken")
    public val lever_broken: ObjType = find("dorgesh_powerstation_lever_broken")
    public val cog_broken: ObjType = find("dorgesh_powerstation_cog_broken")
    public val capacitor_broken: ObjType = find("dorgesh_powerstation_battery_broken")
    public val fuse_broken: ObjType = find("dorgesh_powerstation_fuse_broken")
    public val meter_broken: ObjType = find("dorgesh_powerstation_meter_broken")
}

internal object DorgeshSeqs : SeqReferences() {
    const val GRAPPLE_ANIM = "xbows_human_fire_and_climb_grapple_fast"
    val grapple = find(GRAPPLE_ANIM)
}

internal object DorgeshVarps : VarpReferences() {
    val state = find("dorgesh_agility")
}

internal object DorgeshVarpBuilds : VarpBuilder() {
    init {
        build("dorgesh_agility") { temporary = false }
    }
}

internal object DorgeshVarBits : VarBitReferences() {
    val dttd = find("dttd_main")
}
