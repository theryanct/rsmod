@file:Suppress("konsist.avoid usage of stdlib Random in functions")

package org.rsmod.api.random

/**
 * Shuffles with a stdlib generator seeded by [seed]. The seed comes from one [GameRandom] draw at
 * the call site, so the result is deterministic under a seeded GameRandom. Output is identical to
 * `shuffled(java.util.Random(seed))`: callers that shuffled that way keep their exact order.
 */
public fun <T> Iterable<T>.shuffledBySeed(seed: Long): List<T> = shuffled(java.util.Random(seed))

/**
 * A random element picked by a stdlib generator seeded by [seed] (see [shuffledBySeed]). Identical
 * to `randomOrNull(kotlin.random.Random(seed))`.
 */
public fun <T> Collection<T>.randomOrNullBySeed(seed: Int): T? = randomOrNull(kotlin.random.Random(seed))
