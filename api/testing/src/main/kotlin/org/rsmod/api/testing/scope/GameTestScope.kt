package org.rsmod.api.testing.scope

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Injector
import com.google.inject.Provider
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import java.lang.StackWalker
import kotlin.contracts.contract
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.buttons.If3Button
import net.rsprot.protocol.game.incoming.buttons.IfButtonD
import net.rsprot.protocol.game.incoming.locs.OpLoc
import net.rsprot.protocol.game.incoming.objs.OpObj
import net.rsprot.protocol.game.incoming.misc.user.MoveGameClick
import net.rsprot.protocol.game.incoming.npcs.OpNpc
import net.rsprot.protocol.game.incoming.resumed.ResumePCountDialog
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions
import org.rsmod.annotations.InternalApi
import org.rsmod.api.account.character.CharacterModule
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.objs
import org.rsmod.api.db.Database
import org.rsmod.api.db.DatabaseConnection
import org.rsmod.api.game.process.GameCycle
import org.rsmod.api.inv.map.InvMapInit
import org.rsmod.api.market.DefaultMarketPrices
import org.rsmod.api.market.MarketPrices
import org.rsmod.api.net.rsprot.handlers.If3ButtonHandler
import org.rsmod.api.net.rsprot.handlers.IfButtonDHandler
import org.rsmod.api.net.rsprot.handlers.MoveGameClickHandler
import org.rsmod.api.net.rsprot.handlers.OpLocHandler
import org.rsmod.api.net.rsprot.handlers.OpNpcHandler
import org.rsmod.api.net.rsprot.handlers.OpObjHandler
import org.rsmod.api.net.rsprot.handlers.ResumePCountDialogHandler
import org.rsmod.api.npc.apPlayer2
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.modifier.StandardNpcHitModifier
import org.rsmod.api.npc.hit.processor.NpcHitProcessor
import org.rsmod.api.npc.hit.processor.StandardNpcHitProcessor
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.dig.DigSpots
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.processor.DamageOnlyPlayerHitProcessor
import org.rsmod.api.player.hit.processor.InstantPlayerHitProcessor
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.protect.clearPendingAction
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.player.ui.ifOpenMain
import org.rsmod.api.player.ui.ifOpenSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.random.CoreRandom
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.realm.Realm
import org.rsmod.api.registry.account.AccountRegistry
import org.rsmod.api.registry.controller.ControllerRegistry
import org.rsmod.api.registry.controller.isSuccess
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.registry.loc.LocRegistryNormal
import org.rsmod.api.registry.loc.LocRegistryRegion
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.registry.npc.isSuccess
import org.rsmod.api.registry.obj.ObjRegistry
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.registry.zone.ZonePlayerActivityBitSet
import org.rsmod.api.repo.controller.ControllerRepository
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.player.PlayerRepository
import org.rsmod.api.repo.region.RegionRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.route.BoundValidator
import org.rsmod.api.route.RayCastFactory
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.route.RouteFactory
import org.rsmod.api.route.StepFactory
import org.rsmod.api.server.config.ServerConfigModule
import org.rsmod.api.stats.levelmod.InvisibleLevelMod
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpMod
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.account.TestCharacterDatabase
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.factory.collisionFactory
import org.rsmod.api.testing.random.FixedRandom
import org.rsmod.api.testing.random.SequenceRandom
import org.rsmod.api.testing.util.TestRealmConfig
import org.rsmod.api.utils.logging.GameExceptionHandler
import org.rsmod.events.EventBus
import org.rsmod.game.GameUpdate
import org.rsmod.game.MapClock
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.cheat.CheatCommandMap
import org.rsmod.game.client.Client
import org.rsmod.game.dbtable.DbRowResolver
import org.rsmod.game.dbtable.DbTableResolver
import org.rsmod.game.entity.Controller
import org.rsmod.game.entity.ControllerList
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.entity.util.ShuffledPlayerList
import org.rsmod.game.enums.EnumTypeMapResolver
import org.rsmod.game.hit.HitType
import org.rsmod.game.hook.StartupHooks
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.map.collision.addLoc
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.obj.Obj
import org.rsmod.game.queue.EngineQueueCache
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.region.Region
import org.rsmod.game.region.RegionListLarge
import org.rsmod.game.region.RegionListSmall
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.game.stat.PlayerStatMap
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.area.AreaTypeList
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.content.ContentGroupType
import org.rsmod.game.type.controller.ControllerType
import org.rsmod.game.type.dbrow.DbRowTypeList
import org.rsmod.game.type.dbtable.DbTableTypeList
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.font.FontMetricsTypeList
import org.rsmod.game.type.hunt.HuntModeTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfSubType
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.mod.ModLevelTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.param.ParamTypeList
import org.rsmod.game.type.proj.ProjAnimTypeList
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.struct.StructTypeList
import org.rsmod.game.type.synth.SynthTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varn.VarnTypeList
import org.rsmod.game.type.varp.VarpType
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.game.ui.UserInterface
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.plugin.scripts.startupWithTier
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.loc.LocLayerConstants
import org.rsmod.server.app.modules.ParserModule

