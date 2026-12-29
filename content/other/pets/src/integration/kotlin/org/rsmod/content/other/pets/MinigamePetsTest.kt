package org.rsmod.content.other.pets

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope

/**
 * Ryan 12-07: every minigame pet is easy to get. Unplayable minigames stock theirs in a free reward
 * shop, and buying one marks the pet owned; Tempoross and GotR queue the pets module's award
 * (`pets_award` with the keys below), so those count as owned too.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MinigamePetsTest {
    @Test
    fun `every minigame pet is appended to pets tsv`() {
        val rows =
            checkNotNull(Pets::class.java.getResourceAsStream("pets.tsv"))
                .bufferedReader()
                .use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
        val keys = rows.map { it[1] }
        for (key in REWARD_PETS) check(key in keys) { "$key missing from pets.tsv" }
        // A row is its saved index: rewards were appended after the bosses, and pets added since
        // (tools/pets/pets.py LATE_BOSS_PETS: Skotos, then LATE_REWARD_PETS: Herbi, then the boss
        // pets of the bosses built since: Scurry, Butch, Moxi, Baron, Nid, Muphin, Lilviathan) go after the rewards, in that order;
        // nothing is inserted.
        val firstReward = rows.indexOfFirst { it[0] == "reward" }
        val lateStart = rows.indexOfFirst { it[1] in LATE_PETS }
        check(rows.subList(firstReward, lateStart).all { it[0] == "reward" }) { "reward pets must stay one block" }
        check(rows.drop(lateStart).map { it[1] } == LATE_PETS) { "late pets must be appended in order: $LATE_PETS" }
        check(rows.take(firstReward).none { it[1] in LATE_PETS }) { "late pets must be appended after the rewards" }
        check(rows.size <= 62) { "${rows.size} pets: more than the two obtained varps hold" }
    }

    @Test
    fun GameTestState.`buying the penance queen pet marks it owned`() =
        runGameTest(Pets::class) {
            val pet = cacheTypes.objs.values.first { it.internalName == "penancepet" }
            check(obtainedNpcs().isEmpty())
            eventBus.publish(ShopBoughtEvent(player, player.inv, pet, 1))
            check(obtainedNpcs() == listOf("penance_pet")) { "obtained: ${obtainedNpcs()}" }
        }

    @Test
    fun GameTestState.`a non-pet purchase marks nothing`() =
        runGameTest(Pets::class) {
            val coins = cacheTypes.objs.values.first { it.internalName == "coins" }
            eventBus.publish(ShopBoughtEvent(player, player.inv, coins, 1))
            check(obtainedNpcs().isEmpty()) { "obtained: ${obtainedNpcs()}" }
        }

    private fun GameTestScope.obtainedNpcs(): List<String?> =
        PetsObtained.npcs(player).map { it.internalName }

    private companion object {
        /** Appended after the reward block: LATE_BOSS_PETS, LATE_REWARD_PETS (pets.py), then the bosses built since. */
        val LATE_PETS = listOf("skotos", "herbi", "scurry", "butch", "moxi", "baron", "nid", "muphin", "lilviathan", "wisp")
        val REWARD_PETS =
            listOf(
                "pet_penance_queen",
                "lil_creator",
                "tzrek_jad",
                "jal_nib_rek",
                "phoenix",
                "youngllef",
                "smol_heredit",
                "tiny_tempor",
                "abyssal_protector",
            )
    }
}
