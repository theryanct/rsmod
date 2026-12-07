package org.rsmod.content.skills.agility.pyramid

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.baseAgilityLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.agility.AgilityTrace
import org.rsmod.content.skills.agility.agilityCross
import org.rsmod.content.skills.agility.agilityLand
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Agility Pyramid (Wiki "Agility Pyramid", 30 Agility; data: `pyramid.tsv`).
 * - Obstacles are keyed by loc + tile because the pyramid places each loc type many times. Each
 *   crossing moves the player to the far end; failing (authored rates in [PyramidTuning]) costs
 *   hitpoints and, except on low walls, drops the player a level (two tiles outwards).
 * - The climbing rocks at the top give the pyramid top and the completion bonus (300 + 8 per
 *   level, max 1,000) once per lap; the doorway returns to the base and resets the top.
 * - Simon Templeton buys pyramid tops for 10,000 coins each.
 * - Stone blocks ([TiltingFloor], Wiki 12 xp): walking the course onto one rolls it; the player is
 *   thrown over (fail rules as the ledges) or drops a level for 6. Walking onto one backwards always
 *   drops the player, for 1.
 * - Moving pyramid blocks ([PyramidBlock], Wiki): a 15-tick cycle, sliding over the walkway for 5
 *   ticks; anyone there is pushed down a level for 8. No Agility level avoids them.
 * Both run off a per-tick soft timer while the player is on the pyramid ([PyramidTimers.tick]).
 * Not yet: desert heat; walking into an extended block does not pause the walk (Wiki: it does).
 */
