package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BOB_ESCAPED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: "The Ultimate Weapon" (Wiki; Quest Helper ds2 135-150):
 * - 135: the dragon key into the Ancient Doors under Lithkren (the cache multiloc shows
 *   `_unlockable` at 135 and `_complete`, "Enter", from 136): ds2 140;
 * - 140: through the doors to the vault; Dallas starts the scene ("Talking to either in the
 *   vault"). By decision (12-09), long cutscenes are dialogue + teleports: the vault half runs to
 *   Bob's "We'd better go!", then you're outside with Bob (ds2 150, Dallas is dead);
 * - 150: Bob and Jardric outside (the rest of the scene): ds2 155, see King Roald.
 *
 * The doors, the talks (the scene split by `until` / `from`) and Bob's and Jardric's spawns are the spec's
 * (dragon_slayer_ii.toml: its tele and spawn tiles are the ones below, which the playthrough checks). This script
 * puts Bob and Jardric back after a relog (the spec's spawns have no login rule).
 *
 * The vault and outside landing tiles aren't on the Wiki: authored, flagged for the checker.
 */
class Ds2Vault @Inject constructor(private val spawns: TempSpawns) : PluginScript() {
    override fun ScriptContext.startup() {
        // Bob and Jardric are personal temp npcs and a logout despawns them: put them back by the
        // doors for a player who is still at ds2 150, or they would be stranded.
        onPlayerLogin { if (player.questState(DRAGON_SLAYER_II) == BOB_ESCAPED) spawnEscaped(player) }
    }

    private fun spawnEscaped(player: Player) {
        spawns.spawn(player, BOB_KEY, Ds2VaultNpcs.bob, BOB_OUTSIDE, BOB_LIFETIME)
        spawns.spawn(player, JARDRIC_KEY, Ds2VaultNpcs.jardric, JARDRIC_OUTSIDE, BOB_LIFETIME)
    }

    companion object {
        /** Inside the vault's door (ds2_lithkren_vault_door 1565,5058). Authored. */
        val VAULT_ENTRY: CoordGrid = CoordGrid(1566, 5060, 0) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        /** South of the Ancient Doors (3550,10425), where Dallas waits. Authored. */
        val OUTSIDE_DOORS: CoordGrid = CoordGrid(3551, 10422, 0) // Beside Quest Helper DragonSlayerII.java:937 (3550,10425,0); the exact tile is authored, off by 4 tiles (Manhattan).
        /** Outside after the escape, by Bob (Quest Helper talkToBobAfterRelease 3548,10480). */
        val ESCAPED_TO: CoordGrid = CoordGrid(3548, 10478, 0) // Beside Quest Helper DragonSlayerII.java:942 (3548,10480,0); the exact tile is authored, off by 2 tiles (Manhattan).
        val BOB_OUTSIDE: CoordGrid = CoordGrid(3548, 10480, 0) // Quest Helper DragonSlayerII.java:942 (3548,10480,0).
        val JARDRIC_OUTSIDE: CoordGrid = CoordGrid(3550, 10480, 0) // Authored.
        /** The spec's spawn keys (dragon_slayer_ii.toml [[spawns]]). */
        const val BOB_KEY = "ds2_bob_escaped"
        const val JARDRIC_KEY = "ds2_jardric_escaped"
        const val BOB_LIFETIME = 100_000
    }
}

internal object Ds2VaultNpcs : NpcReferences() {
    val bob = find("death_growncat_black_child")
    val jardric = find("jardric_lithkren")
}
