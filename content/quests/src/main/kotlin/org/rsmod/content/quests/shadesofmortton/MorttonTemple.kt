package org.rsmod.content.quests.shadesofmortton

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.ui.ifCloseSub
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.REPAIRED
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SACRED
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SHADES_OF_MORTTON
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.TEMPLE
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.pairBound
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Flamtaer temple (Shades of Mort'ton minigame, OSRS Wiki), shared by everyone:
 * - 15 wall pieces around the altar, each broken (0) to built (10); the repair state (HUD
 *   `temple_repaired_p`) is their average. Repair/Reinforce needs 20 Crafting and a hammer
 *   (Flamtaer hammer twice as fast) and spends the player's resource pool (cache varbit
 *   `temple_resources`, tenths): a set of 1 timber beam (or plank), 1 limestone brick and 5 swamp
 *   paste from the inventory or the Flamtaer bag adds 5%. Each repair earns sanctity (Flamtaer
 *   bracelet +75%); sanctity is per player, falls 1% a minute and resets on logout (Wiki).
 * - The walls decay over time while someone is at the temple (the Loar Shades' attacks).
 * - At 100% the altar can be lit (tinderbox, 5 Firemaking, some sanctity); the lit flame sanctifies
 *   olive oil (10% sanctity needed, 0.9% a dose) into sacred oil and Serum 207 (20% needed, 5% a
 *   dose) into Serum 208. It burns out after [LIT_TICKS]; below [ALTAR_BREAKS]% it breaks again.
 * - The Flamtaer bag holds up to 60 timber beams, 60 limestone bricks and 500 swamp paste
 *   (custom varp `mortton_bag`).
 *
 * Simplified (solo-tuned, authored numbers): a repair raises the wall [REPAIR_STEP] stages for
 * 0.5% resources and 2.5% sanctity; decay is a timer ([DECAY_TICKS]) instead of shades attacking
 * walls; the HUD shows once the player has worked at the temple; the bracelet doesn't use charges;
 * the Crafting XP per repair is authored.
 */
class MorttonTemple
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val playerList: PlayerList,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
    private val clock: MapClock,
    private val bus: EventBus,
) : PluginScript() {
    private val levels = IntArray(WALLS.size)
    private var lastDecay = 0
    private var altar = ALTAR_BROKEN
    private var litUntil = 0

    /** Sanctity in tenths of a percent, by player uid (resets on logout). */
    private val sanctity = HashMap<Int, Int>()
    private val lastSanctityDecay = HashMap<Int, Int>()
    private val atTemple = HashSet<Int>()

    override fun ScriptContext.startup() {
        for (type in SmLocs.walls + SmLocs.corners) {
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { repair(it.loc) }
        }
        if (!isLocOpBound(SmLocs.altar_unlit, 1)) onOpLoc1(SmLocs.altar_unlit) { lightAltar() }
        locU(SmLocs.altar_unlit, SmObjs.tinderbox) { lightAltar() }
        if (!isLocOpBound(SmLocs.altar_lit, 1)) onOpLoc1(SmLocs.altar_lit) { useAltar() }
        for (oil in SmObjs.olive_oil) locU(SmLocs.altar_lit, oil) { sanctifyOil() }
        for (serum in SmObjs.serum207) locU(SmLocs.altar_lit, serum) { sanctifySerum() }

        onHeldOpLabel(objTypes, SmObjs.flamtaer_bag, "Fill") { fillBag(null) }
        onHeldOpLabel(objTypes, SmObjs.flamtaer_bag, "Check") { checkBag() }
        onHeldOpLabel(objTypes, SmObjs.flamtaer_bag, "Empty") { emptyBag() }
        for (item in listOf(SmObjs.timber, SmObjs.brick, SmObjs.paste, SmObjs.plank)) {
            if (!pairBound(eventBus, item, SmObjs.flamtaer_bag)) onOpHeldU(item, SmObjs.flamtaer_bag) { fillBag(item) }
        }

        onPlayerSoftTimer(SmTimers.temple) { tick(player) }
        onPlayerLogout {
            val key = player.uid.packed
            sanctity.remove(key)
            lastSanctityDecay.remove(key)
            atTemple.remove(key)
        }
        onEvent<NpcKilledEvent> { shadeKilled(this) }
    }

    private fun ScriptContext.locU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action() }
    }

    /* Repairing */

    private suspend fun ProtectedAccess.repair(loc: BoundLocInfo) {
        val index = WALLS.indexOfFirst { it.coords == loc.coords }
        if (index < 0) return
        if (player.questState(SHADES_OF_MORTTON) < TEMPLE) {
            mes("You're not quite sure how to fix this") // Wiki {{mes}}
            return
        }
        if (stat(stats.crafting) < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to repair the temple.") // Authored (not Wiki).
            return
        }
        val fast = player.hasTool(SmObjs.flamtaer_hammer)
        if (!fast && !player.hasTool(SmObjs.hammer) && !player.hasTool(SmObjs.imcando_hammer)) {
            mes("You need a hammer to repair the temple.") // Authored (not Wiki).
            return
        }
        enterTemple(player)
        do {
            if (!loadResources()) {
                missingResources()
                return
            }
            anim(SmSeqs.build)
            // weakDelay: a walk click stops repairing (rsmod-backlog#887). The loaded materials sit
            // in the resources pool (a varbit), so stopping here loses nothing.
            weakDelay(if (fast) FAST_DELAY else SLOW_DELAY)
            setResources(player, resources(player) - REPAIR_COST)
            levels[index] = min(MAX_LEVEL, levels[index] + REPAIR_STEP)
            showWall(index)
            val bracelet = invTotal(worn, SmObjs.flamtaer_bracelet) > 0
            addSanctity(player, if (bracelet) REPAIR_SANCTITY * 7 / 4 else REPAIR_SANCTITY)
            statAdvance(stats.crafting, REPAIR_XP * xpMods.get(player, stats.crafting))
            if (player.questState(SHADES_OF_MORTTON) == TEMPLE) player.setQuestState(SHADES_OF_MORTTON, REPAIRED)
            checkAltar()
            hud(player)
        } while (levels[index] < MAX_LEVEL)
    }

    private fun resources(player: Player): Int = player.vars[SmVarBits.resources]

    private fun setResources(player: Player, value: Int) {
        VarPlayerIntMapSetter.set(player, SmVarBits.resources, value.coerceIn(0, MAX_RESOURCES))
    }

    /** Tops the pool up one set at a time from the inventory / bag; false if still too low. */
    private fun ProtectedAccess.loadResources(): Boolean {
        while (resources(player) < REPAIR_COST) {
            if (resources(player) + SET_RESOURCES > MAX_RESOURCES) break
            val bag = bagContents()
            val timberInv = carries(SmObjs.timber)
            val plankInv = carries(SmObjs.plank)
            val brickInv = carries(SmObjs.brick)
            val pasteInv = invTotal(inv, SmObjs.paste)
            val haveWood = timberInv || plankInv || bag.timber > 0
            val haveBrick = brickInv || bag.bricks > 0
            val havePaste = pasteInv + bag.paste >= PASTE_PER_SET
            if (!haveWood || !haveBrick || !havePaste) return false
            var next = bag
            when {
                timberInv -> invDel(inv, SmObjs.timber)
                plankInv -> invDel(inv, SmObjs.plank)
                else -> next = next.copy(timber = next.timber - 1)
            }
            if (brickInv) invDel(inv, SmObjs.brick) else next = next.copy(bricks = next.bricks - 1)
            val fromInv = min(pasteInv, PASTE_PER_SET)
            if (fromInv > 0) invDel(inv, SmObjs.paste, fromInv)
            next = next.copy(paste = next.paste - (PASTE_PER_SET - fromInv))
            setBag(next)
            setResources(player, resources(player) + SET_RESOURCES)
        }
        return resources(player) >= REPAIR_COST
    }

    private suspend fun ProtectedAccess.missingResources() {
        val bag = bagContents()
        fun line(have: Boolean, text: String) = if (have) "<str>$text</str>" else text
        val wood = line(carries(SmObjs.timber) || carries(SmObjs.plank) || bag.timber > 0, "Timber beams")
        val brick = line(carries(SmObjs.brick) || bag.bricks > 0, "Limestone bricks")
        val paste = line(invTotal(inv, SmObjs.paste) + bag.paste >= PASTE_PER_SET, "Swamp paste")
        // Wiki transcript "Attempting to repair the temple without the required materials".
        startDialogue {
            mesbox(
                "~ Repairing the temple ~<br><col=0000ff>To repair the temple you need to increase your material " +
                    "resource pool by bringing limestone bricks, timber beams (or wooden planks) and swamp paste, " +
                    "either in your inventory or in a Flamtaer bag.</col>"
            )
            mesbox("~ Resources needed ~<br>$wood<br>$brick<br>$paste")
        }
    }

    private fun repairPercent(): Int = levels.sum() * 100 / (WALLS.size * MAX_LEVEL)

    private fun showWall(index: Int) {
        val wall = WALLS[index]
        val type = (if (wall.corner) SmLocs.corners else SmLocs.walls)[levels[index]]
        val loc = locRepo.findExact(wall.coords, LocShape.CentrepieceStraight) ?: return
        locRepo.change(loc, type, Int.MAX_VALUE)
    }

    private fun showAltar() {
        val loc = locRepo.findExact(ALTAR, LocShape.CentrepieceStraight) ?: return
        val type =
            when (altar) {
                ALTAR_LIT -> SmLocs.altar_lit
                ALTAR_UNLIT -> SmLocs.altar_unlit
                else -> SmLocs.altar_broken
            }
        locRepo.change(loc, type, Int.MAX_VALUE)
    }

    private fun checkAltar() {
        val percent = repairPercent()
        if (altar == ALTAR_BROKEN && percent >= ALTAR_REPAIRED) {
            altar = ALTAR_UNLIT
            showAltar()
        } else if (altar != ALTAR_BROKEN && percent < ALTAR_BREAKS) {
            altar = ALTAR_BROKEN
            showAltar()
        }
    }

    /* Sanctity and the HUD */

    private fun sanctityOf(player: Player): Int = sanctity[player.uid.packed] ?: 0

    private fun addSanctity(player: Player, tenths: Int) {
        val before = sanctityOf(player)
        val after = (before + tenths).coerceIn(0, MAX_SANCTITY)
        sanctity[player.uid.packed] = after
        if (before == 0 && after > 0) {
            player.mes("You are now allowed to light the holy fire altar.") // Wiki {{mes}}
        }
    }

    private fun spendSanctity(player: Player, tenths: Int) {
        sanctity[player.uid.packed] = (sanctityOf(player) - tenths).coerceAtLeast(0)
    }

    private fun enterTemple(player: Player) {
        val key = player.uid.packed
        lastSanctityDecay.putIfAbsent(key, clock.cycle)
        if (atTemple.add(key)) {
            player.ifOpenOverlay(SmInterfaces.status, bus)
            player.softTimer(SmTimers.temple, TICK_INTERVAL)
        }
        hud(player)
    }

    private fun leaveTemple(player: Player) {
        atTemple.remove(player.uid.packed)
        player.clearSoftTimer(SmTimers.temple)
        player.ifCloseSub(SmInterfaces.status, bus)
    }

    private fun hud(player: Player) {
        VarPlayerIntMapSetter.set(player, SmVarps.repaired, repairPercent())
        VarPlayerIntMapSetter.set(player, SmVarps.resources, resources(player) / 10)
        VarPlayerIntMapSetter.set(player, SmVarps.sanctity, sanctityOf(player) / 10)
    }

    private fun near(player: Player): Boolean =
        player.coords.level == 0 && player.coords.chebyshevDistance(ALTAR) <= TEMPLE_RADIUS

    private fun tick(player: Player) {
        if (!near(player)) {
            leaveTemple(player)
            return
        }
        val now = clock.cycle
        if (now - lastDecay >= DECAY_TICKS) {
            lastDecay = now
            decayWalls()
        }
        if (altar == ALTAR_LIT && now >= litUntil) {
            altar = ALTAR_UNLIT
            showAltar()
            for (other in playerList) {
                if (near(other)) other.mes("The holy fire altar appears sanctified, it can now be lit!") // Wiki {{mes}}
            }
        }
        val key = player.uid.packed
        val last = lastSanctityDecay[key] ?: now
        if (now - last >= SANCTITY_DECAY_TICKS) {
            lastSanctityDecay[key] = now
            spendSanctity(player, SANCTITY_DECAY)
        }
        hud(player)
    }

    private fun decayWalls() {
        val standing = WALLS.indices.filter { levels[it] > 0 }
        if (standing.isEmpty()) return
        val index = standing[rng.of(standing.size)]
        levels[index] = (levels[index] - DECAY_STEP).coerceAtLeast(0)
        showWall(index)
        checkAltar()
    }

    private fun shadeKilled(event: NpcKilledEvent) {
        val ids = setOf(event.npc.type.id, event.npc.visType.id)
        if (SmNpcs.loar_shade.id !in ids && SmNpcs.loar_shadow.id !in ids) return
        val player = event.hero
        if (player.uid.packed !in atTemple || !near(player)) return
        // Wiki: 2% sanctity per Loar Shade killed at the temple.
        addSanctity(player, KILL_SANCTITY)
        hud(player)
    }

    /* The altar */

    private suspend fun ProtectedAccess.lightAltar() {
        if (altar != ALTAR_UNLIT) return
        if (!player.hasTool(SmObjs.tinderbox)) {
            mes("You need a tinderbox to light the altar.") // Authored (not Wiki).
            return
        }
        if (stat(stats.firemaking) < FIREMAKING_LEVEL) {
            mes("You need a Firemaking level of $FIREMAKING_LEVEL to light the altar.") // Authored (not Wiki).
            return
        }
        if (sanctityOf(player) <= 0) {
            mes("You need to help repair the temple before you can light the altar.") // Authored (not Wiki).
            return
        }
        enterTemple(player)
        anim(SmSeqs.light)
        delay(LIGHT_DELAY)
        if (altar != ALTAR_UNLIT) return
        altar = ALTAR_LIT
        litUntil = clock.cycle + LIT_TICKS
        showAltar()
    }

    private suspend fun ProtectedAccess.useAltar() {
        when {
            SmObjs.olive_oil.any { carries(it) } -> sanctifyOil()
            SmObjs.serum207.any { carries(it) } -> sanctifySerum()
            else -> mes("You have nothing to sanctify.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.sanctifyOil() {
        enterTemple(player)
        if (sanctityOf(player) < OIL_MIN_SANCTITY) {
            mes("You need at least 10% sanctity to sanctify the oil.") // Authored (not Wiki).
            return
        }
        var made = 0
        // Wiki: it carries on through the inventory's vials.
        for (doses in SmObjs.olive_oil.indices.reversed()) {
            while (altar == ALTAR_LIT && carries(SmObjs.olive_oil[doses])) {
                val cost = OIL_SANCTITY_PER_DOSE * (doses + 1)
                if (sanctityOf(player) < OIL_MIN_SANCTITY || sanctityOf(player) < cost) break
                anim(SmSeqs.take)
                invDel(inv, SmObjs.olive_oil[doses])
                invAdd(inv, SmObjs.sacred_oil[doses])
                spendSanctity(player, cost)
                made++
                hud(player)
                weakDelay(1)
            }
        }
        if (made == 0) return
        mes("You carefully sanctify the oil in the sacred flame.") // Wiki {{mes}}
        if (player.questState(SHADES_OF_MORTTON) in TEMPLE..REPAIRED) player.setQuestState(SHADES_OF_MORTTON, SACRED)
    }

    private suspend fun ProtectedAccess.sanctifySerum() {
        enterTemple(player)
        if (stat(stats.herblore) < SERUM_LEVEL) {
            mes("You need a Herblore level of $SERUM_LEVEL to do that.") // Authored (not Wiki).
            return
        }
        if (sanctityOf(player) < SERUM_MIN_SANCTITY) {
            mes("You need at least 20% sanctity to sanctify the serum.") // Authored (not Wiki).
            return
        }
        var made = 0
        for (doses in SmObjs.serum207.indices.reversed()) {
            while (altar == ALTAR_LIT && carries(SmObjs.serum207[doses])) {
                val cost = SERUM_SANCTITY_PER_DOSE * (doses + 1)
                if (sanctityOf(player) < SERUM_MIN_SANCTITY || sanctityOf(player) < cost) break
                anim(SmSeqs.take)
                invDel(inv, SmObjs.serum207[doses])
                invAdd(inv, SmObjs.serum208[doses])
                spendSanctity(player, cost)
                made++
                hud(player)
                weakDelay(1)
            }
        }
        if (made > 0) mes("You carefully sanctify the serum in the sacred flame.") // Authored (not Wiki).
    }

    /* The Flamtaer bag (custom varp `mortton_bag`) */

    private data class Bag(val timber: Int, val bricks: Int, val paste: Int)

    private fun ProtectedAccess.bagContents(): Bag {
        if (!carries(SmObjs.flamtaer_bag)) return Bag(0, 0, 0)
        val packed = player.vars[SmVarps.bag]
        return Bag(packed and 0x3F, (packed shr 6) and 0x3F, (packed shr 12) and 0x1FF)
    }

    private fun ProtectedAccess.setBag(bag: Bag) {
        if (!carries(SmObjs.flamtaer_bag)) return
        val packed = bag.timber or (bag.bricks shl 6) or (bag.paste shl 12)
        VarPlayerIntMapSetter.set(player, SmVarps.bag, packed)
    }

    private fun ProtectedAccess.fillBag(only: ObjType?) {
        if (only == SmObjs.plank || (only == null && carries(SmObjs.plank) && !carries(SmObjs.timber))) {
            mes("The bag takes timber beams, not planks.") // Wiki (trivia)
            if (only == SmObjs.plank) return
        }
        var bag = bagContents()
        if (only == null || only == SmObjs.timber) {
            val n = min(invTotal(inv, SmObjs.timber), BAG_TIMBER - bag.timber)
            if (n > 0) {
                invDel(inv, SmObjs.timber, n)
                bag = bag.copy(timber = bag.timber + n)
            }
        }
        if (only == null || only == SmObjs.brick) {
            val n = min(invTotal(inv, SmObjs.brick), BAG_BRICKS - bag.bricks)
            if (n > 0) {
                invDel(inv, SmObjs.brick, n)
                bag = bag.copy(bricks = bag.bricks + n)
            }
        }
        if (only == null || only == SmObjs.paste) {
            val n = min(invTotal(inv, SmObjs.paste), BAG_PASTE - bag.paste)
            if (n > 0) {
                invDel(inv, SmObjs.paste, n)
                bag = bag.copy(paste = bag.paste + n)
            }
        }
        setBag(bag)
        checkBag()
    }

    private fun ProtectedAccess.checkBag() {
        val bag = bagContents()
        // Authored (not Wiki): the bag's contents.
        mes("The bag contains ${bag.timber} timber beams, ${bag.bricks} limestone bricks and ${bag.paste} swamp paste.")
    }

    private fun ProtectedAccess.emptyBag() {
        var bag = bagContents()
        val paste = bag.paste
        if (paste > 0 && invAdd(inv, SmObjs.paste, paste).success) bag = bag.copy(paste = 0)
        val timber = min(bag.timber, inv.freeSpace())
        if (timber > 0) {
            invAdd(inv, SmObjs.timber, timber)
            bag = bag.copy(timber = bag.timber - timber)
        }
        val bricks = min(bag.bricks, inv.freeSpace())
        if (bricks > 0) {
            invAdd(inv, SmObjs.brick, bricks)
            bag = bag.copy(bricks = bag.bricks - bricks)
        }
        setBag(bag)
        checkBag()
    }

    private class Wall(val coords: CoordGrid, val corner: Boolean)

    private companion object {
        /** Rev 243 map (loc decode): the temple north-east of Mort'ton. */
        val ALTAR = CoordGrid(3506, 3316, 0)
        val WALLS =
            listOf(
                Wall(CoordGrid(3504, 3315, 0), corner = false),
                Wall(CoordGrid(3504, 3316, 0), corner = false),
                Wall(CoordGrid(3504, 3317, 0), corner = false),
                Wall(CoordGrid(3505, 3314, 0), corner = false),
                Wall(CoordGrid(3505, 3318, 0), corner = false),
                Wall(CoordGrid(3506, 3318, 0), corner = false),
                Wall(CoordGrid(3507, 3314, 0), corner = false),
                Wall(CoordGrid(3507, 3318, 0), corner = false),
                Wall(CoordGrid(3508, 3315, 0), corner = false),
                Wall(CoordGrid(3508, 3316, 0), corner = false),
                Wall(CoordGrid(3508, 3317, 0), corner = false),
                Wall(CoordGrid(3504, 3314, 0), corner = true),
                Wall(CoordGrid(3504, 3318, 0), corner = true),
                Wall(CoordGrid(3508, 3314, 0), corner = true),
                Wall(CoordGrid(3508, 3318, 0), corner = true),
            )

        const val MAX_LEVEL = 10
        const val CRAFTING_LEVEL = 20
        const val FIREMAKING_LEVEL = 5
        const val SERUM_LEVEL = 15
        const val SLOW_DELAY = 4
        const val FAST_DELAY = 2
        const val LIGHT_DELAY = 2
        const val TICK_INTERVAL = 5
        const val TEMPLE_RADIUS = 20

        /* Tenths of a percent. */
        const val MAX_RESOURCES = 1000
        const val SET_RESOURCES = 50
        const val PASTE_PER_SET = 5
        const val REPAIR_COST = 5
        const val REPAIR_STEP = 4
        const val REPAIR_SANCTITY = 25
        const val REPAIR_XP = 8.0
        const val MAX_SANCTITY = 1000
        const val KILL_SANCTITY = 20
        const val SANCTITY_DECAY = 10
        const val SANCTITY_DECAY_TICKS = 100
        const val OIL_MIN_SANCTITY = 100
        const val OIL_SANCTITY_PER_DOSE = 9
        const val SERUM_MIN_SANCTITY = 200
        const val SERUM_SANCTITY_PER_DOSE = 50

        const val DECAY_TICKS = 30
        const val DECAY_STEP = 2
        const val ALTAR_REPAIRED = 100
        const val ALTAR_BREAKS = 50
        const val LIT_TICKS = 500

        const val ALTAR_BROKEN = 0
        const val ALTAR_UNLIT = 1
        const val ALTAR_LIT = 2

        const val BAG_TIMBER = 60
        const val BAG_BRICKS = 60
        const val BAG_PASTE = 500
    }
}
