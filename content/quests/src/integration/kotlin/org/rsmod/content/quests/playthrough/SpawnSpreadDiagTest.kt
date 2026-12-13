package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.server.shared.module.SymbolModule

/** Diag (probe only): spread stacked spawns within their Wiki area by rule; prints SPREAD lines. */
@Execution(ExecutionMode.SAME_THREAD)
class SpawnSpreadDiagTest {
    @Test
    fun GameTestState.`spread diag`() = runAdvancedGameTest { advanced ->
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        val real = advanced.readOnly.collision
        val routes = RouteFinding(real)
        val out = ArrayList<String>()
        val taken = WorldNpcSpawns.all.map { it.coords }.toHashSet()
        for ((npc, coords, r) in MOVERS) {
            val centre = WorldNpcSpawns.parse(coords)!!
            val size = names.npcs[npc]?.let { cacheTypes.npcs[it]?.size } ?: 1
            val cands =
                (-r..r).flatMap { dx -> (-r..r).map { dz -> centre.translate(dx, dz) } }
                    .filter { it != centre }
                    .sortedWith(compareBy({ cheb(it, centre) }, { it.x }, { it.z }))
            val pick =
                cands.firstOrNull { c ->
                    val foot = (0 until size).flatMap { x -> (0 until size).map { z -> c.translate(x, z) } }
                    foot.all { walkable(real, it) && it !in taken } && reaches(routes, centre, c)
                }
            if (pick != null) taken += pick
            val enc = pick?.let { "${it.level}_${it.x shr 6}_${it.z shr 6}_${it.x and 63}_${it.z and 63}" }
            out += ("SPREAD\t$npc\t$coords\t$r\t$size\t${enc ?: "NONE"}\t${pick?.let { cheb(it, centre) }}")
        }
        check(false) { out.joinToString("\n") }
    }

    private fun reaches(routes: RouteFinding, from: CoordGrid, to: CoordGrid): Boolean {
        val route = routes.findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false, maxWaypoints = 200)
        if (!route.success) return false
        val end = route.waypoints.lastOrNull() ?: return from == to
        return end.x == to.x && end.z == to.z
    }

    private fun cheb(a: CoordGrid, b: CoordGrid): Int = maxOf(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.z - b.z))

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        val MOVERS =
            listOf(
                Triple("fai_barbarian_female_4", "0_48_53_13_17", 2),
                Triple("wizard", "1_48_49_40_21", 2),
                Triple("generalassistant7", "0_45_49_25_13", 2),
                Triple("generalassistant6", "0_46_50_5_15", 2),
                Triple("generalassistant5", "0_48_54_8_54", 2),
                Triple("head_chef", "0_49_53_7_57", 6),
                Triple("wildy_bear_hunter", "0_49_56_16_60", 4),
                Triple("wildy_skeleton_hunter", "0_49_56_16_60", 4),
                Triple("wildy_spider_hunter", "0_49_56_16_60", 4),
                Triple("varrock_granny_1", "0_50_53_6_24", 3),
                Triple("swordshop2", "0_50_53_6_8", 2),
                Triple("yanille_watchman", "1_39_48_53_40", 2),
                Triple("farming_guild_guard_1", "0_19_57_38_35", 2),
                Triple("farming_guild_guard_3", "0_19_57_38_35", 2),
                Triple("aldarin_brewing_helper", "0_21_45_17_42", 2),
                Triple("zogre_dying2", "0_38_47_12_42", 5),
                Triple("zogre_ogre_shaman", "0_38_47_12_42", 5),
                Triple("royal_dwarf_drunk", "0_39_160_33_17", 4),
                Triple("kortan", "0_40_51_54_29", 2),
                Triple("league_butler", "0_41_52_43_4", 6),
                Triple("viking_reveller_2", "0_41_57_35_25", 6),
                Triple("uncerter_jiminua", "0_43_48_15_50", 4),
                Triple("elstan", "0_47_51_45_41", 5),
                Triple("tempoross_hut_character", "0_49_44_24_32", 3),
                Triple("uncerter_bandit", "0_49_46_41_44", 3),
                Triple("bedabin_guard", "0_49_47_36_20", 2),
                Triple("crimsonette_van_marr", "0_56_53_16_0", 6),
                Triple("grigor_rasputin", "0_56_53_16_0", 6),
                Triple("vormar_vakan", "0_56_53_16_0", 6),
                Triple("frisd_oremerchant", "0_37_59_28_21", 3),
                Triple("hunting_weapon_designer", "0_40_48_7_11", 4),
                Triple("magic_store_owner2", "1_40_48_31_16", 6),
                Triple("myths_guild_weapon_seller", "2_38_44_32_31", 3),
                Triple("vm_archaeologist4_npc_dummy", "0_50_53_56_52", 1),
                Triple("vm_archaeologist6_npc_dummy", "0_51_53_2_53", 1),
            )
    }
}
