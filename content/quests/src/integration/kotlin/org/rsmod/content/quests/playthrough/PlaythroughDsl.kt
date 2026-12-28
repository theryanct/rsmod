package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/** [PlaythroughBuilder.fightToDeath]'s goal: the runner holds it to a real death, not a spawn that ran out. */
internal const val UNTIL_IT_DIES = "it dies"

/**
 * A quest played from scratch: the plugin scripts to load and the steps (from the OSRS Wiki Quick
 * guide) a headless test player goes through. Run it with [runPlaythrough].
 *
 * ```
 * playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
 *     talk("cook", at = coords("0_50_50_8_15"), options = listOf("What's wrong?", "Yes."))
 *     expectState(1)
 *     give("pot_flour")
 *     ...
 *     expectComplete()
 * }
 * ```
 *
 * Npcs, locs and objs are named by their sym name (what `find("...")` takes).
 */
class Playthrough(
    val quest: QuestDef,
    val scripts: List<KClass<out PluginScript>>,
    val steps: List<PlaythroughStep>,
    val loginRelocations: List<LoginRelocation> = emptyList(),
    /**
     * Strict mode ([PlaythroughMode.strict]) only: where the player is placed before the first step
     * (a real tile near the quest start, e.g. the nearest bank). Null: next to the first step's
     * target (logged).
     */
    val strictStart: CoordGrid? = null,
    /** Strict mode: quest-only areas a walk may teleport into / out of ([PlaythroughBuilder.strictTeleportArea]). */
    val strictTeleports: List<StrictTeleportArea> = emptyList(),
    /**
     * Opt-in real combat ([PlaythroughBuilder.combat]): PvN/NvP combat, retaliation, weapon styles and
     * the special-attack modules ([CombatScripts]), so a playthrough fights and uses real specs.
     */
    val combat: Boolean = false,
)

/**
 * A quest-only area (an instance, a cutscene map) strict mode may not walk into or out of: a walk
 * that starts or ends inside the box and finds no route teleports instead, logged with [reason].
 */
class StrictTeleportArea(val x: IntRange, val z: IntRange, val level: Int?, val reason: String) {
    fun covers(c: CoordGrid): Boolean = (level == null || c.level == level) && c.x in x && c.z in z
}

/**
 * A login relocation the quest does on purpose (declared with
 * [PlaythroughBuilder.expectLoginRelocation]): a player saved inside the box ([x], [z], and
 * [level] if set) logs back in at exactly [to]. The relog check accepts that one coords change and
 * still checks everything else (varps, invs, stats).
 */
class LoginRelocation(val x: IntRange, val z: IntRange, val level: Int?, val to: CoordGrid, val reason: String) {
    fun covers(coords: CoordGrid): Boolean = (level == null || coords.level == level) && coords.x in x && coords.z in z
}

/**
 * The shared-npc chooser entry `Speak about <title>`, as a leading option of a `talk`: listed only
 * in strict mode, where the world has other quests on the npc and its first menu is that chooser
 * (the plain runs talk to a lone quest, so no chooser opens there). The label is exact: strict
 * still fails OPTIONS if the entry is not in the menu, and a missing label below it still fails.
 */
fun speakAbout(title: String): List<String> =
    if (PlaythroughMode.strict) listOf("Speak about $title") else emptyList()

/**
 * An option of a `talk` picked only if a menu offers it: at the menu it would be picked from, an absent one is
 * dropped and the next listed option is matched instead, and it is never reported as "never offered". For a
 * shared npc's quest chooser (`Speak about <title>`) that shows only while another quest wants the npc, as a
 * player picks it when it is there.
 */
fun ifOffered(label: String): String = IF_OFFERED + label

/** The mark of an option listed with [ifOffered]; PlaythroughRunner's option matcher reads it (its companion is private). */
const val IF_OFFERED: String = "if offered: "

fun playthrough(
    quest: QuestDef,
    vararg scripts: KClass<out PluginScript>,
    block: PlaythroughBuilder.() -> Unit,
): Playthrough {
    require(scripts.isNotEmpty()) { "${quest.name}: pass the quest's PluginScript class(es)." }
    val builder = PlaythroughBuilder().apply(block)
    return Playthrough(
        quest, scripts.toList(), builder.steps.toList(), builder.loginRelocations.toList(), builder.strictStart,
        builder.strictTeleports.toList(), builder.combat,
    )
}

/** Parses the `level_mx_mz_lx_lz` coords format used by the `npcs.toml` spawn files. */
fun coords(text: String): CoordGrid {
    val parts = text.split('_').map(String::toInt)
    require(parts.size == 5) { "Expected level_mx_mz_lx_lz, got '$text'." }
    return CoordGrid(parts[0], parts[1], parts[2], parts[3], parts[4])
}

/**
 * Closes a step's dialogue part-way (as a client close or walking off does: the script's dialogue
 * is cancelled), once every option the step lists has been picked. For "close at a hand-in, then
 * talk again" checks on npc / loc / use-item steps; a plain Talk-to closed after N pages can use
 * [PlaythroughBuilder.talkAndClose] instead.
 */
sealed class CloseAt {
    abstract val desc: String

    /** Closes after [pages] more pages (0: on the first page after the last listed option). */
    class AfterPages(val pages: Int) : CloseAt() {
        override val desc: String
            get() = "closing after $pages page(s)"
    }

    /** Closes on the first message / object box (item hand-ins are boxes). */
    object Box : CloseAt() {
        override val desc: String
            get() = "closing at the box"
    }
}

private fun CloseAt?.suffix(): String = if (this == null) "" else " (${this.desc})"

sealed class PlaythroughStep {
    abstract val desc: String

    /**
     * Places a [loc] at [at] that a skill outside the test would create (e.g. a lit `fire`); never
     * for map locs, which must be found where they really are.
     */
    class PlaceLoc(val loc: String, val at: CoordGrid) : PlaythroughStep() {
        override val desc: String
            get() = "place $loc at $at"
    }

    /** Puts [count] of [obj] straight into the inventory (gathering is not under test). */
    /**
     * SpecPlayer: gives [obj] up to [count] only when the player carries fewer (inv + worn), and
     * logs a `SPECGRANT` line (the report's `grant` gap) naming [why]. Carrying enough = nothing.
     */
    class GrantIfMissing(val obj: String, val count: Int, val why: String) : PlaythroughStep() {
        override val desc: String
            get() = "grant if missing $count x $obj ($why)"
    }

    /** SpecPlayer: records [stats] xp and [objs] inv+worn counts into [PlaythroughMode.snapshots][label]. */
    class Snapshot(val label: String, val stats: List<String>, val objs: List<String>) : PlaythroughStep() {
        override val desc: String
            get() = "snapshot $label"
    }

    class Give(val obj: String, val count: Int) : PlaythroughStep() {
        override val desc: String
            get() = "give $count x $obj"
    }

    /** Clicks the npc op labelled [op] (e.g. "Talk-to"; `"A|B"` tries each label) on [npc]. */
    class NpcOp(
        val npc: String,
        val op: String,
        val at: CoordGrid?,
        val options: List<String>,
        val expectDialogue: Boolean,
        val closeAt: CloseAt? = null,
        /** Interruption sweep only: menu labels of the re-talk after a close (a resume menu). */
        val resume: List<String> = emptyList(),
        /**
         * Interruption sweep only: who carries the conversation on once the step's dialogue
         * moved the state and was closed (the player has moved on to them), with their spawn.
         */
        val resumeNpc: Pair<String, CoordGrid?>? = null,
        /** [resumeNpc] takes over only from this quest state on (null: once the state moves). */
        val resumeFromState: Int? = null,
        /**
         * Stand here and click without approaching (like [LocOp.from]): talking across bars or a
         * counter, where the approach would pick a tile the player can't walk to.
         */
        val from: CoordGrid? = null,
        /**
         * The quest spawns this npc itself (a cutscene, a summoned boss): skip the world-spawn
         * check and spawn it at [at] (or next to the player) as before.
         */
        val scripted: Boolean = false,
        /**
         * Fallback labels, used only when a menu opens with no [options] left: the first one the
         * menu offers is picked (SpecPlayer walks a section's menus out with these).
         */
        val walkOut: List<String> = emptyList(),
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $npc${closeAt.suffix()}"
    }

