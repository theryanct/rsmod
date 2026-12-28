package org.rsmod.api.death

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varns
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.soundSynth
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.player.vars.typeNpcUidVarp
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.route.RouteFactory
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcUid
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid

@Singleton
public class NpcDeath
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val seqTypes: SeqTypeList,
    private val players: PlayerList,
    private val objRepo: ObjRepository,
    private val dropTables: NpcDropTables,
    private val eventBus: EventBus,
    private val objTypes: ObjTypeList,
    private val clueDrops: ClueDrops,
    private val routeFactory: RouteFactory,
) {
    /** The drop tables, loaded and checked now: see [NpcDropTables.check]. */
    public fun checkDropTables() {
        dropTables.check()
    }

    /**
     * A death with no drops that still credits the kill: [NpcKilledEvent] for its hero, as
     * [deathWithDrops] does (Ryan b144: Falador Easy's duck kill never ticked, ducks die here).
     */
    public suspend fun deathNoDrops(access: StandardNpcAccess) {
        access.death(npcRepo, seqTypes, players)
        val hero = access.findHero(players) ?: return
        eventBus.publish(NpcKilledEvent(access.npc, hero))
    }

    public suspend fun deathWithDrops(
        access: StandardNpcAccess,
        dropCoords: CoordGrid = access.coords,
    ) {
        access.death(npcRepo, seqTypes, players)
        access.npc.spawnDeathDrops(dropCoords)
    }

    private fun Npc.spawnDeathDrops(deathCoords: CoordGrid) {
        val hero = findHero(players) ?: return
        val dropCoords = if (NpcDropReach.required(this) && !reachable(hero, deathCoords)) hero.coords else deathCoords
        eventBus.publish(NpcKilledEvent(this, hero))
        val duration = hero.lootDropDuration ?: constants.lootdrop_duration
        // Npcs without a wiki drop table keep the old default: a single bones drop.
        val tableDrops = rollTable(this, hero)
        // Clue scrolls roll on their own table (one per tier at a time) and are never noted.
        val clues = clueDrops.roll(id, hero)
        val drops = if (tableDrops == null) null else tableDrops + clues
        if (!drops.isNullOrEmpty()) {
            eventBus.publish(NpcDropsEvent(this, hero, drops))
        }
        val noted = hero.isFeatureOn(Feature.NotedDrops)
        for ((type, count) in clues) {
            objRepo.add(type, dropCoords, duration, hero, count)
        }
        if (drops == null) {
            objRepo.add(dropType(objs.bones, noted), dropCoords, duration, hero)
            return
        }
        for ((type, count) in tableDrops.orEmpty()) {
            objRepo.add(dropType(type, noted), dropCoords, duration, hero, count)
        }
    }

    /** Whether [hero] can walk onto [coords] (same level, a full route with no fallback). */
    private fun reachable(hero: Player, coords: CoordGrid): Boolean {
        if (hero.coords.level != coords.level) return false
        if (hero.coords == coords) return true
        val route = routeFactory.create(hero.avatar, coords)
        return route.success && !route.alternative
    }

    /** The drop table rolled [NpcDropRolls] times (1 unless e.g. a boss drop multiplier is set). */
    private fun rollTable(npc: Npc, hero: Player): List<Pair<UnpackedObjType, Int>>? {
        if (!BossRewards.eligible(npc)) return null
        val first = dropTables.roll(npc.id) ?: return null
        val rolls = NpcDropRolls.rollsFor(npc, hero)
        if (rolls <= 1) return first
        val all = ArrayList(first)
        repeat(rolls - 1) { dropTables.roll(npc.id)?.let(all::addAll) }
        return all
    }

    /**
     * "Noted combat drops" feature: drops with a noted form spawn noted; coins and other
     * stackables (which have none) and quest items ([QuestDropItems]) are unchanged.
     */
    private fun dropType(type: ObjType, noted: Boolean): ObjType {
        if (!noted) {
            return type
        }
        val unpacked = objTypes[type]
        if (unpacked.isStackable || !unpacked.canCert || QuestDropItems.exempt(type.id, unpacked.internalName)) {
            return type
        }
        return objTypes.cert(unpacked)
    }

    // Note: We may be able to have `Npc` as the arg instead of `StandardNpcAccess`, however we
    // will need to wait and see how [spawnDeathDrops] ends up once it handles everything it needs
    // to.
    public fun spawnDrops(access: StandardNpcAccess, dropCoords: CoordGrid = access.coords) {
        access.npc.spawnDeathDrops(dropCoords)
    }
}

private var Player.lastCombat: Int by intVarp(varps.lastcombat)
private var Player.aggressiveNpc: NpcUid? by typeNpcUidVarp(varps.aggressive_npc)
private var Npc.aggressivePlayer by typePlayerUidVarn(varns.aggressive_player)

/**
 * Handles the death sequence of this [StandardNpcAccess.npc], including clearing interactions and
 * removing (or hiding, if it respawns) the npc from the world.
 *
 * **Notes:**
 * - This is **not** the way to "kill" a npc. This "death sequence" occurs after the npc has already
 *   been deemed dead and its death queue is being processed.
 * - To queue a npc's death, use [StandardNpcAccess.queueDeath] or [org.rsmod.api.npc.queueDeath]
 *   instead.
 * - This function **does not** spawn any drop table objs for the npc.
 * - Drop table spawns are handled via [NpcDeath.deathWithDrops], which is **automatically called**
 *   for queued deaths by default. However, if you override death queues for specific npc types
 *   (`onNpcQueue(npc_type, queues.death)`), you must explicitly handle drop spawns in the script by
 *   injecting `NpcDeath` and calling either [NpcDeath.deathWithDrops] or [NpcDeath.spawnDrops].
 */
public suspend fun StandardNpcAccess.death(
    npcRepo: NpcRepository,
    seqTypes: SeqTypeList,
    players: PlayerList,
) {
    walk(coords)
    noneMode()
    hideAllOps()
    arriveDelay()

    val aggressivePlayer = npc.aggressivePlayer
    if (aggressivePlayer != null) {
        val player = aggressivePlayer.resolve(players)

        val deathSound = paramOrNull(params.death_sound)
        if (deathSound != null && player != null) {
            player.soundSynth(deathSound)
        }

        // TODO(combat): Should we assert that npc.uid will always match player.aggressiveNpc at
        // this point?

        if (player != null && player.aggressiveNpc == npc.uid) {
            player.lastCombat = 0
        }
    }

    val deathAnim = param(params.death_anim)
    anim(deathAnim)
    val ticks = NpcDeathTicks.of(npc)
    if (ticks != null) delay(ticks) else delay(seqTypes[deathAnim])

    if (npc.respawns) {
        npcRepo.despawn(npc, NpcRespawnTicks.of(npc) ?: npc.type.respawnRate)
        return
    }

    npcRepo.del(npc, Int.MAX_VALUE)
}