class Pyramid
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
    private val launcher: ProtectedAccessLauncher,
    private val npcRepo: NpcRepository,
    private val clock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Last map cycle each moving block was animated (dedupes several players on one level). */
    private val blockAnimated = IntArray(PyramidHazards.blocks.size) { -1 }

    private val obstacles by lazy {
        PyramidData.obstacles.associateBy { PyramidLocs.byName.getValue(it.loc).id to it.tile }
    }
    private val stairs by lazy {
        PyramidData.stairs.associateBy { PyramidLocs.byName.getValue(it.loc).id to it.tile }
    }

    override fun ScriptContext.startup() {
        val bound = HashSet<Int>()
        for (name in PyramidLocs.byName.keys) {
            val type = PyramidLocs.byName.getValue(name)
            if (bound.add(type.id)) bindLoc(type) { placed(it) }
        }
        bindLoc(PyramidLocs.wall_rocks) { climbRocks() }
        bindLoc(PyramidLocs.door) { leave() }
        bindLoc(PyramidLocs.door_mirror) { leave() }
        if (!isNpcOpBound(PyramidNpcs.simon, 1)) onOpNpc1(PyramidNpcs.simon) { simon(it.npc) }
        // Wiki: an unnoted artefact used on Simon sells one (noted ones only through his dialogue).
        for (artefact in PyramidObjs.artefacts.keys) {
            onOpNpcU(PyramidNpcs.simon, artefact) { sellOne(it.npc, artefact) }
        }
        // The blocks slide out of the wall from their spawn tile; the Wiki wander square (r=3) would
        // walk them along the walkway.
        NpcWanderRules.holdInPlace(PyramidNpcs.block_north.id)
        NpcWanderRules.holdInPlace(PyramidNpcs.block_east.id)
        onPlayerSoftTimer(PyramidTimers.tick) { tick(player) }
        onPlayerLogin { if (PyramidTuning.inPyramid(player.coords)) startHazards(player) }
    }

    private fun startHazards(player: Player) {
        PyramidHazardTick.start(player)
    }

    /* Walk-on hazards (per tick while on the pyramid) */

    private fun tick(player: Player) {
        val here = player.coords
        if (!PyramidTuning.inPyramid(here)) {
            player.clearSoftTimer(PyramidTimers.tick)
            return
        }
        val cycle = clock.cycle
        animateBlocks(here, cycle)
        if (player.isDelayed || player.isAccessProtected) return
        val floor = PyramidHazards.floors.firstOrNull { it.contains(here) }
        if (floor != null) {
            val forward = floor.isNearHalf(here)
            launcher.launch(player) { tilt(floor, forward) }
            return
        }
        if (PyramidBlockClock.frozen) return
        val block = PyramidHazards.blocks.firstOrNull { it.inZone(here) && it.obstructing(cycle) } ?: return
        launcher.launch(player) { pushed(block) }
    }

    private fun animateBlocks(here: CoordGrid, cycle: Int) {
        if (PyramidBlockClock.frozen) return
        for ((i, block) in PyramidHazards.blocks.withIndex()) {
            if (block.npcTile.level != here.level || block.npcTile.chebyshevDistance(here) > BLOCK_VIEW) continue
            if (block.phase(cycle) != 0 || blockAnimated[i] == cycle) continue
            blockAnimated[i] = cycle
            val type = if (block.north) PyramidNpcs.block_north else PyramidNpcs.block_east
            val seq = if (block.north) PyramidSeqs.block_push_1 else PyramidSeqs.block_push_2
            npcRepo.findAll(block.npcTile).filter { it.type.isType(type) }.forEach { it.anim(seq) }
        }
    }

    private suspend fun ProtectedAccess.tilt(floor: TiltingFloor, forward: Boolean) {
        val varbit = tiltVarBit(floor.index)
        VarPlayerIntMapSetter.set(player, varbit, 1)
        try {
            if (!forward) {
                fallOff(PyramidSeqs.tilt_fall, TILT_FALL_ANIM, PyramidTuning.TILT_BACKWARDS_DAMAGE, TILT_FALL_MES)
                return
            }
            if (fails(FailClass.Cross)) {
                fallOff(PyramidSeqs.tilt_fall, TILT_FALL_ANIM, PyramidTuning.TILT_FAIL_DAMAGE, TILT_FALL_MES)
                return
            }
            val from = player.coords
            val end = land(floor.landing(from))
            AgilityTrace.report(player, AgilityTrace.Event.Anim(TILT_ANIM))
            try {
                val cycles = PyramidTuning.TILT_THROW_TICKS * CLIENT_CYCLES_PER_TICK
                AgilityTrace.report(player, AgilityTrace.Event.ExactMove(from, end, cycles))
                exactMove(from, end, 0, cycles, faceDirection(floor.forward))
                delay(PyramidTuning.TILT_THROW_TICKS)
            } finally {
                agilityLand(end)
            }
            statAdvance(stats.agility, PyramidTuning.TILT_XP * xpMods.get(player, stats.agility))
        } finally {
            VarPlayerIntMapSetter.set(player, varbit, 0)
        }
    }

    private suspend fun ProtectedAccess.pushed(block: PyramidBlock) {
        val seq = if (block.north) PyramidSeqs.block_push_1 else PyramidSeqs.block_push_2
        val name = if (block.north) "agility_pyramid_block_push_1" else "agility_pyramid_block_push_2"
        fallOff(seq, name, PyramidTuning.BLOCK_DAMAGE, "The pyramid block pushes you off the level!")
    }

    /** Anim, then down a level and outwards ([fallTile]), then the hit. */
    private suspend fun ProtectedAccess.fallOff(seq: SeqType, name: String, damage: Int, message: String) {
        AgilityTrace.report(player, AgilityTrace.Event.Anim(name))
        try {
            anim(seq)
            delay(2)
        } finally {
            agilityLand(fallTile(player.coords))
        }
        queueHit(1, HitType.Typeless, damage)
        mes(message)
    }

    private fun tiltVarBit(index: Int): VarBitType =
        when (index) {
            1 -> PyramidVarBits.tilt_1
            2 -> PyramidVarBits.tilt_2
            3 -> PyramidVarBits.tilt_3
            4 -> PyramidVarBits.tilt_4
            else -> PyramidVarBits.tilt_5
        }

    private fun faceDirection(dir: PyramidDir): Int =
        when (dir) {
            PyramidDir.North -> Constants.em_face_north
            PyramidDir.South -> Constants.em_face_south
            PyramidDir.East -> Constants.em_face_east
            PyramidDir.West -> Constants.em_face_west
        }

    /** Binds the loc's first non-Examine op, unless another script owns it. */
    private fun ScriptContext.bindLoc(type: LocType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        val op = locTypes[type].op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1
        if (op <= 0 || isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action(it.loc) }
            2 -> onOpLoc2(type) { action(it.loc) }
            3 -> onOpLoc3(type) { action(it.loc) }
        }
    }

    private suspend fun ProtectedAccess.placed(loc: BoundLocInfo) {
        startHazards(player)
        val key = loc.id to loc.coords
        val step = stairs[key]
        if (step != null) {
            if (player.agilityLvl < PyramidTuning.LEVEL) {
                mes("You need an Agility level of ${PyramidTuning.LEVEL} to attempt the Agility Pyramid.")
                return
            }
            delay(1)
            telejump(step.dest)
            return
        }
        val obstacle = obstacles[key]
        if (obstacle == null) {
            mes("You can't do that from here.")
            return
        }
        cross(obstacle)
    }

    private suspend fun ProtectedAccess.cross(obstacle: PyramidObstacle) {
        if (player.agilityLvl < PyramidTuning.LEVEL) {
            mes("You need an Agility level of ${PyramidTuning.LEVEL} to attempt this.")
            return
        }
        val a = resolve(obstacle.a)
        val b = resolve(obstacle.b)
        val here = player.coords
        val nearA = distance(here, a) <= distance(here, b)
        val near = if (nearA) a else b
        val end = if (nearA) b else a
        if (distance(here, near) > NEAR_DISTANCE) {
            mes("You can't do that from here.")
            return
        }
        if (fails(obstacle.failClass)) {
            fail(obstacle)
            return
        }
        move(PyramidSeqs.byName.getValue(obstacle.anim), obstacle.anim, obstacle.ticks, end)
        statAdvance(stats.agility, obstacle.xp * xpMods.get(player, stats.agility))
    }

    private fun ProtectedAccess.fails(failClass: FailClass): Boolean {
        val (noFail, max) =
            when (failClass) {
                FailClass.Cross -> PyramidTuning.CROSS_NO_FAIL to PyramidTuning.CROSS_MAX
                FailClass.Jump -> PyramidTuning.JUMP_NO_FAIL to PyramidTuning.JUMP_MAX
            }
        val level = player.agilityLvl
        if (level >= noFail) return false
        val span = (noFail - PyramidTuning.LEVEL).coerceAtLeast(1)
        val chance = (max * (noFail - level) / span).coerceIn(0.0, max)
        return random.of(FAIL_ROLL) < (chance * FAIL_ROLL).toInt()
    }

    private suspend fun ProtectedAccess.fail(obstacle: PyramidObstacle) {
        if (!obstacle.falls) {
            anim(PyramidSeqs.stumble)
            delay(1)
            queueHit(1, HitType.Typeless, obstacle.damage)
            mes("You slip and hurt yourself on the wall.")
            return
        }
        val seq = if (obstacle.failClass == FailClass.Jump) PyramidSeqs.jump_fall else PyramidSeqs.ledge_fall
        try {
            anim(seq)
            delay(2)
        } finally {
            agilityLand(fallTile(player.coords))
        }
        queueHit(1, HitType.Typeless, obstacle.damage)
        mes("You lose your footing and fall to the level below.")
    }

    /** Two tiles outwards and one level down, snapped to the nearest walkable tile. */
    private fun fallTile(from: CoordGrid): CoordGrid {
        val upper = from.x < PyramidTuning.UPPER_MAX_X
        if (upper && from.level <= 2) return PyramidTuning.LEVEL4_FALL
        val centre = if (upper) PyramidTuning.UPPER_CENTRE else PyramidTuning.MAIN_CENTRE
        val dx = from.x - centre.x
        val dz = from.z - centre.z
        val out = PyramidTuning.FALL_OUT
        val pin =
            if (abs(dx) >= abs(dz)) {
                CoordGrid(from.x + out * Integer.signum(dx), from.z, (from.level - 1).coerceAtLeast(0))
            } else {
                CoordGrid(from.x, from.z + out * Integer.signum(dz), (from.level - 1).coerceAtLeast(0))
            }
        return land(pin)
    }

    private fun land(pin: CoordGrid): CoordGrid {
        for (r in 0..PyramidTuning.LAND_RADIUS) {
            for (dz in -r..r) {
                for (dx in -r..r) {
                    if (maxOf(abs(dx), abs(dz)) != r) continue
                    val tile = pin.translate(dx, dz)
                    if ((collision[tile.x, tile.z, tile.level] and BLOCKED) == 0) return tile
                }
            }
        }
        return pin
    }

    /* Top */

    private suspend fun ProtectedAccess.climbRocks() {
        if (player.vars[PyramidVarBits.top] == PyramidTuning.TOP_TAKEN) {
            mes("You have already taken the pyramid top. Use the doorway to start another climb.")
            return
        }
        anim(PyramidSeqs.top_climb)
        delay(2)
        VarPlayerIntMapSetter.set(player, PyramidVarBits.top, PyramidTuning.TOP_TAKEN)
        invAddOrDrop(objRepo, PyramidObjs.top)
        val bonus =
            (PyramidTuning.BONUS_BASE + PyramidTuning.BONUS_PER_LEVEL * player.baseAgilityLvl)
                .coerceAtMost(PyramidTuning.BONUS_CAP)
        statAdvance(stats.agility, bonus * xpMods.get(player, stats.agility))
        mes("You find a golden pyramid!")
        // Desert Medium: "Climb to the summit of the Agility Pyramid."
        diaries.complete(player, DiaryTask.DesertPyramidSummit)
    }

    private suspend fun ProtectedAccess.leave() {
        delay(1)
        VarPlayerIntMapSetter.set(player, PyramidVarBits.top, 0)
        telejump(PyramidTuning.BOTTOM)
    }

    /* Simon Templeton */

    /** Artefacts Simon would take now: unnoted, plus noted ones once Desert Easy is done (Wiki). */
    private fun ProtectedAccess.heldArtefacts(): List<Pair<ObjType, Int>> {
        val noted = diaries.tierComplete(player, DiaryRegion.Desert, DiaryTier.Easy)
        return PyramidObjs.artefacts.flatMap { (obj, price) ->
            listOfNotNull(obj, if (noted) PyramidObjs.notes.getValue(obj) else null)
                .filter { invTotal(inv, it) > 0 }
                .map { it to price }
        }
    }

    /** Transcript:Simon Templeton, "With Pyramid Plunder artefacts in inventory". */
    private suspend fun ProtectedAccess.sellArtefacts(npc: Npc) {
        var sell = false
        startDialogue(npc) {
            chatPlayer(neutral, "I have some interesting artefacts I'd like you to look at.")
            chatNpc(happy, "Bonzer! Let's have a Butcher's mate.")
            chatNpc(neutral, "Do you want to flog the lot of 'em?")
            sell = choice2("Yes, show me the money.", true, "No, let me think about it.", false)
            if (sell) {
                chatPlayer(happy, "Yes, show me the money.")
            } else {
                chatPlayer(neutral, "No, let me think about it.")
                chatNpc(neutral, "No probs mate. Just give me the items you want to sell and we can do them one by one.")
            }
        }
        if (!sell) return
        var coins = 0L
        for ((obj, price) in heldArtefacts()) {
            val count = invTotal(inv, obj)
            if (invDel(inv, obj, count).failure) continue
            coins += count.toLong() * price
        }
        if (coins <= 0 || coins > Int.MAX_VALUE) return
        invAdd(inv, PyramidObjs.coins, coins.toInt())
        diaries.complete(player, DiaryTask.DesertArtefact)
        startDialogue(npc) { chatNpc(happy, "Fair Dinkum mate, Bonzer doing business with you mate.") }
    }

    /** Transcript:Simon Templeton, "Using items on him: Any Pyramid Plunder artefact". */
    private suspend fun ProtectedAccess.sellOne(npc: Npc, artefact: ObjType) {
        var sell = false
        startDialogue(npc) {
            chatNpc(neutral, "You wanna sell that mate?")
            sell = choice2("Yes, show me the money.", true, "No, I think I'll keep it.", false)
            if (sell) chatPlayer(happy, "Yes, show me the money.")
        }
        if (!sell || invDel(inv, artefact, 1).failure) return
        invAdd(inv, PyramidObjs.coins, PyramidObjs.artefacts.getValue(artefact))
        diaries.complete(player, DiaryTask.DesertArtefact)
        startDialogue(npc) { chatNpc(happy, "Cheers mate!") }
    }

    private suspend fun ProtectedAccess.simon(npc: Npc) {
        if (heldArtefacts().isNotEmpty()) {
            sellArtefacts(npc)
            return
        }
        val tops = invTotal(inv, PyramidObjs.top)
        var sell = false
        // Authored (not Wiki transcript): short lines in Simon's voice.
        startDialogue(npc) {
            if (tops == 0) {
                chatNpc(neutral, "Bring me a golden pyramid top from the Agility Pyramid and I'll pay you ${PyramidTuning.TOP_PRICE} coins for it.")
                return@startDialogue
            }
            chatNpc(happy, "Is that a pyramid top? I'll give you ${PyramidTuning.TOP_PRICE} coins for each one.")
            sell = choice2("Sell ${if (tops == 1) "it" else "all $tops"}.", true, "No thanks.", false)
        }
        if (!sell) return
        val coins = tops.toLong() * PyramidTuning.TOP_PRICE
        if (coins > Int.MAX_VALUE) return
        invDel(inv, PyramidObjs.top, tops)
        invAdd(inv, PyramidObjs.coins, coins.toInt())
        mes("You sell $tops pyramid top${if (tops == 1) "" else "s"} to Simon for $coins coins.")
    }

    /* Movement */

    private suspend fun ProtectedAccess.move(seq: SeqType, animName: String, ticks: Int, end: CoordGrid) {
        agilityCross(collision, seq, animName, ticks, end)
    }

    private fun ProtectedAccess.resolve(target: PyramidTarget): CoordGrid =
        CoordGrid(target.x ?: player.coords.x, target.z ?: player.coords.z, target.level)

    private fun distance(a: CoordGrid, b: CoordGrid): Int = abs(a.x - b.x) + abs(a.z - b.z)

    private companion object {
        const val NEAR_DISTANCE = 3
        const val FAIL_ROLL = 10_000
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        const val CLIENT_CYCLES_PER_TICK = 30
        /** Blocks animate for players on their level within this many tiles. */
        const val BLOCK_VIEW = 16
        /** Trace name of a stone block throw (the loc's own tilt anim; the player has none). */
        const val TILT_ANIM = "agility_pyramid_tilting_floor"
        const val TILT_FALL_ANIM = "agility_pyramid_tilt_fall"
        const val TILT_FALL_MES = "The stone block rolls under you and you fall to the level below."
    }
}
