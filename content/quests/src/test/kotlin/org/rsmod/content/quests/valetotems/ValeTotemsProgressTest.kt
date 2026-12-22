package org.rsmod.content.quests.valetotems

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Vale Totems' progress numbers mean what Quest Helper's ValeTotems.java says: the step the player does next. The
 * spec (vale_totems.toml) and content/skills/fletching ValeTotems.kt write them; the anchor holds the constants.
 */
class ValeTotemsProgressTest {
    @Test
    fun `vale totems follows quest helper`() =
        pinned(
            "valetotems",
            ValeTotemsMiniquest.CUTSCENE_ENT to "startQuest",
            ValeTotemsMiniquest.CUTSCENE_TOTEM to "startQuest",
            ValeTotemsMiniquest.STARTED to "buildTotemBase",
            ValeTotemsMiniquest.DECORATED to "talkToIsadoraAfterDecoratingTotem",
            ValeTotemsMiniquest.GIFT_LEFT to "claimOffering",
            ValeTotemsMiniquest.CLAIMED to "finishQuest",
        )
}