    /**
     * Takes (op3) the ground [obj] nearest [near] within [radius]; if none is in the test world
     * (map obj spawns aren't loaded) one is placed at [near] (logged as a warning).
     */
    /** [from]: the tile to take it from (an obj on a table: one orthogonal side without a wall). */
    /** [placeIfMissing] false: no [obj] on the floor fails the step (SpecPlayer drop sources: no stand-in item). */
    class PickUp(
        val obj: String,
        val near: CoordGrid,
        val radius: Int,
        val from: CoordGrid? = null,
        val placeIfMissing: Boolean = true,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "take $obj near $near"
    }

    /**
     * Clicks the loc op labelled [op] (`"A|B"` tries each label) on the [loc] found within [radius]
     * tiles of [near].
     */
    class LocOp(
        val loc: String,
        val op: String,
        val near: CoordGrid,
        val radius: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
        val side: Side? = null,
        /** Stand on exactly this tile instead (a wall used from its own tile: Olaf's gate). */
        val from: CoordGrid? = null,
        val closeAt: CloseAt? = null,
        /** false: don't wait for the player to settle (the op suspends on an interface). */
        val settle: Boolean = true,
        /** A step done again once the loc changed form (the plank is out): this op of the new form does it. */
        val resumeOp: String? = null,
        /** A step done again once the loc already acted (a door that moved the player): talk to this npc instead. */
        val resumeTalk: String? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $loc${closeAt.suffix()}"
    }

    /** Uses inventory [obj] on [npc]. */
    class UseOnNpc(
        val obj: String,
        val npc: String,
        val at: CoordGrid?,
        val options: List<String>,
        val expectDialogue: Boolean,
        val closeAt: CloseAt? = null,
        /**
         * The quest spawns this npc itself (a cutscene, a summoned boss): skip the world-spawn
         * check and spawn it at [at] (or next to the player) as before.
         */
        val scripted: Boolean = false,
        /** Done again after the chat took [obj]: use this item on the npc instead (the quest's other way on). */
        val resumeObj: String? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $npc${closeAt.suffix()}"
    }

    /** Uses inventory [obj] on the [loc] found within [radius] tiles of [near]. */
    class UseOnLoc(
        val obj: String,
        val loc: String,
        val near: CoordGrid,
        val radius: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
        val closeAt: CloseAt? = null,
        /** Stand on exactly this tile instead (an item used from a distance through an ap trigger). */
        val from: CoordGrid? = null,
        /**
         * Log out and back in (the real save pipeline) on the first tick this holds while the action
         * still runs: a cutscene or sequence cut short by a logout (Corsair Curse 49).
         */
        val relogWhen: ((org.rsmod.game.entity.Player) -> Boolean)? = null,
        /** With [from]: the use itself moves the player at once (a rope down a cave), so leaving [from] is no walk. */
        val movesAway: Boolean = false,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $loc${closeAt.suffix()}" + if (relogWhen != null) " (relog mid-action)" else ""
    }

    /**
     * Uses inventory [obj] on every [loc] within [radius] of [near] (closest first), e.g. a rune on
     * each of a room's pillars; fails if fewer than [expected] are found.
     */
    class UseOnEachLoc(
        val obj: String,
        val loc: String,
        val near: CoordGrid,
        val radius: Int,
        val expected: Int,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on each $loc"
    }

    /**
     * Repeats a loc op (at most [attempts] times) until the inventory holds exactly [count] of
     * [obj]: for searches and repairs that succeed at random (Gertrude's kitten crates, Dwarf
     * Cannon's railings).
     */
    /**
     * A looping loc op (Sleeping Giants' Heat-preform / grindstone): click it, let it run up to [ticks]
     * ticks or until [until] holds, then cancel it as a walk click would (clearPendingAction, once the
     * player isn't delayed). Fails when [until] is given and never holds.
     * The action must be cancellable: a weak queue or a pending action. A hard `delay()` loop keeps the
     * player delayed, so neither this step nor a real walk click can stop it (Sleeping Giants, 2026-11-30).
     */
    class LocOpFor(
        val loc: String,
        val op: String,
        val near: CoordGrid,
        val radius: Int,
        val ticks: Int,
        val until: ((org.rsmod.game.entity.Player) -> Boolean)?,
        val untilDesc: String,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $loc for up to $ticks ticks" + if (until != null) " until $untilDesc" else ""
    }

    class LocOpUntil(
        val loc: String,
        val op: String,
        val near: CoordGrid,
        val radius: Int,
        val obj: String,
        val count: Int,
        val attempts: Int,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $loc until carrying $count x $obj"
    }

    /** [LocOp] from [from] again until the player stands on [land] (an op a skill roll can fail), within [attempts]. */
    class LocOpUntilAt(
        val loc: String,
        val op: String,
        val near: CoordGrid,
        val radius: Int,
        val from: CoordGrid,
        val land: CoordGrid,
        val attempts: Int,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $loc until at $land"
    }

    /** Eats [food] (the real Eat click) when hitpoints are below [below]% of base; else nothing. */
    class EatIfBelow(val food: String, val below: Int) : PlaythroughStep() {
        override val desc: String
            get() = "eat $food if below $below%"
    }

    /** Uses inventory [obj] on inventory [target]. */
    class UseOnHeld(
        val obj: String,
        val target: String,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $target"
    }

    /** Picks [subop] in the inventory right-click sub-menu of [op] on [obj] (rev 243 IF_SUBOP). */
    class HeldSubOp(
        val obj: String,
        val op: String,
        val subop: String,
        /** Send exactly this packet subop value (pins the client's index base). */
        val raw: Int? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op > $subop on $obj (inventory sub-menu)"
    }

    /** Clicks the inventory op labelled [op] on [obj]; `"Wear|Wield"` tries each label. */
    class HeldOp(
        val obj: String,
        val op: String,
        val options: List<String>,
        val expectDialogue: Boolean,
        /** false: don't wait for the player to settle (the op suspends on an interface). */
        val settle: Boolean = true,
        /**
         * true: click the op like the client does (an inv_items If3Button through the real
         * HeldOpScript, which closes interfaces and checks busy state) instead of calling opHeldN.
         */
        val click: Boolean = false,
        /** Closes the dialogue part-way, as for [NpcOp] (the interruption case). */
        val closeAt: CloseAt? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $obj (inventory${if (click) " click" else ""})${closeAt.suffix()}"
    }

    /**
     * Clicks [op] on [npc] like [NpcOp], answers [closeAfter] dialogue pages (menus pick from
     * [options]), then closes the dialogue as the client's close button does (`CloseModal` ->
     * `ifClose`). The step passes once the player is idle and no dialogue reopens.
     */
    class Interrupt(
        val npc: String,
        val op: String,
        val at: CoordGrid?,
        val options: List<String>,
        val closeAfter: Int,
        val scripted: Boolean = false,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $npc, close after $closeAfter page(s)"
    }

    /**
     * Puts the player on [coords] (travel is not under test): for steps done where no npc or loc
     * stands, such as a spade dig. Strict mode walks there, unless [teleport]: OSRS itself moves
     * the player there (a quest teleport or cutscene the runner can't trigger). [expectDialogue]:
     * arriving opens the quest's dialogue (an `onZone` scene: Writing's on the Wall's war tent),
     * which is then driven like any other step's, picking [options] in order.
     */
    class StandAt(
        val coords: CoordGrid,
        val teleport: Boolean = false,
        val expectDialogue: Boolean = false,
        val options: List<String> = emptyList(),
    ) : PlaythroughStep() {
        override val desc: String
            get() = (if (teleport) "teleport to $coords" else "stand at $coords") + if (expectDialogue) " + dialogue" else ""
    }

    /** Sets [varbit] to [value]: progress a skill tracks outside the quest (e.g. catches). */
    class SetVarbit(val varbit: String, val value: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set varbit $varbit = $value"
    }

    /** Sets server varp [varp] to [value]: a skill's saved state, e.g. a planting/brewing minute. */
    class SetVarp(val varp: String, val value: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set varp $varp = $value"
    }

    /** Sets [stat]'s base and current level (quest requirements; training is not under test). */
    class SetLevel(val stat: String, val level: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set $stat level $level"
    }

