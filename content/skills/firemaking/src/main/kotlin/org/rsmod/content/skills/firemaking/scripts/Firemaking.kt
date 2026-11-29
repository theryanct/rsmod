package org.rsmod.content.skills.firemaking.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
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
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Out of scope for now: lighting logs already on the ground ("Light" op), coloured
// logs/firelighters, Wintertodt, pyromancer outfit.
//
// Feeding (Ryan QoL, not OSRS): use logs on any lit fire to keep burning them there instead of
// walking a line. One log every [FEED_TICKS] ticks for the normal lighting xp, until that log runs
// out or the player does anything else. On a fire lit here, each log adds [FEED_BURN_TICKS] to its
// remaining burn, capped at the burn it was lit with; unfed, it burns down from what is left.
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
) : PluginScript() {
    /** Fires lit by players: tile -> burn state (for feeding). Stale entries drop on lookup. */
    private val litFires = HashMap<CoordGrid, LitFire>()

    override fun ScriptContext.startup() {
        for (log in burnableLogs) {
            // Both directions: tinderbox -> logs and logs -> tinderbox.
            onOpHeldU(firemaking_objs.tinderbox, log.obj) { light(log) }
            // "Light" on the logs (tool-belt material op): tinderbox carried or on the belt.
            onOpHeldLabel(objTypes, log.obj, "Light") { lightWithTinderbox(log) }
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
    }

    private suspend fun ProtectedAccess.feed(
        fire: BoundLocInfo,
        fireType: LocType,
        log: BurnableLog,
    ) {
        if (player.firemakingLvl < log.level) {
            mes("You need a Firemaking level of ${log.level} to burn these logs.")
            return
        }
        val tile = fire.coords
        while (log.obj in inv) {
            val current = locRepo.findExact(tile, fireType)
            if (current == null) {
                mes("The fire has gone out.")
                break
            }
            invDel(inv, log.obj, count = 1)
            faceSquare(tile)
            anim(firemaking_seqs.human_createfire)
            extendBurn(tile, current)
            statAdvance(stats.firemaking, log.xp * xpMods.get(player, stats.firemaking))
            spam("You add the logs to the fire.") // Authored (QoL feature).
            delay(FEED_TICKS)
        }
        resetAnim()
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

    private suspend fun ProtectedAccess.lightWithTinderbox(log: BurnableLog) {
        if (!player.hasTool(firemaking_objs.tinderbox)) {
            mes("You need a tinderbox to light these logs.")
            return
        }
        light(log)
    }

    private suspend fun ProtectedAccess.light(log: BurnableLog) {
        if (player.firemakingLvl < log.level) {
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

        while (true) {
            anim(firemaking_seqs.human_createfire)
            delay(LIGHT_ATTEMPT_TICKS)
            if (statRandom(stats.firemaking, LIGHT_LOW, LIGHT_HIGH, invisibleLvls)) {
                break
            }
        }

        // Logs may have been picked up by someone else (or despawned) while we were lighting.
        if (!objRepo.del(groundLogs, duration = Int.MAX_VALUE)) {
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
        resetAnim()
        stepAwayFromFire(tile)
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
        val occupied =
            locRepo.findAll(tile).any {
                it.shape == LocShape.CentrepieceStraight ||
                    it.shape == LocShape.CentrepieceDiagonal ||
                    it.shape == LocShape.GroundDecor
            }
        if (occupied) {
            return false
        }
        return !isNearBank(tile)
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

    private class BurnableLog(val obj: ObjType, val level: Int, val xp: Double)

    private class LitFire(val fullTicks: Int, var expiresAt: Int, val ashes: Obj)

    private companion object {
        /** OSRS Wiki: one Firemaking success curve for all regular logs. */
        const val LIGHT_LOW = 64
        const val LIGHT_HIGH = 512
        const val LIGHT_ATTEMPT_TICKS = 4

        /** OSRS Wiki (Mod Ash): fires last 60-119 seconds. */
        const val FIRE_MIN_TICKS = 100
        const val FIRE_MAX_TICKS = 198

        /** Feeding: a log every 4 ticks (one lighting attempt), each adding a minimum fire burn. */
        const val FEED_TICKS = 4
        const val FEED_BURN_TICKS = FIRE_MIN_TICKS

        const val GROUND_LOG_DURATION = 200
        const val ASHES_DURATION = 200
        const val BANK_RADIUS = 6

        val burnableLogs =
            listOf(
                BurnableLog(firemaking_objs.logs, 1, 40.0),
                BurnableLog(firemaking_objs.achey_tree_logs, 1, 40.0),
                BurnableLog(firemaking_objs.oak_logs, 15, 60.0),
                BurnableLog(firemaking_objs.willow_logs, 30, 90.0),
                BurnableLog(firemaking_objs.teak_logs, 35, 105.0),
                BurnableLog(firemaking_objs.arctic_pine_logs, 42, 125.0),
                BurnableLog(firemaking_objs.maple_logs, 45, 135.0),
                BurnableLog(firemaking_objs.mahogany_logs, 50, 157.5),
                BurnableLog(firemaking_objs.yew_logs, 60, 202.5),
                BurnableLog(firemaking_objs.magic_logs, 75, 303.8),
                BurnableLog(firemaking_objs.redwood_logs, 90, 350.0),
            )
    }
}
