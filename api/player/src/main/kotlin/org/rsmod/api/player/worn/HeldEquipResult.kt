package org.rsmod.api.player.worn

import org.rsmod.game.type.obj.Wearpos

public sealed class HeldEquipResult {
    public data class Success(
        public val unequipWearpos: List<Wearpos>,
        public val equipWearpos: Wearpos,
    ) : HeldEquipResult()

    public sealed class Fail(public val messages: List<String>) : HeldEquipResult() {
        public data object InvalidObj : Fail(emptyList())

        public class NotEnoughInvSpace(message: String) : Fail(listOf(message))

        public class NotEnoughWornSpace(message: String) : Fail(listOf(message))

        /** The obj has a Wear op but players can never wear it (e.g. goblin mail). */
        public class Unwearable(message: String) : Fail(listOf(message))

        /** A quest (or a skill the cache doesn't list) from [EquipRequirements] isn't met. */
        public class QuestRequirements(messages: List<String>) : Fail(messages)

        public class StatRequirements(messages: List<String>) : Fail(messages) {
            public constructor(
                messages: Pair<String, String>
            ) : this(listOf(messages.first, messages.second))
        }
    }
}
