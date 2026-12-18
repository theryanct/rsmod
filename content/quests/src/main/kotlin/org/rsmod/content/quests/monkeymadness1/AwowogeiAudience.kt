package org.rsmod.content.quests.monkeymadness1

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess

/**
 * Awowogei's throne and his Elder Guard are Monkey Madness I's; after it, one later quest may claim
 * them (Recipe for Disaster: Freeing King Awowogei). While its claim holds, the guard lets a
 * disguised player in and the throne's Talk-to runs that quest's conversation. Monkey Madness I
 * asks only once it is complete. Per world (injected), so test worlds don't share it.
 */
@Singleton
class AwowogeiAudience @Inject constructor() {
    private var claims: (ProtectedAccess.() -> Boolean)? = null
    private var talk: (suspend ProtectedAccess.() -> Unit)? = null

    fun register(claims: ProtectedAccess.() -> Boolean, talk: suspend ProtectedAccess.() -> Unit) {
        check(this.claims == null) { "Awowogei's audience is already claimed by another quest" }
        this.claims = claims
        this.talk = talk
    }

    internal fun claimed(access: ProtectedAccess): Boolean = claims?.invoke(access) == true

    internal suspend fun talk(access: ProtectedAccess) {
        talk?.invoke(access)
    }
}
