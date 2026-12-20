package org.rsmod.content.quests.playthrough

import org.rsmod.api.game.process.npc.UnhandledNpcQueues
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope

/**
 * Plays [playthrough] in strict mode with only its own scripts, not every script the live server loads as
 * [runPlaythrough] does: a world in a tenth of a second instead of a second and a half.
 *
 * Only for tests of the runner's own rules, with a stand-in script that does what a live one might. A quest's
 * strict run, or a test that needs a real login script, needs the full world.
 */
internal fun GameTestState.runSmallStrict(playthrough: Playthrough, setup: GameTestScope.() -> Unit = {}) {
    check(PlaythroughMode.strict) { "set PlaythroughMode.strict first" }
    resetQuestTalk()
    val mapLocs = realMapLocs()
    val realCollision = realCollision()
    val scripts = (playthrough.scripts + INV_U_BRIDGES).toSet().toTypedArray()
    UnhandledNpcQueues.strict = true
    runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
        PlaythroughMode.strictScope = "small: ${scripts.size} scripts"
        PlaythroughTypes.varBits = deps.varBitTypes
        PlaythroughTypes.varps = deps.varpTypes
        setup()
        try {
            PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
        } finally {
            UnhandledNpcQueues.strict = false
            characterDatabase.close()
        }
    }
}
