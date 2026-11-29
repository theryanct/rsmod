package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.events.interact.LocContentEvents
import org.rsmod.api.player.events.interact.LocDefaultEvents
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUnimplementedEvents
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Class-wide shortcut check (Ryan's Draynor underwall tunnel did nothing): every loc spawned in the
 * booted server's map with a shortcut op ("Climb-into", "Squeeze-past", "Jump", "Balance", ...) that
 * the cache marks as an Agility shortcut (the minimap shortcut icon) or whose name says so
 * (`*_sc_*`, `*shortcut*`, `*diary*`, ...) must have a loc op script bound, asked of the live event
 * bus the way the interaction code asks it (type, content group, default, unimplemented, or an op
 * interceptor such as the door / ladder fallbacks). Unbound ones print as
 * `UNBOUND SHORTCUT <name> <id> op<n> '<text>' at x,z,level shape/angle/size` (real map coords:
 * the local xteas are empty, so positions only come from the booted server).
 */
class ShortcutBindingsTest {
    @Test
    fun GameTestState.`every map shortcut loc op is bound`() = runAdvancedGameTest { advanced ->
        val locTypes = cacheTypes.locs
        val storage = advanced.readOnly.locRegistry.zoneStorage()
        val bus = eventBus
        val shortcutIcons = shortcutIcons(locTypes)
        println("SHORTCUT ICONS: $shortcutIcons")

        val tsvNames = tsvShortcutLocs()
        val unbound = LinkedHashMap<String, MutableList<String>>()
        var checked = 0
        forEachLoc(storage) { entity, coords ->
            val base = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            val where =
                "${coords.x},${coords.z},${coords.level} shape=${entity.shape} angle=${entity.angle} " +
                    "size=${base.width}x${base.length}"
            val baseName = base.internalName ?: ""
            if (baseName in tsvNames || "diary" in baseName) {
                println("SHORTCUT LOC $baseName ${base.id} '${base.name}' at $where icon=${base.mapIcon}")
            }
            for (type in variants(locTypes, base)) {
                if (!isShortcut(type, shortcutIcons) && !isShortcut(base, shortcutIcons)) {
                    if (type.mapIcon > 0) {
                        for (op in 1..5) {
                            val text = type.op.getOrNull(op - 1)?.trim() ?: continue
                            if (text.lowercase() !in VERBS || text.lowercase() in BROAD) continue
                            if (bus.handled(type, op)) continue
                            println("OTHER ICON ${type.mapIcon} ${type.internalName} ${type.id} op$op '$text' at $where")
                        }
                    }
                    continue
                }
                for (op in 1..5) {
                    val text = type.op.getOrNull(op - 1)?.trim() ?: continue
                    if (text.lowercase() !in VERBS) continue
                    checked++
                    if (bus.handled(type, op) || (type !== base && bus.handled(base, op))) continue
                    if (OpInterceptors.auditLoc(type, entity.shape, coords, op) != null) continue
                    val name = type.internalName ?: "loc_${type.id}"
                    if (name in ALLOWLIST) continue
                    val key = "$name ${type.id} op$op '$text'"
                    unbound.getOrPut(key) { mutableListOf() } += "$where icon=${type.mapIcon} '${type.name}'"
                }
            }
        }
        println("SHORTCUT BINDINGS: checked $checked shortcut ops, ${unbound.size} unbound loc ops")
        for ((key, spots) in unbound) {
            for (spot in spots) println("UNBOUND SHORTCUT $key at $spot")
        }
        assertTrue(checked > 0) { "No shortcut locs found in the map." }
        assertTrue(unbound.isEmpty()) {
            "Unbound shortcut loc ops (add an agility.tsv row or allowlist a verified non-shortcut):\n" +
                unbound.keys.joinToString("\n")
        }
    }

    /** Map element ids the cache puts on the agility.tsv shortcut locs (the shortcut minimap icons). */
    private fun shortcutIcons(locTypes: LocTypeList): Set<Int> {
        val names = tsvShortcutLocs()
        val icons = HashMap<Int, Int>()
        for (type in locTypes.values) {
            if (type.internalName in names && type.mapIcon > 0) {
                icons[type.mapIcon] = (icons[type.mapIcon] ?: 0) + 1
            }
        }
        return icons.keys
    }

    /** Loc names of the agility.tsv shortcut rows (read here: AgilityData is internal to main). */
    private fun tsvShortcutLocs(): Set<String> {
        val stream = checkNotNull(Agility::class.java.getResourceAsStream("agility.tsv"))
        return stream.bufferedReader().useLines { lines ->
            lines
                .filter { it.startsWith("shortcut	") }
                .flatMap { it.split('	')[1].split(',') }
                .toSet()
        }
    }

    private fun isShortcut(type: UnpackedLocType, icons: Set<Int>): Boolean {
        if (type.mapIcon > 0 && type.mapIcon in icons) return true
        val name = type.internalName ?: return false
        if (EXCLUDED_NAME.containsMatchIn(name) || EXCLUDED_NAME.containsMatchIn(type.name.lowercase())) {
            return false
        }
        return SHORTCUT_NAME.containsMatchIn(name)
    }

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

    private inline fun forEachLoc(storage: LocZoneStorage, action: (LocEntity, CoordGrid) -> Unit) {
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val key = LocZoneKey(entry.byteKey)
                    val coords = CoordGrid(zone.x * 8 + key.x, zone.z * 8 + key.z, zone.level)
                    action(LocEntity(entry.intValue), coords)
                }
            }
        }
    }

    private fun variants(locTypes: LocTypeList, type: UnpackedLocType): List<UnpackedLocType> {
        if (type.multiLoc.isEmpty() && type.multiLocDefault <= 0) return listOf(type)
        val ids = type.multiLoc.map { it.toInt() and 0xFFFF } + type.multiLocDefault
        return listOf(type) + ids.distinct().mapNotNull { locTypes.getOrDefault(it, null) }
    }

    private fun EventBus.has(type: Class<out SuspendEvent<*>>, key: Int): Boolean =
        @Suppress("UNCHECKED_CAST") contains(type as Class<SuspendEvent<*>>, key)

    private fun EventBus.handled(type: UnpackedLocType, op: Int): Boolean {
        val i = op - 1
        return has(LOC_OP[i], type.id) ||
            has(LOC_AP[i], type.id) ||
            has(LOC_CONTENT_OP[i], type.contentGroup) ||
            has(LOC_CONTENT_AP[i], type.contentGroup) ||
            has(LOC_UNIMPLEMENTED[i], type.id) ||
            has(LOC_DEFAULT_OP[i], -1) ||
            has(LOC_DEFAULT_AP[i], -1)
    }

    private companion object {
        /** Op texts shortcuts use (ladders, stairs and doors are excluded by name below). */
        val VERBS =
            setOf(
                "climb-into", "climb-through", "climb-under", "climb-over", "climb", "climb-up",
                "climb-down", "climb-across", "squeeze-through", "squeeze-past", "squeeze-under",
                "squeeze-into", "crawl-through", "crawl-under", "jump", "jump-over", "jump-across",
                "jump-to", "jump-on", "jump-onto", "jump-from", "jump-in", "cross", "balance",
                "balance-across", "swing-on", "swing-across", "grab", "pass", "pass-through",
                "walk-across", "walk-along", "run-across", "shimmy", "vault", "leap", "enter",
                "use", "climb-on", "step", "step-on", "hop", "teeth-grip", "tightrope",
            )

        val BROAD = setOf("enter", "use", "pass")

        val SHORTCUT_NAME =
            Regex("""shortcut|(^|_)sc(_|$|\d)|diary|agility|steppingstone|stepping_stone|climbingrocks|climbing_rocks|handholds|crevice|underwall|under_wall""")

        val EXCLUDED_NAME = Regex("""ladder|stair|door|gate|trapdoor|hatch|portal|rooftops_|agilityarena|agility_pyramid|brimhaven_agility|gnome_|sepulchre|hallowed""")

        /** Verified non-shortcuts that match the class (with why). */
        val ALLOWLIST = emptySet<String>()

        val LOC_OP =
            listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
        val LOC_AP =
            listOf(
                LocEvents.Ap1::class.java,
                LocEvents.Ap2::class.java,
                LocEvents.Ap3::class.java,
                LocEvents.Ap4::class.java,
                LocEvents.Ap5::class.java,
            )
        val LOC_CONTENT_OP =
            listOf(
                LocContentEvents.Op1::class.java,
                LocContentEvents.Op2::class.java,
                LocContentEvents.Op3::class.java,
                LocContentEvents.Op4::class.java,
                LocContentEvents.Op5::class.java,
            )
        val LOC_CONTENT_AP =
            listOf(
                LocContentEvents.Ap1::class.java,
                LocContentEvents.Ap2::class.java,
                LocContentEvents.Ap3::class.java,
                LocContentEvents.Ap4::class.java,
                LocContentEvents.Ap5::class.java,
            )
        val LOC_UNIMPLEMENTED =
            listOf(
                LocUnimplementedEvents.Op1::class.java,
                LocUnimplementedEvents.Op2::class.java,
                LocUnimplementedEvents.Op3::class.java,
                LocUnimplementedEvents.Op4::class.java,
                LocUnimplementedEvents.Op5::class.java,
            )
        val LOC_DEFAULT_OP =
            listOf(
                LocDefaultEvents.Op1::class.java,
                LocDefaultEvents.Op2::class.java,
                LocDefaultEvents.Op3::class.java,
                LocDefaultEvents.Op4::class.java,
                LocDefaultEvents.Op5::class.java,
            )
        val LOC_DEFAULT_AP =
            listOf(
                LocDefaultEvents.Ap1::class.java,
                LocDefaultEvents.Ap2::class.java,
                LocDefaultEvents.Ap3::class.java,
                LocDefaultEvents.Ap4::class.java,
                LocDefaultEvents.Ap5::class.java,
            )
    }
}