    /**
     * Sets the quest state directly: only past a random roll the runner can't drive (a lockpick
     * that fails 1 time in 3). Say which roll in a comment.
     */
    class ForceState(val state: Int) : PlaythroughStep() {
        override val desc: String
            get() = "force state $state"
    }

    /**
     * Marks another quest complete: a requirement the playthrough doesn't play (a varp quest
     * [SetVarbit] can't reach, e.g. Priest in Peril before Rum Deal).
     */
    class CompleteOtherQuest(val other: QuestDef) : PlaythroughStep() {
        override val desc: String
            get() = "requirement: ${other.name} complete"
    }

    /**
     * Dialogue tree walk (quest definition of done #4): at each of [states] (null: 0, every state
     * constant the quest's classes declare, and the end state) talks to [npc] (null: every npc the
     * quest binds via QuestTalk) and walks every option branch, failing on a crash, a loop or a
     * dead end. Each path starts from the same inventory and quest state, and with [varps] (sym
     * name -> value) set again: a quest whose progress is in its own varps (Shield of Arrav's
     * gangs) is walked at each of those states, and a pick that advances them doesn't leak into
     * the next path.
     */
    class WalkTalk(
        val npc: String?,
        val states: List<Int>?,
        val maxPaths: Int,
        val varps: Map<String, Int> = emptyMap(),
    ) : PlaythroughStep() {
        override val desc: String
            get() = "walk every dialogue branch of ${npc ?: "every quest npc"}"
    }

    /**
     * Kills [npc] near [at] again and again, as a player farming a drop does, until [obj] lies on
     * the floor within [radius] of [at], then picks it up; fails after [maxKills] kills. The drop
     * is rolled by the real drop tables (no forced roll, no placed item).
     */
    class KillForDrop(val npc: String, val at: CoordGrid, val obj: String, val maxKills: Int, val radius: Int) : PlaythroughStep() {
        override val desc: String
            get() = "kill $npc until it drops $obj"
    }

    /** Spawns [npc] and kills it with one big hit (needs the death scripts loaded). */
    class Kill(
        val npc: String,
        val at: CoordGrid?,
        val scripted: Boolean = false,
        val harnessOnly: Boolean = false,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "kill $npc"
    }

    /**
     * Kills the live [npc] the quest itself spawned within [radius] of [near] (a personal clone,
     * not a fresh test spawn) with one big hit. With [credit] false nobody is credited, so it dies
     * without an `NpcKilledEvent` (as an unkilled despawn would end it). [mes], when set, must be
     * sent as a game message by the time it's gone. Any dialogue the death opens (DM's "Defeating
     * the Illusive") is then driven to idle, answering menus with [options], as [NpcKilled] does.
     */
    class KillSpawned(
        val npc: String,
        val near: CoordGrid,
        val radius: Int,
        val credit: Boolean,
        val mes: String?,
        val options: List<String> = emptyList(),
    ) : PlaythroughStep() {
        override val desc: String
            get() = "kill the spawned $npc" + if (credit) "" else " (no credit)"
    }

    /**
     * Hits the quest's live [npc] near [near] once for [damage] (0 = no hit) with the worn weapon,
     * then asserts it is alive with [expectHp] hitpoints (a final-blow rule, a heal).
     */
    class HitSpawned(val npc: String, val near: CoordGrid, val radius: Int, val damage: Int, val expectHp: Int) :
        PlaythroughStep() {
        override val desc: String
            get() = "hit the spawned $npc for $damage, expect $expectHp hp"
    }

    /** Asserts whether a live [npc] stands within [radius] of [near]. */
    /** Stages [npc]'s real world spawn nearest [at] (only talked-to npcs are staged otherwise). */
    class WorldNpc(val npc: String, val at: CoordGrid) : PlaythroughStep() {
        override val desc: String
            get() = "stage world $npc near $at"
    }

    class ExpectNpc(val npc: String, val near: CoordGrid, val radius: Int, val present: Boolean) :
        PlaythroughStep() {
        override val desc: String
            get() = "expect $npc ${if (present) "near" else "not near"} $near"
    }

    /** Advances [ticks] game ticks with the player left alone. */
    /**
     * A real fight (needs `combat = true`): Attack on [npc], then ticks until [until] holds, the
     * player clicking Attack again whenever the interaction drops (as a player would).
     */
    class Fight(
        val npc: String,
        /** Set by the runner right before the fight, with full health and prayer. */
        val stats: CombatStats,
        val at: CoordGrid?,
        val untilDesc: String,
        val maxTicks: Int,
        val until: (org.rsmod.game.entity.Player, org.rsmod.game.entity.Npc) -> Boolean,
        /** Fight the game's own live spawn near [at] (a quest-spawned npc), not a runner-staged one. */
        val spawned: Boolean = false,
        /** Once [until] holds, page the dialogue that opens (with these options); null = none expected. */
        val then: List<String>? = null,
        /** Food eaten (its Eat op, the real inventory click) whenever hitpoints drop below [eatBelow]% of base. */
        val food: String? = null,
        val eatBelow: Int = 50,
        /**
         * The levels are the player's as the quest left them (a drained prayer, a hurt player): [stats] is only checked
         * against the base levels, nothing is set or restored.
         */
        val asTheyAre: Boolean = false,
        /** Prayer potions, by dose (any of them, the fewest doses first): one is drunk when prayer drops below [drinkBelow]. */
        val drink: List<String> = emptyList(),
        val drinkBelow: Int = 0,
        /** A prayer (as [Pray] names it) clicked on again whenever it is off and there are prayer points for it. */
        val keepPraying: String? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "fight $npc until $untilDesc"
    }

    /** Turns on [prayer] (its enabled varbit, e.g. protect_from_missiles) by clicking the real prayer tab button. */
    class Pray(val prayer: String) : PlaythroughStep() {
        override val desc: String
            get() = "pray $prayer"
    }

    class Idle(val ticks: Int) : PlaythroughStep() {
        override val desc: String
            get() = "idle $ticks ticks"
    }

    /**
     * Spawns [npc] and publishes its `NpcKilledEvent` with the player as the hero (combat is not
     * under test), then drives any dialogue the quest opens for the kill.
     */
    /**
     * [retalk]: what a player does when the talk the kill opens was closed (the kill itself can't be
     * done again): the sweep's redo talks to that npc instead (Mudfoot replays his after-battle talk).
     */
    class NpcKilled(
        val npc: String,
        val at: CoordGrid?,
        val scripted: Boolean = false,
        val retalk: NpcOp? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$npc killed"
    }

    /**
     * Clicks button [component] (`interface:component` sym name) on the open modal interface;
     * [sub] is a dynamic child's slot (-1: the component itself), [op] the op slot (1-10).
     */
    /** [obj]: the clicked slot's obj, as the client sends it (shop slots check it). */
    /** A drag on [component] from sub [fromSub] to [toSub] (IfButtonD: DS2's fossil map swaps). */
    class IfButtonD(
        val component: String,
        val fromSub: Int,
        val toSub: Int,
        val fromObj: String? = null,
        val toObj: String? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "drag $component $fromSub -> $toSub"
    }

    class IfButton(
        val component: String,
        val sub: Int = -1,
        val op: Int = 1,
        val obj: String? = null,
        /** false: a click that opens a `menu()` (Minigame Teleport); the next step picks with pauseButton. */
        val settle: Boolean = true,
    ) : PlaythroughStep() {
        override val desc: String
            get() = if (sub < 0 && op == 1) "click $component" else "click $component[$sub] op$op"
    }

    /**
     * Casts [spell] (a spellbook component sym, `magic_spellbook:low_alchemy`) on the held [obj]:
     * the client's spell-on-item (alchemy, superheat, enchant).
     */
    class CastOnHeld(val spell: String, val obj: String) : PlaythroughStep() {
        override val desc: String
            get() = "cast $spell on $obj"
    }

    /** Takes worn [obj] off into the inventory. */
    /** [options]/[expectDialogue]: a script that opens a dialogue on unequip (Darklight's reward). */
    class Unequip(
        val obj: String,
        val options: List<String> = emptyList(),
        val expectDialogue: Boolean = false,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "unequip $obj"
    }

