package org.rsmod.content.quests.playthrough

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState

/**
 * The bug-hunting bot's process (tools/bot/bot.sh start). Skipped unless RSMOD_BOT=1, so the
 * integration suite never runs it. Serves [BotSession] on 127.0.0.1:RSMOD_BOT_PORT (default 43700,
 * loopback only): POST /cmd with one command line, the reply is its report. Commands run on this
 * (the test's) thread only; the HTTP threads just hand them over. Exits on `stop` or after
 * RSMOD_BOT_IDLE_MIN idle minutes (default 20).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BotServerTest {
    private class Cmd(val line: String, val reply: CompletableFuture<String>)

    @Test
    @Timeout(value = 12, unit = TimeUnit.HOURS)
    fun GameTestState.`bot server`() {
        assumeTrue(System.getenv("RSMOD_BOT") == "1", "bot: set RSMOD_BOT=1 (tools/bot/bot.sh start)")
        val port = System.getenv("RSMOD_BOT_PORT")?.toInt() ?: DEFAULT_PORT
        require(port != GAME_PORT) { "the bot never uses the game port" }
        val idle = (System.getenv("RSMOD_BOT_IDLE_MIN")?.toLong() ?: 20L)
        val botDir = File(System.getenv("RSMOD_BOT_DIR") ?: ".").canonicalFile
        val queue = LinkedBlockingQueue<Cmd>()
        val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
        http.createContext("/cmd") { ex ->
            val line = ex.requestBody.readBytes().toString(Charsets.UTF_8).trim()
            val reply = CompletableFuture<String>()
            queue.put(Cmd(line, reply))
            val text =
                try {
                    reply.get(30, TimeUnit.MINUTES)
                } catch (e: Exception) {
                    "ERROR ${e::class.simpleName}: ${e.message}"
                }
            val bytes = (text + "\n").toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        runBotScope { deps, mapLocs, realCollision ->
            val session = BotSession(this, deps, mapLocs, realCollision, botDir)
            // Past the active-combat delay: on a fresh world (clock ~0) every combat clock
            // still reads "in combat" ("I'm already under attack").
            repeat(STARTUP_TICKS) { advance() }
            http.start()
            println("BOT READY on 127.0.0.1:$port (dir $botDir)")
            try {
                while (true) {
                    val cmd = queue.poll(idle, TimeUnit.MINUTES) ?: break
                    if (cmd.line == "stop") {
                        cmd.reply.complete("stopping")
                        break
                    }
                    cmd.reply.complete(session.handle(cmd.line))
                }
            } finally {
                http.stop(1)
                println("BOT STOPPED")
            }
        }
    }

    private companion object {
        const val DEFAULT_PORT = 43700
        const val GAME_PORT = 43594
        const val STARTUP_TICKS = 16
    }
}