public class GameTestScope
@Inject
constructor(
    public val random: VariableGameRandom,
    public val mapClock: MapClock,
    public val eventBus: EventBus,
    public val players: PlayerList,
    public val objTypes: ObjTypeList,
    public val locTypes: LocTypeList,
    public val npcTypes: NpcTypeList,
    public val conRepo: ControllerRepository,
    public val npcRepo: NpcRepository,
    public val objRepo: ObjRepository,
    private val gameCycle: GameCycle,
    private val collision: CollisionFlagMap,
    private val locZoneStorage: LocZoneStorage,
    private val locRegistry: LocRegistry,
    private val locInteractions: LocInteractions,
    private val conRegistry: ControllerRegistry,
    private val npcRegistry: NpcRegistry,
    private val npcInteractions: NpcInteractions,
    private val interfaceTypes: InterfaceTypeList,
    private val invMapInit: InvMapInit,
    private val protectedAccess: ProtectedAccessLauncher,
    private val ifButtonHandler: If3ButtonHandler,
    private val ifButtonDHandler: IfButtonDHandler,
    private val gameClickHandler: MoveGameClickHandler,
    private val resumePCountDialog: ResumePCountDialogHandler,
    private val opLocHandler: OpLocHandler,
    private val opNpcHandler: OpNpcHandler,
    private val opObjHandler: OpObjHandler,
    private val aiPlayerInteractions: AiPlayerInteractions,
    private val npcHitModifier: NpcHitModifier,
    private val regionRegistry: RegionRegistry,
    private val regionRepo: RegionRepository,
    private val locTInteractions: LocTInteractions,
    private val npcTInteractions: NpcTInteractions,
    /** The real save/load pipelines over a temp-file SQLite db; see [relog]. */
    public val characterDatabase: TestCharacterDatabase,
) {
    init {
        // The login name a relog loads (rsmod-backlog#1593): without it the name went from "" to
        // DEFAULT_LOGIN at the first relog, and scripts that key on it (RockMine, the Black
        // Knights' meeting) lost the player's earlier state, which never happens to a real player.
        registerPlayer().username = TestCharacterDatabase.DEFAULT_LOGIN
    }

    private var mainPlayer: Player? = null

    /** The test's main player: the first registered one, or the one [relog] loaded in its place. */
    public val player: Player
        get() = mainPlayer ?: players.first().also { mainPlayer = it }

    public val client: CaptureClient
        get() = player.captureClient

    private val Player.captureClient
        get() = client as CaptureClient

    public val Player.stats: StatsDelegate
        get() = StatsDelegate(statMap)

    private var playerUuidCounter = 0L

    public fun advance(ticks: Int = 1) {
        repeat(ticks) {
            clearCaptureClients()
            gameCycle.tick()
            flushCaptureClients()
        }
    }

    public fun advanceUntil(
        predicate: () -> Boolean,
        timeoutTicks: Int = 1000,
        timeoutMessage: () -> String? = { null },
    ) {
        for (i in 0 until timeoutTicks) {
            if (predicate()) {
                return
            }
            advance()
        }
        // The last advance can be the one that makes it true (rsmod-backlog#1110).
        if (predicate()) {
            return
        }
        val message = timeoutMessage() ?: "Could not advance after $timeoutTicks ticks!"
        throw IllegalStateException(message)
    }

    @OptIn(InternalApi::class)
    public fun registerPlayer(
        coords: CoordGrid = CoordGrid(0, 50, 50, 0, 0),
        player: Player = Player(),
        slot: Int = players.nextFreeSlot() ?: error("No available slot."),
        client: Client<Any, Any> = CaptureClient(),
        uuid: Long? = null,
    ): Player {
        val resolvedUuid = uuid ?: playerUuidCounter++
        player.coords = coords
        player.slotId = slot
        player.client = client
        player.uuid = resolvedUuid
        player.accountId = resolvedUuid.toInt()
        player.characterId = resolvedUuid.toInt()
        player.accountHash = resolvedUuid
        player.userId = resolvedUuid
        // Real logins set this (CharacterAccountApplier); owned floor drops need it.
        if (player.observerUUID == null) player.observerUUID = resolvedUuid
        player.runEnergy = Int.MAX_VALUE
        player.assignUid()
        players[slot] = player
        // As PlayerRegistry.add. A real login runs inside a tick, before the clock moves on; a test is already past that.
        player.currentMapClock = mapClock.cycle - 1
        eventBus.publish(SessionStateEvent.Initialize(player))
        if (player.invMap.isEmpty()) {
            invMapInit.init(player)
        }
        eventBus.publish(SessionStateEvent.Login(player))
        eventBus.publish(SessionStateEvent.EngineLogin(player))
        return player
    }

    @OptIn(InternalApi::class)
    public fun unregisterPlayer(player: Player) {
        require(player.slotId != PathingEntity.INVALID_SLOT) {
            "Invalid `slotId` for player: $player"
        }
        val slot = player.slotId
        player.slotId = -1
        player.clearUid()
        player.destroy()
        players.remove(slot)
    }

    /**
     * Logs [player] out and back in through the production account pipelines: publishes the
     * logout event (`onPlayerLogout` handlers run, as on a real logout), saves it to
     * [characterDatabase] (a real SQLite db, with the bound `CharacterDataStage.Pipeline`s), drops
     * the in-memory player, loads a new [Player] from that db (repository + pipelines + appliers,
     * as a login does) and registers it in the same slot at its saved coords. When [player] is
     * the main [player], later calls to [player] / [client] return the reloaded one.
     *
     * Only what the production save writes survives: `Perm` varps, `Perm` invs (inv, worn, bank),
     * stats, coords, run energy and the account/collection log/GE/social rows.
     *
     * [newSlot]: log back in on another free slot, as a live relog or a server restart usually
     * does, so `player.uid` changes and per-player script state keyed by the old uid (or the old
     * [Player] object) is no longer found. Same slot (the default) keeps the uid.
     *
     * [beforeLogin] runs after the save and unregister, before the load: a server restart's
     * "the world boots empty, then the player logs in" (despawn quest temp npcs there).
     */
    public fun relog(player: Player = this.player, newSlot: Boolean = false, beforeLogin: () -> Unit = {}): Player {
        val slot = player.slotId
        val uuid = player.uuid
        // PlayerLogoutProcessor: the logout handlers run first, then the account save is queued.
        eventBus.publish(SessionStateEvent.Logout(player))
        characterDatabase.save(player)
        unregisterPlayer(player)
        beforeLogin()
        val loaded = characterDatabase.load()
        // InvMapInitScript does this on onPlayerInit for a real login: put the default invs the
        // save didn't have and cache `inv` / `worn` (registerPlayer skips it: invMap isn't empty).
        invMapInit.init(loaded)
        val into =
            if (!newSlot) {
                slot
            } else {
                (1 until players.capacity).firstOrNull { it != slot && players[it] == null }
                    ?: error("No other free slot to relog into.")
            }
        registerPlayer(loaded.coords, loaded, into, CaptureClient(), uuid)
        if (mainPlayer === player) mainPlayer = loaded
        return loaded
    }

    /**
     * A server crash and the next login: [player]'s state as last saved (taken now, mid-whatever)
     * is loaded as a fresh login, and NO logout event runs (`onPlayerLogout` handlers are skipped,
     * as a crash skips them). [beforeLogin] runs between the save and the load: the world the
     * crash took down (despawn the npcs and floor objs it held). Same slot and uuid; when [player]
     * is the main [player], later calls to [player] / [client] return the loaded one.
     */
    public fun crashLogin(player: Player = this.player, beforeLogin: () -> Unit = {}): Player {
        val slot = player.slotId
        val uuid = player.uuid
        characterDatabase.save(player)
        unregisterPlayer(player)
        beforeLogin()
        val loaded = characterDatabase.load()
        invMapInit.init(loaded)
        registerPlayer(loaded.coords, loaded, slot, CaptureClient(), uuid)
        if (mainPlayer === player) mainPlayer = loaded
        return loaded
    }

    /**
     * Replaces the main [player] with [loginName] loaded from [copy] (a copied game.db, see
     * [TestCharacterDatabase.loadMirror]), registered as a login does (the tail of [relog]).
     */
    public fun mirrorLogin(copy: java.nio.file.Path, loginName: String): Player {
        val old = this.player
        val slot = old.slotId
        val uuid = old.uuid
        unregisterPlayer(old)
        val loaded = characterDatabase.loadMirror(copy, loginName)
        invMapInit.init(loaded)
        registerPlayer(loaded.coords, loaded, slot, CaptureClient(), uuid)
        mainPlayer = loaded
        return loaded
    }

    public fun Player.setVarp(varp: VarpType, value: Int) {
        VarPlayerIntMapSetter.set(this, varp, value)
    }

    public fun Player.setVarBit(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(this, varbit, value)
    }

    public fun Player.setCurrentLevel(stat: StatType, level: Int) {
        stats.setCurrentLevel(stat, level)
    }

    public fun Player.setBaseLevel(stat: StatType, level: Int) {
        stats.setBaseLevel(stat, level)
    }

    public fun Player.setMoveSpeed(speed: MoveSpeed) {
        this.varMoveSpeed = speed
    }

    public fun Player.enableRun() {
        setMoveSpeed(MoveSpeed.Run)
    }

    public fun Player.enableWalk() {
        setMoveSpeed(MoveSpeed.Walk)
    }

    /**
     * Instantly sets the [Player]'s coordinates to [dest] without performing any of the updates or
     * side effects that normal teleport functions handle (such as updating the collision flag map).
     *
     * This function is intended for test setup only. It exists because using [teleport] or
     * [telejump] in tests would require calling [advance] to fully process the teleport logic and
     * any side effects, which can be unnecessary or cumbersome during test initialization.
     *
     * To simulate actual gameplay behavior during tests, use [teleport] or [telejump], as they
     * accurately reflect in-game mechanics and processing.
     */
    public fun Player.placeAt(dest: CoordGrid) {
        allocZoneCollision(dest)
        coords = dest
    }

    public fun Player.teleport(dest: CoordGrid) {
        allocZoneCollision(dest)
        PathingEntityCommon.teleport(this, collision, dest)
    }

    public fun Player.telejump(dest: CoordGrid) {
        allocZoneCollision(dest)
        PathingEntityCommon.telejump(this, collision, dest)
    }

    public fun Player.clearPendingAction() {
        clearPendingAction(eventBus)
    }

    public fun Player.clearInv(inv: Inventory = this.inv) {
        inv.fillNulls()
    }

    public fun Player.fillInv(with: InvObj = InvObj(objs.beer), inv: Inventory = this.inv) {
        repeat(inv.size) { inv[it] = InvObj(with) }
    }

    public fun Player.count(obj: ObjType, inv: Inventory = this.inv): Int = inv.count(obj)

    public fun Player.clearAllInvs() {
        invMap.values.forEach(Inventory::fillNulls)
    }

    public fun Player.opLoc1(loc: BoundLocInfo, controlKey: Boolean = false) {
        val message = OpLoc(loc.id, loc.x, loc.z, controlKey, op = 1, subop = 0)
        captureClient.queue(opLocHandler, message)
    }

    public fun Player.opLoc2(loc: BoundLocInfo, controlKey: Boolean = false) {
        val message = OpLoc(loc.id, loc.x, loc.z, controlKey, op = 2, subop = 0)
        captureClient.queue(opLocHandler, message)
    }

    public fun Player.opLoc3(loc: BoundLocInfo, controlKey: Boolean = false) {
        val message = OpLoc(loc.id, loc.x, loc.z, controlKey, op = 3, subop = 0)
        captureClient.queue(opLocHandler, message)
    }

    public fun Player.opLoc4(loc: BoundLocInfo, controlKey: Boolean = false) {
        val message = OpLoc(loc.id, loc.x, loc.z, controlKey, op = 4, subop = 0)
        captureClient.queue(opLocHandler, message)
    }

    public fun Player.opLoc5(loc: BoundLocInfo, controlKey: Boolean = false) {
        val message = OpLoc(loc.id, loc.x, loc.z, controlKey, op = 5, subop = 0)
        captureClient.queue(opLocHandler, message)
    }

    /**
     * Uses the held obj in [invSlot] on [loc] (the inventory "Use" then a click on the loc), through
     * the same [LocTInteractions] path the client's OpLocT takes: walk-to then the onOpLocU script.
     * The test must load `org.rsmod.api.inv.LocUOpScript` (the inv bridge to onOpLocU scripts),
     * or the op falls through to "Nothing interesting happens."
     */
    public fun Player.useOnLoc(loc: BoundLocInfo, invSlot: Int) {
        val held = checkNotNull(inv[invSlot]) { "no obj in inv slot $invSlot to use on $loc" }
        locTInteractions.interact(this, loc, locTypes[loc], objTypes[held], components.inv_items, invSlot)
    }

    public fun Player.opObj3(obj: Obj, controlKey: Boolean = false) {
        val message = OpObj(obj.type, obj.x, obj.z, controlKey, op = 3, subop = 0)
        captureClient.queue(opObjHandler, message)
    }

    /**
     * Casts the spellbook [spell] (a spell component, e.g. a MagicSpell's `component`) on [npc]
     * through [NpcTInteractions]: an InteractionNpcT (walk-to range, then the onApNpcT/onOpNpcT
     * script), as the OpNpcT handler builds one. The handler's own steps are skipped: the packet
     * checks (an open spellbook, the component's target event), the delay checks and the
     * pending-action clear. A test player has no tabs open.
     */
    public fun Player.castOnNpc(npc: Npc, spell: ComponentType, comsub: Int = -1) {
        npcTInteractions.interact(this, npc, spell, comsub, objType = null)
    }

    public fun Player.opNpc1(npc: Npc, controlKey: Boolean = false) {
        val message = OpNpc(npc.slotId, controlKey, op = 1, subop = 0)
        captureClient.queue(opNpcHandler, message)
    }

    public fun Player.opNpc2(npc: Npc, controlKey: Boolean = false) {
        val message = OpNpc(npc.slotId, controlKey, op = 2, subop = 0)
        captureClient.queue(opNpcHandler, message)
    }

    public fun Player.opNpc3(npc: Npc, controlKey: Boolean = false) {
        val message = OpNpc(npc.slotId, controlKey, op = 3, subop = 0)
        captureClient.queue(opNpcHandler, message)
    }

    public fun Player.opNpc4(npc: Npc, controlKey: Boolean = false) {
        val message = OpNpc(npc.slotId, controlKey, op = 4, subop = 0)
        captureClient.queue(opNpcHandler, message)
    }

    public fun Player.opNpc5(npc: Npc, controlKey: Boolean = false) {
        val message = OpNpc(npc.slotId, controlKey, op = 5, subop = 0)
        captureClient.queue(opNpcHandler, message)
    }

    public fun Player.ifOpenMain(interf: InterfaceType) {
        ifOpenMain(interf, eventBus)
    }

    public fun Player.ifOpenOverlay(interf: InterfaceType, target: ComponentType) {
        ifOpenSub(interf, target, IfSubType.Overlay, eventBus)
    }

    public fun Player.ifClose() {
        ifClose(eventBus)
    }

    public fun Player.ifButton(
        type: ComponentType,
        comsub: Int? = null,
        op: IfButtonOp = IfButtonOp.Op1,
        obj: Int? = null,
    ) {
        val combinedId = CombinedId(type.interfaceId, type.component)
        val message = If3Button(combinedId, comsub ?: -1, obj = obj ?: -1, op = op.slot)
        captureClient.queue(ifButtonHandler, message)
    }

    public fun Player.ifButtonD(
        fromComponent: ComponentType,
        fromComsub: Int,
        fromObj: ObjType?,
        intoComponent: ComponentType,
        intoComsub: Int,
        intoObj: ObjType?,
    ) {
        val fromCombinedId = CombinedId(fromComponent.interfaceId, fromComponent.component)
        val intoCombinedId = CombinedId(intoComponent.interfaceId, intoComponent.component)
        val message =
            IfButtonD(
                fromCombinedId,
                fromComsub,
                fromObj?.id ?: -1,
                intoCombinedId,
                intoComsub,
                intoObj?.id ?: -1,
            )
        captureClient.queue(ifButtonDHandler, message)
    }

    public fun Player.ifButtonD(
        fromComponent: ComponentType,
        fromComsub: Int,
        intoComsub: Int,
        fromObj: ObjType? = null,
        intoObj: ObjType? = null,
    ) {
        ifButtonD(
            fromComponent = fromComponent,
            fromComsub = fromComsub,
            fromObj = fromObj,
            intoComponent = fromComponent,
            intoComsub = intoComsub,
            intoObj = intoObj,
        )
    }

    public fun Player.resumeCountDialog(count: Int) {
        val message = ResumePCountDialog(count)
        captureClient.queue(resumePCountDialog, message)
    }

    public fun Player.moveGameClick(dest: CoordGrid, keyCombination: Int = 0) {
        allocZoneCollision(dest)
        val message = MoveGameClick(dest.x, dest.z, keyCombination)
        captureClient.queue(gameClickHandler, message)
    }

    public fun Player.withProtectedAccess(action: suspend ProtectedAccess.() -> Unit) {
        protectedAccess.launch(this) { action() }
    }

    public fun Npc.telejump(dest: CoordGrid) {
        allocZoneCollision(dest)
        PathingEntityCommon.telejump(this, collision, dest)
    }

    public fun Npc.opPlayer2(target: Player) {
        opPlayer2(target, aiPlayerInteractions)
    }

    public fun Npc.apPlayer2(target: Player) {
        apPlayer2(target, aiPlayerInteractions)
    }

    public fun Npc.queueHit(source: Player, delay: Int, type: HitType, damage: Int) {
        queueHit(source, delay, type, damage, npcHitModifier)
    }

    public fun Inventory.count(obj: ObjType): Int {
        return count(objTypes[obj])
    }

    /**
     * This test world's own collision map: write a test's walls and clears here. GameTestState's
     * `collision` is the booted game's map. Since rsmod-backlog#1101 a test world copies a zone on
     * its first write, so a write there never reaches this world once the zone is copied, and
     * before that it changes the game's map for every later test.
     */
    public val worldCollision: CollisionFlagMap
        get() = collision

    public fun allocZoneCollision(coord: CoordGrid) {
        collision.allocateIfAbsent(coord.x, coord.z, coord.level)
    }

    public fun spawnNpc(coords: CoordGrid, type: UnpackedNpcType, init: Npc.() -> Unit = {}): Npc {
        val npc = Npc(type, coords).apply(init)
        val add = npcRegistry.add(npc)
        check(add.isSuccess()) { "Could not add npc: result=$add, npc=$npc" }
        return npc
    }

    public fun spawnController(
        coords: CoordGrid,
        type: ControllerType,
        duration: Int = Int.MAX_VALUE,
        init: Controller.() -> Unit = {},
    ): Controller {
        val controller = Controller(type, coords).apply { duration(duration) }.apply(init)
        val add = conRegistry.add(controller)
        check(add.isSuccess()) { "Could not add controller: result=$add, controller=$controller" }
        return controller
    }

    public fun placeMapLoc(
        coords: CoordGrid,
        type: UnpackedLocType,
        shape: LocShape = LocShape.CentrepieceStraight,
        angle: LocAngle = LocAngle.West,
    ): BoundLocInfo {
        val entity = LocEntity(type.id, shape.id, angle.id)
        val locInfo = LocInfo(LocLayerConstants.of(shape.id), coords, entity)
        val boundLoc = BoundLocInfo(locInfo, type)
        collision.addLoc(locInfo, type)

        val zoneKey = ZoneKey.from(coords)
        val zoneGrid = ZoneGrid.from(coords)
        val locZoneKey = LocZoneKey(zoneGrid, locInfo.layer)
        locZoneStorage.mapLocs[zoneKey, locZoneKey] = entity

        // Since packet handlers check for valid interactions with `locInfo`, we need to register
        // the [UnpackedLocType] in the test-injected [LocTypeList].
        // Without this, [LocInteractions.hasOp] will return `false`, blocking the interaction
        // at the packet-handler level.
        // Note that this mutation affects only _this test scope's_ [LocTypeList] and does
        // not alter any other instance.
        locTypes.types[type.id] = type

        return boundLoc
    }

    public fun placeMapLoc(
        coords: CoordGrid,
        type: LocType,
        shape: LocShape = LocShape.CentrepieceStraight,
        angle: LocAngle = LocAngle.West,
    ): BoundLocInfo = placeMapLoc(coords, locTypes[type], shape, angle)

    public fun locDel(bound: BoundLocInfo) {
        val locInfo = LocInfo(bound.layer, bound.coords, bound.entity)
        locDel(locInfo)
    }

    public fun locDel(loc: LocInfo) {
        locRegistry.del(loc)
    }

    public fun findLocs(coords: CoordGrid): Sequence<LocInfo> =
        locRegistry.findAll(ZoneKey.from(coords))

    public fun findLoc(coords: CoordGrid, type: LocType): LocInfo? =
        findLocs(coords).firstOrNull { it.id == type.id }

    public fun locExists(loc: BoundLocInfo): Boolean = locRegistry.isValid(loc.coords, loc.id)

    public fun locExists(coords: CoordGrid, type: LocType): Boolean =
        locRegistry.isValid(coords, type.id)

    public fun findLocTypes(predicate: (UnpackedLocType) -> Boolean): Sequence<UnpackedLocType> {
        return sequence {
            for (type in locTypes.values) {
                if (predicate(type)) {
                    yield(type)
                }
            }
        }
    }

    public fun findLocType(
        content: ContentGroupType,
        predicate: (UnpackedLocType) -> Boolean = { true },
    ): UnpackedLocType = findLocTypes { it.isContentType(content) && predicate(it) }.first()

    public fun findObjType(predicate: (UnpackedObjType) -> Boolean): Sequence<UnpackedObjType> {
        return sequence {
            for (type in objTypes.values) {
                if (predicate(type)) {
                    yield(type)
                }
            }
        }
    }

    public fun firstObjType(predicate: (UnpackedObjType) -> Boolean): UnpackedObjType {
        val filtered = findObjType(predicate)
        return filtered.firstOrNull()
            ?: throw NoSuchElementException("No ObjType found with given predicate.")
    }

    public fun createRegionOrNull(template: RegionTemplate): Region? {
        return regionRepo.add(template)
    }

    public fun createRegion(template: RegionTemplate): Region {
        return createRegionOrNull(template) ?: error("Could not create region.")
    }

    public fun removeInactiveRegions() {
        regionRegistry.removeInactiveSmallRegions()
        regionRegistry.removeInactiveLargeRegions()
    }

    public fun CaptureClient.clear() {
        clearOutgoing()
    }

    private fun clearCaptureClients() {
        for (player in players) {
            val client = player.captureClient
            client.clearOutgoing()
        }
    }

    private fun flushCaptureClients() {
        for (player in players) {
            val client = player.captureClient
            client.clearIncoming()
        }
    }

    public fun assertTrue(condition: Boolean) {
        contract { returns() implies condition }
        Assertions.assertTrue(condition)
    }

    public fun assertTrue(condition: Boolean, message: () -> String) {
        contract { returns() implies condition }
        Assertions.assertTrue(condition, message)
    }

    public fun assertFalse(condition: Boolean) {
        contract { returns() implies !condition }
        Assertions.assertFalse(condition)
    }

    public fun assertNull(actual: Any?) {
        contract { returns() implies (actual == null) }
        Assertions.assertNull(actual)
    }

    public fun assertNotNull(actual: Any?) {
        contract { returns() implies (actual != null) }
        Assertions.assertNotNull(actual)
    }

    public fun assertEquals(expected: Any?, actual: Any?) {
        Assertions.assertEquals(expected, actual)
    }

    public fun assertNotEquals(expected: Any?, actual: Any?) {
        Assertions.assertNotEquals(expected, actual)
    }

    public fun assertContains(inv: Inventory, obj: ObjType) {
        Assertions.assertTrue(obj in inv) { "Obj not found. (obj=$obj) | (inv=$inv)" }
    }

    public fun assertDoesNotContain(inv: Inventory, obj: ObjType) {
        Assertions.assertFalse(obj in inv) { "Obj found. (obj=$obj) | (inv=$inv)" }
    }

    public fun assertExists(loc: BoundLocInfo) {
        Assertions.assertTrue(locExists(loc)) {
            val found = locRegistry.findAll(ZoneKey.from(loc.coords)).toList()
            "Loc not found. (loc=$loc) | (found=$found)"
        }
    }

    public fun assertExists(coords: CoordGrid, type: LocType) {
        Assertions.assertTrue(locExists(coords, type)) {
            val found = locRegistry.findAll(ZoneKey.from(coords)).toList()
            "Loc not found. (coords=$coords, type=$type) | (found=$found)"
        }
    }

    public fun assertDoesNotExist(loc: BoundLocInfo) {
        Assertions.assertFalse(locExists(loc)) { "Loc found. (loc=$loc)" }
    }

    public fun assertDoesNotExist(coords: CoordGrid, type: LocType) {
        Assertions.assertFalse(locExists(coords, type)) {
            "Loc found. (coords=$coords) | (type=$type)"
        }
    }

    public fun assertMessageSent(text: String, player: Player = this.player) {
        val messages = player.captureClient.mapOf(MessageGame::message)
        val sent = messages.contains(text)
        Assertions.assertTrue(sent) { "Message not found. (search=$text) | (messages=$messages)" }
    }

    public fun assertMessageNotSent(text: String, player: Player = this.player) {
        val messages = player.captureClient.mapOf(MessageGame::message)
        val sent = messages.contains(text)
        Assertions.assertFalse(sent) { "Message found. (search=$text) | (messages=$messages)" }
    }

    public fun assertMessagesSent(vararg text: String, player: Player = this.player) {
        require(text.isNotEmpty()) { "Must provide at least one `text` argument." }
        val messages = player.captureClient.mapOf(MessageGame::message)
        val notFound = text.filter { search -> messages.none { search == it } }
        Assertions.assertTrue(notFound.isEmpty()) {
            "Messages not found. (notFound=$notFound) | (messages=$messages)"
        }
    }

    public fun assertNoMessageSent(player: Player = this.player) {
        val messages = player.captureClient.mapOf(MessageGame::message)
        Assertions.assertEquals(emptyList<String>(), messages) { "Messages found:" }
    }

    public fun assertModalOpen(interf: InterfaceType, player: Player = this.player) {
        Assertions.assertTrue(player.ui.containsModal(interf)) {
            val openedModals = player.ui.modals.values.map(::UserInterface)
            "Modal not opened. (expected=$interf) | (found=$openedModals) | (player=$player)"
        }
    }

    public fun assertModalNotOpen(interf: InterfaceType, player: Player = this.player) {
        Assertions.assertFalse(player.ui.containsModal(interf)) {
            val openedModals = player.ui.modals.values.map(::UserInterface)
            "Modal is opened. (modal=$interf) | (opened=$openedModals) | (player=$player)"
        }
    }

    /**
     * This requires a context (`Player` in this case) so that after catching the expected
     * [Throwable] the entity can be registered into the game world once again if they were
     * disconnected.
     */
    public inline fun <reified T : Throwable> Player.assertThrows(block: () -> Unit): T {
        val startClient = client
        val startSlot = slotId
        val startUuid = uuid
        val caught: Throwable? =
            try {
                client = CaptureClient()
                block()
                null
            } catch (t: Throwable) {
                t
            }

        Assertions.assertNotNull(caught) {
            "Expected ${T::class.java.simpleName} to be thrown, but nothing was thrown."
        }

        Assertions.assertInstanceOf(T::class.java, caught) {
            "Expected ${T::class.java.simpleName} to be thrown, " +
                "but ${caught?.javaClass?.simpleName} was thrown."
        }

        // We want to restore the player's capture client before any errors occurred.
        this.client = startClient

        // If player was disconnected due to the error, we should re-register them.
        if (slotId == PathingEntity.INVALID_SLOT && startSlot != PathingEntity.INVALID_SLOT) {
            registerPlayer(coords, this, startSlot, startClient, startUuid)
        }
        return caught as T
    }

    public fun assertDoesNotThrow(msg: String, block: () -> Unit) {
        Assertions.assertDoesNotThrow({ block() }, msg)
    }

    public fun assertDoesNotThrow(block: () -> Unit) {
        Assertions.assertDoesNotThrow { block() }
    }

    public class Builder(state: GameTestState, private val scripts: Set<KClass<out PluginScript>>) {
        private val cacheTypes: TypeListMap = state.cacheTypes
        private val collisionMap: CollisionFlagMap = state.collision

        internal fun build(): GameTestScope {
            val module = TestModule(cacheTypes, collisionMap)
            val injector = Guice.createInjector(module)
            bindScriptEvents(injector)
            return injector.getInstance(GameTestScope::class.java)
        }

        internal fun buildInjector(optionalChildModule: AbstractModule?): Injector {
            val module = TestModule(cacheTypes, collisionMap)
            val parentInjector = Guice.createInjector(module)
            val injector =
                if (optionalChildModule != null) {
                    parentInjector.createChildInjector(optionalChildModule)
                } else {
                    parentInjector
                }
            bindScriptEvents(injector)
            return injector
        }

        private fun bindScriptEvents(injector: Injector) {
            // DigSpots, OpInterceptors, PlayerHitModifiers and every StartupHooks list are process-wide:
            // drop the earlier worlds' handlers before this world's scripts register theirs.
            DigSpots.clear()
            OpInterceptors.clear()
            PlayerHitModifiers.clear()
            StartupHooks.clearAll()
            // NpcOwners' claims too: an earlier world's live npc would count as this world's player's
            // (every test player has the same uuid), so a guild hand-in would be refused (rsmod-backlog#1455).
            NpcOwners.clear()
            val context = injector.getInstance(ScriptContext::class.java)
            for (clazz in scripts) {
                val script = injector.getInstance(clazz.java)
                script.startupWithTier(context)
            }
        }
    }

    private class TestModule(
        private val cacheTypes: TypeListMap,
        private val gameCollisionMap: CollisionFlagMap,
    ) : AbstractModule() {
        override fun configure() {
            bindInstances()
            installModules()
        }

        private fun bindInstances() {
            collisionFactory.borrowSharedMap().let { collision ->
                // Copy the original game's collision flag map into the test.
                // Important Note: This does _not_ add locs into the loc registry.
                // Copy on write (rsmod-backlog#1101): a test's first write to a zone copies it, so
                // the game's map, and every later test, never sees this test's collision.
                collision.shareZonesOf(gameCollisionMap)
                bind(CollisionFlagMap::class.java).toInstance(collision)
            }

            bind(AreaIndex::class.java).`in`(Scopes.SINGLETON)

            bind(GameExceptionHandler::class.java)
                .to(TestExceptionHandler::class.java)
                .`in`(Scopes.SINGLETON)

            bind(GameRandom::class.java)
                .annotatedWith(CoreRandom::class.java)
                .toInstance(FixedRandom(start = 0))

            VariableGameRandom().let { random ->
                bind(GameRandom::class.java).toInstance(random.impl)
                bind(VariableGameRandom::class.java).toInstance(random)
            }

            bind(Realm::class.java).toInstance(createTestRealm())
            bind(Database::class.java).to(ThrowDatabase::class.java).`in`(Scopes.SINGLETON)

            bind(EventBus::class.java).`in`(Scopes.SINGLETON)
            bind(GameUpdate::class.java).`in`(Scopes.SINGLETON)
            bind(MapClock::class.java).`in`(Scopes.SINGLETON)
            bind(LocZoneStorage::class.java).`in`(Scopes.SINGLETON)

            bind(BoundValidator::class.java).`in`(Scopes.SINGLETON)
            bind(RayCastValidator::class.java).`in`(Scopes.SINGLETON)
            bind(RayCastFactory::class.java).`in`(Scopes.SINGLETON)
            bind(RouteFactory::class.java).`in`(Scopes.SINGLETON)
            bind(StepFactory::class.java).`in`(Scopes.SINGLETON)

            bind(AccountRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(ControllerList::class.java).`in`(Scopes.SINGLETON)
            bind(ControllerRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(ControllerRepository::class.java).`in`(Scopes.SINGLETON)
            bind(PlayerList::class.java).`in`(Scopes.SINGLETON)
            // matches CoreModule's bindInstance
            bind(WorldQueueList::class.java).`in`(Scopes.SINGLETON)
            bind(PlayerRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(PlayerRepository::class.java).`in`(Scopes.SINGLETON)
            bind(ZonePlayerActivityBitSet::class.java).`in`(Scopes.SINGLETON)
            bind(NpcList::class.java).`in`(Scopes.SINGLETON)
            bind(NpcRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(NpcRepository::class.java).`in`(Scopes.SINGLETON)
            bind(LocRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(LocRegistryNormal::class.java).`in`(Scopes.SINGLETON)
            bind(LocRegistryRegion::class.java).`in`(Scopes.SINGLETON)
            bind(LocRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RegionListSmall::class.java).`in`(Scopes.SINGLETON)
            bind(RegionListLarge::class.java).`in`(Scopes.SINGLETON)
            bind(RegionRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(RegionRepository::class.java).`in`(Scopes.SINGLETON)
            bind(ObjRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(ObjRepository::class.java).`in`(Scopes.SINGLETON)
            bind(WorldRepository::class.java).`in`(Scopes.SINGLETON)

            // These type lists can be modified by tests to ensure interactions pass
            // validation checks. Tests need the flexibility to create and modify these
            // types. Without this, interactions with custom "test types" would likely
            // fail at the packet-handler level, as the associated `UnpackedXType.op`
            // is checked for validity.
            //
            // The word "likely" is used because the id of a test type may conflict with
            // an existing type that has the required op, causing the interaction to pass
            // the validity check by coincidence.
            bind(LocTypeList::class.java).toInstance(cacheTypes.locs.copy())
            bind(ObjTypeList::class.java).toInstance(cacheTypes.objs.copy())

            // Though similar, the npc type list **does not** require this flexibility.
            // Each `Npc` stores a reference to its `UnpackedNpcType` upon creation,
            // ensuring that any test type used to spawn a npc will automatically pass
            // the op validity check. It is safe to share the same `NpcTypeList`.
            bind(NpcTypeList::class.java).toInstance(cacheTypes.npcs)

            // Currently, there is no need to mutate the following type lists.
            // Therefore, we can reuse their shared instance across test scopes.
            bind(AreaTypeList::class.java).toInstance(cacheTypes.areas)
            bind(ComponentTypeList::class.java).toInstance(cacheTypes.components)
            bind(DbRowTypeList::class.java).toInstance(cacheTypes.dbRows)
            bind(DbTableTypeList::class.java).toInstance(cacheTypes.dbTables)
            bind(EnumTypeList::class.java).toInstance(cacheTypes.enums)
            bind(HuntModeTypeList::class.java).toInstance(cacheTypes.hunt)
            bind(FontMetricsTypeList::class.java).toInstance(cacheTypes.fonts)
            bind(InterfaceTypeList::class.java).toInstance(cacheTypes.interfaces)
            bind(InvTypeList::class.java).toInstance(cacheTypes.invs)
            bind(ModLevelTypeList::class.java).toInstance(cacheTypes.modLevels)
            bind(ProjAnimTypeList::class.java).toInstance(cacheTypes.projanims)
            bind(ParamTypeList::class.java).toInstance(cacheTypes.params)
            bind(SeqTypeList::class.java).toInstance(cacheTypes.seqs)
            bind(StatTypeList::class.java).toInstance(cacheTypes.stats)
            bind(StructTypeList::class.java).toInstance(cacheTypes.structs)
            bind(SynthTypeList::class.java).toInstance(cacheTypes.synths)
            bind(VarBitTypeList::class.java).toInstance(cacheTypes.varbits)
            bind(VarpTypeList::class.java).toInstance(cacheTypes.varps)
            bind(VarnTypeList::class.java).toInstance(cacheTypes.varns)

            bind(TypeListMap::class.java).toInstance(cacheTypes)

            bind(CheatCommandMap::class.java).`in`(Scopes.SINGLETON)
            bind(EngineQueueCache::class.java).`in`(Scopes.SINGLETON)

            Multibinder.newSetBinder(binder(), InvisibleLevelMod::class.java)
            bind(InvisibleLevels::class.java).`in`(Scopes.SINGLETON)

            Multibinder.newSetBinder(binder(), XpMod::class.java)
            bind(XpModifiers::class.java).`in`(Scopes.SINGLETON)

            bind(MarketPrices::class.java)
                .to(DefaultMarketPrices::class.java)
                .`in`(Scopes.SINGLETON)

            bind(DbRowResolver::class.java)
                .toProvider(DbRowResolverProvider::class.java)
                .`in`(Scopes.SINGLETON)

            bind(DbTableResolver::class.java)
                .toProvider(DbTableResolverProvider::class.java)
                .`in`(Scopes.SINGLETON)

            bind(EnumTypeMapResolver::class.java)
                .toProvider(EnumTypeMapResolverProvider::class.java)
                .`in`(Scopes.SINGLETON)

            bind(ShuffledPlayerList::class.java)
                .toProvider(ShuffledPlayerListProvider::class.java)
                .`in`(Scopes.SINGLETON)

            bind(NpcHitModifier::class.java).to(StandardNpcHitModifier::class.java)
            bind(NpcHitProcessor::class.java).to(StandardNpcHitProcessor::class.java)
            bind(InstantPlayerHitProcessor::class.java).to(DamageOnlyPlayerHitProcessor::class.java)

            // The real character save/load pipelines (TestCharacterDatabase / relog).
            install(CharacterModule)
            bind(TestCharacterDatabase::class.java).`in`(Scopes.SINGLETON)
        }

        private fun installModules() {
            install(ParserModule)
            install(ServerConfigModule)
        }

        private fun createTestRealm(): Realm {
            val realm = Realm(name = "test-suite")
            realm.updateConfig(TestRealmConfig.create())
            return realm
        }

        private class DbRowResolverProvider @Inject constructor(private val types: TypeListMap) :
            Provider<DbRowResolver> {
            override fun get(): DbRowResolver = DbRowResolver(types)
        }

        private class DbTableResolverProvider @Inject constructor(private val types: TypeListMap) :
            Provider<DbTableResolver> {
            override fun get(): DbTableResolver = DbTableResolver(types)
        }

        private class EnumTypeMapResolverProvider
        @Inject
        constructor(private val enums: EnumTypeList) : Provider<EnumTypeMapResolver> {
            override fun get(): EnumTypeMapResolver = EnumTypeMapResolver(enums)
        }

        private class ShuffledPlayerListProvider
        @Inject
        constructor(private val playerList: PlayerList) : Provider<ShuffledPlayerList> {
            override fun get(): ShuffledPlayerList = ShuffledPlayerList(playerList)
        }

        private class ThrowDatabase : Database {
            override suspend fun <T> withTransaction(block: (DatabaseConnection) -> T): T =
                error(
                    "ThrowDatabase was used: no real Database is available. " +
                        "If your test needs database access, bind a test-specific Database."
                )
        }
    }

    @Suppress("konsist.avoid usage of stdlib Random in properties")
    public class VariableGameRandom {
        internal val impl: InternalRandomImpl = InternalRandomImpl()
        private val sequence = SequenceRandom(size = 128)
        private val default = DefaultGameRandom(seed = 123456)

        /**
         * World tickers' own seeded stream under [isolatePins]: a ticker that draws a run-dependent
         * number of values (anything clocked) must not move the stream the step's rolls read.
         */
        private val tickerDefault = DefaultGameRandom(seed = 654321)

        /**
         * The ambient stream ([GameRandom.ambient]): world flavour such as impling spawns, dialogue
         * variants and puzzle shuffles. It is separate from the step and ticker streams, so it never
         * takes a pin or moves them. [resetAmbient] reseeds it at the start of every test, so a scope
         * shared by several tests carries no order between them.
         */
        private var ambientDefault = DefaultGameRandom(seed = ambientSeed())

        /** Forced ambient outcomes ([pinAmbient]), taken in order before the seeded stream. */
        private val ambientPins = ArrayDeque<Int>()

        /** Draws per stream since the last [resetAmbient] (strict report diagnostics). */
        public var stepDraws: Int = 0
            private set

        public var tickerDraws: Int = 0
            private set

        public var ambientDraws: Int = 0
            private set

        /**
         * Rolling hashes of the values drawn per stream since the last [resetAmbient]: equal counts with
         * different values (another incantation order, another dialogue variant) still differ here.
         */
        public var stepHash: Int = 0
            private set

        public var tickerHash: Int = 0
            private set

        public var ambientHash: Int = 0
            private set

        /** Forced ambient outcomes not yet consumed. */
        public val ambientPendingCount: Int
            get() = ambientPins.size

        /**
         * Forces the next ambient rolls to [values], in order (each must be in its roll's range).
         * Example: force an impling world spawn, or pick a dialogue variant. Not routed by caller: the
         * next ambient roll of any kind takes the value (an npc's ambient tile shuffle included), so
         * pin right before the roll you mean, in a world with nothing else rolling ambient.
         */
        public fun pinAmbient(vararg values: Int) {
            ambientPins.addAll(values.toList())
        }

        /** Reseeds the ambient stream, drops forced ambient values and zeroes the draw counts. */
        public fun resetAmbient() {
            ambientDefault = DefaultGameRandom(seed = ambientSeed())
            ambientPins.clear()
            stepDraws = 0
            tickerDraws = 0
            ambientDraws = 0
            stepHash = 0
            tickerHash = 0
            ambientHash = 0
        }

        /** @see [SequenceRandom.next] */
        public var next: Int by sequence::next

        /** @see [SequenceRandom.then] */
        public var then: Int by sequence::then

        /** Queued values not yet consumed. */
        public val pending: Boolean
            get() = sequence.hasNext

        /** How many queued values are not yet consumed. */
        public val pendingCount: Int
            get() = sequence.pendingCount

        /**
         * Strict playthroughs only (default off, so every other test keeps the plain queue): a
         * queued value goes to a roller that belongs to the step that pinned it (see [isTicker]);
         * every other roller (world and lifecycle tickers such as the Mage Training Arena's
         * bonus-shape timer, npc hunt / wander / ai timers) falls through to the ticker stream and
         * leaves the queue alone, and a pinned value outside the roll's range throws, naming the caller.
         * Triage L14: before this a ticker consumed a pin and `others[13]` crashed LunarNumbers.
         */
        public var isolatePins: Boolean = false

        /**
         * While true (under [isolatePins]) no step roll takes a queued value or fill and no
         * ticker takes a named ticker pin: every roller reads the seeded streams. The strict warm-up relog holds the queue so a login script's roll
         * cannot eat a pin set by an earlier setup step.
         */
        public var pinsHeld: Boolean = false

        /** Rolls a world ticker made while values were queued (they got the seeded random). */
        public var divertedRolls: Int = 0

        /** Ticker pins by caller (simple class name): only a roll made under that class takes them. */
        private val tickerPins = LinkedHashMap<String, ArrayDeque<Int>>()

        /** Ticker pins not yet consumed, across every caller. */
        public val tickerPendingCount: Int
            get() = tickerPins.values.sumOf { it.size }

        /** The value a ticker pin gave the roll [source] just classified (single-threaded). */
        private var tickerPinValue: Int = 0

        /**
         * Pins [values] for the world roller made under the class named [caller] (a simple class
         * name, e.g. `NpcWanderModeProcessor`; a class that rolls in a player phase, like a player soft timer, is a step roll and cannot be pinned this way): only a roll with that class on its stack takes them, in
         * order; no other ticker and no step roll does. Without [isolatePins] there is no such
         * routing, so they queue like any pin (the plain queue every other test uses).
         */
        public fun pinTicker(caller: String, vararg values: Int) {
            if (!isolatePins) {
                for (value in values) sequence.next = value
                return
            }
            tickerPins.getOrPut(caller) { ArrayDeque() }.addAll(values.toList())
        }

        private var fillValue = 0
        private var fillRemaining = 0
        private var fillArmed = false
        private var fillReads = 0

        /** A fill was set and no roll ever read it: like an unused pin, the test pins nothing real. */
        public val fillUnused: Boolean
            get() = fillArmed && fillReads == 0

        /**
         * A fill is still on: rolls not covered by a pin still read its value (rsmod-backlog#1091).
         * At the end of a run that means it outlived its step and could have masked a later roll.
         */
        public val fillActive: Boolean
            get() = fillArmed && fillRemaining > 0

        /**
         * "Every step roll reads [value]" for the next [count] rolls the queue does not cover: a
         * fill, not a pin, so what is left over at the end is not an unused pin (a quest rolls an
         * unknowable number of times, only the early ones matter). Pins are taken first. A fill no
         * roll ever read is an unused pin ([fillUnused]); one read at least once is not.
         */
        public fun fill(value: Int, count: Int) {
            fillValue = value
            fillRemaining = count
            fillArmed = true
            fillReads = 0
        }

        /** Drops every queued value not yet consumed (later rolls are the seeded default again). */
        public fun clearQueued() {
            sequence.reset()
            tickerPins.clear()
            ambientPins.clear()
            fillRemaining = 0
            fillArmed = false
        }

        public var nextBoolean: Boolean
            get() = if (sequence.hasNext) sequence.next == 0 else default.randomBoolean()
            set(value) {
                next = if (value) 0 else 1
            }

        private enum class Source {
            PIN,
            DEFAULT,
            TICKER,
            TICKER_PIN,
            FILL,
        }

        /** Where this roll's value comes from (see [isolatePins]). */
        private fun source(min: Int, maxInclusive: Int): Source {
            if (!isolatePins) {
                return when {
                    sequence.hasNext -> Source.PIN
                    fillRemaining > 0 -> Source.FILL
                    else -> Source.DEFAULT
                }
            }
            val frames = callerFrames()
            if (isTicker(frames)) {
                // Held: a named ticker pin set before the strict warm-up relog is for a later tick.
                for ((cls, _) in if (pinsHeld) emptyList() else frames) {
                    val queue = tickerPins[cls]
                    if (queue == null || queue.isEmpty()) continue
                    val pinned = queue.first()
                    check(pinned in min..maxInclusive) {
                        "pinned ticker value $pinned for $cls is outside the roll's range " +
                            "$min..$maxInclusive (called from ${callerFrame()})"
                    }
                    queue.removeFirst()
                    tickerPinValue = pinned
                    return Source.TICKER_PIN
                }
                if (sequence.hasNext) divertedRolls++
                return Source.TICKER
            }
            // Held (the strict warm-up relog): no pin and no fill is spent on a login's rolls.
            if (pinsHeld) return Source.DEFAULT
            if (!sequence.hasNext) {
                if (fillRemaining <= 0) return Source.DEFAULT
                check(fillValue in min..maxInclusive) {
                    "fill value $fillValue is outside the roll's range $min..$maxInclusive " +
                        "(called from ${callerFrame()}); a fill is for the step's own roll"
                }
                return Source.FILL
            }
            val value = sequence.next
            check(value in min..maxInclusive) {
                "pinned random value $value is outside the roll's range $min..$maxInclusive " +
                    "(called from ${callerFrame()}); a pin is for the step's own roll"
            }
            return Source.PIN
        }

        /**
         * Allow-list (L14 follow-up): a pinned value is for the step's own roll. A roll is the
         * step's when no GameCycle is running (the runner or a test calling directly), or when the
         * cycle is in the player input / player main phase, or in the npc interaction (attack) path.
         * Every other roller (world and lifecycle tickers, npc hunt / wander / ai timers, controllers,
         * login, the npc idle step `stepAwayFromTarget`) reads the ticker stream, so a roller that
         * is not listed here fails closed: the pin is not eaten, and the step that needed it fails.
         */
        private fun isTicker(frames: List<Pair<String, String>>): Boolean {
            var cycle = false
            var step = false
            var idleStep = false
            for ((cls, method) in frames) {
                when (cls) {
                    "GameCycle" -> cycle = true
                    "PlayerInputProcess",
                    "PlayerMainProcess" -> step = true
                    "NpcInteractionProcessor" ->
                        if (method.startsWith("stepAwayFromTarget")) idleStep = true else step = true
                    else -> Unit
                }
            }
            return cycle && (!step || idleStep)
        }

        /** The stack as (simple class name, method), innermost first. */
        private fun callerFrames(): List<Pair<String, String>> =
            StackWalker.getInstance().walk { frames ->
                frames
                    .map { it.className.substringAfterLast('.').substringBefore('$') to it.methodName }
                    .toList()
            }

        private fun callerFrame(): String =
            StackWalker.getInstance().walk { frames ->
                frames
                    .filter { !it.className.startsWith("org.rsmod.api.testing") && !it.className.startsWith("java.") }
                    .findFirst()
                    .map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                    .orElse("?")
            }

        /** The stream the last step/ticker roll came from ([record] hashes its value there). */
        private var lastTicker = false

        private fun record(value: Int): Int {
            if (lastTicker) tickerHash = tickerHash * 31 + value else stepHash = stepHash * 31 + value
            return value
        }

        private fun ambientRecord(value: Int): Int {
            ambientHash = ambientHash * 31 + value
            return value
        }

        private fun counted(source: Source): Source {
            lastTicker = source == Source.TICKER || source == Source.TICKER_PIN
            when (source) {
                Source.PIN,
                Source.DEFAULT,
                Source.FILL -> stepDraws++
                Source.TICKER,
                Source.TICKER_PIN -> tickerDraws++
            }
            return source
        }

        private fun ambientPin(min: Int, maxInclusive: Int): Int? {
            ambientDraws++
            val pinned = ambientPins.removeFirstOrNull() ?: return null
            check(pinned in min..maxInclusive) {
                "pinned ambient value $pinned is outside the roll's range $min..$maxInclusive " +
                    "(called from ${callerFrame()})"
            }
            return pinned
        }

        /** [GameRandom.ambient] in tests: forced values first, then the per-test seeded stream. */
        internal inner class AmbientRandomImpl : GameRandom {
            override fun of(maxExclusive: Int): Int =
                ambientRecord(ambientPin(0, maxExclusive - 1) ?: ambientDefault.of(maxExclusive))

            override fun of(minInclusive: Int, maxInclusive: Int): Int =
                ambientRecord(ambientPin(minInclusive, maxInclusive) ?: ambientDefault.of(minInclusive, maxInclusive))

            override fun randomDouble(): Double =
                (ambientPin(Int.MIN_VALUE, Int.MAX_VALUE)?.let { it / 100.0 } ?: ambientDefault.randomDouble())
                    .also { ambientRecord(it.toBits().hashCode()) }

            override fun ambient(): GameRandom = this
        }

        private val ambientImpl = AmbientRandomImpl()

        internal inner class InternalRandomImpl : GameRandom {
            override fun ambient(): GameRandom = ambientImpl

            override fun of(maxExclusive: Int): Int = record(rawOf(maxExclusive))

            private fun rawOf(maxExclusive: Int): Int =
                when (counted(source(0, maxExclusive - 1))) {
                    Source.PIN -> sequence.of(maxExclusive)
                    Source.DEFAULT -> default.of(maxExclusive)
                    Source.TICKER -> tickerDefault.of(maxExclusive)
                    Source.TICKER_PIN -> tickerPinValue
                    Source.FILL -> takeFill()
                }

            override fun of(minInclusive: Int, maxInclusive: Int): Int =
                record(rawOf(minInclusive, maxInclusive))

            private fun rawOf(minInclusive: Int, maxInclusive: Int): Int =
                when (counted(source(minInclusive, maxInclusive))) {
                    Source.PIN -> sequence.of(minInclusive, maxInclusive)
                    Source.DEFAULT -> default.of(minInclusive, maxInclusive)
                    Source.TICKER -> tickerDefault.of(minInclusive, maxInclusive)
                    Source.TICKER_PIN -> tickerPinValue
                    Source.FILL -> takeFill()
                }

            override fun randomDouble(): Double = rawDouble().also { record(it.toBits().hashCode()) }

            private fun rawDouble(): Double =
                when (counted(source(Int.MIN_VALUE, Int.MAX_VALUE))) {
                    Source.PIN -> sequence.randomDouble()
                    Source.DEFAULT -> default.randomDouble()
                    Source.TICKER -> tickerDefault.randomDouble()
                    Source.TICKER_PIN -> tickerPinValue / 100.0
                    Source.FILL -> takeFill() / 100.0
                }

            private fun takeFill(): Int {
                fillRemaining--
                fillReads++
                return fillValue
            }
        }
    }

    public class StatsDelegate(private val backing: PlayerStatMap) {
        @OptIn(InternalApi::class)
        public operator fun get(stat: StatType): Int =
            backing.getCurrentLevel(stat).toInt() and 0xFF

        public operator fun set(stat: StatType, value: Int) {
            backing.setBaseLevel(stat, value.toByte())
            backing.setCurrentLevel(stat, value.toByte())
            if (value <= 0) {
                backing.setFineXP(stat, 0)
            } else {
                val xp = PlayerSkillXPTable.getFineXPFromLevel(value)
                backing.setFineXP(stat, xp)
            }
        }

        public fun setBaseLevel(stat: StatType, value: Int) {
            backing.setBaseLevel(stat, value.toByte())
            if (value <= 0) {
                backing.setFineXP(stat, 0)
            } else {
                val xp = PlayerSkillXPTable.getFineXPFromLevel(value)
                backing.setFineXP(stat, xp)
            }
        }

        public fun setCurrentLevel(stat: StatType, value: Int) {
            backing.setCurrentLevel(stat, value.toByte())
        }
    }

    private class TestExceptionHandler : GameExceptionHandler {
        override fun handle(t: Throwable, msg: () -> Any?) {
            throw t
        }
    }
}

/** Seed of the test scope's ambient stream ([GameTestScope.VariableGameRandom.resetAmbient]). */
private const val AMBIENT_SEED: Long = 246_802L

/**
 * [AMBIENT_SEED], or RSMOD_AMBIENT_SEED when set: the strict determinism check's negative control
 * runs one sha with two ambient seeds and must see the draw counts change.
 */
private fun ambientSeed(): Long = System.getenv("RSMOD_AMBIENT_SEED")?.trim()?.toLongOrNull() ?: AMBIENT_SEED