    /** Sends resume_pausebutton on [component] (sym name) with [sub], as a client script does. */
    class PauseButton(val component: String, val sub: Int) : PlaythroughStep() {
        override val desc: String
            get() = "pause button $component sub $sub"
    }

    /**
     * Logs out and back in: the player is saved to a real SQLite db through the production save
     * pipelines, dropped, and a fresh player is loaded from that db (production load pipelines +
     * appliers) and registered at the saved coords. Later steps play on the reloaded player. Fails
     * if a `Perm` varp, a `Perm` inv (inv / worn / bank), a stat or the coords differ afterwards.
     */
    object Relog : PlaythroughStep() {
        override val desc: String
            get() = "relog"
    }

    /**
     * A logout in the middle of a sequence (during a follower/tail, between a fight's start and
     * the kill, inside a cutscene or instance): the player is dropped even if busy (a disconnect
     * doesn't wait), saved, and logged back in on a NEW slot, so per-player script state keyed by
     * the old `uid` / `Player` is gone, as it is live. [restart]: also a server restart: the
     * quest's temp npcs around the player (fight opponents, followers) are despawned. Later steps
     * must then resume the way a player would (talk to the quest npc again, re-enter, ...).
     */
    /**
     * SpecPlayer: [op] on (or [use] an item on) the nearest real [loc] within [radius] tiles of
     * the player, for spec interacts with no tile (the previous edge left the player nearby).
     */
    class LocNearPlayer(val loc: String, val op: String?, val use: String?, val radius: Int, val options: List<String> = emptyList()) : PlaythroughStep() {
        override val desc: String
            get() = (if (use != null) "use $use on" else "$op") + " the nearest $loc (within $radius)"
    }

    /** Buys [count] x [obj] (Buy-1 clicks) from the shop the last Trade opened. */
    class BuyFromShop(val obj: String, val count: Int) : PlaythroughStep() {
        override val desc: String
            get() = "buy $count x $obj from the open shop"
    }

    /**
     * Start ([on]) / end of a timed run (Tears of Guthix, a minigame round) where OSRS ends the
     * run on logout: the runner's auto-relog and auto-mid-relog are paused in between (logged
     * with [reason]). Declared relogs ([RelogHere], [Relog]) still run. See
     * [PlaythroughBuilder.timedRun].
     */
    class TimedRun(val on: Boolean, val reason: String) : PlaythroughStep() {
        override val desc: String
            get() = if (on) "timed run start ($reason): no auto-relog" else "timed run end ($reason)"
    }

    /**
     * From here on the playthrough's state is [quest]'s (null: the playthrough's own quest again).
     * See [PlaythroughBuilder.part].
     */
    class Part(val quest: QuestDef?) : PlaythroughStep() {
        override val desc: String
            get() = "part: ${quest?.name ?: "the playthrough's own quest"}"
    }

    /**
     * Loads the real map locs (and collision) of every zone within [radius] tiles of [at] into
     * the test world before the next step, so a step can op a loc in a zone the player hasn't
     * walked into yet (instead of priming it with a dummy op). See [PlaythroughBuilder.preloadZone].
     */
    class PreloadZone(val at: CoordGrid, val radius: Int) : PlaythroughStep() {
        override val desc: String
            get() = "preload zone locs around $at (radius $radius)"
    }

    class RelogHere(val restart: Boolean) : PlaythroughStep() {
        override val desc: String
            get() = if (restart) "relog here (server restart)" else "relog here"
    }

    /**
     * [op] on an npc the quest itself spawned (e.g. a trolley), the closest of type [npc]; the
     * player first stands at its tile + ([dx], [dz]) (which side matters for a push).
     */
    class NpcOpFrom(
        val npc: String,
        val op: String,
        val dx: Int,
        val dz: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
        /** A spellbook component sym (`magic_spellbook:wind_strike`): cast it on the npc instead. */
        val spell: String? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = if (spell != null) "cast $spell on $npc from ($dx, $dz)" else "$op $npc from ($dx, $dz)"
    }

    /** Server-side setup the steps can't drive (e.g. the farming clock); [desc] names it. */
    class Server(
        override val desc: String,
        val keepModal: Boolean = false,
        val action: (org.rsmod.game.entity.Player) -> Unit,
    ) : PlaythroughStep()

    /**
     * A spellbook [spell] (`interface:component`) cast on the ground [obj] nearest [near], from
     * [from] (Telekinetic Grab from outside a room), as the client's OpObjT sends it.
     */
    class CastOnObjFrom(
        val spell: String,
        val obj: String,
        val near: CoordGrid,
        val from: CoordGrid,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "cast $spell on $obj"
    }

    /** A spellbook [spell] (`interface:component`) cast on the [loc] nearest [near] (OpLocT). */
    class CastOnLoc(
        val spell: String,
        val loc: String,
        val near: CoordGrid,
        val radius: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "cast $spell on $loc"
    }

    /** Queues [values] on the test RNG (`random.then`), for a roll made mid-run. */
    object ClearPins : PlaythroughStep() {
        override val desc: String = "clear pinned random"
    }

    class PinRandom(val values: List<Int>, override val desc: String = "pin random $values") : PlaythroughStep()

    /**
     * What a player does to get back to where the next step can be done again (leave a room a closed chat
     * left them in): run, in the interruption sweep, before each redo of the next step. Nothing in the
     * plain run. See [PlaythroughBuilder.redoFirst].
     */
    class RedoFirst(val steps: List<PlaythroughStep>) : PlaythroughStep() {
        override val desc: String = "redo first: ${steps.joinToString { it.desc }}"
    }

    /** Marks the next step as closed once in the interruption sweep, see [PlaythroughBuilder.interruptOnce]. */
    object InterruptOnce : PlaythroughStep() {
        override val desc: String = "interrupt the next step once"
    }

    /** Every step roll reads [value] until clearPins, see fillRandom. */
    class FillRandom(val value: Int, override val desc: String = "every step roll reads $value") :
        PlaythroughStep()

    /** Values for the world roller made under [caller] (a simple class name), see pinTickerRandom. */
    class PinTickerRandom(
        val caller: String,
        val values: List<Int>,
        override val desc: String = "pin $caller's world rolls $values",
    ) : PlaythroughStep()

    /**
     * Hands the runner to a test that loops over many cases in one scope (SharedNpcTalkTest);
     * the playthrough quest's state is put back afterwards.
     */
    class Probe(override val desc: String, val block: PlaythroughProbe.() -> Unit) : PlaythroughStep()

    /** Turns the player's QuestGates feature toggle on or off (it gates quest-point checks). */
    class QuestGates(val on: Boolean) : PlaythroughStep() {
        override val desc: String
            get() = "quest gates ${if (on) "on" else "off"}"
    }

    /** Sets the player's quest points (the `qp` varp) for a quest-point requirement. */
    class SetQuestPoints(val points: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set quest points $points"
    }

    /** Sets another quest's state, e.g. one short of complete for a requirement check. */
    class SetOtherQuestState(val other: QuestDef, val state: Int) : PlaythroughStep() {
        override val desc: String
            get() = "requirement: ${other.name} state $state"
    }

    /** Asserts the quest has started (state > 0). */
    object ExpectStarted : PlaythroughStep() {
        override val desc: String
            get() = "expect started"
    }

    /** [plainOnly]: a state a closed chat reaches only later (the next step's recovery proves it). */
    class ExpectState(val state: Int, val plainOnly: Boolean = false) : PlaythroughStep() {
        override val desc: String
            get() = "expect state $state"
    }

    object ExpectComplete : PlaythroughStep() {
        override val desc: String
            get() = "expect complete"
    }

    class ExpectCarrying(val obj: String, val count: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect carrying $count x $obj"
    }

    /** [plainOnly]: a choice a closed chat skips (e.g. naming the crab's instrument). */
    class ExpectVarbit(val varbit: String, val value: Int, val plainOnly: Boolean = false) :
        PlaythroughStep() {
        override val desc: String
            get() = "expect varbit $varbit = $value"
    }

    /** Asserts the player stands on plane [level] (a ladder or stairs moved them). */
    class ExpectLevel(val level: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect level $level"
    }

    class ExpectNotCarrying(val obj: String) : PlaythroughStep() {
        override val desc: String
            get() = "expect not carrying $obj"
    }

