package org.rsmod.content.quests.dttd

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.skills.thieving.ThievingHooks
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The H.A.M. Storerooms after Death to the Dorgeshuun (OSRS Wiki: H.A.M. Storerooms, Small chest,
 * Door (H.A.M. Storerooms), Guard (H.A.M. Storerooms)); all of it locked until the quest is done.
 * - Five post-quest guards (`dttd_ham_guard_N_postquest`, Wiki LocLine posts) stand per player while
 *   they are down there: [HamStoreroomGuards], called by the quest's ladder/trapdoor and login.
 *   Pickpocketing them (20 Thieving, keys 1/10 each) is Thieving's (thieving_extra.tsv).
 * - The four room doors: Open is locked; Pick-lock needs 23 Thieving, Wiki chart 10/254 (60/300 with
 *   a lockpick), 3.8 xp, 0.5 xp on a failure.
 * - The small chests: Open uses up the room's key (`dttd_key_N` opens `dttd_ham_chest_N`: SW bronze,
 *   NE iron, NW silver, SE and the north room steel) for one roll of the Wiki's 150-weight table.
 */
class HamStorerooms
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, HamLocs.door, "Open") { mes("The door is locked.") } // Authored (not Wiki).
        onLocOpLabel(locTypes, HamLocs.door, "Pick-lock") { pickDoor(it) }
        for ((i, chest) in HamLocs.chests.withIndex()) {
            onLocOpLabel(locTypes, chest, "Open") { openChest(it, HamObjs.keys[i], HamObjs.KEY_METALS[i]) }
        }
    }

    private suspend fun ProtectedAccess.pickDoor(door: BoundLocInfo) {
        if (!player.isQuestComplete(DTTD)) {
            mes("The door is locked.") // Authored (not Wiki): the rooms come with the quest's end.
            return
        }
        if (player.thievingLvl < DOOR_LEVEL) {
            mes("You need a Thieving level of $DOOR_LEVEL to pick this lock.") // Authored (not Wiki).
            return
        }
        mes("You attempt to pick the lock.") // Authored (not Wiki).
        delay(PICK_TICKS)
        val lockpick = invTotal(inv, HamObjs.lockpick) > 0
        val picked =
            with(ThievingHooks) {
                if (lockpick) thievingRoll(LOCKPICK_LOW, LOCKPICK_HIGH) else thievingRoll(DOOR_LOW, DOOR_HIGH)
            }
        if (!picked) {
            statAdvance(stats.thieving, FAIL_XP * xpMods.get(player, stats.thieving))
            mes("You fail to pick the lock.") // Authored (not Wiki).
            return
        }
        statAdvance(stats.thieving, DOOR_XP * xpMods.get(player, stats.thieving))
        mes("You pick the lock on the door.") // Authored (not Wiki).
        telejump(throughDoor(door, player.coords))
    }

    private fun ProtectedAccess.openChest(chest: BoundLocInfo, key: ObjType, metal: String) {
        if (!player.isQuestComplete(DTTD)) {
            mes("The chest is locked.") // Authored (not Wiki): the rooms come with the quest's end.
            return
        }
        if (invTotal(inv, key) == 0) {
            mes("The chest is locked. You need the right key to open it.") // Authored (not Wiki).
            return
        }
        invDel(inv, key, 1)
        mes("Your $metal key breaks in the lock.") // Wiki (Silver/Bronze/Iron/Steel key (H.A.M.)).
        // Wiki "Small chest" has an Open version (cache dttd_ham_chest_open, no ops); how long it
        // stays open is Authored (not Wiki): briefly, as the chest is shared by everyone down there.
        locRepo.change(chest, HamLocs.chest_open, OPEN_TICKS)
        val loot = HamChestLoot.pick(random.of(TOTAL_WEIGHT), coins = random.of(0, MAX_COINS))
        for ((obj, count) in loot) {
            if (obj == HamObjs.coins && count == 0) continue
            invAddOrDrop(objRepo, obj, count)
        }
    }

    /** Through a wall door (shape 0): its tile is one side, the tile past its edge the other. */
    private fun throughDoor(door: BoundLocInfo, from: CoordGrid): CoordGrid {
        val (dx, dz) =
            when (door.entity.angle) {
                0 -> -1 to 0
                1 -> 0 to 1
                2 -> 1 to 0
                else -> 0 to -1
            }
        val beyond = door.coords.translate(dx, dz)
        return if (from.chebyshevDistance(door.coords) <= from.chebyshevDistance(beyond)) beyond else door.coords
    }

    public companion object {
        const val DOOR_LEVEL = 23
        const val DOOR_XP = 3.8
        const val FAIL_XP = 0.5
        const val DOOR_LOW = 10
        const val DOOR_HIGH = 254
        const val LOCKPICK_LOW = 60
        const val LOCKPICK_HIGH = 300
        const val TOTAL_WEIGHT = 150
        const val MAX_COINS = 99
        private const val PICK_TICKS = 2
        private const val OPEN_TICKS = 3
    }
}

