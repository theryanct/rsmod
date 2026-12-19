package org.rsmod.content.quests.playthrough

import java.io.File
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.max
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.player.isInPvpCombat
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The bug-hunting bot (tools/bot/bot.sh, 2026-12-06). One text command in, one text report out,
 * all on the game thread (the caller's): nothing ticks between commands.
 *
 * The world is the strict playthrough scope ([runBotScope]): every live script, real map locs +
 * collision (copied zone by zone as the bot moves), world npc spawns placed on first use. The
 * player saves only to the test's temp db. `login mirror` loads a COPY of a game.db that must lie
 * inside [botDir] (bot.sh copies game.db + -wal + -shm there); any other path is refused.
 */
internal class BotSession(
    private val scope: GameTestScope,
    private val deps: PlaythroughDeps,
    private val mapLocs: LocRegistry?,
    private val realCollision: CollisionFlagMap?,
    private val botDir: File,
) {
    private var quest: QuestDef = BuiltQuests.all.first()
    private var runner = newRunner()
    private var menu: List<String>? = null

    private val player
        get() = scope.player

    private fun newRunner(): PlaythroughRunner =
        PlaythroughRunner(scope, deps, mapLocs, Playthrough(quest, emptyList(), emptyList()), realCollision)
            .also {
                it.botMode = true
                it.botPrepare()
            }

    fun handle(line: String): String {
        val args = tokenize(line)
        if (args.isEmpty()) return HELP
        val before = snapshot()
        val result =
            try {
                command(args.first().lowercase(), args.drop(1))
            } catch (e: BotMenuPending) {
                menu = e.labels
                "MENU open: " + e.labels.mapIndexed { i, l -> "${i + 1}) $l" }.joinToString("  ")
            } catch (e: IllegalArgumentException) {
                "ERROR ${e.message}"
            } catch (e: Throwable) {
                "ERROR ${e::class.simpleName}: ${e.message}"
            }
        return result + "\n" + report(before)
    }

    private fun command(cmd: String, a: List<String>): String =
        when (cmd) {
            "help" -> HELP
            "state" -> "ok"
            "quest" -> quest(a)
            "login" -> login(a)
            "tele" -> {
                val dest = coords(a)
                runner.botWalker?.loadAround(dest, LOAD_RADIUS)
                with(scope) { player.teleport(dest) }
                scope.advance()
                "teleported to $dest"
            }
            "walk" -> {
                val dest = coords(a)
                val start = player.coords
                val why = runner.botWalk(dest)
                if (why == null) "walked $start -> ${player.coords}" else "STOPPED at ${player.coords} (from $start): $why"
            }
            "tick" -> {
                repeat(a.firstOrNull()?.toInt() ?: 1) { scope.advance() }
                "ticked"
            }
            "look" -> look(a.firstOrNull()?.toInt() ?: 10)
            "npc" -> step { npcOp(arg(a, 0, "npc"), arg(a, 1, "op"), options = a.drop(2), expectDialogue = false) }
            "talk" -> {
                val shown = menu
                if (shown == null && a.firstOrNull()?.toIntOrNull() != null) {
                    throw IllegalArgumentException("no menu is open (talk <npc> [options..] starts a chat)")
                }
                if (shown == null) {
                    // `talk <npc> [options...]`: Talk-to, as a shortcut.
                    step { npcOp(arg(a, 0, "npc"), "Talk-to", options = a.drop(1), expectDialogue = false) }
                } else {
                    val want = arg(a, 0, "choice")
                    val label = want.toIntOrNull()?.let { shown.getOrNull(it - 1) } ?: want
                    menu = null
                    runner.botAnswer(shown, label)?.let { "FAIL $it" } ?: "answered \"$label\""
                }
            }
            "loc" -> step { locOp(arg(a, 0, "loc"), arg(a, 1, "op"), near = player.coords, options = a.drop(2), radius = LOOK_LOC_RADIUS) }
            // The one at x z, from where the player stands.
            "locat" -> step { locOp(arg(a, 0, "loc"), arg(a, 1, "op"), near = coords(a.drop(2)), radius = 0) }
            "use" -> {
                val obj = arg(a, 0, "obj")
                when (arg(a, 1, "npc|loc")) {
                    "npc" -> step { useOnNpc(obj, arg(a, 2, "npc"), options = a.drop(3), expectDialogue = false) }
                    "loc" -> step { useOnLoc(obj, arg(a, 2, "loc"), near = player.coords, options = a.drop(3), radius = LOOK_LOC_RADIUS) }
                    else -> throw IllegalArgumentException("use <obj> npc|loc <name> [options...]")
                }
            }
            "close" -> {
                menu = null
                with(scope) { player.ifClose() }
                scope.advance()
                "closed"
            }
            "give" -> step { give(arg(a, 0, "obj"), a.getOrNull(1)?.toInt() ?: 1) }
            "wear" -> step { wear(arg(a, 0, "obj")) }
            "inv" -> inv()
            else -> throw IllegalArgumentException("unknown command '$cmd'. $HELP")
        }

    private fun step(build: PlaythroughBuilder.() -> Unit): String {
        menu = null
        val steps = PlaythroughBuilder().apply(build).steps
        for (s in steps) {
            val why = runner.botStep(s)
            if (why != null) return "FAIL $why"
        }
        return "ok"
    }

    private fun quest(a: List<String>): String {
        val name = arg(a, 0, "quest name")
        val found =
            BuiltQuests.all.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: BuiltQuests.all.firstOrNull { it.name.contains(name, ignoreCase = true) }
                ?: throw IllegalArgumentException("no quest matching '$name'")
        quest = found
        runner = newRunner()
        if (a.getOrNull(1) == "set") {
            val value = arg(a, 2, "state").toInt()
            player.setQuestState(found, value)
            scope.advance()
        }
        return "quest ${found.name}: state ${runner.botState()}"
    }

    private fun login(a: List<String>): String {
        if (a.firstOrNull() != "mirror") throw IllegalArgumentException("login mirror [file] [name]")
        val file = File(a.getOrNull(1) ?: File(botDir, "mirror/game.db").path).canonicalFile
        val dir = botDir.canonicalFile
        require(file.path.startsWith(dir.path + File.separator)) {
            "refusing $file: the mirror copy must be inside $dir (bot.sh copies it there)"
        }
        val norm = file.path.replace('\\', '/')
        require(!norm.contains("/rsmod/.data/saves/")) { "refusing $file: that is a live save" }
        require(file.isFile) { "no mirror copy at $file (run: bot.sh mirror)" }
        val name = a.getOrNull(2) ?: "god"
        // The save holds absolute map-clock ticks (delays, timers, combat clocks) from the live
        // world, whose clock is far ahead of this one: jump this world's clock past them so they
        // read as expired, as they would on live (a near-0 clock left the mirrored player unable
        // to start combat).
        if (scope.mapClock.cycle < MIRROR_CLOCK) scope.mapClock.cycle = MIRROR_CLOCK
        val loaded = scope.mirrorLogin(Path.of(file.path), name)
        runner = newRunner()
        runner.botWalker?.loadAround(loaded.coords, LOAD_RADIUS)
        return "mirrored '$name' from $file at ${loaded.coords}"
    }

    private fun look(radius: Int): String {
        val here = player.coords
        runner.botWalker?.loadAround(here, radius)
        val out = StringBuilder("LOOK r=$radius at $here\n")
        val live = deps.npcList.filter { near(it.coords, here, radius) }
        val liveKeys = live.map { it.type.internalName to it.coords }.toSet()
        for (npc in live.sortedBy { dist(it.coords, here) }) {
            val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
            out.append("npc ${runner.botDescribe(npc)} at ${npc.coords} ops=${ops(shown.op.toList())} visible=${visible(shown)}\n")
        }
        WorldNpcSpawns.all
            .filter { near(it.coords, here, radius) && (it.npc to it.coords) !in liveKeys }
            .sortedBy { dist(it.coords, here) }
            .forEach { spawn ->
                val type = npcType(spawn.npc)
                val seen = type?.let { deps.npcInteractions.multiNpc(it, player.vars) ?: it }
                val about = if (seen == null) "" else " ops=${ops(seen.op.toList())} visible=${visible(seen)}"
                out.append("npc ${spawn.npc} spawn ${spawn.coords}$about (placed on first use)\n")
            }
        val registry = mapLocs
        if (registry != null) {
            val zones = HashSet<ZoneKey>()
            for (x in (here.x - radius)..(here.x + radius) step 8) {
                for (z in (here.z - radius)..(here.z + radius) step 8) {
                    zones += ZoneKey.from(CoordGrid(x, z, here.level))
                }
            }
            val locs = zones.flatMap { registry.findAll(it).toList() }.filter { near(it.coords, here, radius) }
            for (loc in locs.sortedBy { dist(it.coords, here) }) {
                val type = scope.locTypes[loc]
                val labels = ops(type.op.toList())
                if (labels == "-") continue // scenery with no ops
                out.append("loc ${type.internalName ?: type.id} at ${loc.coords} ops=$labels\n")
            }
        }
        for (x in (here.x - radius)..(here.x + radius) step 8) {
            for (z in (here.z - radius)..(here.z + radius) step 8) {
                deps.objRegistry.findAll(ZoneKey.from(CoordGrid(x, z, here.level)))
                    .filter { near(it.coords, here, radius) }
                    .forEach { out.append("obj ${scope.objTypes[it].internalName} x${it.count} at ${it.coords}\n") }
            }
        }
        return out.toString().trimEnd()
    }

    private fun inv(): String {
        val held =
            player.inv.indices.mapNotNull { slot ->
                player.inv[slot]?.let { "${scope.objTypes[it].internalName} x${it.count}" }
            }
        val worn =
            player.worn.indices.mapNotNull { slot -> player.worn[slot]?.let { scope.objTypes[it].internalName } }
        return "INV ${held.joinToString(", ").ifEmpty { "(empty)" }}\nWORN ${worn.joinToString(", ").ifEmpty { "(none)" }}"
    }

    /* Report: what changed during the command. */

    private class Snapshot(
        val coords: CoordGrid,
        val modals: Set<Int>,
        val state: Int,
        val heard: List<String>,
        val messages: List<String>,
    )

    private fun snapshot() =
        Snapshot(player.coords, modalIds(), runner.botState(), runner.botHeard, runner.botMessages)

    private fun modalIds(): Set<Int> {
        val out = HashSet<Int>()
        for (v in player.ui.modals.backing.values) out += v
        return out
    }

    private fun report(before: Snapshot): String {
        val out = StringBuilder()
        // Only what this command produced (the runner keeps the last drive's lines).
        val heard = runner.botHeard.takeIf { it != before.heard }.orEmpty().filter { it.isNotBlank() }
        if (heard.isNotEmpty()) out.append("DIALOGUE ").append(heard.joinToString(" | ")).append('\n')
        val messages = runner.botMessages.takeIf { it != before.messages }.orEmpty().filter { it.isNotBlank() }
        if (messages.isNotEmpty()) out.append("CHAT ").append(messages.joinToString(" | ")).append('\n')
        val modals = modalIds()
        val opened = modals - before.modals
        val closed = before.modals - modals
        if (opened.isNotEmpty()) out.append("MODAL opened ${names(opened)}\n")
        if (closed.isNotEmpty()) out.append("MODAL closed ${names(closed)}\n")
        val dialogue = runner.botOpenDialogue()
        if (modals.isNotEmpty() && dialogue == null && menu == null) {
            out.append("STUCK? modal ${names(modals)} open with no dialogue to continue (busy=${!runner.botIdle()})\n")
        }
        val state = runner.botState()
        out.append("AT ${player.coords}  quest ${quest.name} state ${before.state}")
        if (state != before.state) out.append(" -> $state")
        out.append("  idle=${runner.botIdle()}")
        if (dialogue != null) out.append("  dialogue=$dialogue")
        out.append('\n').append(combatLine())
        return out.toString()
    }

    /** Hp, the combat clocks and the target, so a fight (or a refused one) can be judged. */
    private fun combatLine(): String {
        val p = player
        val target = p.faceEntity.toString()
        return "COMBAT hp=${p.hitpoints}/${p.baseHitpointsLvl} inPvn=${p.isInPvnCombat()} inPvp=${p.isInPvpCombat()}" +
            " lastcombat=${p.vars[varps.lastcombat]} pvp=${p.vars[varps.lastcombat_pvp]}" +
            " clock=${p.currentMapClock}/${scope.mapClock.cycle} face=$target"
    }

    private fun names(ids: Set<Int>): String =
        ids.joinToString(",") { id -> deps.interfaceTypes.types[id]?.internalName ?: id.toString() }

    /* Helpers */

    private fun npcType(name: String): UnpackedNpcType? =
        scope.npcTypes.types.values.firstOrNull { it.internalName == name }

    private fun visible(type: UnpackedNpcType): Boolean = type.models.any { it !in PLACEHOLDER }

    private fun ops(list: List<String?>): String =
        list.mapIndexedNotNull { i, s -> s?.takeIf { it.isNotBlank() }?.let { "${i + 1}:$it" } }.joinToString(",").ifEmpty { "-" }

    private fun coords(a: List<String>): CoordGrid {
        val x = arg(a, 0, "x").toInt()
        val z = arg(a, 1, "z").toInt()
        val level = a.getOrNull(2)?.toInt() ?: player.coords.level
        return CoordGrid(x, z, level)
    }

    private fun arg(a: List<String>, i: Int, what: String): String =
        a.getOrNull(i) ?: throw IllegalArgumentException("missing <$what>")

    private fun near(c: CoordGrid, here: CoordGrid, r: Int) = c.level == here.level && dist(c, here) <= r

    private fun dist(c: CoordGrid, here: CoordGrid) = max(abs(c.x - here.x), abs(c.z - here.z))

    companion object {
        private val PLACEHOLDER = setOf(25362)
        private const val LOAD_RADIUS = 40
        private const val LOOK_LOC_RADIUS = 15

        /** Past any absolute tick a live save can hold (about a year of 0.6 s ticks). */
        private const val MIRROR_CLOCK = 50_000_000

        const val HELP =
            "commands: login mirror [file] [name] | quest <name> [set <n>] | tele x z [lvl] | walk x z [lvl] | " +
                "look [r] | npc <name> <op> [options..] | talk <npc> [options..] | talk <#|label> (open menu) | " +
                "loc <name> <op> [options..] | use <obj> npc|loc <name> | close | give <obj> [n] | inv | tick [n] | state | stop"

        /** Splits on spaces; "double quotes" keep a multi-word label together. */
        fun tokenize(line: String): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var quoted = false
            for (ch in line.trim()) {
                when {
                    ch == '"' -> quoted = !quoted
                    ch == ' ' && !quoted -> {
                        if (cur.isNotEmpty()) out += cur.toString()
                        cur.clear()
                    }
                    else -> cur.append(ch)
                }
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }
    }
}