    class ExpectNotOnFloor(val obj: String, val near: CoordGrid, val radius: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect no $obj on the floor within $radius of $near"
    }

    /**
     * [walkable]: the player's tile must also be walkable in the real map's collision. [plainOnly]: a
     * teleport a closed chat skips (the player walks there instead), so only the plain run checks it.
     */
    class ExpectNear(
        val coords: CoordGrid,
        val radius: Int,
        val walkable: Boolean = false,
        val plainOnly: Boolean = false,
    ) :
        PlaythroughStep() {
        override val desc: String
            get() = "expect within $radius of $coords" + if (walkable) " (walkable)" else ""
    }

    /**
     * Asserts the last dialogue step's chat pages did ([heard]) or did not show [text]; with [textOf], the text is
     * worked out when the step runs (a random pick's text) and [text] only names it.
     */
    class ExpectHeard(
        val text: String,
        val heard: Boolean,
        val textOf: ((org.rsmod.game.entity.Player) -> String)? = null,
    ) : PlaythroughStep() {
        override val desc: String
            get() = if (heard) "expect heard \"$text\"" else "expect not heard \"$text\""
    }

    /** Asserts the last dialogue step's chat pages did ([shown]) or did not show [npc]'s chathead. */
    class ExpectChathead(val npc: String, val shown: Boolean) : PlaythroughStep() {
        override val desc: String
            get() = if (shown) "expect chathead $npc" else "expect no chathead $npc"
    }

    /** Asserts a game message (chatbox, not a dialogue page) of the last few steps contained [text]. */
    class ExpectMessage(val text: String) : PlaythroughStep() {
        override val desc: String
            get() = "expect message \"$text\""
    }
}

@DslMarker annotation class PlaythroughDslMarker

/**
 * The step DSL. `options` are dialogue menu labels picked in order, one per menu that opens; every
 * other dialogue page is clicked through. A menu whose labels don't contain the next option, a menu
 * with no option left, or an option never offered all fail the step.
 */
@PlaythroughDslMarker
class PlaythroughBuilder {
    internal val steps = mutableListOf<PlaythroughStep>()
    internal val loginRelocations = mutableListOf<LoginRelocation>()

    /** Strict mode: the start tile (see [Playthrough.strictStart]). */
    var strictStart: CoordGrid? = null

    /** Real combat for this playthrough (see [Playthrough.combat]); `combat = true` in the block. */
    var combat: Boolean = false

    internal val strictTeleports = mutableListOf<StrictTeleportArea>()

    /**
     * Strict mode: the box [x] x [z] (on [level], any if null) is a quest-only area (an instance, a
     * cutscene map) the quest itself teleports into or out of. A walk that starts or ends in it and
     * finds no route teleports, logged with [reason] and listed in the strict report.
     */
    fun strictTeleportArea(x: IntRange, z: IntRange, reason: String, level: Int? = null) {
        strictTeleports += StrictTeleportArea(x, z, level, reason)
    }

    /**
     * Declares (for the whole playthrough, not a step) that logging in inside the box [x] x [z]
     * (on [level], or any level if null) moves the player to [to] by design, e.g. Forgettable
     * Tale's mines (Wiki: "you will be transported out in the city"). Every relog, explicit or
     * automatic, then accepts exactly that coords change (logged with [reason]); any other coords
     * change, and every other lost-on-relog check, still fails. After an automatic relog the
     * runner puts the player back where they were so the scripted route goes on; an explicit
     * [relog] leaves them at [to].
     */
    fun expectLoginRelocation(x: IntRange, z: IntRange, to: CoordGrid, reason: String, level: Int? = null) {
        loginRelocations += LoginRelocation(x, z, level, to, reason)
    }

    fun placeLoc(loc: String, at: CoordGrid) {
        steps += PlaythroughStep.PlaceLoc(loc, at)
    }

    fun give(obj: String, count: Int = 1) {
        steps += PlaythroughStep.Give(obj, count)
    }

    /**
     * "Talk-to" [npc] at its real world spawn: the toml `[[spawn]]` of [npc], or of a multinpc base
     * showing it, within 12 tiles of [at] (anywhere if null; the one nearest the player). No such
     * spawn fails the step, as the client would never show that npc there. [scripted]: the quest
     * spawns it (spawned at [at] or next to the player, unchecked). [from]: click from that tile
     * without approaching. With [closeAt], the dialogue is closed part-way once every option is
     * picked.
     */
    fun talk(
        npc: String,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        closeAt: CloseAt? = null,
        resume: List<String> = emptyList(),
        resumeNpc: Pair<String, CoordGrid?>? = null,
        resumeFromState: Int? = null,
        from: CoordGrid? = null,
        scripted: Boolean = false,
        walkOut: List<String> = emptyList(),
    ) {
        steps +=
            PlaythroughStep.NpcOp(
                npc, "Talk-to", at, options, true, closeAt, resume, resumeNpc, resumeFromState,
                from = from, scripted = scripted, walkOut = walkOut,
            )
    }

    fun npcOp(
        npc: String,
        op: String,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        expectDialogue: Boolean = true,
        closeAt: CloseAt? = null,
        resume: List<String> = emptyList(),
        from: CoordGrid? = null,
        scripted: Boolean = false,
    ) {
        steps +=
            PlaythroughStep.NpcOp(
                npc, op, at, options, expectDialogue, closeAt, resume, from = from, scripted = scripted,
            )
    }

    fun pickUp(obj: String, near: CoordGrid, radius: Int = 10, from: CoordGrid? = null, placeIfMissing: Boolean = true) {
        steps += PlaythroughStep.PickUp(obj, near, radius, from, placeIfMissing)
    }

    /** See [PlaythroughStep.KillForDrop]. */
    fun killForDrop(npc: String, obj: String, at: CoordGrid, maxKills: Int = 200, radius: Int = 16) {
        steps += PlaythroughStep.KillForDrop(npc, at, obj, maxKills, radius)
    }

    fun locOp(
        loc: String,
        op: String,
        near: CoordGrid,
        options: List<String> = emptyList(),
        radius: Int = DEFAULT_LOC_RADIUS,
        expectDialogue: Boolean = false,
        side: Side? = null,
        from: CoordGrid? = null,
        closeAt: CloseAt? = null,
        settle: Boolean = true,
        resumeOp: String? = null,
        resumeTalk: String? = null,
    ) {
        steps +=
            PlaythroughStep.LocOp(
                loc,
                op,
                near,
                radius,
                options,
                expectDialogue,
                side = side,
                from = from,
                closeAt = closeAt,
                settle = settle,
                resumeOp = resumeOp,
                resumeTalk = resumeTalk,
            )
    }

    fun useOnNpc(
        obj: String,
        npc: String,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        expectDialogue: Boolean = true,
        closeAt: CloseAt? = null,
        scripted: Boolean = false,
        resumeObj: String? = null,
    ) {
        steps += PlaythroughStep.UseOnNpc(obj, npc, at, options, expectDialogue, closeAt, scripted, resumeObj)
    }

    fun useOnLoc(
        obj: String,
        loc: String,
        near: CoordGrid,
        options: List<String> = emptyList(),
        radius: Int = DEFAULT_LOC_RADIUS,
        expectDialogue: Boolean = false,
        closeAt: CloseAt? = null,
        from: CoordGrid? = null,
        relogWhen: ((org.rsmod.game.entity.Player) -> Boolean)? = null,
        movesAway: Boolean = false,
    ) {
        steps +=
            PlaythroughStep.UseOnLoc(obj, loc, near, radius, options, expectDialogue, closeAt, from, relogWhen, movesAway)
    }

    fun useOnEachLoc(
        obj: String,
        loc: String,
        near: CoordGrid,
        radius: Int = DEFAULT_LOC_RADIUS,
        expected: Int = 1,
    ) {
        steps += PlaythroughStep.UseOnEachLoc(obj, loc, near, radius, expected)
    }

    fun locOpUntil(
        loc: String,
        op: String,
        near: CoordGrid,
        obj: String,
        count: Int,
        radius: Int = DEFAULT_LOC_RADIUS,
        attempts: Int = DEFAULT_ATTEMPTS,
    ) {
        steps += PlaythroughStep.LocOpUntil(loc, op, near, radius, obj, count, attempts)
    }

