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
        // A row is its saved index: rewards were appended after the bosses, and bosses added since
        // (tools/pets/pets.py LATE_BOSS_PETS: Skotos) go after the rewards; nothing is inserted.
        val firstReward = rows.indexOfFirst { it[0] == "reward" }
        val lastReward = rows.indexOfLast { it[0] == "reward" }
        check(rows.subList(firstReward, lastReward + 1).all { it[0] == "reward" }) { "reward pets must stay one block" }
        check(rows.drop(lastReward + 1).all { it[0] == "boss" }) { "only boss pets are appended after the reward pets" }
        check(rows.take(firstReward).none { it[1] in LATE_BOSS_PETS }) { "late boss pets must be appended after the rewards" }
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
        val LATE_BOSS_PETS = setOf("skotos")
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
