package org.rsmod.content.interfaces.journal.tab.configs

import org.rsmod.api.type.refs.varp.VarpReferences

typealias journal_varps = JournalVarps

object JournalVarps : VarpReferences() {
    /**
     * The Summary tab's "Collections Logged: N/M" count (client script 3310 reads this varp, 4612,
     * over `collection_count_max`); set by the collection log module.
     */
    val collection_count_highscores = find("collection_count_highscores")
}
