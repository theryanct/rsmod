package org.rsmod.api.music.plugin.scripts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.varps
import org.rsmod.api.music.MusicRepository
import org.rsmod.api.player.music.MusicPlayMode
import org.rsmod.api.player.music.MusicPlayer
import org.rsmod.api.player.vars.enumVarp
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * World-wide area music (world: nothing unlocked tracks outside Lumbridge). Music areas are the
 * OSRS Wiki music map polygons (`music_regions.tsv`, game coords per plane). Every
 * [CHECK_INTERVAL] ticks the player's tile is matched against the polygons of its mapsquare; on
 * entering a new track's area the track is unlocked (message + varp bit) and, in Area play mode,
 * played. Where polygons overlap, the smallest one wins (the more specific area).
 *
 * Tracks whose Wiki title isn't a cache music row are skipped (logged once at startup).
 */
public class MusicRegionScript
@Inject
constructor(private val musicPlayer: MusicPlayer, private val repo: MusicRepository) :
    PluginScript() {
    private var Player.playMode by enumVarp<MusicPlayMode>(varps.musicplay)

    private class Region(
        val track: String,
        val plane: Int,
        val xs: IntArray,
        val zs: IntArray,
        val area: Long,
    ) {
        fun contains(x: Int, z: Int): Boolean {
            // Even-odd ray cast on tile centres.
            var inside = false
            var j = xs.size - 1
            val px = x + 0.5
            val pz = z + 0.5
            for (i in xs.indices) {
                if ((zs[i] > pz) != (zs[j] > pz)) {
                    val cross = (xs[j] - xs[i]) * (pz - zs[i]) / (zs[j] - zs[i]) + xs[i]
                    if (px < cross) inside = !inside
                }
                j = i
            }
            return inside
        }
    }

    /** (plane, mapsquare x, mapsquare z) packed -> regions overlapping that mapsquare. */
    private val byMapsquare = HashMap<Int, MutableList<Region>>()
    /** Current area track per player uid (transient). */
    private val current = HashMap<Int, String>()

    /** Loaded on first use: the music repository loads in its own startup script. */
    private val loaded: Boolean by lazy {
        load()
        true
    }

    override fun ScriptContext.startup() {
        onPlayerLogin {
            current.remove(player.uid.packed)
            player.softTimer(MusicRegionTimers.tick, CHECK_INTERVAL)
        }
        onPlayerLogout { current.remove(player.uid.packed) }
        onPlayerSoftTimer(MusicRegionTimers.tick) { player.checkRegion() }
    }

    private fun Player.checkRegion() {
        val track = trackAt(coords.x, coords.z, coords.level) ?: return
        if (current[uid.packed] == track) return
        current[uid.packed] = track
        musicPlayer.unlockByName(this, track, play = playMode == MusicPlayMode.Area)
    }

    private fun trackAt(x: Int, z: Int, plane: Int): String? {
        if (!loaded) return null
        // The Wiki maps almost every area on plane 0 only (900 of 961 polygons), so upstairs and
        // other planes fall back to the ground-floor area (OSRS music areas span all planes).
        return trackOnPlane(x, z, plane) ?: if (plane != 0) trackOnPlane(x, z, 0) else null
    }

    private fun trackOnPlane(x: Int, z: Int, plane: Int): String? {
        val candidates = byMapsquare[key(plane, x shr 6, z shr 6)] ?: return null
        var best: Region? = null
        for (region in candidates) {
            if (!region.contains(x, z)) continue
            if (best == null || region.area < best.area) best = region
        }
        return best?.track
    }

    private fun load() {
        val stream = javaClass.getResourceAsStream("music_regions.tsv")
        if (stream == null) {
            logger.warn { "MusicRegion: music_regions.tsv missing." }
            return
        }
        var regions = 0
        val unknown = sortedSetOf<String>()
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val cols = line.split('\t')
                if (cols.size < 3) continue
                val track = cols[0]
                if (repo.forName(track)?.canUnlock != true) {
                    unknown += track
                    continue
                }
                val points = cols[2].split(';').map { p -> p.split(',').map(String::toInt) }
                if (points.size < 3) continue
                val xs = IntArray(points.size) { points[it][0] }
                val zs = IntArray(points.size) { points[it][1] }
                val region = Region(track, cols[1].toInt(), xs, zs, polygonArea(xs, zs))
                for (mx in (xs.min() shr 6)..(xs.max() shr 6)) {
                    for (mz in (zs.min() shr 6)..(zs.max() shr 6)) {
                        val list = byMapsquare.getOrPut(key(region.plane, mx, mz)) { mutableListOf() }
                        list += region
                    }
                }
                regions++
            }
        }
        logger.info {
            "MusicRegion: $regions music areas loaded; ${unknown.size} titles not music rows; " +
                "${repo.unknownVarpRows} music rows on unknown unlock varps."
        }
        if (unknown.isNotEmpty()) logger.debug { "MusicRegion: unknown titles: $unknown" }
    }

    private fun polygonArea(xs: IntArray, zs: IntArray): Long {
        var sum = 0L
        var j = xs.size - 1
        for (i in xs.indices) {
            sum += xs[j].toLong() * zs[i] - xs[i].toLong() * zs[j]
            j = i
        }
        return kotlin.math.abs(sum) / 2
    }

    private fun key(plane: Int, mx: Int, mz: Int): Int = (plane shl 28) or (mx shl 14) or mz

    private companion object {
        const val CHECK_INTERVAL = 3
    }
}

internal object MusicRegionTimers : TimerReferences() {
    val tick = find("music_region_tick")
}
