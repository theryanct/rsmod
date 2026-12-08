package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The treasure room's chest (Wiki "Treasure space", "Wooden crate", "Oak chest", ...): it holds the
 * dungeon's prize in coins, up to the chest's cap (10,000 / 20,000 / 50,000 / 75,000 / 100,000),
 * and treasure can only be added five minutes after the chest is built. Open shows the open chest;
 * Search on it lets the owner add or take back coins. Guests can't visit here, so the prize is only
 * ever the owner's own coins.
 */
class PohTreasureChest @Inject constructor(private val locRepo: LocRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        for (chest in TreasureChest.entries) {
            val (closed, open) = TreasureChestLocs.pairs.getValue(chest)
            onOpLoc1(closed) { locRepo.change(it.loc, open, PERMANENT) }
            onOpLoc1(open) { search(it.loc, chest, closed) }
        }
    }

    private suspend fun ProtectedAccess.search(
        loc: BoundLocInfo,
        chest: TreasureChest,
        closed: LocType,
    ) {
        val stored = player.vars[ConstructionVarps.treasure_coins]
        val choices = buildList {
            if (stored > 0) add("Take the treasure ($stored coins).")
            add("Add treasure.")
            add("Close the chest.")
        }
        val picked =
            choices.getOrNull(
                menu("The chest holds ${coins(stored)}.", hotkeys = true, choices = choices)
            ) // Authored.
        when {
            picked == null -> return
            picked.startsWith("Take") -> take(stored)
            picked.startsWith("Add") -> add(chest, stored)
            else -> locRepo.change(loc, closed, PERMANENT)
        }
    }

    private fun ProtectedAccess.take(stored: Int) {
        if (invAdd(inv, TreasureChestObjs.coins, stored).failure) {
            mes("You don't have room to take the treasure.") // Authored (not Wiki).
            return
        }
        VarPlayerIntMapSetter.set(player, ConstructionVarps.treasure_coins, 0)
        mes("You take ${coins(stored)} from the chest.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.add(chest: TreasureChest, stored: Int) {
        val wait = WAIT_MINUTES - (nowMinutes() - player.vars[ConstructionVarps.treasure_built_at])
        if (wait > 0) {
            // Wiki: "A player must wait five minutes before adding treasure to their chest."
            mes(
                "You must wait ${if (wait == 1) "a minute" else "$wait minutes"} before adding treasure to this chest."
            ) // Authored wording.
            return
        }
        val room = chest.capacity - stored
        if (room <= 0) {
            mes("The chest can't hold any more treasure.") // Authored (not Wiki).
            return
        }
        val carried = invTotal(inv, TreasureChestObjs.coins)
        if (carried == 0) {
            mes("You have no coins to put in the chest.") // Authored (not Wiki).
            return
        }
        val count = minOf(countDialog(), room, carried)
        if (count <= 0) return
        if (invDel(inv, TreasureChestObjs.coins, count).failure) return
        VarPlayerIntMapSetter.set(player, ConstructionVarps.treasure_coins, stored + count)
        mes("You put ${coins(count)} in the chest.") // Authored (not Wiki).
    }

    private fun coins(count: Int): String = if (count == 1) "1 coin" else "%,d coins".format(count)

    companion object {
        const val WAIT_MINUTES = 5
        private const val PERMANENT = Int.MAX_VALUE

        /** Minutes since the epoch: the wait survives logout and restarts. */
        fun nowMinutes(): Int = (System.currentTimeMillis() / 60_000L).toInt()

        /** A new chest starts its five-minute wait; called when one is built. */
        fun onBuilt(player: Player) {
            VarPlayerIntMapSetter.set(player, ConstructionVarps.treasure_built_at, nowMinutes())
        }
    }
}

/** The treasure space's chests in tier order, with their coin caps (Wiki). */
internal enum class TreasureChest(val closed: String, val open: String, val capacity: Int) {
    Crate("poh_treasure_woodencrate", "poh_treasure_openwoodencrate", 10_000),
    Oak("poh_treasure_oak_chest", "poh_treasure_oak_openchest", 20_000),
    Teak("poh_treasure_teak_chest", "poh_treasure_teak_openchest", 50_000),
    Mahogany("poh_treasure_mag_chest", "poh_treasure_mag_openchest", 75_000),
    Magic("poh_treasure_magic_chest", "poh_treasure_magic_openchest", 100_000),
}

internal object TreasureChestLocs : LocReferences() {
    val pairs: Map<TreasureChest, Pair<LocType, LocType>> =
        TreasureChest.entries.associateWith { find(it.closed) to find(it.open) }
}

internal object TreasureChestObjs : ObjReferences() {
    val coins = find("coins")
}
