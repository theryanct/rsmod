package org.rsmod.content.interfaces.equipment

import jakarta.inject.Inject
import org.rsmod.api.game.process.npc.mode.NpcPlayerFollowModeProcessor
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.player.output.mes
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.interfaces.equipment.configs.equip_components
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Call follower (OSRS Wiki "Call follower"): every follower the player has out ([FollowerRegistry]:
 * pets, kittens/cats, dogs, quest companions, Mudfoot, thralls) appears on an open tile next to
 * them, the same tile the follower movement uses ([NpcPlayerFollowModeProcessor.callTo]), never the
 * player's own. A follower gone from the world (e.g. after a plane or instance change) is spawned
 * again next to the player. Non-interrupting: it runs straight from the button, not as a
 * protected action.
 * - None: "You do not have a follower."
 * - Under 5 tiles away with a clear walk to the player: "Your follower is already close enough."
 * Not included: the adult dog / Bloodhound clue dig, areas that hide pets.
 */
class EquipmentTabScript
@Inject
constructor(
    private val followers: FollowerRegistry,
    private val followMode: NpcPlayerFollowModeProcessor,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOverlayButton(equip_components.call_follower) { player.callFollower() }
        onPlayerLogin { followers.resync(player) }
        onPlayerLogout { followers.clear(player) }
    }

    private fun Player.callFollower() {
        val entries = followers.followers(this)
        if (entries.isEmpty()) {
            mes("You do not have a follower.")
            return
        }
        var called = false
        for (entry in entries) {
            if (!entry.inWorld) {
                val npc = followers.respawn(this, entry) ?: continue
                followMode.callTo(npc, this)
                called = true
            } else if (followMode.needsCall(entry.npc, this)) {
                if (followMode.callTo(entry.npc, this)) called = true
            }
        }
        if (!called) {
            if (followers.followers(this).isEmpty()) {
                mes("You do not have a follower.")
            } else {
                mes("Your follower is already close enough.")
            }
        }
    }
}
