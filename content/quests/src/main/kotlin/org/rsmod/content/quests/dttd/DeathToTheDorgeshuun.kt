package org.rsmod.content.quests.dttd

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Death to the Dorgeshuun (OSRS Wiki "Death to the Dorgeshuun", its quick guide and
 * Transcript:Death to the Dorgeshuun; Transcript:Mistag, Transcript:Kazgar). States are the real
 * `dttd_main` values (Quest Helper DeathToTheDorgeshuun: 0-12, 13 complete).
 *
 * Built so far (WIP, the quest does not ship until a start-to-finish playthrough):
 * - Mistag's and Kazgar's own talk once The Lost Tribe is done: Mistag buys unnoted iron (13.6
 *   each, rounded down) and silver ore (60), and both walk you through the tunnels ("Follow":
 *   between Kazgar by the Lumbridge cellar and Mistag in the mines).
 * - Mistag's favour starts the quest (1); Zanik waits in the castle cellar (`dttd_zanik_in_cellar`
 *   shows her): meeting her (2), then two full sets of H.A.M. robes (shirt, robe, hood, cloak,
 *   gloves, boots, badge): she takes one set and the tour starts (3).
 */
class DeathToTheDorgeshuun
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val followers: Followers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "dttd") }
    private val mistagTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "mistag") }
    private val kazgarTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "kazgar") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (mistag in DttdNpcs.mistags) {
                register(npcTypes, mistag, DTTD, wants = { state == 0 && player.isQuestComplete(LOST_TRIBE) }) {
                    offerFavour(it)
                }
                default(npcTypes, mistag) { mistagStandard(it) }
            }
            for (kazgar in DttdNpcs.kazgars) default(npcTypes, kazgar) { kazgarStandard(it) }
            default(npcTypes, DttdNpcs.zanik_marked) { zanikCellar(it) }
        }
        // Using a robe piece on Zanik runs the same conversation as Talk-to (the hand-in).
        onOpNpcU(DttdNpcs.zanik_marked) { zanikCellar(it.npc) }
        for (mistag in DttdNpcs.mistags) onNpcOpLabel(npcTypes, mistag, "Follow") { toKazgar() }
        for (mistag in DttdNpcs.mistags) onNpcOpLabel(npcTypes, mistag, "Cellar") { toKazgar() }
        for (kazgar in DttdNpcs.kazgars) onNpcOpLabel(npcTypes, kazgar, "Follow") { toMistag() }
        for (kazgar in DttdNpcs.kazgars) onNpcOpLabel(npcTypes, kazgar, "Mines") { toMistag() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DTTD)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DTTD, value)

    // ------------------------------------------------------------------ Mistag and Kazgar

    private suspend fun ProtectedAccess.offerFavour(npc: Npc) {
        var accepted = false
        var lead: CoordGrid? = null
        // The favour's menu also lists Mistag's own questions (no branch in the quest transcript):
        // they run his Transcript:Mistag replies.
        val hooks =
            WithBranches(
                base = SimpleQuestHooks(options = mapOf("Yes." to { accepted = true })),
                other = mistagTalk,
                section = "Standard dialogue",
                labels = STANDARD_MISTAG.toSet(),
                otherHooks = mistagHooks { lead = it },
            )
        runQuestSection(npc, dialogue, "Talking to Mistag", hooks)
        if (accepted && state == 0) {
            setState(STARTED)
            VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 1)
        }
        lead?.let { telejump(it) }
    }

    private suspend fun ProtectedAccess.mistagStandard(npc: Npc) {
        var lead: CoordGrid? = null
        runQuestSection(npc, mistagTalk, "Standard dialogue", mistagHooks { lead = it })
        lead?.let { telejump(it) }
    }

    private fun ProtectedAccess.mistagHooks(lead: (CoordGrid) -> Unit): SimpleQuestHooks {
        val ore = sellableOre()
        val price = orePrice(ore)
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has no unnoted iron or silver ore in their inventory:" to { ore.isEmpty() },
                    "If the player has unnoted iron or silver ore in their inventory:" to { ore.isNotEmpty() },
                ),
            options =
                mapOf(
                    "Okay" to { sellOre(ore, price) },
                    "Can you show me the way out of the mines?" to { lead(MISTAG_TO_KAZGAR) },
                ),
            rewrites = { it.replace("[X]", price.toString()) },
            // Dartog's water wheel tunnel comes with the quest's end (not built yet).
            visibility = mapOf("Can you show me the way to the water mill cellar?" to { false }),
        )
    }

    private fun ProtectedAccess.sellableOre(): List<Pair<ObjType, Int>> =
        listOf(DttdObjs.iron_ore, DttdObjs.silver_ore).map { it to invTotal(inv, it) }.filter { it.second > 0 }

    /** Wiki (Mistag): 13.6 coins per iron ore, 60 per silver ore (80% of value). */
    private fun orePrice(ore: List<Pair<ObjType, Int>>): Int =
        ore.sumOf { (obj, count) -> if (obj == DttdObjs.iron_ore) count * 136 / 10 else count * 60 }

    private fun ProtectedAccess.sellOre(ore: List<Pair<ObjType, Int>>, price: Int) {
        for ((obj, count) in ore) invDel(inv, obj, count)
        // Wiki: the coins drop to the ground when there is no room.
        invAddOrDrop(objRepo, DttdObjs.coins, price)
    }

    private suspend fun ProtectedAccess.kazgarStandard(npc: Npc) {
        var lead: CoordGrid? = null
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Can you show me the way to the mines?" to { lead = KAZGAR_TO_MISTAG },
                    ),
                visibility = mapOf("Can you show me the way to the water mill cellar?" to { false }),
            )
        runQuestSection(npc, kazgarTalk, "Standard dialogue", hooks)
        lead?.let { telejump(it) }
    }

    private fun ProtectedAccess.toMistag() = telejump(KAZGAR_TO_MISTAG)

    private fun ProtectedAccess.toKazgar() = telejump(MISTAG_TO_KAZGAR)

    // ------------------------------------------------------------------ Zanik in the cellar

    private fun ProtectedAccess.hasTwoSets(): Boolean = DttdObjs.ham_set.all { invTotal(inv, it) >= 2 }

    private suspend fun ProtectedAccess.zanikCellar(npc: Npc) {
        when {
            state == STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Zanik")
                setState(MET_ZANIK)
            }
            state == MET_ZANIK && !hasTwoSets() -> runQuestSection(npc, dialogue, "Talking to Zanik without two sets of HAM robes")
            state == MET_ZANIK -> {
                var took = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("If the player has a follower with them" to { followers.has(player) }),
                        actions =
                            mapOf(
                                "Zanik takes a set of H.A.M. robes from you." to {
                                    if (hasTwoSets()) {
                                        for (piece in DttdObjs.ham_set) invDel(inv, piece, 1)
                                        took = true
                                    }
                                }
                            ),
                    )
                runQuestSection(npc, dialogue, "Talking to Zanik with two sets of HAM robes", hooks)
                if (took) {
                    setState(TOUR)
                    VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 0)
                    followers.start(player, ZANIK_KEY, DttdNpcs.zanik_follower)
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to Zanik after dismissing her")
        }
    }

    companion object {
        const val STARTED = 1
        const val MET_ZANIK = 2
        const val TOUR = 3
        const val COMPLETE = 13

        const val ZANIK_KEY = "dttd_zanik"

        /** Wiki maps: Kazgar 3230,9611 (by the cellar hole); Mistag 3319,9615 (the mines). */
        val KAZGAR_TO_MISTAG = CoordGrid(3318, 9615, 0)
        val MISTAG_TO_KAZGAR = CoordGrid(3231, 9611, 0)

        val STANDARD_MISTAG =
            listOf(
                "Can I sell you some ore?",
                "Why do the Dorgeshuun live underground?",
                "What happened to your arm?",
                "Can you show me the way out of the mines?",
            )

        val DTTD =
            QuestDef(
                name = "Death to the Dorgeshuun",
                varbit = { DttdVarbits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "2,000 Thieving XP",
                        "2,000 Ranged XP",
                        "Access to Dorgesh-Kaan",
                        "Access to the H.A.M. store room",
                        "Dartog's water wheel tunnel",
                    ),
                scrollObj = { DttdObjs.bone_dagger },
                listRow = "quest_deathtothedorgeshuun",
            )
    }
}

