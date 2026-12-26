package org.rsmod.content.bosses.vorkath

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.death.KillCounts
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.events.EventBus
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Vorkath" drops: "players will always receive Vorkath's head on their 50th Vorkath kill", and "It is not
 * possible to receive two heads on the 50th Vorkath kill" (Mod Ash: "there's only a single roll, with its RNG skipped
 * for the 50th kill"). The kill is counted on NpcKilledEvent, before his drops ([NpcDropsEvent]): on the 50th, a head
 * under the killer, logged, unless his table already gave one. Estimate: the rest of that kill's roll stays (the Wiki
 * says the roll is the head, not what else it would have been).
 */
public class VorkathHeadScript @Inject constructor(private val objRepo: ObjRepository, private val eventBus: EventBus) :
    PluginScript() {
    override fun ScriptContext.startup() {
        // Dragon Slayer II's Vorkath is "Vorkath" too: his quest kill is not one of the boss's kills (nor the 50th).
        KillCounts.register { it.type.internalName != QUEST_FORM }
        onEvent<NpcDropsEvent> {
            if (npc.type.internalName != VorkathScript.MAIN) return@onEvent
            if (hero.collectionLog.kills[KC_NAME] != HEAD_KC) return@onEvent
            if (drops.any { (type, _) -> type.id == VorkathHeadObjs.head.id }) return@onEvent
            val duration = hero.lootDropDuration ?: constants.lootdrop_duration
            objRepo.add(VorkathHeadObjs.head, hero.coords, duration, hero, 1)
            eventBus.publish(CollectionLogObtained(hero, VorkathHeadObjs.head.id))
        }
    }

    public companion object {
        /** His kills' name in the collection log (his spec's kc_key). */
        public const val KC_NAME: String = "vorkath"
        public const val HEAD_KC: Int = 50
        public const val HEAD: String = "vorkath_head"
        /** Dragon Slayer II's own Vorkath (the quest's fight, Ds2Ungael). */
        public const val QUEST_FORM: String = "vorkath_quest"
    }
}

internal object VorkathHeadObjs : ObjReferences() {
    val head = find(VorkathHeadScript.HEAD)
}
