package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BOB_ESCAPED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.LEADERS_GATHERED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.MEETING_DONE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.RECRUIT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.TO_THE_FLEET
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: "A World United" (Wiki; Quest Helper ds2 155-170):
 * - 155: King Roald gathers his soldiers and sends you to the other leaders (ds2 160);
 * - 160: Brundt, Sir Amik Varze and King Lathas each agree (`ds2_brundt` / `ds2_amik` /
 *   `ds2_lathas` 1, Quest Helper recruitedX); the third one's option moves it on at once (ds2 161,
 *   the `all_recruited` hook): Bob and Jardric wait in Varrock Castle;
 * - 161: the dining room door: the meeting (dialogue + teleports, as the vault), ds2 165;
 * - 165: Bob outside: Galvek must die; to the fleet (ds2 170, Quest Helper takeBoatToUngael).
 *
 * It all plays from the spec (dragon_slayer_ii.toml: the talks, the door, Bob's and Jardric's spawns; the meeting's
 * own chatheads are the door's [interact.speakers]); the other topics and the locked door are DragonSlayerIIHooks'.
 * This script moves an account left at 160 with all three agreed on, and puts Bob (and Jardric before the meeting)
 * back after a relog (the spec's spawns have no login rule); the spec's spawns of them go through [Ds2Company] (hook
 * company_back), which keeps them while the player is online. The tiles below are the spec's, which the playthrough
 * checks.
 *
 * Song of the Elves and Darkness of Hallowvale aren't built: their "completed" branches never
 * hold (King Lathas, not Thoros). Bob and Jardric's spots by the dining room are Quest Helper's
 * (3222,3476); Jardric beside him is authored.
 */
class Ds2Leaders @Inject constructor(private val company: Ds2Company) : PluginScript() {
    override fun ScriptContext.startup() {
        // Bob and Jardric are personal temp npcs and a logout despawns them: put them back by the
        // dining room for a player between the gathering and Bob's word outside, or a relog at 165
        // would strand the quest. An account left at 160 with all three agreed moves on first.
        onPlayerLogin {
            company.gather(player)
            company.bring(player)
        }
    }

    companion object {
        /** Varrock Castle's dining room door (Quest Helper enterVarrockDiningRoom 3222,3479). */
        val DINING_DOOR: CoordGrid = CoordGrid(3222, 3479, 0) // Quest Helper DragonSlayerII.java:962 (3222,3479,0).
        val DINING_ROOM: CoordGrid = CoordGrid(3222, 3480, 0) // Authored: inside the door, by the table.
        val OUTSIDE_DINING: CoordGrid = CoordGrid(3222, 3478, 0) // Authored.
        /** Quest Helper talkToBobAfterDiningRoom. */
        val BOB_AT: CoordGrid = CoordGrid(3222, 3476, 0) // Quest Helper DragonSlayerII.java:963 (3222,3476,0).
        val JARDRIC_AT: CoordGrid = CoordGrid(3224, 3476, 0) // Authored.
        /** The spec's spawn keys and lifetime (dragon_slayer_ii.toml [[spawns]]). */
        const val BOB_KEY: String = "ds2_bob_varrock"
        const val JARDRIC_KEY: String = "ds2_jardric_varrock"
        const val LIFETIME: Int = 6000
    }
}

/** The gathering (160 to 161 once all three leaders agree) and Bob and Jardric by the dining room. */
@Singleton
class Ds2Company @Inject constructor(private val spawns: TempSpawns) {
    /** At 160 with all three agreed (Quest Helper recruitedBrundt / recruitedAmik / recruitedLathas): 161. */
    fun gather(player: Player) {
        if (player.questState(DRAGON_SLAYER_II) != RECRUIT) return
        if (Ds2LeaderVarBits.all.any { player.vars[it] != 1 }) return
        player.setQuestState(DRAGON_SLAYER_II, LEADERS_GATHERED)
        bring(player)
    }

    /**
     * Bob from the gathering to his word outside (161-169); Jardric until the meeting (161-164). Kept: one whose lifetime
     * runs out while the player is still online comes back where he stood (TempSpawns' keep), so a player who doesn't
     * know a relog helps isn't left without him; the spec's despawn (Jardric at 165, Bob at 170) or a logout ends it.
     * One of each: a live one is returned, never a second.
     */
    fun bring(player: Player) {
        val state = player.questState(DRAGON_SLAYER_II)
        if (state !in LEADERS_GATHERED until TO_THE_FLEET) return
        spawns.spawn(player, Ds2Leaders.BOB_KEY, Ds2VaultNpcs.bob, Ds2Leaders.BOB_AT, Ds2Leaders.LIFETIME, keep = true)
        if (state < MEETING_DONE) {
            spawns.spawn(player, Ds2Leaders.JARDRIC_KEY, Ds2VaultNpcs.jardric, Ds2Leaders.JARDRIC_AT, Ds2Leaders.LIFETIME, keep = true)
        }
    }

    /** Bob and Jardric outside the vault after the escape (150), kept the same way until their talk there (155). */
    fun escaped(player: Player) {
        if (player.questState(DRAGON_SLAYER_II) != BOB_ESCAPED) return
        spawns.spawn(player, Ds2Vault.BOB_KEY, Ds2VaultNpcs.bob, Ds2Vault.BOB_OUTSIDE, Ds2Vault.BOB_LIFETIME, keep = true)
        spawns.spawn(player, Ds2Vault.JARDRIC_KEY, Ds2VaultNpcs.jardric, Ds2Vault.JARDRIC_OUTSIDE, Ds2Vault.BOB_LIFETIME, keep = true)
    }
}

internal object Ds2LeaderVarBits : VarBitReferences() {
    val brundt = find("ds2_brundt")
    val amik = find("ds2_amik")
    val lathas = find("ds2_lathas")
    val all: List<VarBitType>
        get() = listOf(brundt, amik, lathas)
}
