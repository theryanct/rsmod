package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.THIN_BLOCKS
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.loc.LocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Probe, never merged: objects that are a block on the map, handled by a script that steps players
 * through thin walls. Each is clicked from every side, with no quest done and with all done.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ThinBlocksProbeTest {
    @Test
    fun GameTestState.`probe blocks stepped through as walls`() {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val map = checkNotNull(realCollision) { "no real collision" }
                val session = BotSession(this, deps, real, map, File("."))
                player.setBaseLevel(stats.hitpoints, 99)
                repeat(16) { advance() }
                val found = ArrayList<Triple<LocInfo, String, String>>()
                for (level in 0..3) for (x in 1000..4200 step 8) for (z in 2400..12800 step 8) {
                    if (!map.isZoneAllocated(x, z, level)) continue
                    for (loc in real.findAll(ZoneKey.from(CoordGrid(x, z, level)))) {
                        if (loc.shapeId in 0..3) continue
                        val type = locTypes.types[loc.id] ?: continue
                        for ((slot, op) in type.op.withIndex()) {
                            if (op == null || slot >= OPS.size || !WAY.containsMatchIn(op)) continue
                            val owner = eventBus.ownerOf(OPS[slot], loc.id.toLong())?.substringAfterLast('.')?.substringBefore('$') ?: continue
                            if (owner !in CALLERS) continue
                            found += Triple(loc, op, owner)
                        }
                    }
                }
                println("THIN-TOTAL objects=${found.size} types=${found.map { it.first.id }.distinct().size}")
                for (done in listOf(false, true)) {
                    for (quest in BuiltQuests.all) runCatching { player.setQuestState(quest, if (done) quest.complete else 0) }
                    for ((id, all) in found.groupBy { it.first.id to it.second }) {
                        for ((loc, op, owner) in all.take(PER_TYPE)) {
                            val type = locTypes[loc]
                            val turned = loc.angleId and 1 == 1
                            val width = if (turned) type.length else type.width
                            val length = if (turned) type.width else type.length
                            val sides =
                                (-1..width).flatMap { dx -> (-1..length).map { dz -> loc.coords.translate(dx, dz) } }.filter { side ->
                                    map.isZoneAllocated(side.x, side.z, side.level) &&
                                        map[side.x, side.z, side.level] and BLOCKED == 0 &&
                                        ReachStrategy.reached(
                                            flags = map,
                                            level = side.level,
                                            srcX = side.x,
                                            srcZ = side.z,
                                            destX = loc.coords.x,
                                            destZ = loc.coords.z,
                                            destWidth = type.width,
                                            destLength = type.length,
                                            srcSize = 1,
                                            locAngle = loc.angleId,
                                            locShape = loc.shapeId,
                                            blockAccessFlags = type.forceApproachFlags,
                                        )
                                }
                            for (side in sides) {
                                session.handle("close")
                                player.setCurrentLevel(stats.hitpoints, 99)
                                session.handle("tele ${side.x} ${side.z} ${side.level}")
                                THIN_BLOCKS.clear()
                                val said = runCatching { session.handle("loc ${type.internalName} \"$op\"").lines().first() }.getOrElse { "THREW $it" }
                                repeat(4) { advance() }
                                val to = player.coords
                                println(
                                    "THIN\t${if (THIN_BLOCKS.isEmpty()) "other" else "WALKED"}\tdone=$done\t$owner\t${type.internalName}(${id.first})\t$op" +
                                        "\t${show(loc.coords)} shape=${loc.shapeId} angle=${loc.angleId} size=${type.width}x${type.length}" +
                                        "\tfrom=${show(side)} room=${room(map, side)}\tto=${show(to)} room=${room(map, to)}\t${said.take(120)}",
                                )
                            }
                        }
                    }
                }
            }
        } finally {
            PlaythroughMode.strict = strict
        }
    }

    private fun show(c: CoordGrid): String = "${c.x},${c.z},${c.level}"

    private fun room(map: CollisionFlagMap, from: CoordGrid): Int {
        val steps = StepValidator(map)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && seen.size < 60) {
            val at = queue.removeFirst()
            for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val next = at.translate(dx, dz)
                if (next in seen || !map.isZoneAllocated(next.x, next.z, next.level)) continue
                if (steps.canTravel(at.level, at.x, at.z, dx, dz)) {
                    seen += next
                    queue += next
                }
            }
        }
        return seen.size
    }

    private companion object {
        const val PER_TYPE = 3
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        val WAY = Regex("open|pass|enter|go-|go through|push|squeeze|climb|walk|force|unlock|exit|leave", RegexOption.IGNORE_CASE)
        val OPS: List<Class<*>> =
            listOf(LocEvents.Op1::class.java, LocEvents.Op2::class.java, LocEvents.Op3::class.java, LocEvents.Op4::class.java, LocEvents.Op5::class.java)

        /** Every class whose file calls passThroughWall or stepThroughWall. */
        val CALLERS =
            ("ArdougneEasyScript VarrockMediumScript AscentOfArceuus BearYourSoul RockMine Biohazard BirdsAndWasps BlackKnightsFortress " +
                    "ClockTower ColdWar PenguinAgility DeathPlateau DragonSlayer EadgarsRuse EaglesPeak ElementalWorkshopII ElTemple " +
                    "ErnestTheChicken FamilyCrest FightArena FishingContest LockedPassages FtOlaf FtPeer GardenOfDeath GettingAhead " +
                    "GhostsAhoyRobes GrandTree HauntedMine HazeelCult HeroesQuest HorrorFromTheDeep IcthlarinsLittleHelper InAidOfTheMyreque " +
                    "InAidOfTheMyrequeInn LegendsQuest LostCity MerlinsCrystal MisthalinMystery MonkeyMadnessI MountainDaughter NatureSpirit " +
                    "ObservatoryQuest OlafsQuest PortPhasmatys PiratesTreasure PlagueCity PriestInPeril PrinceAliRescue TollGate QueenOfThieves " +
                    "BraindeathIsland ScorpionCatcher MorttonPyres SheepHerder ShieldOfArrav ShiloAccess ShiloDungeons SpiritsOfTheElid SwanArmy " +
                    "SwanSong TaiBwoWannaiTrio TotrPrison IkovDungeon TheFeud TouristTrap TtCamp TowerOfLife TreeGnomeVillage TribalTotem " +
                    "TrollStronghold UndergroundPass Watchtower WaterfallQuest WitchsHouse WritingsOnTheWall ZogreFleshEaters FremennikTrials " +
                    "EnakhrasLament GhostsAhoy BetweenARock ShiloVillage SwanSongQuest TaleOfTheRighteous TempleOfIkov RumDeal ShadesOfMortton")
                .split(' ')
                .toSet()
    }
}
