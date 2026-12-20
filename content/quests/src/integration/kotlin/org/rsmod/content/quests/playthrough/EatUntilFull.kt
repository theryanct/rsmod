package org.rsmod.content.quests.playthrough

/**
 * After a fight with a boss who really hits: the player eats until full, up to 100 hitpoints. Strict only: that world has the
 * real food. Every login heals a hurt player by one (rsmod-backlog#1203), which strict would take for a loss.
 */
internal fun PlaythroughBuilder.eatUntilFull() {
    if (!PlaythroughMode.strict) return
    give("shark", 5)
    repeat(5) {
        heldOp("shark", "Eat")
        idle(4)
    }
}
