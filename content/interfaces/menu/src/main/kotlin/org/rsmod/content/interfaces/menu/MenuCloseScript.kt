package org.rsmod.content.interfaces.menu

import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.script.onIfClose
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Restores the chatbox input when an interface that blocked it closes.
 *
 * These interfaces' init/finalise cs2 call `chatdefault_stopinput` (cs2 2157), which sets the
 * client varc `snapshot_open` to 1; only the server's `chatdefault_restoreinput` (cs2 2158) sets it
 * back. Left at 1, the next chatbox input (`meslayer_mode11`, the bank's Search, and other meslayer
 * modes) runs `if_close` first, so the client closes whatever modal is open: building a piece of
 * POH furniture and then searching the bank closed the bank (2026-12-07).
 */
class MenuCloseScript : PluginScript() {
    override fun ScriptContext.startup() {
        onIfClose(interfaces.menu) { player.onMenuClose() }
        for (type in StopInputInterfaces.all) onIfClose(type) { player.restoreInput() }
    }

    private fun Player.onMenuClose() {
        // TODO: It seems there is a state for whether the player has their input blocked off.
        // This can be seen by resuming/selecting a choice in `menu`. This cs2 is usually called
        // _after_ the menu interface is closed. However, when resuming, it will call this cs2
        // _before_ the interface closes and once the interface closes, it will not call
        // `chatdefault_restoreinput` a second time.
        restoreInput()
    }

    private fun Player.restoreInput() {
        ClientScripts.chatDefaultRestoreInput(this)
    }
}

/**
 * Every interface (other than `menu`) whose cs2 calls `chatdefault_stopinput` (osrs-dumps rev 243:
 * menu_new, poh_furniture_creation_finalise, poh_jewellery_box_init, pendant_of_ates_init,
 * number_pad_init, sailing_boat_selection_init, bugreport_init, tutorial_displayname_init,
 * canoe_map_init, chartering_menu_init, fossil_mushtree_init), plus telenexus_teleport: its init
 * (telenexus_teleport_init) calls it through the proc nexus_populate_teleports, so a search of the
 * init scripts missed it. Without the restore the chatbox root keeps no key listener
 * (chatdefault_setonkey(0)), and RuneLite's Key Remapping stops moving the camera with WASD
 * (rsmod-backlog#1088).
 */
object StopInputInterfaces : InterfaceReferences() {
    val all =
        listOf(
            find("menu_new"),
            find("poh_furniture_creation"),
            find("poh_furniture_creation_menu"),
            find("poh_jewellery_box"),
            find("pendant_of_ates"),
            find("number_pad"),
            find("sailing_boat_selection"),
            find("bugreport"),
            find("tutorial_displayname"),
            find("canoe_map_dougne"),
            find("canoe_map_lum"),
            find("chartering_menu_side"),
            find("fossil_mushtrees"),
            find("telenexus_teleport"),
        )
}
