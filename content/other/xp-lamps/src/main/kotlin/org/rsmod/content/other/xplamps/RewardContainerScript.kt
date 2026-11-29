package org.rsmod.content.other.xplamps

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Reward containers opened from the inventory (log: `NOTHING inventory:items op=2 obj=405`, the
 * Big net fishing casket's "Open"). The roll is the OSRS Wiki "Casket" rewards table (out of 128):
 * coins 20-640 (6 x 10), uncut sapphire 32 / emerald 16 / ruby 8 / diamond 2, cosmic talisman 8,
 * loop half and tooth half of key 1 each.
 *
 * The casket's place in the inventory takes the reward (no free slot needed).
 */
class RewardContainerScript
@Inject
constructor(private val objTypes: ObjTypeList, private val rng: GameRandom) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpHeld1(ContainerObjs.casket) { openCasket(it.slot) }
    }

    private class Reward(val weight: Int, val obj: ObjType, val count: Int = 1)

    private fun ProtectedAccess.openCasket(slot: Int) {
        if (inv[slot]?.id != ContainerObjs.casket.id) return
        val reward = roll(CASKET)
        invDel(inv, ContainerObjs.casket, 1, slot = slot)
        invAdd(inv, reward.obj, reward.count)
        val name = objTypes[reward.obj].name.lowercase()
        val what = if (reward.count > 1) "${reward.count} $name" else "${article(name)} $name"
        mes("You open the casket. Inside you find $what.")
    }

    private fun roll(table: List<Reward>): Reward {
        var pick = rng.of(table.sumOf { it.weight })
        for (reward in table) {
            if (pick < reward.weight) return reward
            pick -= reward.weight
        }
        return table.last()
    }

    private fun article(name: String): String = if (name.firstOrNull() in VOWELS) "an" else "a"

    private companion object {
        val VOWELS = setOf('a', 'e', 'i', 'o', 'u')

        val CASKET =
            listOf(
                Reward(10, ContainerObjs.coins, 20),
                Reward(10, ContainerObjs.coins, 40),
                Reward(10, ContainerObjs.coins, 80),
                Reward(10, ContainerObjs.coins, 160),
                Reward(10, ContainerObjs.coins, 320),
                Reward(10, ContainerObjs.coins, 640),
                Reward(32, ContainerObjs.uncut_sapphire),
                Reward(16, ContainerObjs.uncut_emerald),
                Reward(8, ContainerObjs.uncut_ruby),
                Reward(2, ContainerObjs.uncut_diamond),
                Reward(8, ContainerObjs.cosmic_talisman),
                Reward(1, ContainerObjs.loop_half),
                Reward(1, ContainerObjs.tooth_half),
            )
    }
}

internal object ContainerObjs : ObjReferences() {
    val casket = find("casket")
    val coins = find("coins")
    val uncut_sapphire = find("uncut_sapphire")
    val uncut_emerald = find("uncut_emerald")
    val uncut_ruby = find("uncut_ruby")
    val uncut_diamond = find("uncut_diamond")
    val cosmic_talisman = find("cosmic_talisman")
    /** 987: the loop half of the crystal key. */
    val loop_half = find("keyhalf2")
    /** 985: the tooth half of the crystal key. */
    val tooth_half = find("keyhalf1")
}
