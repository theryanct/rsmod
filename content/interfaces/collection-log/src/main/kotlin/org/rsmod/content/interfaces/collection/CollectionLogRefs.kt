package org.rsmod.content.interfaces.collection

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object CollectionLogInvs : InvReferences() {
    /** The client reads a page's obtained objs from here (`inv_total`), 500 slots. */
    val transmit = find("collection_transmit")
}

internal object CollectionLogComponents : ComponentReferences() {
    /** Tab buttons, by tab slot (struct param 684); op1 "View" transmits statically. */
    val tabs =
        listOf(
            find("collection:boss_tab"),
            find("collection:raid_tab"),
            find("collection:clue_tab"),
            find("collection:minigame_tab"),
            find("collection:other_tab"),
        )

    /**
     * Category list backgrounds, by tab slot (struct param 686): the client gives each entry
     * (comsub = index) op1 "Check".
     */
    val lists =
        listOf(
            find("collection:boss_background"),
            find("collection:raid_background"),
            find("collection:clue_background"),
            find("collection:minigame_background"),
            find("collection:other_background"),
        )
}

internal object CollectionLogVarps : VarpReferences() {
    /**
     * What the Summary tab shows as "Collections Logged" (client script 3310 reads 4612, not
     * `collection_count`; Ryan 12-06: 0/1742 with 9 items logged). Same as `collection_count` here.
     */
    val count_highscores = find("collection_count_highscores")

    /** Kill-count lines drawn under the page title (client proc collection_category_count). */
    val category_count = find("collection_category_count")
    val category_count2 = find("collection_category_count2")
    val category_count3 = find("collection_category_count3")

    /** The three lines, in client order (varps 2048, 2941, 2942). */
    val kill_count_lines = listOf(category_count, category_count2, category_count3)

    /**
     * Server varp (65834), one-time login fixes by stage: 1 once the b166 sync's tradeable grants
     * were removed, 2 once Ryan's pre-fix Barrows chest was granted.
     */
    val sync_cleanup = find("clog_sync_cleanup")
}

internal object CollectionLogVarpBuilds : VarpBuilder() {
    init {
        build("clog_sync_cleanup")
    }
}

internal object CollectionLogVarBits : VarBitReferences() {
    /**
     * All Settings "new collection log item" (11959), a bitfield: cs2 5188/5189 toggle bit 0 (chat
     * message, setting 85) and bit 1 (popup, setting 171).
     */
    val option_new_item = find("option_collection_new_item")
}

internal object CollectionLogInterfaces : InterfaceReferences() {
    /** The popup toast; cs2 notification_display_init (3343) fills its title and text. */
    val notification = find("notification_display")
}

internal object CollectionLogTargets : ComponentReferences() {
    val notifications = find("toplevel_osrs_stretch:notifications")
}
