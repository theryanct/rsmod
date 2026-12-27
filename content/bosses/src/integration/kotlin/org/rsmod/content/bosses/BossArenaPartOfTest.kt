package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossTravel
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * `[arena] refuse` `part_of` (BossTravel, BossArenas.partOf), on Galvek's deck (specs/galvek.toml: refused and passed
 * over below ds2 215, part of the arena at 200-201, Part V's fight): who it makes part of the arena, that the arena never moves them on
 * login or logout (their quest does), what is refused, and that only Galvek sets it. Without it a player is passed
 * over as before: ds2 199 and 202, the values next to its range, show the old way on the same deck.
 */
class BossArenaPartOfTest {
    @Test
    fun `only galvek sets refuse part_of`() {
        val users = (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).filter { "part_of" in it.arena.refuse }.map { it.key }
        check(users == listOf(GALVEK)) { "specs with refuse.part_of: $users" }
    }

    @Test
    fun `part_of that could never work is refused`() {
        val good = specText()
        check(problems(good).isEmpty()) { "galvek: ${problems(good)}" }
        val bad =
            listOf(
                "arena.refuse.part_of needs outside = true" to good.replace("outside = true, ", ""),
                "arena.refuse.part_of is empty: from 201 is not below until 201" to good.replace(PART_OF, "part_of = { from = 201, until = 201 }"),
                "arena.refuse.part_of must lie inside the refused range" to good.replace(PART_OF, "part_of = { from = 201, until = 216 }"),
                "arena.refuse.part_of needs from and until, both numbers" to good.replace(PART_OF, "part_of = { from = 201 }"),
                "arena.refuse.part_of: unknown key [varbit]" to good.replace(PART_OF, "part_of = { varbit = \"ds2\", from = 201, until = 202 }"),
                "arena.refuse.part_of is { from, until }" to good.replace(PART_OF, "part_of = 201"),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
        // Outside `refuse` it is no key of the arena: the loader refuses it.
        val loose = good.replace(", $PART_OF", "").replace("[arena]\n", "[arena]\n$PART_OF\n")
        val error = assertThrows<BossSpecException> { BossSpecLoader.parseText(GALVEK, loose) }
        check("part_of" in error.message.orEmpty()) { "refused for: ${error.message}" }
    }

    @Test
    fun GameTestState.`players at 200 and 201 are part of his arena, at 199 and 202 passed over, and a finished one as before`() =
        runGameTest(BossArenaScript::class) {
            onDeck()
            for (stage in listOf(185, 199, 202, 214)) {
                stage(player, stage)
                check(BossArenas.passesOver(GALVEK, player) && !BossArenas.partOf(GALVEK, player)) { "ds2 $stage: not passed over" }
            }
            for (stage in QUESTERS) {
                stage(player, stage)
                check(!BossArenas.passesOver(GALVEK, player) && BossArenas.partOf(GALVEK, player)) { "ds2 $stage: passed over" }
            }
            stage(player, COMPLETE)
            check(!BossArenas.passesOver(GALVEK, player) && !BossArenas.partOf(GALVEK, player)) { "ds2 $COMPLETE: not as before" }
            // Its range is the refusal's varbit, 200 and 201; without the key none is resolved.
            val types = BossTravel.Types({ null }, { null }, { null }, { null }, { name -> cacheTypes.varbits.values.firstOrNull { it.internalName == name } })
            val range = checkNotNull(BossTravel.resolvePartOf(BossSpecLoader.load(GALVEK), types)) { "galvek's part_of not resolved" }
            check(range.range == BossTravel.Range("ds2", QUESTERS.first, QUESTERS.last + 1)) { "resolved ${range.range}" }
            check(BossTravel.resolvePartOf(BossSpecLoader.parseText(GALVEK, specText().replace(", $PART_OF", "")), types) == null) { "resolved without the key" }
        }

    /**
     * The arena moves nobody it makes part of with part_of on login or logout: players at 200 and 201 relog where they
     * stood, whichever order the other logout handlers run in (none of them is loaded here, so any move would be the
     * arena's). A finished player (the dream) goes to his safe_logout tile by the pool, as before; one at 199 is no part
     * of the arena, also as before, and stays.
     */
    @Test
    fun GameTestState.`the arena never moves a part_of player on login or logout, and moves a dreamer as before`() =
        runGameTest(BossArenaScript::class) {
            onDeck()
            var quester = player
            for (stage in QUESTERS) {
                stage(quester, stage)
                quester = relog(quester)
                check(quester.coords == LANDING) { "the arena moved a player at $stage: ${quester.coords}" }
            }
            stage(quester, OUTSIDE_STAGE)
            val outside = relog(quester)
            check(outside.coords == LANDING) { "the arena moved a player at $OUTSIDE_STAGE: ${outside.coords}" }
            stage(outside, COMPLETE)
            val dreamer = relog(outside)
            check(dreamer.coords == POOL) { "a dreamer's logout didn't go by the pool: ${dreamer.coords}" }
        }

    private fun GameTestScope.onDeck() {
        for (c in listOf(LANDING, POOL)) for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
        player.placeAt(LANDING)
    }

    /** Sets [player]'s ds2 (Dragon Slayer II's varbit) to [value]. */
    private fun GameTestState.stage(player: Player, value: Int) {
        val ds2 = checkNotNull(cacheTypes.varbits.values.firstOrNull { it.internalName == "ds2" }) { "no ds2 varbit" }
        VarPlayerIntMapSetter.set(player, ds2, value)
    }

    private fun problems(text: String): String = BossTravel.problems(BossSpecLoader.parseText(GALVEK, text)).joinToString("; ")

    private companion object {
        const val GALVEK = "galvek"
        const val PART_OF = "part_of = { from = 200, until = 202 }"
        /** Dragon Slayer II in its own fight with him (Part V): 200 the fight's start, 201 in it. */
        val QUESTERS = 200..201
        const val OUTSIDE_STAGE = 199
        const val COMPLETE = 215
        /** From specs/galvek.toml: the deck's landing and the safe_logout tile by the pool. */
        val LANDING = CoordGrid(1635, 5711, 2)
        val POOL = CoordGrid(2465, 2846, 0)

        fun specText(): String =
            checkNotNull(BossSpecLoader::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/$GALVEK.toml")) { "no $GALVEK.toml" }
                .use { it.reader().readText() }
    }
}
