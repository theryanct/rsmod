package org.rsmod.content.quests.playthrough

/**
 * After a fight with a boss who really hits: the player eats until full, up to 100 hitpoints. Every login heals a hurt player
 * by one (rsmod-backlog#1203), which strict would take for a loss. Only strict's world has the real food; the other waits
 * instead, with as many steps: strict counts its progress against them.
 */
internal fun PlaythroughBuilder.eatUntilFull() {
    give("shark", 5)
    repeat(5) {
        if (PlaythroughMode.strict) heldOp("shark", "Eat") else idle(1)
        idle(4)
    }
}
