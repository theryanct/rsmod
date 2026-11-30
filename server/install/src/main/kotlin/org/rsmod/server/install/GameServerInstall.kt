package org.rsmod.server.install

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.main

fun main(args: Array<String>): Unit = GameServerInstall().main(args)

class GameServerInstall : CliktCommand(name = "install") {
    override fun run() {
        GameServerLogbackCopy().main(emptyArray())
        // CI only (tools/ci/ci_install.sh): the Actions cache already restored these outputs.
        if (System.getenv("RSMOD_SKIP_CACHE_DOWNLOAD") != "1") {
            GameServerCacheDownloader().main(emptyArray())
        }
        if (System.getenv("RSMOD_SKIP_CACHE_PACK") != "1") {
            GameServerCachePacker().main(emptyArray())
        }
        GameNetworkRsaGenerator().main(emptyArray())
    }
}