    /** See [PlaythroughStep.LocOpUntilAt]. */
    fun locOpUntilAt(
        loc: String,
        op: String,
        near: CoordGrid,
        from: CoordGrid,
        land: CoordGrid,
        radius: Int = DEFAULT_LOC_RADIUS,
        attempts: Int = DEFAULT_ATTEMPTS,
    ) {
        steps += PlaythroughStep.LocOpUntilAt(loc, op, near, radius, from, land, attempts)
    }

    /** See [PlaythroughStep.EatIfBelow]. */
    fun eatIfBelow(food: String, below: Int) {
        steps += PlaythroughStep.EatIfBelow(food, below)
    }

    /** See [PlaythroughStep.LocOpFor]: hold a looping loc op, then cancel it like a walk click. */
    fun locOpFor(
        loc: String,
        op: String,
        near: CoordGrid,
        ticks: Int,
        radius: Int = DEFAULT_LOC_RADIUS,
        untilDesc: String = "",
        until: ((org.rsmod.game.entity.Player) -> Boolean)? = null,
    ) {
        steps += PlaythroughStep.LocOpFor(loc, op, near, radius, ticks, until, untilDesc)
    }

    fun useOnHeld(
        obj: String,
        target: String,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.UseOnHeld(obj, target, options, expectDialogue)
    }

    fun heldOp(
        obj: String,
        op: String,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
        settle: Boolean = true,
        click: Boolean = false,
        closeAt: CloseAt? = null,
    ) {
        steps += PlaythroughStep.HeldOp(obj, op, options, expectDialogue, settle, click, closeAt)
    }

    /**
     * Right-click [op] > [subop] on [obj] in the inventory: sends the real rev 243 IF_SUBOP packet
     * through IfSubOpHandler (sub-op index 0-based into the obj's isubop list, as the 243 client sends it).
     */
    fun heldSubOp(obj: String, op: String, subop: String, raw: Int? = null) {
        steps += PlaythroughStep.HeldSubOp(obj, op, subop, raw)
    }

    /** Equips [obj] through its real inventory op (Wear / Wield / Equip). */
    fun wear(obj: String) {
        heldOp(obj, "Wear|Wield|Equip")
    }

    /**
     * "Talk-to" [npc], answer [closeAfter] pages, then close the dialogue mid-chat (the
     * interruption case: a re-talk afterwards must lose no items and not stall).
     */
    fun talkAndClose(
        npc: String,
        closeAfter: Int,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        scripted: Boolean = false,
    ) {
        steps += PlaythroughStep.Interrupt(npc, "Talk-to", at, options, closeAfter, scripted)
    }

    /**
     * Moves the player to [coords] (travel is not under test), e.g. a dig spot. Strict mode walks
     * there; [teleport] marks a move OSRS itself makes by teleport (strict mode teleports too).
     */
    fun standAt(
        coords: CoordGrid,
        teleport: Boolean = false,
        expectDialogue: Boolean = false,
        options: List<String> = emptyList(),
    ) {
        steps += PlaythroughStep.StandAt(coords, teleport, expectDialogue, options)
    }

    /** Sets a varbit the quest reads but a skill writes (gathering is not under test). */
    fun setVarbit(varbit: String, value: Int) {
        steps += PlaythroughStep.SetVarbit(varbit, value)
    }

    /** Sets a varp a skill saves (e.g. a growth/fermentation start minute; time is not under test). */
    fun setVarp(varp: String, value: Int) {
        steps += PlaythroughStep.SetVarp(varp, value)
    }

    /** Meets a level requirement: sets [stat] (a stat sym name, e.g. "smithing") to [level]. */
    fun setLevel(stat: String, level: Int) {
        steps += PlaythroughStep.SetLevel(stat, level)
    }

    /** [stats] ahead of a fight step, which sets them itself: for gear to put on, or for a monster that strikes first. */
    fun setCombatStats(stats: CombatStats) {
        for ((stat, level) in stats.levels) setLevel(checkNotNull(stat.internalName), level)
    }

    /**
     * Sets [gear]'s levels and puts it on piece by piece, the way a player does; an item the game refuses fails by
     * name. [weapon] and [ammo], already carried: the quest's own, worn in place of the set's. A set's ammo stays out
     * with another weapon.
     */
    fun putOn(gear: CombatGear, weapon: String? = null, ammo: String? = null) {
        setCombatStats(gear.stats)
        fun wearChecked(obj: String) {
            wear(obj)
            server("$obj is worn") { player ->
                val id = PlaythroughNames.obj(obj)
                check(player.worn.indices.any { player.worn[it]?.id == id }) { "$obj of '$gear' can't be worn" }
            }
        }
        for (obj in gear.armour) {
            give(obj)
            wearChecked(obj)
        }
        if (weapon == null) give(gear.weapon)
        wearChecked(weapon ?: gear.weapon)
        val arrows = ammo ?: gear.ammo.takeIf { weapon == null }
        if (arrows != null) {
            if (ammo == null) give(arrows, CombatGear.AMMO)
            wearChecked(arrows)
        }
        for ((rune, perCast) in gear.runes) give(rune, perCast * CombatGear.CASTS)
        give(gear.food, CombatGear.FOOD)
    }

    /** Walks every dialogue branch (see [PlaythroughStep.WalkTalk]). */
    fun walkTalk(
        npc: String? = null,
        states: List<Int>? = null,
        maxPaths: Int = 40,
        varps: Map<String, Int> = emptyMap(),
    ) {
        steps += PlaythroughStep.WalkTalk(npc, states, maxPaths, varps)
    }

    /** Skips a random roll by setting the quest state (comment which roll). */
    fun forceState(state: Int) {
        steps += PlaythroughStep.ForceState(state)
    }

    /** Meets a quest requirement: marks [other] complete (it is not played). */
    fun completeOtherQuest(other: QuestDef) {
        steps += PlaythroughStep.CompleteOtherQuest(other)
    }

    /** Turns the QuestGates feature on (quest-point gates only apply with it on) or off. */
    fun questGates(on: Boolean) {
        steps += PlaythroughStep.QuestGates(on)
    }

    fun setQuestPoints(points: Int) {
        steps += PlaythroughStep.SetQuestPoints(points)
    }

    /** Sets [other]'s state (a requirement one short of complete: `other.complete - 1`). */
    fun setOtherQuestState(other: QuestDef, state: Int) {
        steps += PlaythroughStep.SetOtherQuestState(other, state)
    }

    fun expectStarted() {
        steps += PlaythroughStep.ExpectStarted
    }

    /**
     * Kills [npc] at its world spawn ([scripted]: one the quest spawns, see [talk]). The npc must
     * show a client-visible Attack op, or the step fails (a player could not fight it). Set
     * [harnessOnly] only when the kill is a test-harness despawn, not a fight the quest has.
     */
    fun kill(npc: String, at: CoordGrid? = null, scripted: Boolean = false, harnessOnly: Boolean = false) {
        steps += PlaythroughStep.Kill(npc, at, scripted, harnessOnly)
    }

    /** Kills the live [npc] the quest spawned near [near] (see [PlaythroughStep.KillSpawned]). */
    fun killSpawned(
        npc: String,
        near: CoordGrid,
        radius: Int = 8,
        credit: Boolean = true,
        mes: String? = null,
        options: List<String> = emptyList(),
    ) {
        steps += PlaythroughStep.KillSpawned(npc, near, radius, credit, mes, options)
    }

    /** One [damage] hit on the quest's live [npc] (0 = none), then its hitpoints must be [expectHp]. */
    fun hitSpawned(npc: String, near: CoordGrid, damage: Int, expectHp: Int, radius: Int = 8) {
        steps += PlaythroughStep.HitSpawned(npc, near, radius, damage, expectHp)
    }

    /** Stages [npc]'s real world spawn nearest [at], for scripts that look for npcs nearby. */
    fun worldNpc(npc: String, at: CoordGrid) {
        steps += PlaythroughStep.WorldNpc(npc, at)
    }

    fun expectNpc(npc: String, near: CoordGrid, radius: Int = 8, present: Boolean = true) {
        steps += PlaythroughStep.ExpectNpc(npc, near, radius, present)
    }

    fun idle(ticks: Int) {
        steps += PlaythroughStep.Idle(ticks)
    }

