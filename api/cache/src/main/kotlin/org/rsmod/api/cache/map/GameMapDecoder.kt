package org.rsmod.api.cache.map

import io.netty.buffer.ByteBuf
import jakarta.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.openrs2.buffer.use
import org.openrs2.cache.Cache
import org.openrs2.crypto.SymmetricKey
import org.rsmod.annotations.GameCache
import org.rsmod.annotations.InternalApi
import org.rsmod.api.cache.map.area.MapAreaDecoder
import org.rsmod.api.cache.map.area.MapAreaDefinition
import org.rsmod.api.cache.map.loc.MapLocDefinition
import org.rsmod.api.cache.map.loc.MapLocListDecoder
import org.rsmod.api.cache.map.loc.MapLocListDefinition
import org.rsmod.api.cache.map.npc.MapNpcDefinition
import org.rsmod.api.cache.map.npc.MapNpcListDecoder
import org.rsmod.api.cache.map.npc.MapNpcListDefinition
import org.rsmod.api.cache.map.obj.MapObjDefinition
import org.rsmod.api.cache.map.obj.MapObjListDecoder
import org.rsmod.api.cache.map.obj.MapObjListDefinition
import org.rsmod.api.cache.map.tile.MapTileDecoder
import org.rsmod.api.cache.map.tile.MapTileSimpleDefinition
import org.rsmod.api.cache.util.InlineByteBuf
import org.rsmod.api.cache.util.toInlineBuf
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.map.FloorMap
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.map.collision.toggleLoc
import org.rsmod.game.map.xtea.XteaMap
import org.rsmod.game.obj.Obj
import org.rsmod.game.obj.ObjEntity
import org.rsmod.game.obj.ObjScope
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareGrid
import org.rsmod.map.square.MapSquareKey
import org.rsmod.map.util.LocalMapSquareZone
import org.rsmod.map.zone.ZoneGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.loc.LocLayerConstants