/** The post-quest guards, per player while they are in the storerooms (no shared spawn). */
class HamStoreroomGuards @Inject constructor(private val spawns: TempSpawns) {
    fun spawn(player: Player) {
        if (!player.isQuestComplete(DTTD)) return
        for ((i, post) in POSTS.withIndex()) {
            spawns.spawn(player, key(i), HamNpcs.guards[i], post, DeathToTheDorgeshuun.GUARD_LIFETIME)
        }
    }

    fun despawn(player: Player) {
        for (i in POSTS.indices) spawns.despawn(player, key(i))
    }

    private fun key(i: Int) = "dttd_ham_postquest_guard_$i"

    private companion object {
        /** Wiki LocLine (Guard (H.A.M. Storerooms)). */
        val POSTS =
            listOf(
                CoordGrid(2566, 5189, 0),
                CoordGrid(2566, 5201, 0),
                CoordGrid(2567, 5195, 0),
                CoordGrid(2567, 5202, 0),
                CoordGrid(2577, 5201, 0),
            )
    }
}

/** Small chest (Wiki Rewards): 20 possibilities out of 150; each gives all its items at once. */
internal object HamChestLoot {
    private val table: List<Pair<Int, List<Pair<ObjType, Int>>>> by lazy {
        val o = HamObjs
        listOf(
            75 to listOf(o.coins to -1),
            6 to listOf(o.sapphire_necklace to 1),
            2 to listOf(o.diamond to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1, o.sapphire_ring to 1),
            3 to listOf(o.ruby_necklace to 1),
            5 to listOf(o.gold_ring to 1),
            6 to listOf(o.sapphire_amulet to 1, o.sapphire_necklace to 1, o.sapphire_ring to 1),
            4 to listOf(o.emerald_ring to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1),
            6 to listOf(o.sapphire_amulet to 1, o.sapphire_necklace to 1),
            2 to listOf(o.diamond_necklace to 1),
            5 to listOf(o.gold_amulet to 1),
            2 to listOf(o.diamond_ring to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1),
            5 to listOf(o.sapphire to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1, o.sapphire_ring to 1),
            4 to listOf(o.emerald_necklace to 1),
            4 to listOf(o.emerald_amulet to 1, o.sapphire_necklace to 1),
            6 to listOf(o.gold_necklace to 1),
            2 to listOf(o.diamond_amulet to 1, o.sapphire_necklace to 1),
            3 to listOf(o.ruby to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1, o.sapphire_ring to 1),
            3 to listOf(o.ruby_ring to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1),
            3 to listOf(o.ruby_amulet to 1, o.sapphire_necklace to 1),
            4 to listOf(o.emerald to 1, o.sapphire_amulet to 1, o.sapphire_necklace to 1, o.sapphire_ring to 1),
        )
    }

    val totalWeight: Int
        get() = table.sumOf { it.first }

    /** The possibility at [roll] (0 until 150); its coins (-1 in the table) are [coins] (Wiki 0-99). */
    fun pick(roll: Int, coins: Int): List<Pair<ObjType, Int>> {
        var left = roll
        for ((weight, items) in table) {
            if (left < weight) return items.map { (obj, n) -> obj to if (n < 0) coins else n }
            left -= weight
        }
        return emptyList()
    }
}

internal object HamLocs : LocReferences() {
    val door = find("dttd_ham_door")
    val chests = listOf(find("dttd_ham_chest_1"), find("dttd_ham_chest_2"), find("dttd_ham_chest_3"), find("dttd_ham_chest_4"))
    val chest_open = find("dttd_ham_chest_open")
}

internal object HamNpcs : NpcReferences() {
    val guards =
        listOf(
            find("dttd_ham_guard_1_postquest"),
            find("dttd_ham_guard_2_postquest"),
            find("dttd_ham_guard_3_postquest"),
            find("dttd_ham_guard_4_postquest"),
            find("dttd_ham_guard_5_postquest"),
        )
}

internal object HamObjs : ObjReferences() {
    /** Steel, bronze, silver, iron: the key for `dttd_ham_chest_N` is `dttd_key_N`. */
    val keys = listOf(find("dttd_key_1"), find("dttd_key_2"), find("dttd_key_3"), find("dttd_key_4"))
    val KEY_METALS = listOf("steel", "bronze", "silver", "iron")
    val lockpick = find("lockpick")
    val coins = find("coins")
    val sapphire = find("sapphire")
    val emerald = find("emerald")
    val ruby = find("ruby")
    val diamond = find("diamond")
    val gold_ring = find("gold_ring")
    val gold_necklace = find("gold_necklace")
    val gold_amulet = find("strung_gold_amulet")
    val sapphire_ring = find("sapphire_ring")
    val sapphire_necklace = find("sapphire_necklace")
    val sapphire_amulet = find("strung_sapphire_amulet")
    val emerald_ring = find("emerald_ring")
    val emerald_necklace = find("emerald_necklace")
    val emerald_amulet = find("strung_emerald_amulet")
    val ruby_ring = find("ruby_ring")
    val ruby_necklace = find("ruby_necklace")
    val ruby_amulet = find("strung_ruby_amulet")
    val diamond_ring = find("diamond_ring")
    val diamond_necklace = find("diamond_necklace")
    val diamond_amulet = find("strung_diamond_amulet")
}
