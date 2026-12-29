package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossRealm
import org.rsmod.map.CoordGrid

/** `[arena] realm` and `[arena] sanity` (SCHEMA.md, toolkit BossRealm): opt-in, never half, the twin is the arena. */
class BossRealmTest {
    @Test
    fun `a spec without realm keys is unchanged`() {
        val spec = BossSpecLoader.parseText("plain", BASE)
        check(spec.arena.realm.isEmpty() && spec.arena.sanity.isEmpty()) { "keys from nowhere: ${spec.arena.realm} ${spec.arena.sanity}" }
        check(BossRealm.inArena(spec, CoordGrid(3205, 3205, 0))) { "his own area not his arena" }
        check(!BossRealm.inArena(spec, CoordGrid(3205 - 256, 3205, 0))) { "a tile 256 west counts without a realm" }
        check(!BossRealm.inTwinOfSpec(spec, CoordGrid(3205 - 256, 3205, 0))) { "a twin without a realm" }
        // Every real spec still loads, and none has a realm yet (this change adds none).
        for (real in BossSpecLoader.loadAll()) {
            check(real.arena.realm.isEmpty() && real.arena.sanity.isEmpty()) { "${real.key} has realm keys" }
        }
    }

    @Test
    fun `the twin of a realm counts as inside the arena`() {
        val spec = BossSpecLoader.parseText("realm", BASE + REALM + SANITY)
        val twin = CoordGrid(3205 - 256, 3205, 0)
        check(BossRealm.inArena(spec, twin)) { "the twin tile isn't in the arena" }
        check(BossRealm.inTwinOfSpec(spec, twin)) { "the twin tile isn't in the twin" }
        check(!BossRealm.inTwinOfSpec(spec, CoordGrid(3205, 3205, 0))) { "the real arena counts as the twin" }
        check(BossRealm.inArena(spec, CoordGrid(3210 - 256, 3210, 0))) { "the twin's north-east corner" }
        check(!BossRealm.inArena(spec, CoordGrid(3211 - 256, 3205, 0))) { "one past the twin's east edge" }
        check(!BossRealm.inArena(spec, CoordGrid(3205 - 256, 3205, 1))) { "the twin on another level" }
        check(spec.arena.sanity["every_ticks"] == 4L || spec.arena.sanity["every_ticks"] == 4) { "${spec.arena.sanity}" }
    }

    @Test
    fun `half a realm or sanity table fails`() {
        val bad =
            mapOf(
                REALM.replace("item = \"fragment\"\n", "") to "arena.realm needs item",
                REALM.replace("offset = [-256, 0]", "offset = [0, 0]") to "not both 0",
                REALM.replace("offset = [-256, 0]", "offset = [-256]") to "[dx, dz]",
                REALM + "allowed_varbit = \"\"\n" to "allowed_varbit is a name",
                SANITY to "arena.sanity needs arena.realm",
                REALM + SANITY.replace("every_ticks = 4", "every_ticks = 0") to "every_ticks above 0",
                REALM + SANITY.replace("insane_ticks = 10", "") to "insane_ticks above 0",
                REALM + SANITY.replace("drain = 1\n", "drain = -1\n") to "drain at 0 or above",
                REALM + SANITY.replace("varbit = \"sanity\"\n", "") to "arena.sanity needs varbit",
                REALM + "colour = \"red\"\n" to "colour",
            )
        for ((body, want) in bad) {
            val error = runCatching { BossSpecLoader.parseText("half", BASE + body) }.exceptionOrNull()
            check(error is BossSpecException && want in error.message!!) { "want '$want' for:\n$body\ngot $error" }
        }
        val noArea = runCatching { BossSpecLoader.parseText("noarea", BASE.replace(AREA, "") + REALM) }.exceptionOrNull()
        check(noArea is BossSpecException && "arena.area" in noArea.message!!) { "a realm with no area: $noArea" }
    }

    private companion object {
        const val AREA = "area = [[3200, 3200], [3210, 3210], 0]\n"
        const val BASE =
            "key = \"x\"\nindex = 99\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[npc]\nmain = \"x\"\n[arena]\n" + AREA
        const val REALM = "[arena.realm]\noffset = [-256, 0]\nitem = \"fragment\"\nop = \"Activate\"\n"
        const val SANITY =
            "[arena.sanity]\nvarbit = \"sanity\"\nevery_ticks = 4\nrestore = 1\ndrain = 1\nprayer_drain = 1\ninsane_ticks = 10\n"
    }
}