public class GameMapDecoder
@Inject
constructor(
    @GameCache private val gameCache: Cache,
    private val collision: CollisionFlagMap,
    private val floors: FloorMap,
    private val locZones: LocZoneStorage,
    private val locTypes: LocTypeList,
    private val areaIndex: AreaIndex,
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xteaMap: XteaMap,
) {
    public fun decodeAll(): Unit =
        runBlocking(Dispatchers.IO) {
            val mapBuffers = gameCache.readMapBuffers(xteaMap)
            val decodedMaps = decodeAll(mapBuffers)

            putMapCollision(decodedMaps)
            putAreas(decodedMaps)

            val mapBuilder = GameMapBuilder()
            putSpawns(mapBuilder, decodedMaps)
            cacheLocs(mapBuilder)
        }

    private fun Cache.readMapBuffers(xteaMap: XteaMap): List<MapBuffer> {
        val archive = MapArchive(this)
        val squares = if (archive.numeric) archive.numericSquares() else xteaMap.keys.toList()
        check(squares.isNotEmpty()) { "No map squares found in the game cache." }
        return squares.map { mapSquareKey ->
            val key = xteaMap[mapSquareKey]?.let(SymmetricKey::fromIntArray) ?: SymmetricKey.ZERO
            val map = archive.readRequired(mapSquareKey, MapFile.Terrain)
            val locs = archive.readRequired(mapSquareKey, MapFile.Locations, key)
            val npcs = archive.read(mapSquareKey, MapFile.Npcs)?.use(ByteBuf::toInlineBuf)
            val objs = archive.read(mapSquareKey, MapFile.Objs)?.use(ByteBuf::toInlineBuf)
            val areas = archive.read(mapSquareKey, MapFile.Areas)?.use(ByteBuf::toInlineBuf)
            MapBuffer(mapSquareKey, map, locs, npcs, objs, areas)
        }
    }

    private fun MapArchive.readRequired(
        square: MapSquareKey,
        type: MapFile,
        key: SymmetricKey = SymmetricKey.ZERO,
    ): InlineByteBuf {
        val buf = requireNotNull(read(square, type, key)) { "Missing $type group for $square." }
        return buf.use(ByteBuf::toInlineBuf)
    }

    private suspend fun decodeAll(buffers: List<MapBuffer>): List<DecodedMap> = coroutineScope {
        buffers.map { buffer -> async { buffer.decode() } }.awaitAll()
    }

    private suspend fun putMapCollision(maps: List<DecodedMap>): Unit = coroutineScope {
        maps.map { decoded -> async { putMaps(collision, decoded.key, decoded.map) } }.awaitAll()
    }

    private fun putAreas(maps: List<DecodedMap>) {
        for (map in maps) {
            val areas = map.areas ?: continue
            putAreas(areaIndex, map.key, areas)
        }
    }

    private fun putSpawns(builder: GameMapBuilder, decodedMaps: List<DecodedMap>) {
        for (decoded in decodedMaps) {
            putGround(floors, decoded.key, decoded.map)
            putDecks(floors, locTypes, decoded.key, decoded.map, decoded.locs)
            putLocs(builder, collision, locTypes, decoded.key, decoded.map, decoded.locs)
            decoded.npcs?.let { putNpcs(npcRepo, npcTypes, decoded.key, it) }
            decoded.objs?.let { putObjs(objRepo, objTypes, decoded.key, it) }
        }
    }

    private fun cacheLocs(builder: GameMapBuilder) {
        for ((zoneKey, zoneBuilder) in builder.zoneBuilders) {
            locZones.mapLocs[zoneKey] = zoneBuilder.build()
        }
    }

    public companion object {
        /**
         * The level a tile (or loc) at [level] really sits on. As in the client's scene loader, only
         * the LEVEL-1 tile's LINK_BELOW ("bridge") flag matters: it moves the whole x/z column down
         * one level (a bridge deck onto the ground, the ground under it to -1, i.e. gone). A tile's
         * own flag on any other level does nothing (Barrows tunnels: every level-0 tile has it).
         */
        public fun resolveLevel(mapDef: MapTileSimpleDefinition, x: Int, z: Int, level: Int): Int {
            val bridge = (mapDef[x, z, 1].toInt() and MapTileSimpleDefinition.LINK_BELOW) != 0
            return if (bridge) level - 1 else level
        }

        public fun putMaps(
            collision: CollisionFlagMap,
            square: MapSquareKey,
            mapDef: MapTileSimpleDefinition,
        ) {
            val baseX = square.x * MapSquareGrid.LENGTH
            val baseZ = square.z * MapSquareGrid.LENGTH
            for (level in 0 until CoordGrid.LEVEL_COUNT) {
                for (x in 0 until MapSquareGrid.LENGTH) {
                    for (z in 0 until MapSquareGrid.LENGTH) {
                        val flags = mapDef[x, z, level].toInt()
                        if (flags == 0) {
                            continue
                        }

                        var mask = 0
                        if ((flags and MapTileSimpleDefinition.BLOCK_MAP_SQUARE) != 0) {
                            mask = mask or CollisionFlag.BLOCK_WALK
                        }
                        if ((flags and MapTileSimpleDefinition.REMOVE_ROOFS) != 0) {
                            mask = mask or CollisionFlag.ROOF
                        }

                        val resolvedLevel = resolveLevel(mapDef, x, z, level)
                        if (resolvedLevel < 0) {
                            continue
                        }
                        val absX = baseX + x
                        val absZ = baseZ + z
                        collision[absX, absZ, resolvedLevel] = mask
                    }
                }
            }
        }

        /** The square's coloured tiles, on the level they really sit on. */
        public fun putGround(floors: FloorMap, square: MapSquareKey, mapDef: MapTileSimpleDefinition) {
            floors.load(square)
            for (level in 0 until CoordGrid.LEVEL_COUNT) {
                for (x in 0 until MapSquareGrid.LENGTH) {
                    for (z in 0 until MapSquareGrid.LENGTH) {
                        if ((mapDef[x, z, level].toInt() and MapTileSimpleDefinition.COLOURED) == 0) {
                            continue
                        }
                        val resolvedLevel = resolveLevel(mapDef, x, z, level)
                        if (resolvedLevel >= 0) {
                            floors.add(square.toCoords(resolvedLevel).translate(x, z))
                        }
                    }
                }
            }
        }

        /** Every tile under an object that lies on the ground: decks and planks have no ground of their own. */
        public fun putDecks(
            floors: FloorMap,
            locTypes: LocTypeList,
            square: MapSquareKey,
            mapDef: MapTileSimpleDefinition,
            locDef: MapLocListDefinition,
        ) {
            for (packedLoc in locDef.spawns.longIterator()) {
                val loc = MapLocDefinition(packedLoc)
                if (loc.shape !in GROUND_SHAPES) {
                    continue
                }
                val level = resolveLevel(mapDef, loc.localX, loc.localZ, loc.level)
                val type = locTypes[loc.id]
                if (level < 0 || type == null) {
                    continue
                }
                val turned = loc.angle and 1 == 1
                val width = if (turned) type.length else type.width
                val length = if (turned) type.width else type.length
                val base = square.toCoords(level).translate(loc.localX, loc.localZ)
                for (dx in 0 until width) {
                    for (dz in 0 until length) {
                        floors.add(base.translate(dx, dz))
                    }
                }
            }
        }

        /** Centrepieces (straight and diagonal) and ground decoration. */
        private val GROUND_SHAPES = setOf(10, 11, 22)

        public fun putLocs(
            mapBuilder: GameMapBuilder,
            collision: CollisionFlagMap,
            locTypes: LocTypeList,
            square: MapSquareKey,
            mapDef: MapTileSimpleDefinition,
            locDef: MapLocListDefinition,
        ) {
            with(mapBuilder) {
                for (packedLoc in locDef.spawns.longIterator()) {
                    val loc = MapLocDefinition(packedLoc)
                    // Under a bridge (level-1 LINK_BELOW) the column moves down a level; a level-0
                    // loc there is dropped (e.g. Cold War's duplicate boat).
                    val visualLevel = resolveLevel(mapDef, loc.localX, loc.localZ, loc.level)
                    if (visualLevel < 0) {
                        continue
                    }
                    val coords = square.toCoords(visualLevel).translate(loc.localX, loc.localZ)
                    val zoneGridX = coords.x and ZoneGrid.X_BIT_MASK
                    val zoneGridZ = coords.z and ZoneGrid.Z_BIT_MASK
                    val zone = computeIfAbsent(ZoneKey.from(coords)) { ZoneBuilder() }
                    val layer = LocLayerConstants.of(loc.shape)
                    val entity = LocEntity(loc.id, loc.shape, loc.angle)
                    val type = locTypes[loc.id] ?: error("Invalid loc type: $loc ($square)")
                    zone.add(zoneGridX, zoneGridZ, layer, entity)
                    collision.toggleLoc(
                        coords = coords,
                        width = type.width,
                        length = type.length,
                        shape = loc.shape,
                        angle = loc.angle,
                        blockWalk = type.blockWalk,
                        blockRange = type.blockRange,
                        breakRouteFinding = type.breakRouteFinding,
                        add = true,
                    )
                }
            }
        }

        @OptIn(InternalApi::class)
        public fun putAreas(index: AreaIndex, square: MapSquareKey, areaDef: MapAreaDefinition) {
            val squareBase = square.toCoords(level = 0)

            if (areaDef.mapSquareAreas.isNotEmpty()) {
                index.registerAll(square, areaDef.mapSquareAreas.iterator())
            }

            if (areaDef.zoneAreas.isNotEmpty()) {
                for ((packedZone, areas) in areaDef.zoneAreas.byte2ObjectEntrySet()) {
                    val localZone = LocalMapSquareZone(packedZone.toInt())
                    val zoneBase = localZone.toCoords(baseX = squareBase.x, baseZ = squareBase.z)
                    val zoneKey = ZoneKey.from(zoneBase)
                    index.registerAll(zoneKey, areas.iterator())
                }
            }

            if (areaDef.coordAreas.isNotEmpty()) {
                for ((packedGrid, areas) in areaDef.coordAreas.short2ObjectEntrySet()) {
                    val grid = MapSquareGrid(packedGrid.toInt())
                    val coord = squareBase.translate(grid.x, grid.z, grid.level)
                    index.registerAll(coord, areas.iterator())
                }
            }
        }

        public fun putNpcs(
            repo: NpcRepository,
            types: NpcTypeList,
            square: MapSquareKey,
            npcs: MapNpcListDefinition,
        ) {
            val base = square.toCoords(level = 0)
            for (packed in npcs.packedSpawns.intIterator()) {
                val def = MapNpcDefinition(packed)
                val coords = base.translate(def.localX, def.localZ, def.level)
                val type = types[def.id] ?: error("Invalid npc type: $def ($square)")
                val npc = Npc(type, coords)
                repo.addDelayed(npc, spawnDelay = 0, duration = Int.MAX_VALUE)
            }
        }

        public fun putObjs(
            repo: ObjRepository,
            types: ObjTypeList,
            square: MapSquareKey,
            objs: MapObjListDefinition,
        ) {
            val base = square.toCoords(level = 0)
            for (packed in objs.packedSpawns.longIterator()) {
                val def = MapObjDefinition(packed)
                val coords = base.translate(def.localX, def.localZ, def.level)
                val type = types[def.id] ?: error("Invalid obj type: $def ($square)")
                val entity = ObjEntity(type.id, count = def.count, scope = ObjScope.Perm.id)
                val obj = Obj(coords, entity, creationCycle = 0, receiverId = Obj.NULL_OBSERVER_ID)
                repo.addDelayed(obj, spawnDelay = 0, duration = Int.MAX_VALUE)
            }
        }
    }
}

private class MapBuffer(
    val key: MapSquareKey,
    val map: InlineByteBuf,
    val locs: InlineByteBuf,
    val npcs: InlineByteBuf?,
    val objs: InlineByteBuf?,
    val areas: InlineByteBuf?,
) {
    suspend fun decode(): DecodedMap = coroutineScope {
        val mapDef = async { MapTileDecoder.decode(map) }
        val locDef = async { MapLocListDecoder.decode(locs) }
        val npcDef = if (npcs != null) async { MapNpcListDecoder.decode(npcs) } else null
        val objDef = if (objs != null) async { MapObjListDecoder.decode(objs) } else null
        val areaDef = if (areas != null) async { MapAreaDecoder.decode(areas) } else null
        DecodedMap(
            key = key,
            map = mapDef.await(),
            locs = locDef.await(),
            npcs = npcDef?.await(),
            objs = objDef?.await(),
            areas = areaDef?.await(),
        )
    }
}

private data class DecodedMap(
    val key: MapSquareKey,
    val map: MapTileSimpleDefinition,
    val locs: MapLocListDefinition,
    val npcs: MapNpcListDefinition?,
    val objs: MapObjListDefinition?,
    val areas: MapAreaDefinition?,
)
