@file:Suppress("SpellCheckingInspection", "unused")

package org.rsmod.api.config.refs

import org.rsmod.api.type.refs.interf.InterfaceReferences

typealias interfaces = BaseInterfaces

object BaseInterfaces : InterfaceReferences() {
    val fade_overlay = find("fade_overlay", 9223372035931967580)

    // No identity hash: BankSortEdits (ComponentEditor) adds "Sort" to bankmain:swap_insert.
    val bank_main = find("bankmain")
    val bank_side = find("bankside", 9223372036689025022)
    val bankpin_settings = find("bankpin_settings", 642937557)

    // No identity hashes: BankAnywhereEdits (ComponentEditor) edits their inventory stone, which
    // changes the interface hash too.
    val toplevel = find("toplevel")
    val toplevel_osrs_stretch = find("toplevel_osrs_stretch")
    val toplevel_pre_eoc = find("toplevel_pre_eoc")

    val buff_bar = find("buff_bar", 9223372034871751765)
    val stat_boosts_hud = find("stat_boosts_hud", 1593617132)
    val pvp_icons = find("pvp_icons", 947251801)
    val ehc_worldhop = find("ehc_worldhop", 9223372036687970629)
    val chatbox = find("chatbox", 158496685)
    val popout = find("popout", 9223372036050024336)
    val pm_chat = find("pm_chat", 9223372036709596550)
    val orbs = find("orbs", 9223372035540142161)
    val xp_drops = find("xp_drops", 9223372035590703519)
    val stats = find("stats", 220225682)
    val side_journal = find("side_journal", 9223372034964910410)
    val questlist = find("questlist", 9223372034739161249)
    val inventory = find("inventory", 9223372035777930389)
    val wornitems = find("wornitems", 9223372035153201241)
    val side_channels = find("side_channels", 1832628328)
    val settings_side = find("settings_side", 9223372036583730351)
    val prayerbook = find("prayerbook", 9223372034905333594)
    // No hash: HomeTeleportEdits adds an op to one of its components (changes the hash).
    val magic_spellbook = find("magic_spellbook")
    val friends = find("friends", 149140580)
    /** The tool belt side tab, opened on side9 in place of [friends] (gameframe SideTabs). */
    val tool_belt_side = find("tackle_box_side")
    /** The Companions side tab, opened on side7 in place of [side_channels] (gameframe SideTabs). */
    val companions_side = find("forestry_kit_side")
    val account = find("account", 9223372036126485430)
    val logout = find("logout", 2003439444)
    val emote = find("emote", 1866350332)
    val music = find("music", 9223372035920335337)
    val chatchannel_current = find("chatchannel_current", 555490233)
    val worldswitcher = find("worldswitcher", 770239458)
    val combat_interface = find("combat_interface", 1082359079)
    val hpbar_hud = find("hpbar_hud", 9223372034981067160)

    val account_summary_sidepanel = find("account_summary_sidepanel", 1142196774)
    val area_task = find("area_task", 1628778927)

    val chat_right = find("chat_right", 1128178504)
    val chat_left = find("chat_left", 430345552)
    val chatmenu = find("chatmenu", 151753214)
    val messagebox = find("messagebox", 1781919053)
    val obj_dialogue = find("objectbox", 1639203600)
    val double_obj_dialogue = find("objectbox_double", 9223372035376440778)
    val destroy_obj_dialogue = find("confirmdestroy", 923450919)
    val menu = find("menu", 130230041)

    val popupoverlay = find("popupoverlay", 9223372035707796330)
    val ge_collection_box = find("ge_collect", 9223372036801773648)
    val ca_overview = find("ca_overview", 9223372035062537910)
    val collection = find("collection", 9223372034947885929)
    val bond_main = find("bond_main", 1031942908)
    val poh_options = find("poh_options", 2121095449)
    val settings = find("settings", 1605189305)
    val levelup_display = find("levelup_display")
}
