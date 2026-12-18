package org.rsmod.content.other.pets

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType

/**
 * The "Pet" op of world animals (not followers), bound by [Pets] next to the follower ops. Only
 * npcs whose own OSRS Wiki page quotes the full result of petting are listed; each line below is
 * that page's text (player overhead, npc overhead, chatbox messages).
 *
 * Not listed: the npcs whose page quotes no result (Varlamore dogs, Mark, Floki, Kiko, Scruffy,
 * Sky, the Shipyard Mouser, the pillow cats...), and Ali the Camel, whose page gives four player
 * lines but not how one is picked and a camel reply that needs a camulet.
 *
 * Unsourced (the Wiki gives the text only): no petting animation, and the lines are shown in the
 * same tick in the order player, npc, messages. Sookie's scratch and walking off are not built.
 */
internal object PettableNpcs {
    class Petting(
        val npc: String,
        val playerSays: String? = null,
        val npcSays: String? = null,
        val messages: List<String> = emptyList(),
    )

    val all: List<Petting> =
        listOf(
            // Wiki "Dog (NPC)": South Falador Farm / The Hollows dog.
            Petting("dog", playerSays = "Who's a good doggy!", messages = listOf("He tries to lick your hands as you pet him.")),
            // Wiki "Dog (Myths' Guild)".
            Petting("myths_guild_dog", playerSays = "Who's a good doggy!", messages = listOf("She gives you a look of appreciation.")),
            // Wiki "Dog (Museum Camp)".
            Petting("fossil_dog_tray", messages = listOf("He stretches out even further on the warm ground.")),
            // Wiki "Hannibal" (Clan Hall kitchen cat).
            Petting("clan_medieval_stool_cat", messages = listOf("He lets out a quiet purr before going back to resting.")),
            // Wiki "Sookie": she scratches (no damage) and walks off.
            Petting("25th_cat", messages = listOf("The cat seems happier left alone.")),
            // Wiki "Cat (Shipyard, captain)" (id 4290).
            Petting(
                "shipyard_sailing_cat",
                playerSays = "Aren't you beautiful!",
                npcSays = "*purrrrr*",
                messages = listOf("The cat continues to purr contently."),
            ),
            // Wiki "Frank (Bloodveld)": the player says the line (no chat message on the page).
            Petting("darkm_bloodveld_pet", playerSays = "Who's a good boy?"),
            // Wiki "Sheepdog": Rosie, once her name is learnt from Sarah (A Porcine of Interest). The
            // cache gates it: porcine_sheepdog_multi shows this child (with the Pet op) under the
            // porcine_rosie varbit.
            Petting(
                "porcine_sheepdog_rosie",
                messages = listOf("You pet the dog...", "Its tail wags, slapping the rug underneath."),
            ),
        )

    fun ProtectedAccess.pet(npc: Npc, petting: Petting) {
        petting.playerSays?.let { say(it) }
        petting.npcSays?.let { npc.say(it) }
        for (message in petting.messages) mes(message)
    }
}

internal object PettableNpcTypes : NpcReferences() {
    val byName: Map<String, NpcType> = PettableNpcs.all.map { it.npc }.associateWith { find(it) }
}
