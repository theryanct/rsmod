package org.rsmod.content.quests.onesmallfavour

import jakarta.inject.Inject
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.RoomBeside
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.AGILITY_LEVEL
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.FARSIGHT
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.GANG
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.GNORMADIUM
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.PARTS_TAKEN
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.PETRA
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SCROLL
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SCULPTURE
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SLAGILITH
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SLAGILITH_DEAD
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.SMITHING_LEVEL
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.VANE_FIXED
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.VANE_LOOSE
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.VANE_TOLD
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * One Small Favour's places (OSRS Wiki):
 * - the H.A.M. Hideout trapdoor (3166,3252) and ladder (3149,9653), which nothing else handled;
 * - the Goblin Cave sculpture (2621,9835): searching it finds Cromperty's note; the animate rock
 *   scroll read beside it misfires into Slagilith (5 minutes; spec `slagilith`, and only a pickaxe in
 *   hand as the hit lands does full damage), then frees Petra;
 * - Hammerspike's gang: three dwarf gang members attack when he changes his mind; any three gang
 *   kills while that stands beat them;
 * - Farsight's roof (ladder 2715,3472 level 1, Agility 36; the weather vane 2702,3476 level 3): a
 *   hammer loosens the three parts, an anvil repairs each with its bar (Smithing 30), and they go
 *   back on the vane (cache varbits `ornamentfixed` / `directionalsfixed` / `rotatingpillarfixed`,
 *   then `weathervanefixed` switches the vane loc);
 * - the Feldip landing strip's eight lights (`<gem>light<n>_taken` / `_fixed` cache varbits; the
 *   lights' loc multi `all_lights_fixed` is set when Gnormadium hears they're done).
 */
