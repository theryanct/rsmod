package org.rsmod.content.quests.swansong

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.swansong.SwanSong.Companion.SWAN_SONG
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Swan Song's army: Wizard Frumscone in the Wizards' Guild basement (Magic 66 is checked when the
 * Wise Old Man sends you to him, [SwanSong]), Malignius Mortifer south of Falador (7 bones, a pot
 * with a lid; no Saradomin gear), the master crafters of the Crafting Guild, and the Crafting
 * Guild's door (Crafting 40 and a brown or golden apron, a Crafting cape or a max cape; OSRS Wiki
 * "Crafting Guild"), which Swan Song needs and nothing else built here handled.
 *
 * After the quest Malignius hands out another brown apron, or more bone seeds for a pot with a lid.
 */
class SwanArmy
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(
                npcTypes,
                SwanNpcs.frumscone,
                SWAN_SONG,
                wants = { player.swanStage in SwanStage.ARMY..SwanStage.NECROMANCER },
            ) {
                talkFrumscone(it)
            }
            default(npcTypes, SwanNpcs.frumscone) { frumsconeDefault(it) }
            register(npcTypes, SwanNpcs.malignius, SWAN_SONG, wants = { wantsMalignius() }) { talkMalignius(it) }
            register(npcTypes, SwanNpcs.crafter_young, SWAN_SONG, wants = { askingCrafters() }) {
                val section =
                    if (player.swanStage == SwanStage.CRAFTERS) {
                        "Talking to the non-descript Master Crafter closest to the door"
                    } else {
                        "Talking to the Master Crafter near the door again"
                    }
                if (player.swanStage == SwanStage.CRAFTERS) player.setSwanStage(SwanStage.POT)
                swanSection(it, section, speakers = emptyMap())
            }
            default(npcTypes, SwanNpcs.crafter_young) {
                swanSection(it, "Young capeless Master Crafter", dialogue = SwanDialogue.crafter, speakers = emptyMap())
            }
            register(npcTypes, SwanNpcs.crafter_mid, SWAN_SONG, wants = { askingCrafters() }) {
                swanSection(
                    it,
                    "Talking to any other Master Crafter (including the one with a Skillcape)",
                    speakers = emptyMap(),
                )
            }
            default(npcTypes, SwanNpcs.crafter_mid) {
                swanSection(it, "Capeless Master Crafter", dialogue = SwanDialogue.crafter, speakers = emptyMap())
            }
        }
        onOpNpcU(SwanNpcs.malignius, SwanObjs.bones) {
            if (player.swanStage == SwanStage.BONES) giveBones(it.npc) else talkMalignius(it.npc)
        }
        onLocOpLabel(locTypes, GuildLocs.door, "Open") { guildDoor(it) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.swanStage

    private fun ProtectedAccess.askingCrafters(): Boolean =
        stage == SwanStage.CRAFTERS || stage == SwanStage.POT

    /* Wizard Frumscone */

    private suspend fun ProtectedAccess.talkFrumscone(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Enough of this - I'm off." to {
                            if (stage == SwanStage.ARMY) player.setSwanStage(SwanStage.DECLINED)
                        },
                        "I'll see what the necromancer needs me to do." to {
                            if (stage < SwanStage.NECROMANCER) player.setSwanStage(SwanStage.NECROMANCER)
                        },
                    ),
                actions = mapOf("above" to {}),
            )
        when (stage) {
            SwanStage.ARMY -> swanSection(npc, "Talking to Wizard Frumscone", hooks, speakers = emptyMap())
            SwanStage.DECLINED -> {
                // "above": back to his question ("So what's it to be?").
                val opening = SwanDialogue.quest.section("Talking to Frumscone after declining originally")
                runNodes(npc, opening.filter { it is Node.Line }, speakers = emptyMap())
                runNodes(npc, SwanDialogue.fromMenu(SwanDialogue.quest, "Talking to Wizard Frumscone"), hooks, emptyMap())
            }
            else -> swanSection(npc, "Talking to Frumscone again", speakers = emptyMap())
        }
    }

    private suspend fun ProtectedAccess.frumsconeDefault(npc: Npc) {
        val hooks =
            SimpleQuestHooks(conditions = mapOf("After the completion of Swan Song:" to { player.isQuestComplete(SWAN_SONG) }))
        swanSection(npc, "Standard dialogue", hooks, dialogue = SwanDialogue.frumscone, speakers = emptyMap())
    }

    /* Malignius Mortifer */

    private fun ProtectedAccess.wantsMalignius(): Boolean {
        val stage = stage
        if (stage in SwanStage.NECROMANCER..SwanStage.POT) return true
        if (stage < SwanStage.COMPLETE) return false
        return !owns(SwanObjs.brown_apron) || (hasPot() && !owns(SwanObjs.bone_seeds))
    }

    /** His other menu options belong to Fairytale I or have no Wiki answer: not offered here. */
    private val hidden =
        mapOf(
            "Who are you and what are you doing here?" to { false },
            "About those enchanted secateurs again..." to { false },
            "Where can I get clothes like those?" to { false },
        )

    private fun ProtectedAccess.saradominGear(): Boolean =
        worn.objs.any { obj ->
            obj != null &&
                obj.id != SwanObjs.saradomin_cape.id &&
                objTypes[obj].name.contains("Saradomin", ignoreCase = true)
        }

    private fun ProtectedAccess.hasPot(): Boolean =
        carries(SwanObjs.airtight_pot) || (carries(SwanObjs.pot) && carries(SwanObjs.pot_lid))

    private suspend fun ProtectedAccess.talkMalignius(npc: Npc) {
        when (val stage = stage) {
            SwanStage.NECROMANCER -> firstMeeting(npc)
            SwanStage.BONES ->
                if (carries(SwanObjs.bones)) {
                    giveBones(npc)
                } else {
                    val hooks = SimpleQuestHooks(visibility = hidden)
                    swanSection(npc, "Talking to Malignius again if bones haven't been given yet", hooks, speakers = emptyMap())
                }
            SwanStage.CRAFTERS -> apronTalk(npc)
            SwanStage.POT -> seeds(npc, teleport = true)
            else ->
                if (stage >= SwanStage.COMPLETE) {
                    if (hasPot() && !owns(SwanObjs.bone_seeds)) seeds(npc, teleport = false) else apronTalk(npc)
                }
        }
    }

    private suspend fun ProtectedAccess.firstMeeting(npc: Npc) {
        var bones = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is wearing equipment aligned with Saradomin:" to { saradominGear() },
                        "With no bones in inventory:" to {
                            val none = !carries(SwanObjs.bones)
                            if (none && stage == SwanStage.NECROMANCER) player.setSwanStage(SwanStage.BONES)
                            none
                        },
                        "If the player already has the bones:" to {
                            if (stage == SwanStage.NECROMANCER) player.setSwanStage(SwanStage.BONES)
                            true
                        },
                    ),
                actions = mapOf("(Continues below)" to { bones = true }),
                visibility = hidden,
            )
        swanSection(npc, "Talking to Malignius Mortifer", hooks, speakers = emptyMap())
        if (bones && stage == SwanStage.BONES) giveBones(npc)
    }

    /** Bones handed over (up to 7 in all, saved as they change hands), then his brown apron. */
    private suspend fun ProtectedAccess.giveBones(npc: Npc) {
        val hadApron = owns(SwanObjs.brown_apron)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If Malignius still needs bones:" to { player.sub(SwanVarBits.bones) < SwanSub.BONES },
                        // The stage and the apron ("Here, take this one.") are saved together.
                        "After giving all seven bones:" to {
                            if (stage == SwanStage.BONES) {
                                player.setSwanStage(SwanStage.CRAFTERS)
                                if (!hadApron) give(objRepo, SwanObjs.brown_apron)
                            }
                            true
                        },
                        "If the player has a brown apron:" to { hadApron },
                        "If the player does not have a brown apron" to { true },
                    ),
                // "I have some bones for you." (the bones change hands); the later one is the apron.
                actions = mapOf("" to { takeBones() }),
                rewrites = { it.replace("[Amount]", (SwanSub.BONES - player.sub(SwanVarBits.bones)).toString()) },
            )
        swanSection(npc, "Giving bones to Malignius", hooks, speakers = emptyMap())
    }

    private fun ProtectedAccess.takeBones() {
        val given = player.sub(SwanVarBits.bones)
        val count = minOf(invTotal(inv, SwanObjs.bones), SwanSub.BONES - given)
        if (count <= 0) return
        invDel(inv, SwanObjs.bones, count)
        player.setSub(SwanVarBits.bones, given + count)
    }

    private suspend fun ProtectedAccess.apronTalk(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Could you spare me a brown apron?" to {
                            if (!owns(SwanObjs.brown_apron)) give(objRepo, SwanObjs.brown_apron)
                        }
                    )
            )
        swanSection(npc, "Talking to Malignius again before speaking to master crafter", hooks, speakers = emptyMap())
    }

    /** The pot sealed with bone seeds (saved first), then his spell sends you to the colony. */
    private suspend fun ProtectedAccess.seeds(npc: Npc, teleport: Boolean) {
        var sealed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is wearing equipment aligned with Saradomin:" to { saradominGear() },
                        "If the player doesn't have a pot and pot lid:" to { !hasPot() },
                        "If the player has a pot and pot lid:" to { true },
                    ),
                // "Now I will seal the seeds into your pot."
                actions = mapOf("" to { sealed = sealPot() }),
                // The Wiki lists the spell box twice (two versions); one is shown.
                boxes = mapOf("Malignius unexpectedly casts a spell on you!" to { true }),
                visibility = hidden,
            )
        commitOnClose({ if (sealed && teleport) telejump(SwanCoords.OFFICE_DOOR) }) {
            swanSection(npc, "Back to Malignius Mortifer", hooks, speakers = emptyMap())
        }
    }

    private fun ProtectedAccess.sealPot(): Boolean {
        when {
            carries(SwanObjs.airtight_pot) -> invDel(inv, SwanObjs.airtight_pot, 1)
            carries(SwanObjs.pot) && carries(SwanObjs.pot_lid) -> {
                invDel(inv, SwanObjs.pot, 1)
                invDel(inv, SwanObjs.pot_lid, 1)
            }
            else -> return false
        }
        invAdd(inv, SwanObjs.bone_seeds, 1)
        if (stage == SwanStage.POT) player.setSwanStage(SwanStage.SEEDS)
        return true
    }

    /* The Crafting Guild door */

    private suspend fun ProtectedAccess.guildDoor(door: BoundLocInfo) {
        val entering = player.coords.z >= door.coords.z
        if (!entering) {
            passThroughWall(door)
            return
        }
        val voices = mapOf("Master Crafter" to SwanNpcs.crafter)
        if (GuildObjs.entry.none { obj -> worn.objs.any { it?.id == obj.id } }) {
            swanSection(
                null,
                "When trying to enter the guild without wearing a brown apron or Crafting cape",
                dialogue = SwanDialogue.crafter,
                speakers = voices,
            )
            return
        }
        if (player.craftingLvl < CRAFTING_LEVEL) {
            startDialogue {
                // authored: the Wiki transcript has no line for the Crafting level.
                chatNpcSpecific("Master Crafter", SwanNpcs.crafter, neutral, "Sorry, but you need a Crafting level of 40 to come in here.")
            }
            return
        }
        swanSection(
            null,
            "When trying to enter the guild whilst wearing a brown apron or Crafting cape",
            dialogue = SwanDialogue.crafter,
            speakers = voices,
        )
        passThroughWall(door)
    }

    private companion object {
        const val CRAFTING_LEVEL = 40
    }
}

internal object GuildLocs : LocReferences() {
    val door = find("craftingguilddoor")
}

/** What lets you through the Crafting Guild door (OSRS Wiki "Crafting Guild"). */
internal object GuildObjs : ObjReferences() {
    val entry =
        listOf(
            find("brown_apron"),
            find("golden_apron"),
            find("skillcape_crafting"),
            find("skillcape_crafting_trimmed"),
            find("skillcape_max"),
        )
}
