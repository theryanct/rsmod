package org.rsmod.content.quests.hisfaithfulservants

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.barrows.BarrowsChestExtras
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * His Faithful Servants (OSRS Wiki miniquest; Priest in Peril required). The spec
 * content/quests/specs/his_faithful_servants.toml holds the Strange Old Man's talk and the rewards; this
 * anchor holds the QuestDef, the strange icon in the Barrows chest, the Dusty lamp and the Crypt map.
 *
 * Varbit `hfs`: 0 not started, 2 started (kill all six brothers, search the chest), 10 complete. The
 * icon comes with the loot of a chest searched with all six brothers dead this run, only with room
 * for it (Wiki: it is not dropped on the floor), and only while the player has none.
 *
 * Simplified: the Crypt map sets `barrows_map`, but the crypt minimap reveal itself isn't built; the
 * combined crypt warnings ("I wanted to ask you about warnings.") aren't built, so that option is
 * hidden.
 */
class HisFaithfulServants
@Inject
constructor(
    private val spec: QuestSpecRunner,
    private val chest: BarrowsChestExtras,
    private val objRepo: ObjRepository,
) : PluginScript() {
    override fun ScriptContext.startup() {
        chest.register { allSixKilled -> chestIcon(allSixKilled) }
        onOpHeld1(HfsObjs.lamp) { rubLamp() }
        onOpHeld1(HfsObjs.map) { studyMap() }
        with(spec) { bind(HIS_FAITHFUL_SERVANTS, SPEC, HisFaithfulServants::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(TOME) { giveTome() }
            action(RECLAIM) { reclaim() }
            predicate(LAMP_MISSING) { lampMissing(it) }
            predicate(MAP_MISSING) { mapMissing(it) }
            predicate(BOTH_MISSING) { lampMissing(it) && mapMissing(it) }
            predicate(WARNINGS_BUILT) { false }
        }

    private fun ProtectedAccess.chestIcon(allSixKilled: Boolean) {
        if (!allSixKilled || player.questState(HIS_FAITHFUL_SERVANTS) != STARTED) return
        if (owns(player, HfsObjs.icon) || inv.freeSpace() == 0) return
        invAdd(inv, HfsObjs.icon)
    }

    /** "Book tell you more! Take it!": the crumbling tome, when the player isn't carrying one. */
    private fun ProtectedAccess.giveTome() {
        if (carries(HfsObjs.tome)) return
        invAddOrDrop(objRepo, HfsObjs.tome)
        mes("The Strange Old Man gives you a book.")
    }

    private fun ProtectedAccess.reclaim() {
        val lamp = lampMissing(player)
        val map = mapMissing(player)
        if (lamp) invAddOrDrop(objRepo, HfsObjs.lamp)
        if (map) invAddOrDrop(objRepo, HfsObjs.map)
    }

    /** Wiki: the Dusty lamp gives 20,000 Prayer experience (dbrow stat_xp_awarded). */
    private fun ProtectedAccess.rubLamp() {
        invDel(inv, HfsObjs.lamp, 1)
        statAdvance(stats.prayer, LAMP_XP)
        VarPlayerIntMapSetter.set(player, HfsVarBits.lamp_used, 1)
        mes("You rub the lamp and gain 20,000 Prayer experience.") // Authored (not Wiki).
    }

    /** Wiki: studying the Crypt map reveals the crypt map for good and destroys it. */
    private fun ProtectedAccess.studyMap() {
        invDel(inv, HfsObjs.map, 1)
        VarPlayerIntMapSetter.set(player, HfsVarBits.map_studied, 1)
        mes("You study the map and memorise the layout of the crypt.") // Authored (not Wiki).
    }

    companion object {
        const val SPEC = "his_faithful_servants"
        private const val TOME = "hfs_tome"
        private const val RECLAIM = "hfs_reclaim"
        private const val LAMP_MISSING = "hfs_lamp_missing"
        private const val MAP_MISSING = "hfs_map_missing"
        private const val BOTH_MISSING = "hfs_both_missing"
        private const val WARNINGS_BUILT = "hfs_warnings_built"

        private const val STARTED = 2
        private const val LAMP_XP = 20_000.0

        val HIS_FAITHFUL_SERVANTS: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { HfsVarBits.hfs },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { HfsObjs.lamp },
                    listRow = spec.listRow,
                )
            }

        /** In the inventory, worn or banked. */
        private fun owns(player: Player, obj: ObjType): Boolean =
            listOfNotNull(player.inv, player.worn, player.invMap[invs.bank]).any { inv ->
                inv.objs.any { it?.id == obj.id }
            }

        private fun lampMissing(player: Player): Boolean =
            player.vars[HfsVarBits.lamp_used] == 0 && !owns(player, HfsObjs.lamp)

        private fun mapMissing(player: Player): Boolean =
            player.vars[HfsVarBits.map_studied] == 0 && !owns(player, HfsObjs.map)
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj), and
// the anchor's own items and vars.

internal object HfsVarBits : VarBitReferences() {
    val hfs = find("hfs")
    /** Set when the Dusty lamp is rubbed: no second lamp after that. */
    val lamp_used = find("hfs_reward_lamp")
    /** Set when the Crypt map is studied (the client's crypt map reveal). */
    val map_studied = find("barrows_map")
}

internal object HfsObjs : ObjReferences() {
    val icon = find("barrows_icon")
    val tome = find("barrows_book_history")
    val lamp = find("hfs_reward_lamp")
    val map = find("barrows_map")
}