class OsfWorld
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
    private val fight: QuestBossFight,
    private val spawns: TempSpawns,
    private val room: RoomBeside,
    private val objRepo: ObjRepository,
    private val playerList: PlayerList,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(OneSmallFavour::class.java, "one_small_favour") }

    @OptIn(InternalApi::class)
    override fun ScriptContext.startup() {
        // H.A.M. Hideout.
        val closed = OsfLocs.ham_trapdoors.first()
        bindLoc(closed, "Open") { enterHideout() }
        bindLoc(closed, "Pick-Lock") { enterHideout() }
        bindLoc(OsfLocs.ham_trapdoors.last(), "Climb-down") { enterHideout() }
        bindLoc(OsfLocs.ham_ladder, "Climb-up") { telejump(collision.nearestWalkable(HAM_OUTSIDE, 3)) }

        // Goblin Cave.
        bindLoc(OsfLocs.sculpture, "Look") { section("Looking at the Sculpture") }
        bindLoc(OsfLocs.sculpture, "Search") { searchSculpture() }
        onHeldOpLabel(objTypes, OsfObjs.rock_scroll, "Read") { readScroll() }

        // Hammerspike's gang.
        OsfFight.spawn = { player -> spawnGang(player) }
        onEvent<NpcKilledEvent> { killed(this) }

        // Slagilith. In place of the game's own handling of a hit on an npc, which only knows the hit as it was made.
        fight.start(this, "slagilith", leaves = true)
        onNpcQueueWithArgs<Hit>(OsfNpcs.slagilith, OsfQueues.hit) { processQueuedHit(landingOnRock(it.args)) }

        // Seers' Village roof and weather vane.
        bindLoc(OsfLocs.roof_ladder, "Climb-up") { climbToRoof() }
        bindLoc(OsfLocs.roof_trapdoor, "Climb-down") { telejump(collision.nearestWalkable(ROOF_DOWN, 3)) }
        bindLoc(OsfLocs.vane, "Look") { section("Looking") }
        bindLoc(OsfLocs.vane, "Search") { searchVane() }
        bindLocU(OsfLocs.vane, OsfObjs.hammer) { hammerVane() }
        for (part in VanePart.entries) {
            bindLocU(OsfLocs.vane, part.fixed()) { placePart(part) }
        }
        for (type in locTypes.values) {
            if (type.name.trim().lowercase() != "anvil") continue
            for (part in VanePart.entries) {
                bindLocU(type, part.broken()) { repairPart(part) }
            }
        }

        // The landing lights.
        bindLoc(OsfLocs.light, "Search") { searchLight(it) }
        for (gem in OsfGem.entries) {
            bindLocU(OsfLocs.light, gem.cut()) { useGemOnLight(it, gem) }
        }
    }

    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        when (op) {
            1 -> onOpLoc1(loc) { action(it.loc) }
            2 -> onOpLoc2(loc) { action(it.loc) }
            3 -> onOpLoc3(loc) { action(it.loc) }
            4 -> onOpLoc4(loc) { action(it.loc) }
            else -> onOpLoc5(loc) { action(it.loc) }
        }
    }

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action(it.loc) }
    }

    private val ProtectedAccess.state: Int
        get() = player.osfState

    private fun ProtectedAccess.setState(value: Int) {
        player.setOsfState(value)
    }

    private suspend fun ProtectedAccess.section(title: String) {
        runQuestSection(null, dialogue, title, SimpleQuestHooks(), osfSpeakers)
    }

    /* H.A.M. Hideout */

    private suspend fun ProtectedAccess.enterHideout() {
        // Simplified: the lock always gives (Wiki: a thieving roll, better with a lockpick).
        mes("You climb down through the trapdoor.")
        telejump(collision.nearestWalkable(HAM_INSIDE, 3))
        // Lumbridge & Draynor Easy: "Enter the H.A.M. Hideout."
        diaries.complete(player, DiaryTask.LumbHam)
    }

    /* Goblin Cave */

    private suspend fun ProtectedAccess.searchSculpture() {
        section("Searching the Sculpture")
        if (state == FARSIGHT) setState(SCULPTURE)
    }

    private suspend fun ProtectedAccess.readScroll() {
        val here = player.coords
        if (here.level != SCULPTURE_AT.level || here.chebyshevDistance(SCULPTURE_AT) > SCULPTURE_RADIUS) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        when (state) {
            SCROLL -> {
                section("Using the animate rock scroll")
                summonSlagilith()
                setState(SLAGILITH)
            }
            SLAGILITH -> {
                if (spawns.active(player, SLAGILITH_KEY) != null) {
                    mes("The Slagilith is already here!") // Authored (not Wiki).
                } else {
                    section("Using the animate rock scroll")
                    summonSlagilith()
                }
            }
            SLAGILITH_DEAD -> {
                val petra = Npc(npcTypes[OsfNpcs.petra], collision.nearestWalkable(here.translate(1, 0), 2))
                npcRepo.add(petra, PETRA_TICKS)
                section("Freeing Petra")
                setState(PETRA)
            }
            else -> mes("Nothing interesting happens.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.summonSlagilith() {
        val at = room.find(player.coords, npcTypes[OsfNpcs.slagilith].size) ?: collision.nearestWalkable(player.coords.translate(1, 0), 2)
        lateinit var slagilith: Npc
        slagilith =
            spawns.spawn(player, SLAGILITH_KEY, OsfNpcs.slagilith, at, SLAGILITH_TICKS, attack = true, onKilled = { slagilithKilled(it, slagilith.coords) })
    }

    private fun slagilithKilled(player: Player, at: CoordGrid) {
        if (player.osfState != SLAGILITH) return
        player.setOsfState(SLAGILITH_DEAD)
        for (drop in OsfObjs.slagilith_drops) objRepo.add(drop, at, DROP_TICKS, receiver = player)
    }

    /**
     * Wiki, Mod Ash: "just reduces the damage to 33% if the attacker isn't wielding a pickaxe", any attack's, also recoil. What
     * counts is the hand as the hit lands: the Wiki has players shoot, then take the pickaxe. Poison has no attacker.
     */
    private fun landingOnRock(hit: Hit): Hit {
        if (!hit.isFromPlayer || hit.damage == 0) return hit
        val held = hit.resolvePlayerSource(playerList)?.worn?.get(Wearpos.RightHand.slot)
        if (held != null && objTypes[held].name.contains("pickaxe", ignoreCase = true)) return hit
        val damage = hit.damage * ROCK_PERCENT / 100
        if (damage > 0) return hit.copy(hitmark = hit.hitmark.copy(damage = damage))
        val zero = hitmark_groups.zero_damage
        val public = if (hit.hitmark.isPrivate) null else zero.tint?.id
        return hit.copy(hitmark = hit.hitmark.copy(self = zero.lit.id, source = zero.lit.id, public = public, damage = 0))
    }

    /* Hammerspike's gang */

    private fun spawnGang(player: Player) {
        for ((index, type) in OsfNpcs.gang.withIndex()) {
            val (dx, dz) = GANG_OFFSETS[index]
            val dwarf = Npc(npcTypes[type], collision.nearestWalkable(player.coords.translate(dx, dz), 2))
            npcRepo.add(dwarf, GANG_TICKS)
            dwarf.opPlayer2(player, aiInteractions)
        }
    }

    private fun killed(event: NpcKilledEvent) {
        val player = event.hero
        val id = event.npc.type.id
        if (player.osfState == GANG && OsfNpcs.gang.any { it.id == id }) OsfFight.killed(player)
    }

    /* Seers' Village roof */

    private fun ProtectedAccess.climbToRoof() {
        if (stat(stats.agility) < AGILITY_LEVEL) {
            mes("You need an Agility level of $AGILITY_LEVEL to climb up there.") // Authored (not Wiki).
            return
        }
        telejump(collision.nearestWalkable(ROOF_UP, 3))
    }

    private suspend fun ProtectedAccess.searchVane() {
        when {
            state == VANE_LOOSE -> {
                if (inv.freeSpace() < VanePart.entries.size) {
                    startDialogue {
                        mesbox(
                            "You see that there are three parts which you could replace, but you don't have enough " +
                                "inventory space to store them all."
                        )
                    }
                    return
                }
                for (part in VanePart.entries) invAdd(inv, part.broken())
                setState(PARTS_TAKEN)
                startDialogue {
                    mesbox("You find a broken ornament...")
                    mesbox("broken directionals...")
                    mesbox("and a broken rotating pillar.")
                }
            }
            state == PARTS_TAKEN && lostParts().isNotEmpty() -> {
                // Simplified: lost parts are found on the vane again (Wiki: Farsight sells them for 1,000).
                val lost = lostParts()
                if (inv.freeSpace() < lost.size) {
                    mes("You don't have enough inventory space.") // Authored (not Wiki).
                    return
                }
                for (part in lost) invAdd(inv, part.broken())
                mes("You find the broken parts you lost.") // Authored (not Wiki).
            }
            state in PARTS_TAKEN until VANE_FIXED -> section("Searching after retrieving its parts")
            else -> section("Searching")
        }
    }

    /** Parts not yet on the vane that the player has neither broken nor fixed. */
    private fun ProtectedAccess.lostParts(): List<VanePart> =
        VanePart.entries.filter { bit(it.varbit()) == 0 && !owns(it.broken()) && !owns(it.fixed()) }

    private suspend fun ProtectedAccess.hammerVane() {
        if (state != VANE_TOLD) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        section("Using a hammer to loosen its parts")
        setState(VANE_LOOSE)
    }

    private suspend fun ProtectedAccess.repairPart(part: VanePart) {
        if (!player.hasTool(OsfObjs.hammer)) {
            mes("You need a hammer to work the metal with.") // Authored (not Wiki).
            return
        }
        if (stat(stats.smithing) < SMITHING_LEVEL) {
            mes("You need a Smithing level of $SMITHING_LEVEL to repair this.") // Authored (not Wiki).
            return
        }
        val bar = part.bar()
        if (!carries(bar)) {
            mes("You need ${part.barName} to repair this.") // Authored (not Wiki).
            return
        }
        invDel(inv, bar)
        invDel(inv, part.broken())
        invAdd(inv, part.fixed())
        startDialogue { mesbox(part.repaired) }
    }

    private suspend fun ProtectedAccess.placePart(part: VanePart) {
        if (state != PARTS_TAKEN || bit(part.varbit()) == 1) return
        invDel(inv, part.fixed())
        VarPlayerIntMapSetter.set(player, part.varbit(), 1)
        val done = VanePart.entries.all { bit(it.varbit()) == 1 }
        // Saved with the last part (a closed chat left every part placed but the vane unfixed).
        if (done) {
            VarPlayerIntMapSetter.set(player, OsfVarBits.vane_fixed, 1)
            setState(VANE_FIXED)
        }
        startDialogue {
            mesbox(part.placed)
            if (done) {
                mesbox("You fix the last part of the weather vane into place.")
                mesbox("The weather vane seems to be totally repaired.")
            }
        }
    }

    /* Landing lights */

    private fun lightAt(loc: BoundLocInfo): Pair<OsfGem, Int>? {
        val gem = OsfGem.entries.firstOrNull { it.x == loc.coords.x } ?: return null
        return gem to if (loc.coords.z <= LIGHT_ROW_1_Z) 0 else 1
    }

    private suspend fun ProtectedAccess.searchLight(loc: BoundLocInfo) {
        val (gem, index) = lightAt(loc) ?: return
        val (taken, fixed) = gem.bits()[index]
        when {
            state != GNORMADIUM -> mes("Nothing interesting happens.") // Authored (not Wiki).
            bit(fixed) == 1 -> mes("This landing light has been fixed.") // Authored (not Wiki).
            bit(taken) == 0 -> {
                if (inv.isFull()) {
                    mes("You don't have enough inventory space.") // Authored (not Wiki).
                    return
                }
                invAdd(inv, gem.uncut())
                VarPlayerIntMapSetter.set(player, taken, 1)
                startDialogue { mesbox("You find an uncut ${gem.label} in the landing light.") }
            }
            carries(gem.cut()) -> placeGem(gem, fixed)
            else -> mes("The landing light needs a cut ${gem.label}.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.useGemOnLight(loc: BoundLocInfo, used: OsfGem) {
        val (gem, index) = lightAt(loc) ?: return
        val (taken, fixed) = gem.bits()[index]
        if (state != GNORMADIUM || bit(taken) == 0 || bit(fixed) == 1 || gem != used) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        placeGem(gem, fixed)
    }

    private suspend fun ProtectedAccess.placeGem(gem: OsfGem, fixed: VarBitType) {
        invDel(inv, gem.cut())
        VarPlayerIntMapSetter.set(player, fixed, 1)
        val count = OsfGem.entries.sumOf { g -> g.bits().count { bit(it.second) == 1 } }
        startDialogue {
            mesbox("You place the ${gem.label} in the landing light. It seems to look right.")
            mesbox(
                when (count) {
                    1 -> "You've fixed one landing light so far..."
                    LIGHTS -> "You've fixed all the landing lights!"
                    else -> "You've fixed $count landing lights so far..."
                }
            )
        }
    }

    private companion object {
        val HAM_INSIDE = CoordGrid(3149, 9652, 0)
        val HAM_OUTSIDE = CoordGrid(3166, 3251, 0)
        val SCULPTURE_AT = CoordGrid(2621, 9835, 0)
        const val SCULPTURE_RADIUS = 8
        const val SLAGILITH_KEY = "slagilith"
        const val SLAGILITH_TICKS = 500
        const val ROCK_PERCENT = 33
        const val DROP_TICKS = 200
        const val PETRA_TICKS = 30
        const val GANG_TICKS = 300
        val GANG_OFFSETS = listOf(1 to 0, -1 to 0, 0 to 1)
        val ROOF_UP = CoordGrid(2715, 3472, 3)
        val ROOF_DOWN = CoordGrid(2714, 3472, 1)
        const val LIGHT_ROW_1_Z = 2969
        const val LIGHTS = 8
    }
}

/** The weather vane's parts: broken / fixed objs, the bar that repairs each (OSRS Wiki). */
internal enum class VanePart(
    val broken: () -> ObjType,
    val fixed: () -> ObjType,
    val bar: () -> ObjType,
    val barName: String,
    val varbit: () -> VarBitType,
    val repaired: String,
    val placed: String,
) {
    Ornament(
        { OsfObjs.ornament_broken },
        { OsfObjs.ornament },
        { OsfObjs.bronze_bar },
        "a bronze bar",
        { OsfVarBits.ornament_fixed },
        "You fix the ornament.",
        "You fix the ornament into the weather vane.",
    ),
    Directionals(
        { OsfObjs.directionals_broken },
        { OsfObjs.directionals },
        { OsfObjs.steel_bar },
        "a steel bar",
        { OsfVarBits.directionals_fixed },
        "You fix the directionals.",
        "You fix the directionals into the weather vane.",
    ),
    Pillar(
        { OsfObjs.pillar_broken },
        { OsfObjs.pillar },
        { OsfObjs.iron_bar },
        "an iron bar",
        { OsfVarBits.pillar_fixed },
        "You fix the Weathervane Pillar.",
        "You fix the Weathervane Pillar into the weather vane.",
    ),
}

/** The landing lights' gems, by the lights' x (both rows: z 2969 light 1, z 2974 light 2). */
internal enum class OsfGem(
    val label: String,
    val x: Int,
    val uncut: () -> ObjType,
    val cut: () -> ObjType,
    val bits: () -> List<Pair<VarBitType, VarBitType>>,
) {
    Sapphire("sapphire", 2545, { OsfObjs.uncut_sapphire }, { OsfObjs.sapphire }, { OsfVarBits.sapphire }),
    Opal("opal", 2548, { OsfObjs.uncut_opal }, { OsfObjs.opal }, { OsfVarBits.opal }),
    RedTopaz("red topaz", 2551, { OsfObjs.uncut_red_topaz }, { OsfObjs.red_topaz }, { OsfVarBits.topaz }),
    Jade("jade", 2554, { OsfObjs.uncut_jade }, { OsfObjs.jade }, { OsfVarBits.jade }),
}

/** The landing lights' progress (cache varbits on `onesmallfavourmulti`). */
internal object OsfLights {
    fun allFixed(player: Player): Boolean =
        OsfGem.entries.all { gem -> gem.bits().all { player.vars[it.second] == 1 } }

    /** Replacement gems Gnormadium has sold (Wiki: up to 2 of each crushable gem). */
    private fun boughtCount(player: Player, gem: OsfGem): Int =
        when (gem) {
            OsfGem.Opal -> player.vars[OsfVarBits.bought_opals]
            OsfGem.Jade -> player.vars[OsfVarBits.bought_jades]
            OsfGem.RedTopaz -> player.vars[OsfVarBits.bought_topaz_1] + player.vars[OsfVarBits.bought_topaz_2]
            OsfGem.Sapphire -> MAX_BOUGHT
        }

    fun bought(player: Player, gem: OsfGem) {
        when (gem) {
            OsfGem.Opal -> VarPlayerIntMapSetter.set(player, OsfVarBits.bought_opals, boughtCount(player, gem) + 1)
            OsfGem.Jade -> VarPlayerIntMapSetter.set(player, OsfVarBits.bought_jades, boughtCount(player, gem) + 1)
            OsfGem.RedTopaz ->
                if (player.vars[OsfVarBits.bought_topaz_1] == 0) {
                    VarPlayerIntMapSetter.set(player, OsfVarBits.bought_topaz_1, 1)
                } else {
                    VarPlayerIntMapSetter.set(player, OsfVarBits.bought_topaz_2, 1)
                }
            OsfGem.Sapphire -> Unit
        }
    }

    /** A gem the player still needs for a taken light (none held, uncut or cut), if one is for sale. */
    fun ProtectedAccess.replacementGem(): OsfGem? =
        OsfGem.entries.firstOrNull { gem ->
            val open = gem.bits().count { bit(it.first) == 1 && bit(it.second) == 0 }
            val held = invTotal(inv, gem.uncut()) + invTotal(inv, gem.cut())
            open > held && boughtCount(player, gem) < MAX_BOUGHT
        }

    private const val MAX_BOUGHT = 2
}

/** Hammerspike's gang fight: the attack spawn (set by [OsfWorld]) and each player's gang kills. */
internal object OsfFight {
    var spawn: (Player) -> Unit = {}
    private val kills = HashMap<Int, Int>()

    fun attack(player: Player) {
        kills.remove(player.uid.packed)
        spawn(player)
    }

    fun killed(player: Player) {
        kills[player.uid.packed] = (kills[player.uid.packed] ?: 0) + 1
    }

    fun beaten(player: Player): Boolean = (kills[player.uid.packed] ?: 0) >= GANG_SIZE

    fun clear(player: Player) {
        kills.remove(player.uid.packed)
    }

    private const val GANG_SIZE = 3
}
