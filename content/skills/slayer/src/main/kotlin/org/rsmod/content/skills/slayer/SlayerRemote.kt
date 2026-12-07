package org.rsmod.content.skills.slayer

import org.rsmod.api.player.protect.ProtectedAccess

/** Remote Slayer: lets the gem ([Slayer]) open the rewards interface owned by [SlayerRewards]. */
internal object SlayerRemote {
    var openRewards: (ProtectedAccess) -> Unit = {}
}