    /**
     * Fights [npc] for real (`combat = true`) until [until] (player, the npc fought) holds, within
     * [maxTicks]. [spawned]: fight the game's own live spawn within 12 tiles of [at] (a quest-spawned
     * npc; [at] required). [then]: a dialogue opens once [until] holds (e.g. a finale on the kill):
     * page it, choosing these options.
     */
    fun fightUntil(
        npc: String,
        untilDesc: String,
        stats: CombatStats,
        at: CoordGrid? = null,
        maxTicks: Int = 500,
        spawned: Boolean = false,
        then: List<String>? = null,
        food: String? = null,
        eatBelow: Int = 50,
        until: (org.rsmod.game.entity.Player, org.rsmod.game.entity.Npc) -> Boolean,
    ) {
        steps += PlaythroughStep.Fight(npc, stats, at, untilDesc, maxTicks, until, spawned, then, food, eatBelow)
    }

    /**
     * Fights [npc] for real until it dies (the kill goes through the real death path: drops,
     * NpcKilledEvent, the quest's kill hook). [then]: page the dialogue the kill opens.
     */
    fun fightToDeath(
        npc: String,
        stats: CombatStats,
        at: CoordGrid? = null,
        maxTicks: Int = 500,
        spawned: Boolean = false,
        then: List<String>? = null,
        food: String? = null,
        eatBelow: Int = 50,
        asTheyAre: Boolean = false,
        drink: List<String> = emptyList(),
        drinkBelow: Int = 0,
        keepPraying: String? = null,
    ) {
        steps +=
            PlaythroughStep.Fight(
                npc, stats, at, UNTIL_IT_DIES, maxTicks, { _, n -> n.hitpoints <= 0 || !n.isSlotAssigned }, spawned, then, food, eatBelow,
                asTheyAre, drink, drinkBelow, keepPraying,
            )
    }

    /**
     * Turns on [prayer] through the real prayer tab (`combat = true` loads it; the player needs the
     * Prayer level and points). [prayer]: the Wiki-style name (protect_from_missiles, protect_from_magic,
     * protect_from_melee, piety) or the enabled varbit itself (prayer_protectfrommissiles).
     */
    fun pray(prayer: String) {
        steps += PlaythroughStep.Pray(prayer)
    }

    /** "Kills" [npc] by publishing its kill event (combat is not under test). */
    fun npcKilled(
        npc: String,
        at: CoordGrid? = null,
        scripted: Boolean = false,
        retalk: String? = null,
        retalkAt: CoordGrid? = null,
    ) {
        steps +=
            PlaythroughStep.NpcKilled(
                npc,
                at,
                scripted,
                retalk?.let { PlaythroughStep.NpcOp(it, "Talk-to", retalkAt, emptyList(), true) },
            )
    }

    /** Drags [fromSub] onto [toSub] of [component] through the real IfButtonDHandler, then settles. */
    fun ifButtonD(component: String, fromSub: Int, toSub: Int, fromObj: String? = null, toObj: String? = null) {
        steps += PlaythroughStep.IfButtonD(component, fromSub, toSub, fromObj, toObj)
    }

    fun ifButton(component: String, sub: Int = -1, op: Int = 1, obj: String? = null, settle: Boolean = true) {
        steps += PlaythroughStep.IfButton(component, sub, op, obj, settle)
    }

    fun unequip(obj: String, options: List<String> = emptyList(), expectDialogue: Boolean = false) {
        steps += PlaythroughStep.Unequip(obj, options, expectDialogue)
    }

    /** See [PlaythroughStep.CastOnHeld]. */
    fun castOnHeld(spell: String, obj: String) {
        steps += PlaythroughStep.CastOnHeld(spell, obj)
    }

    fun pauseButton(component: String, sub: Int) {
        steps += PlaythroughStep.PauseButton(component, sub)
    }

    /** Logs out and back in through the real save/load pipelines (an interruption test). */
    fun relog() {
        steps += PlaythroughStep.Relog
    }

    /**
     * A mid-sequence logout ([PlaythroughStep.RelogHere]): new slot, busy or not; [restart] also
     * despawns the quest's temp npcs. The steps after it must resume as a player would.
     */
    fun grantIfMissing(obj: String, count: Int = 1, why: String) {
        steps += PlaythroughStep.GrantIfMissing(obj, count, why)
    }

    fun snapshot(label: String, stats: List<String>, objs: List<String>) {
        steps += PlaythroughStep.Snapshot(label, stats, objs)
    }

    fun relogHere(restart: Boolean = true) {
        steps += PlaythroughStep.RelogHere(restart)
    }

    /** [op] on / [use] on the nearest real [loc] around the player (see [PlaythroughStep.LocNearPlayer]). */
    fun locNearPlayer(loc: String, op: String? = null, use: String? = null, radius: Int = 32, options: List<String> = emptyList()) {
        require((op == null) != (use == null)) { "locNearPlayer needs exactly one of op / use" }
        steps += PlaythroughStep.LocNearPlayer(loc, op, use, radius, options)
    }

    /**
     * Trade with [npc] at [at] and buy [count] x [obj] (a real shop, real coins). [op] is the npc's
     * shop op label when it isn't plain "Trade" (e.g. Razmire's "Trade-Builders-Store").
     */
    fun buyFrom(npc: String, obj: String, count: Int = 1, at: CoordGrid? = null, op: String = "Trade") {
        npcOp(npc, op, at = at, expectDialogue = false)
        steps += PlaythroughStep.BuyFromShop(obj, count)
    }

    /**
     * The steps in [block] are a timed run that a logout ends in OSRS (Tears of Guthix's cave, a
     * minigame round): no auto-relog / auto-mid-relog inside it. [reason] is logged.
     */
    fun timedRun(reason: String, block: PlaythroughBuilder.() -> Unit) {
        steps += PlaythroughStep.TimedRun(true, reason)
        block()
        steps += PlaythroughStep.TimedRun(false, reason)
    }

    /**
     * Plays [block] as [quest]: its state steps, trace and journal are that quest's. For one playthrough
     * of a quest the cache splits into several (Recipe for Disaster).
     */
    fun part(quest: QuestDef, block: PlaythroughBuilder.() -> Unit) {
        steps += PlaythroughStep.Part(quest)
        block()
        steps += PlaythroughStep.Part(null)
    }

    /** Loads the real locs of the zones around [at] (test-only; replaces dummy-op priming). */
    fun preloadZone(at: CoordGrid, radius: Int = 8) {
        steps += PlaythroughStep.PreloadZone(at, radius)
    }

    /** [op] on the closest quest-spawned [npc], standing at its tile + ([dx], [dz]) first. */
    fun npcOpFrom(
        npc: String,
        op: String,
        dx: Int,
        dz: Int,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.NpcOpFrom(npc, op, dx, dz, options, expectDialogue)
    }

    /**
     * Casts [spell] (a spellbook component sym, e.g. `magic_spellbook:wind_strike`) on the closest
     * quest-spawned [npc], standing at its tile + ([dx], [dz]) first: the spell-on-npc (OpNpcT /
     * ApNpcT) path, entered at NpcTInteractions like the use-item steps. The runes must be carried.
     */
    fun castOnNpcFrom(spell: String, npc: String, dx: Int, dz: Int, expectDialogue: Boolean = false) {
        steps += PlaythroughStep.NpcOpFrom(npc, "Cast", dx, dz, emptyList(), expectDialogue, spell)
    }

    /**
     * Runs [action] on the test player (server state the steps can't reach, e.g. a clock). An open
     * idle modal is closed first (like Esc), unless [keepModal]: then a minigame interface the
     * previous step opened (Bone Voyage's barge controls) stays open for [action] to inspect.
     */
    fun server(desc: String, keepModal: Boolean = false, action: (org.rsmod.game.entity.Player) -> Unit) {
        steps += PlaythroughStep.Server(desc, keepModal, action)
    }

    /** Casts [spell] on the ground [obj] nearest [near], standing at [from]. */
    fun castOnObjFrom(spell: String, obj: String, near: CoordGrid, from: CoordGrid, expectDialogue: Boolean = false) {
        steps += PlaythroughStep.CastOnObjFrom(spell, obj, near, from, expectDialogue)
    }

