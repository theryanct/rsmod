package org.rsmod.api.server.config

/**
 * The defaults are for a config file that leaves a field out (rsmod-backlog#314): such a file
 * loads with them instead of failing the boot.
 */
public data class ServerConfig(
    val realm: String = DEFAULT_REALM,
    val world: Int = DEFAULT_WORLD,
    val firstLaunch: Boolean = false,
) {
    override fun toString(): String = "ServerConfig(realm='$realm', world=$world)"

    public companion object {
        public const val DEFAULT_REALM: String = "dev"
        public const val DEFAULT_WORLD: Int = 1
    }
}
