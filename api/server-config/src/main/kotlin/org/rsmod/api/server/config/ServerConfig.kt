package org.rsmod.api.server.config

public data class ServerConfig(val realm: String, val world: Int, val firstLaunch: Boolean) {
    override fun toString(): String = "ServerConfig(realm='$realm', world=$world)"

    public companion object {
        /** What a server.toml that doesn't exist yet is created with. */
        public const val DEFAULT_REALM: String = "dev"
        public const val DEFAULT_WORLD: Int = 1
    }
}
