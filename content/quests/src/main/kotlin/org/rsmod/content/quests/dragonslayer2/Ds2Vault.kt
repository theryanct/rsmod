package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BOB_ESCAPED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DOORS_OPEN
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEY_FORGED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.SEE_ROALD
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: "The Ultimate Weapon" (Wiki; Quest Helper ds2 135-150):
 * - 135: the dragon key into the Ancient Doors under Lithkren (the cache multiloc shows
 *   `_unlockable` at 135 and `_complete`, "Enter", from 136): ds2 140;
 * - 140: through the doors to the vault; Dallas starts the scene ("Talking to either in the
 *   vault"). Ryan's call (12-09): long cutscenes are dialogue + teleports: the vault half runs to
 *   Bob's "We'd better go!", then you're outside with Bob (ds2 150, Dallas is dead);
 * - 150: Bob and Jardric outside (the rest of the scene): ds2 155, see King Roald.
 *
 * The vault and outside landing tiles aren't on the Wiki: authored, flagged for the checker.
 */
class Ds2Vault
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val speakers by lazy {
        mapOf(
            "Dallas Jones" to Ds2VaultNpcs.dallas,
            "Bob" to Ds2VaultNpcs.bob,
            "Both" to Ds2VaultNpcs.bob,
            "Mysterious Voice" to Ds2VaultNpcs.dragonkin,
            "Dragonkin" to Ds2VaultNpcs.dragonkin,
            "Zorgoth" to Ds2VaultNpcs.zorgoth,
            "Jardric" to Ds2VaultNpcs.jardric,
        )
    }

    override fun ScriptContext.startup() {
        check(onLocOpLabel(locTypes, Ds2VaultLocs.doors_unlockable, "Unlock") { unlockDoors() }) { "DS2: Ancient Doors have no 'Unlock' op" }
        onOpLocU(Ds2VaultLocs.doors_unlockable, Ds2VaultObjs.dragon_key) { unlockDoors() }
        check(onLocOpLabel(locTypes, Ds2VaultLocs.doors_open, "Enter") { enterVault() }) { "DS2: Ancient Doors have no 'Enter' op" }
        check(onLocOpLabel(locTypes, Ds2VaultLocs.vault_door, "Enter") { telejump(OUTSIDE_DOORS) }) { "DS2: vault door has no 'Enter' op" }
        // Bob and Jardric are personal temp npcs and a logout despawns them: put them back by the
        // doors for a player who is still at ds2 150, or they would be stranded.
        onPlayerLogin { if (player.questState(DRAGON_SLAYER_II) == BOB_ESCAPED) spawnEscaped(player) }
        with(QuestTalk) {
            register(npcTypes, Ds2VaultNpcs.dallas, DRAGON_SLAYER_II, wants = { ds2 in DOORS_OPEN until BOB_ESCAPED }) {
                vaultScene(it)
            }
            for (npc in listOf(Ds2VaultNpcs.bob, Ds2VaultNpcs.jardric)) {
                register(npcTypes, npc, DRAGON_SLAYER_II, wants = { ds2 == BOB_ESCAPED }) { outside(it) }
            }
        }
    }

    private fun ProtectedAccess.unlockDoors() {
        if (ds2 != KEY_FORGED || !carries(Ds2VaultObjs.dragon_key)) {
            mes("You need the dragon key to open these doors.") // Authored (not Wiki).
            return
        }
        // Wiki: "place the key into it" (the key stays in the doors).
        invDel(inv, Ds2VaultObjs.dragon_key, count = 1)
        player.setQuestState(DRAGON_SLAYER_II, DOORS_OPEN)
        mes("You place the key into the doors. They slowly grind open.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.enterVault() {
        if (ds2 < DOORS_OPEN) return
        telejump(VAULT_ENTRY)
    }

    /** "Talking to either in the vault", to Bob's "We'd better go!"; then outside, Dallas lost. */
    private suspend fun ProtectedAccess.vaultScene(npc: Npc) {
        val (inside, _) = split()
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, inside) }
        if (ds2 !in DOORS_OPEN until BOB_ESCAPED) return
        player.setQuestState(DRAGON_SLAYER_II, BOB_ESCAPED)
        telejump(ESCAPED_TO)
        spawnEscaped(player)
    }

    private fun spawnEscaped(player: Player) {
        spawns.spawn(player, BOB_KEY, Ds2VaultNpcs.bob, BOB_OUTSIDE, BOB_LIFETIME)
        spawns.spawn(player, JARDRIC_KEY, Ds2VaultNpcs.jardric, JARDRIC_OUTSIDE, BOB_LIFETIME)
    }

    /** Outside: Jardric, then Bob and Jardric depart for help (ds2 155). */
    private suspend fun ProtectedAccess.outside(npc: Npc) {
        val (_, rest) = split()
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, rest) }
        if (ds2 != BOB_ESCAPED) return
        player.setQuestState(DRAGON_SLAYER_II, SEE_ROALD)
        spawns.despawn(player, BOB_KEY)
        spawns.despawn(player, JARDRIC_KEY)
    }

    private fun split(): Pair<List<Node>, List<Node>> {
        val nodes = dialogue.section("Talking to either in the vault")
        val go = nodes.indexOfFirst { it is Node.Line && it.speaker == "Bob" && it.text == "We'd better go!" }
        check(go >= 0) { "DS2: no \"We'd better go!\" in the vault scene" }
        return nodes.take(go + 1) to nodes.drop(go + 1)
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
        private const val BOB_KEY = "ds2_bob_escaped"
        private const val JARDRIC_KEY = "ds2_jardric_escaped"
        private const val BOB_LIFETIME = 100_000
    }
}

internal object Ds2VaultLocs : LocReferences() {
    val doors_unlockable = find("ds2_lithkren_dungeon_vault_door_unlockable")
    val doors_open = find("ds2_lithkren_dungeon_vault_door_complete")
    val vault_door = find("ds2_lithkren_vault_door")
}

internal object Ds2VaultNpcs : NpcReferences() {
    val dallas = find("dallas_jones_vault")
    val bob = find("death_growncat_black_child")
    val dragonkin = find("zorgoth_cutscene")
    val zorgoth = find("zorgoth_vault")
    val jardric = find("jardric_lithkren")
}

internal object Ds2VaultObjs : ObjReferences() {
    val dragon_key = find("dragonkin_key")
}