internal object DttdNpcs : NpcReferences() {
    val mistags =
        listOf(find("lost_tribe_mistag_1op"), find("lost_tribe_mistag_2ops"), find("lost_tribe_mistag_3ops"))
    val kazgars = listOf(find("lost_tribe_guide_2ops"), find("lost_tribe_guide_3ops"))
    val zanik_marked = find("dttd_zanik_marked")
    val zanik_follower = find("dttd_zanik_follower")
}

internal object DttdObjs : ObjReferences() {
    val iron_ore = find("iron_ore")
    val silver_ore = find("silver_ore")
    val coins = find("coins")
    val bone_dagger = find("dttd_bone_dagger")
    val ham_set: List<ObjType> =
        listOf(
            find("ham_shirt"),
            find("ham_robe"),
            find("ham_hood"),
            find("ham_cloak"),
            find("ham_badge"),
            find("ham_gloves"),
            find("ham_boots"),
        )
}

internal object DttdVarbits : VarBitReferences() {
    val main = find("dttd_main")
    val zanik_in_cellar = find("dttd_zanik_in_cellar")
}

/**
 * [base]'s hooks, plus: picking one of [labels] runs that option's branch of [other]'s
 * [section] with [otherHooks] (a menu that lists another npc transcript's questions).
 */
internal class WithBranches(
    private val base: QuestDialogueHooks,
    private val other: QuestDialogue,
    private val section: String,
    private val labels: Set<String>,
    private val otherHooks: QuestDialogueHooks,
) : QuestDialogueHooks by base {
    override suspend fun Dialogue.onOption(label: String) {
        with(base) { onOption(label) }
        if (label in labels) QuestDialogueRunner(otherHooks).run(this, other.branch(section, label))
    }
}