    /** Drops pinned rolls a segment didn't use (so they don't steer later, unrelated rolls). */
    fun castOnLoc(
        spell: String,
        loc: String,
        near: CoordGrid,
        radius: Int = DEFAULT_LOC_RADIUS,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.CastOnLoc(spell, loc, near, radius, options, expectDialogue)
    }

    fun clearPins() {
        steps += PlaythroughStep.ClearPins
    }

    /**
     * Interruption sweep only: the next step is closed once (before its first page) and not done
     * again. For a world action whose re-do is itself a quest step, not a re-talk: a second Dig
     * at the treasure spot completes Pirate's Treasure, so repeating the first one for each
     * further page would test a different quest state.
     */
    fun interruptOnce() {
        steps += PlaythroughStep.InterruptOnce
    }

    /**
     * The steps a player takes before doing the next step again after a closed chat (the sweep only): e.g.
     * leaving the room the chat's teleport had already moved them into. A step that has nothing to do
     * there (the exit is not around) is skipped.
     */
    fun redoFirst(block: PlaythroughBuilder.() -> Unit) {
        val inner = PlaythroughBuilder()
        inner.block()
        steps += PlaythroughStep.RedoFirst(inner.steps.toList())
    }

    /** Queues [values] on the test RNG for the next rolls (a scramble or pick made mid-run). */
    fun pinRandom(vararg values: Int) {
        steps += PlaythroughStep.PinRandom(values.toList())
    }

    /**
     * Queues [values] for the world roller made under the class named [caller] (a simple class name,
     * e.g. `"MorttonTemple"`): a tick roll no step makes. Only that class takes them, in order; an
     * unused one fails the strict run. [pinRandom] is for the step's own rolls and never reaches a
     * world roller.
     */
    fun pinTickerRandom(caller: String, vararg values: Int) {
        steps += PlaythroughStep.PinTickerRandom(caller, values.toList())
    }

    /**
     * Every step roll reads [value] until [clearPins]: for rolls whose number follows the clock (a
     * player soft timer's decay every N ticks), where [pinRandom] cannot know the count. A fill,
     * never an unused pin.
     */
    fun fillRandom(value: Int) {
        steps += PlaythroughStep.FillRandom(value)
    }

    fun expectState(state: Int, plainOnly: Boolean = false) {
        steps += PlaythroughStep.ExpectState(state, plainOnly)
    }

    fun expectComplete() {
        steps += PlaythroughStep.ExpectComplete
    }

    fun expectCarrying(obj: String, count: Int = 1) {
        steps += PlaythroughStep.ExpectCarrying(obj, count)
    }

    /** Asserts a quest sub-state kept in its own varbit (e.g. a tutorial or a step's flag). */
    fun expectVarbit(varbit: String, value: Int, plainOnly: Boolean = false) {
        steps += PlaythroughStep.ExpectVarbit(varbit, value, plainOnly)
    }

    fun expectLevel(level: Int) {
        steps += PlaythroughStep.ExpectLevel(level)
    }

    /** Asserts none of [obj] is in the inventory (a hand-in took it). */
    fun expectNotCarrying(obj: String) {
        steps += PlaythroughStep.ExpectNotCarrying(obj)
    }

    /** Asserts no [obj] lies within [radius] tiles of [near] (a kill did not drop it). */
    fun expectNotOnFloor(obj: String, near: CoordGrid, radius: Int = 12) {
        steps += PlaythroughStep.ExpectNotOnFloor(obj, near, radius)
    }

    /**
     * Asserts the previous dialogue step showed [text] in a chat or box page (its pages joined,
     * `<br>` read as a space, so a line split over pages still matches): a dialogue branch.
     */
    fun expectHeard(text: String) {
        steps += PlaythroughStep.ExpectHeard(text, heard = true)
    }

    /**
     * [expectHeard] of a text known only when the step runs ([text] of the player, e.g. from a random pick's varp);
     * [what] names it in the step list.
     */
    fun expectHeardOf(what: String, text: (org.rsmod.game.entity.Player) -> String) {
        steps += PlaythroughStep.ExpectHeard(what, heard = true, textOf = text)
    }

    /**
     * Asserts the previous dialogue step showed [npc]'s chathead on a chat page ([shown]), or never
     * did: whose face a line of a several-npc section shows (a spec's `[speakers]`).
     */
    fun expectChathead(npc: String, shown: Boolean = true) {
        steps += PlaythroughStep.ExpectChathead(npc, shown)
    }

    /** Asserts a recent game message (a `mes`, not a dialogue page) contained [text]. */
    fun expectMessage(text: String) {
        steps += PlaythroughStep.ExpectMessage(text)
    }

    /** Asserts the previous dialogue step never showed [text] (the other branch). */
    fun expectNotHeard(text: String) {
        steps += PlaythroughStep.ExpectHeard(text, heard = false)
    }

    /**
     * Asserts the player stands within [radius] tiles of [coords] (a teleport landed); with
     * [walkable], on a tile the real map lets them walk on (not inside a wall or loc).
     */
    fun expectNear(coords: CoordGrid, radius: Int = 3, walkable: Boolean = false, plainOnly: Boolean = false) {
        steps += PlaythroughStep.ExpectNear(coords, radius, walkable, plainOnly)
    }

    private companion object {
        const val DEFAULT_LOC_RADIUS = 8
        const val DEFAULT_ATTEMPTS = 30
    }
}

/**
 * Whether strict mode lets this step move the player without walking: steps that change no
 * position (state, vars, levels, items), a forced state, server setup, a relog, and a [standAt]
 * marked `teleport = true` (OSRS teleports the player there). Every other step that needs the
 * player somewhere walks there with the real route finder.
 */
val PlaythroughStep.teleportAllowed: Boolean
    get() =
        when (this) {
            is PlaythroughStep.StandAt -> teleport
            is PlaythroughStep.ForceState,
            is PlaythroughStep.Server,
            is PlaythroughStep.PinRandom,
            is PlaythroughStep.InterruptOnce,
            is PlaythroughStep.PinTickerRandom,
            is PlaythroughStep.FillRandom,
            is PlaythroughStep.ClearPins,
            is PlaythroughStep.CastOnObjFrom,
            is PlaythroughStep.Relog,
            is PlaythroughStep.WalkTalk -> true
            else -> false
        }

/** Which side of a loc the runner stands on before using it (a wall crossed one way only). */
enum class Side {
    West,
    East,
    North,
    South,
}

/** What a [PlaythroughStep.Probe] can do with the runner (one booted scope, many cases). */
interface PlaythroughProbe {
    /** Closes any dialogue/modal, empties the inventory and lets the player settle. */
    fun reset()

    /** Sets any quest's state (varp or varbit) directly. */
    fun setState(quest: QuestDef, state: Int)

    fun stateOf(quest: QuestDef): Int

    /** Every released stat at its max level (or 99), so level checks don't gate a conversation. */
    fun maxStats()

    /** Runs a requirement setup step (setLevel, completeOtherQuest, setQuestPoints, ...). */
    fun runSetup(step: PlaythroughStep)

    /**
     * Clicks Talk-to on [npc] (spawned once) and closes the chat at its first menu; returns what
     * QuestTalk's dispatch did, or null when nothing was dispatched (no Talk-to op shown, or the
     * click didn't reach QuestTalk).
     */
    fun talkOnce(npc: String): org.rsmod.content.quests.framework.QuestTalk.Dispatch?

    /**
     * Walks up to [maxPaths] option paths of [npc]'s conversation (each after [restore]); true
     * when one of them moved [quest]'s state off the state [restore] set.
     */
    fun anyPathMoves(npc: String, quest: QuestDef, maxPaths: Int, restore: () -> Unit): Boolean

    /**
     * [anyPathMoves] with [npc]'s Talk-to forced into [quest]'s QuestTalk conversation (whatever
     * its wants say): the transcript sections it opened on those paths, and whether one moved
     * [quest]'s state.
     */
    fun walkForced(npc: String, quest: QuestDef, maxPaths: Int, restore: () -> Unit): ForcedWalk
}

/** What [PlaythroughProbe.walkForced] saw: (dialogue, section title) pairs, in order. */
class ForcedWalk(
    val sections: List<Pair<org.rsmod.content.quests.framework.QuestDialogue, String>>,
    val moved: Boolean,
)
