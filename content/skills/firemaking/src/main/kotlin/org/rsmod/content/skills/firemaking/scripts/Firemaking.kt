package org.rsmod.content.skills.firemaking.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.ObjEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpObj1
import org.rsmod.api.script.onOpObj2
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.script.onOpObj4
import org.rsmod.api.script.onOpObj5
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.firemaking.configs.FiremakingBarbarianVarBits
import org.rsmod.content.skills.firemaking.configs.FiremakingBows
import org.rsmod.content.skills.firemaking.configs.FiremakingQueues
import org.rsmod.content.skills.firemaking.configs.firemaking_locs
import org.rsmod.content.skills.firemaking.configs.firemaking_objs
import org.rsmod.content.skills.firemaking.configs.firemaking_seqs
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Out of scope for now: coloured logs/firelighters, Wintertodt, pyromancer outfit.
//
// Logs already on the ground (Wiki "Firemaking": "Drop the log, then right-click the log and
// select the 'light log' option."): the ground op labelled "Light" lights them where they lie,
// with a tinderbox carried (or on the tool belt), from the player's tile on top of them; the same
// attempts, xp and step west as lighting from the inventory.
//
// Barbarian firemaking (Wiki "Barbarian Training"): once Otto has taught it (`brut_fire` >= 1), any
// standard bow lights logs for the tinderbox xp at the barbarian levels ([BurnableLog.bowLevel]);
// the first oak logs lit that way during the lesson complete it (1 -> 2). Pyre ships: content/quests
// barbariantraining.
//
// Feeding (Ryan QoL, not OSRS): use logs on any lit fire to keep burning them there instead of
// walking a line. One log every [FEED_TICKS] ticks for the normal lighting xp, until that log runs
// out or the player does anything else. On a fire lit here, each log adds [FEED_BURN_TICKS] to its
// remaining burn, capped at the burn it was lit with; unfed, it burns down from what is left.
//
// Feeding and the lighting retries run on a weak queue, so a walk or any click stops them (a
// delay() loop dropped those clicks until the logs ran out or the fire caught).
class Firemaking
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Fires lit by players: tile -> burn state (for feeding). Stale entries drop on lookup. */
    private val litFires = HashMap<CoordGrid, LitFire>()

    override fun ScriptContext.startup() {
        for (log in burnableLogs) {
            // Both directions: tinderbox -> logs and logs -> tinderbox.
            onOpHeldU(firemaking_objs.tinderbox, log.obj) { light(log) }
            // "Light" on the logs (tool-belt material op): tinderbox carried or on the belt.
            onOpHeldLabel(objTypes, log.obj, "Light") { lightWithTinderbox(log) }
            // "Light" on logs lying on the ground.
            bindGroundLight(log)
            // Barbarian firemaking: bow -> logs and logs -> bow.
            for ((bow, seq) in FiremakingBows.bows) {
                onOpHeldU(bow, log.obj) { lightWithBow(log, seq) }
            }
        }
        // Feeding: every loc named "Fire" (player fires and world campfires alike).
        val fireTypes = locTypes.values.filter { it.name.equals("fire", ignoreCase = true) }
        for (type in fireTypes) {
            for (log in burnableLogs) {
                val key = EventBus.composeLongKey(type.id, log.obj.id)
                if (eventBus.isClaimed(LocUEvents.Op::class.java, key)) continue
                onOpLocU(type, log.obj) { feed(it.loc, it.type, log) }
            }
        }
        onPlayerQueueWithArgs<FmJob>(FiremakingQueues.repeat) {
            when (val job = it.args) {
                is FmJob.Feed -> feedOne(job)
                is FmJob.Light -> lightRoll(job)
            }
        }
    }

    /**
     * Varrock Hard: "Chop some yew logs in Varrock and burn them at the top of the Varrock church."
     * Woodcutting sets part 0 (chopped in Varrock); burning yew logs on the church roof (Quest Helper
     * zone 3249-3262 x 3469-3489, level 3) after that completes it.
     */
    private fun ProtectedAccess.varrockChurchYewDiary(log: ObjType) {
        if (log != firemaking_objs.yew_logs) return
        val c = player.coords
        if (c.level != 3 || c.x !in 3249..3262 || c.z !in 3469..3489) return
        if (diaries.progressOf(player, DiaryTask.VarrockChurchYew) and 1 == 0) return
        diaries.progressPart(player, DiaryTask.VarrockChurchYew, 1, parts = 2)
    }

    /** Lumbridge & Draynor Easy: "Chop and burn some oak logs in Lumbridge." (authored bounds) */
    private fun ProtectedAccess.lumbridgeOakDiary(log: ObjType) {
        if (log != firemaking_objs.oak_logs) return
        if (player.coords.x !in 3136..3263 || player.coords.z !in 3190..3299) return
        diaries.complete(player, DiaryTask.LumbOak)
    }

    /**
     * Desert Hard: "Burn some yew logs on the Nardah Mayor's balcony." (Quest Helper's mayor zone:
     * 3436-3452 x 2907-2924, level 1).
     */
    private fun ProtectedAccess.nardahYewDiary(log: ObjType) {
        if (log != firemaking_objs.yew_logs) return
        val c = player.coords
        if (c.level != 1 || c.x !in 3436..3452 || c.z !in 2907..2924) return
        diaries.complete(player, DiaryTask.DesertNardahYew)
    }

    /**
     * Fremennik Easy: "Chop and burn some oak logs in the Fremennik Province." (burning one there;
     * authored bounds: the province west of the Fremennik Isles, 2560-2815 x 3584-3903).
     */
    private fun ProtectedAccess.fremennikOakDiary(log: ObjType) {
        if (log != firemaking_objs.oak_logs) return
        if (player.coords.x !in 2560..2815 || player.coords.z !in 3584..3903) return
        diaries.complete(player, DiaryTask.FremennikOak)
    }

    /**
     * Falador Medium: "Chop and burn some Willow logs in Taverley." (burning one there; authored
     * bounds around the village and its willows, 2875-2945 x 3400-3465).
     */
    private fun ProtectedAccess.taverleyWillowDiary(log: ObjType) {
        if (log != firemaking_objs.willow_logs) return
        if (player.coords.x !in 2875..2945 || player.coords.z !in 3400..3465) return
        diaries.complete(player, DiaryTask.FaladorTaverleyWillow)
    }

    /**
     * Western Medium: "Chop and burn some teak logs on Ape Atoll." Step 2: teak burnt on the island
     * (Quest Helper's apeAtoll zone, 2687-2817 x 2686-2814) after teak was cut there (Woodcutting).
     */
    /** Morytania Hard: mahogany burnt on Mos Le'Harmless after step 1 (Woodcutting) completes it. */
    private fun ProtectedAccess.mosMahoganyDiary(log: ObjType) {
        if (log != firemaking_objs.mahogany_logs) return
        val c = player.coords
        if (c.level !in 0..1 || c.x !in 3642..3855 || c.z !in 2924..3077) return
        val task = DiaryTask.MorytaniaMahogany
        if (diaries.progressOf(player, task) and 1 != 0) diaries.progressPart(player, task, part = 1, parts = 2)
    }

    private fun ProtectedAccess.apeTeakDiary(log: ObjType) {
        resourceAreaMagicDiary(log)
        val task =
            when (log) {
                firemaking_objs.teak_logs -> DiaryTask.WesternApeTeak
                // Western Hard: "Chop and burn some Mahogany logs on Ape Atoll." (same two steps)
                firemaking_objs.mahogany_logs -> DiaryTask.WesternApeMahogany
                else -> return
            }
        val c = player.coords
        if (c.level != 0 || c.x !in 2687..2817 || c.z !in 2686..2814) return
        if (diaries.progressOf(player, task) and 1 != 0) diaries.progressPart(player, task, part = 1, parts = 2)
    }

    /** Wilderness Elite magic logs, step 2: burnt in the Resource Area after one was cut there. */
    private fun ProtectedAccess.resourceAreaMagicDiary(log: ObjType) {
        if (log != firemaking_objs.magic_logs) return
        val c = player.coords
        if (c.level != 0 || c.x !in 3174..3196 || c.z !in 3923..3945) return
        val task = DiaryTask.WildernessMagicLogs
        if (diaries.progressOf(player, task) and 1 != 0) diaries.progressPart(player, task, part = 1, parts = 2)
    }

    private fun ProtectedAccess.feed(
        fire: BoundLocInfo,
        fireType: LocType,
        log: BurnableLog,
    ) {
        if (player.firemakingLvl < log.level) {
            mes("You need a Firemaking level of ${log.level} to burn these logs.")
            return
        }
        feedOne(FmJob.Feed(fire.coords, fireType, log))
    }

    /** One log on the fire; the next one [FEED_TICKS] later while logs and the fire last. */
    private fun ProtectedAccess.feedOne(job: FmJob.Feed) {
        val tile = job.tile
        if (job.log.obj !in inv) {
            resetAnim()
            return
        }
        val current = locRepo.findExact(tile, job.fireType)
        if (current == null) {
            mes("The fire has gone out.")
            resetAnim()
            return
        }
        invDel(inv, job.log.obj, count = 1)
        faceSquare(tile)
        anim(job.log.feedSeq)
        extendBurn(tile, current)
        statAdvance(stats.firemaking, job.log.xp * xpMods.get(player, stats.firemaking))
        spam("You add the logs to the fire.") // Authored (QoL feature).
        lumbridgeOakDiary(job.log.obj)
        varrockChurchYewDiary(job.log.obj)
        fremennikOakDiary(job.log.obj)
        taverleyWillowDiary(job.log.obj)
        nardahYewDiary(job.log.obj)
        apeTeakDiary(job.log.obj)
        mosMahoganyDiary(job.log.obj)
        weakQueue(FiremakingQueues.repeat, FEED_TICKS, job)
    }

    /** Adds [FEED_BURN_TICKS] to a player-lit fire, capped at its full burn; moves the ashes too. */
    private fun extendBurn(tile: CoordGrid, current: LocInfo) {
        val now = this@Firemaking.mapClock.cycle
        val lit = litFires[tile]?.takeIf { it.expiresAt > now } ?: return
        val remaining = lit.expiresAt - now
        val burn = minOf(lit.fullTicks, remaining + FEED_BURN_TICKS)
        if (burn <= remaining) return
        lit.expiresAt = now + burn
        locRepo.change(current, firemaking_locs.fire, burn)
        objRepo.rescheduleDelayed(lit.ashes, burn)
    }

    /** Binds [log]'s ground op labelled "Light" (cache op list), unless another script has it. */
    private fun ScriptContext.bindGroundLight(log: BurnableLog) {
        val op = objTypes[log.obj].op.indexOfFirst { it.equals("Light", ignoreCase = true) } + 1
        val event =
            when (op) {
                1 -> ObjEvents.Op1::class.java
                2 -> ObjEvents.Op2::class.java
                3 -> ObjEvents.Op3::class.java
                4 -> ObjEvents.Op4::class.java
                5 -> ObjEvents.Op5::class.java
                else -> return
            }
        if (eventBus.contains(event, log.obj.id)) return
        when (op) {
            1 -> onOpObj1(log.obj) { lightGround(log, it.obj) }
            2 -> onOpObj2(log.obj) { lightGround(log, it.obj) }
            3 -> onOpObj3(log.obj) { lightGround(log, it.obj) }
            4 -> onOpObj4(log.obj) { lightGround(log, it.obj) }
            else -> onOpObj5(log.obj) { lightGround(log, it.obj) }
        }
    }

    /** "Light" on [logs] lying on the ground: lit where they lie, the player on their tile. */
    private fun ProtectedAccess.lightGround(log: BurnableLog, logs: Obj) {
        if (!player.hasTool(firemaking_objs.tinderbox)) {
            mes("You need a tinderbox to light these logs.")
            return
        }
        if (player.firemakingLvl < log.level) {
            mes("You need a Firemaking level of ${log.level} to burn these logs.")
            return
        }
        val tile = logs.coords
        if (coords != tile || !canLightAt(tile)) {
            mes("You can't light a fire here.")
            return
        }
        mes("You attempt to light the logs.")
        lightAttempt(FmJob.Light(log, firemaking_seqs.human_createfire, tile, logs, bowLesson = false))
    }

    private fun ProtectedAccess.lightWithTinderbox(log: BurnableLog) {
        if (!player.hasTool(firemaking_objs.tinderbox)) {
            mes("You need a tinderbox to light these logs.")
            return
        }
        light(log)
    }

    private fun ProtectedAccess.lightWithBow(log: BurnableLog, seq: SeqType) {
        if (player.vars[FiremakingBarbarianVarBits.fire] < LESSON_TAUGHT) {
            mes("Nothing interesting happens.") // Authored (not Wiki): untrained bow lighting.
            return
        }
        if (player.firemakingLvl < log.bowLevel) {
            // Authored (not Wiki).
            mes("You need a Firemaking level of ${log.bowLevel} to light these logs with a bow.")
            return
        }
        light(log, seq, bowLesson = true)
    }

    /** The first oak logs lit with a bow during Otto's lesson complete it. */
    private fun ProtectedAccess.finishBowLesson(log: BurnableLog) {
        if (log.obj == firemaking_objs.oak_logs && player.vars[FiremakingBarbarianVarBits.fire] == LESSON_TAUGHT) {
            VarPlayerIntMapSetter.set(player, FiremakingBarbarianVarBits.fire, LESSON_DONE)
            mes("You feel you have learned more of barbarian ways. Otto might wish to talk to you more.")
        }
    }

    /** Puts [log] down on the player's tile and starts the lighting attempts ([lightRoll]). */
    private fun ProtectedAccess.light(
        log: BurnableLog,
        seq: SeqType = firemaking_seqs.human_createfire,
        bowLesson: Boolean = false,
    ) {
        if (seq == firemaking_seqs.human_createfire && player.firemakingLvl < log.level) {
            mes("You need a Firemaking level of ${log.level} to burn these logs.")
            return
        }
        if (!canLightAt(coords)) {
            mes("You can't light a fire here.")
            return
        }

        // Like OSRS, the logs are placed on the floor first and lit there. Walking away leaves
        // them on the ground for the player to pick back up.
        val removed = invDel(inv, log.obj, count = 1)
        if (removed.failure) {
            return
        }
        val tile = coords
        val groundLogs = objRepo.add(log.obj, tile, duration = GROUND_LOG_DURATION, player)
        mes("You attempt to light the logs.")
        lightAttempt(FmJob.Light(log, seq, tile, groundLogs, bowLesson))
    }

    private fun ProtectedAccess.lightAttempt(job: FmJob.Light) {
        anim(job.seq)
        weakQueue(FiremakingQueues.repeat, LIGHT_ATTEMPT_TICKS, job)
    }

    /** One lighting roll; a miss starts the next attempt (until the player does something else). */
    private fun ProtectedAccess.lightRoll(job: FmJob.Light) {
        val log = job.log
        val tile = job.tile
        if (coords != tile) {
            resetAnim()
            return
        }
        if (!statRandom(stats.firemaking, LIGHT_LOW, LIGHT_HIGH, invisibleLvls)) {
            lightAttempt(job)
            return
        }

        // Logs may have been picked up by someone else (or despawned) while we were lighting.
        // The default respawn: a player's logs never come back, a map spawn returns at its own time.
        if (!objRepo.del(job.groundLogs)) {
            resetAnim()
            return
        }

        val burnTicks = random.of(FIRE_MIN_TICKS, FIRE_MAX_TICKS)
        locRepo.add(tile, firemaking_locs.fire, burnTicks, LocAngle.West, LocShape.CentrepieceStraight)
        val ashes = Obj.fromServer(this@Firemaking.mapClock, tile, firemaking_objs.ashes, 1)
        objRepo.addDelayed(ashes, spawnDelay = burnTicks, duration = ASHES_DURATION)
        val now = this@Firemaking.mapClock.cycle
        litFires.entries.removeIf { it.value.expiresAt <= now }
        litFires[tile] = LitFire(burnTicks, now + burnTicks, ashes)

        val xp = log.xp * xpMods.get(player, stats.firemaking)
        statAdvance(stats.firemaking, xp)
        mes("The fire catches and the logs begin to burn.")
        lumbridgeOakDiary(log.obj)
        varrockChurchYewDiary(log.obj)
        fremennikOakDiary(log.obj)
        nardahYewDiary(log.obj)
        taverleyWillowDiary(log.obj)
        apeTeakDiary(log.obj)
        mosMahoganyDiary(log.obj)
        resetAnim()
        stepAwayFromFire(tile)
        if (job.bowLesson) finishBowLesson(log)
        if (job.bowLesson) seersMapleBowDiary(log.obj)
    }

    /**
     * Kandarin Hard: "Burn some Maple logs with a bow in Seers' Village." (lit with a bow; Quest
     * Helper KandarinHard's seers zone, 2682-2742 x 3455-3510).
     */
    private fun ProtectedAccess.seersMapleBowDiary(log: ObjType) {
        if (log != firemaking_objs.maple_logs) return
        val c = player.coords
        if (c.level != 0 || c.x !in 2682..2742 || c.z !in 3455..3510) return
        diaries.complete(player, DiaryTask.KandarinMapleBow)
    }

    /** OSRS order: west, then east, south, north. */
    private fun ProtectedAccess.stepAwayFromFire(fire: CoordGrid) {
        val options = listOf(fire.translateX(-1), fire.translateX(1), fire.translateZ(-1), fire.translateZ(1))
        val dest = options.firstOrNull { lineOfWalk(fire, it) } ?: return
        walk(dest)
        faceSquare(fire)
    }

    private fun canLightAt(tile: CoordGrid): Boolean {
        // No fire on top of another fire, or on scenery like ferns, flowers or other centrepieces.
        // Ground decor only blocks when it is interactive: the map's grass tufts and twigs (no ops,
        // not active) cover most outdoor tiles and never stop a fire in OSRS (it refused lighting
        // in front of Otto's hut and across most of the real map).
        val occupied =
            locRepo.findAll(tile).any {
                it.shape == LocShape.CentrepieceStraight ||
                    it.shape == LocShape.CentrepieceDiagonal ||
                    (it.shape == LocShape.GroundDecor && isInteractiveDecor(it.id))
            }
        if (occupied) {
            return false
        }
        return !isNearBank(tile)
    }

    private fun isInteractiveDecor(id: Int): Boolean {
        val type = locTypes[id] ?: return true
        return type.active == 1 || type.op.any { it != null }
    }

    /** There are no bank area definitions yet, so treat tiles near a bank booth/chest as a bank. */
    private fun isNearBank(tile: CoordGrid): Boolean {
        for (dx in -1..1) {
            for (dz in -1..1) {
                val zone = ZoneKey.from(tile.translate(dx * 8, dz * 8))
                val nearBank =
                    locRepo.findAll(zone).any {
                        if (it.coords.level != tile.level) return@any false
                        if (it.coords.chebyshevDistance(tile) > BANK_RADIUS) return@any false
                        val type = locTypes[it.id] ?: return@any false
                        type.isContentType(content.bank_booth) ||
                            type.isContentType(content.bank_chest)
                    }
                if (nearBank) {
                    return true
                }
            }
        }
        return false
    }

    /** [bowLevel]: the Wiki "Barbarian Training" bow-lighting level (same xp as a tinderbox). */
    private class BurnableLog(val obj: ObjType, val level: Int, val xp: Double, val bowLevel: Int, val feedSeq: SeqType)

    private class LitFire(val fullTicks: Int, var expiresAt: Int, val ashes: Obj)

    private sealed class FmJob {
        class Feed(val tile: CoordGrid, val fireType: LocType, val log: BurnableLog) : FmJob()

        class Light(
            val log: BurnableLog,
            val seq: SeqType,
            val tile: CoordGrid,
            val groundLogs: Obj,
            val bowLesson: Boolean,
        ) : FmJob()
    }

    private companion object {
        /** OSRS Wiki: one Firemaking success curve for all regular logs. */
        const val LIGHT_LOW = 64
        const val LIGHT_HIGH = 512
        /**
         * Wiki "Game tick": "lighting 25 logs without re-lighting a log takes 100 ticks"; "Free-to-play Firemaking
         * training": "2.4 seconds = one log". A failed attempt's own length isn't stated: taken as the same 4.
         */
        const val LIGHT_ATTEMPT_TICKS = 4

        /** OSRS Wiki (Mod Ash): fires last 60-119 seconds. */
        const val FIRE_MIN_TICKS = 100
        const val FIRE_MAX_TICKS = 198

        /**
         * Feeding: a log every 4 ticks (one lighting attempt), each adding a minimum fire burn. Unsourced for feeding
         * itself: taken from a log's lighting time (Wiki "Game tick": 25 logs in 100 ticks).
         */
        const val FEED_TICKS = 4
        const val FEED_BURN_TICKS = FIRE_MIN_TICKS

        const val GROUND_LOG_DURATION = 200
        const val ASHES_DURATION = 200
        const val BANK_RADIUS = 6

        const val LESSON_TAUGHT = 1
        const val LESSON_DONE = 2

        val burnableLogs =
            listOf(
                BurnableLog(firemaking_objs.logs, 1, 40.0, 21, firemaking_seqs.feed_logs),
                BurnableLog(firemaking_objs.achey_tree_logs, 1, 40.0, 21, firemaking_seqs.feed_achey_tree_logs),
                BurnableLog(firemaking_objs.oak_logs, 15, 60.0, 35, firemaking_seqs.feed_oak_logs),
                BurnableLog(firemaking_objs.willow_logs, 30, 90.0, 50, firemaking_seqs.feed_willow_logs),
                BurnableLog(firemaking_objs.teak_logs, 35, 105.0, 55, firemaking_seqs.feed_teak_logs),
                BurnableLog(firemaking_objs.arctic_pine_logs, 42, 125.0, 62, firemaking_seqs.feed_arctic_pine_logs),
                BurnableLog(firemaking_objs.maple_logs, 45, 135.0, 65, firemaking_seqs.feed_maple_logs),
                BurnableLog(firemaking_objs.mahogany_logs, 50, 157.5, 70, firemaking_seqs.feed_mahogany_logs),
                BurnableLog(firemaking_objs.yew_logs, 60, 202.5, 80, firemaking_seqs.feed_yew_logs),
                BurnableLog(firemaking_objs.magic_logs, 75, 303.8, 95, firemaking_seqs.feed_magic_logs),
                BurnableLog(firemaking_objs.redwood_logs, 90, 350.0, 99, firemaking_seqs.feed_redwood_logs),
                // Sailing logs: Wiki "Firemaking" levels and xp. Bow levels from "Firemaking/Level up
                // table" (jatoba 60, camphor 86, ironwood and rosewood 99); jatoba's is also on the
                // "Jatoba logs" infobox. The "Barbarian Training" table leaves jatoba out.
                BurnableLog(firemaking_objs.jatoba_logs, 40, 120.0, 60, firemaking_seqs.feed_jatoba_logs),
                BurnableLog(firemaking_objs.camphor_logs, 66, 180.0, 86, firemaking_seqs.feed_camphor_logs),
                BurnableLog(firemaking_objs.ironwood_logs, 80, 220.5, 99, firemaking_seqs.feed_ironwood_logs),
                BurnableLog(firemaking_objs.rosewood_logs, 92, 268.0, 99, firemaking_seqs.feed_rosewood_logs),
            )
    }
}
