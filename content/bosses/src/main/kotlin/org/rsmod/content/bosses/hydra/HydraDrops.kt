package org.rsmod.content.bosses.hydra

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Alchemical Hydra's pre-roll (Wiki drops, "Pre-roll"; its main, 100% and tertiary tables are drop_tables.tsv's).
 * The Wiki's rarities nest: each is rolled only when the ones before it missed (`512/(1999/2000*1999/2000*999/1000)`
 * for the tail is the tail after the thrownaxe, the knife and the claw), so at most one item: in [CHAIN]'s order, the
 * ring piece last at 1 in 180. The piece is the next of eye, fang, heart ("The order in which players receive the
 * items is: Hydra's eye, Hydra's fang and finally Hydra's heart"), round again after the heart: [Player.ringPieces].
 */
public class HydraDropsScript @Inject constructor(private val random: GameRandom, private val objRepo: ObjRepository) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> {
            if (npc.type.internalName != BOSS) return@onEvent
            val item = preRoll(hero) ?: return@onEvent
            val duration = hero.lootDropDuration ?: constants.lootdrop_duration
            val count = if (item in HydraDropObjs.stacks) random.of(STACK_MIN, STACK_MAX) else 1
            objRepo.add(item, dropTile(npc.coords), duration, hero, count)
        }
        onEvent<NpcDropsEvent> {
            if (npc.type.internalName != BOSS) return@onEvent
            val duration = hero.lootDropDuration ?: constants.lootdrop_duration
            for ((type, _) in drops) {
                val (partner, count) = partner(type.internalName) ?: continue
                objRepo.add(partner, dropTile(npc.coords), duration, hero, count)
            }
        }
    }

    /** "Players will receive X together with Y": the table rolls X, this gives Y. */
    private fun partner(name: String?): Pair<ObjType, Int>? =
        when (name) {
            "mystic_fire_staff" -> HydraDropObjs.mystic_water_staff to 1
            "rune_platebody" -> (if (random.of(2) == 0) HydraDropObjs.rune_platelegs else HydraDropObjs.rune_plateskirt) to 1
            "mystic_robe_top_light" -> HydraDropObjs.mystic_robe_bottom_light to 1
            "3doserangerspotion" -> HydraDropObjs.super_restore_3 to 2
            else -> null
        }

    /** The one pre-roll item [hero] gets, if any (a ring piece moves their count on). */
    private fun preRoll(hero: Player): ObjType? {
        for ((name, denominator) in CHAIN) {
            if (random.of(denominator) != 0) continue
            return if (name == RING_PIECE) nextPiece(hero) else HydraDropObjs.byName.getValue(name)
        }
        return null
    }

    public companion object {
        /** The ring piece [hero] gets now (eye, fang, heart, then round again); their count moves on. */
        public fun nextPiece(hero: Player): ObjType {
            val pieces = HydraDropObjs.ringPieces
            val piece = pieces[hero.ringPieces % pieces.size]
            hero.ringPieces = (hero.ringPieces + 1) % pieces.size
            return piece
        }

        /** His spec's main npc (specs/alchemical_hydra.toml: these are his drops). */
        public const val BOSS: String = "hydraboss"
        public const val RING_PIECE: String = "ring_piece"
        /** The dragon thrownaxe's and knife's "500-1000". */
        public const val STACK_MIN: Int = 500
        public const val STACK_MAX: Int = 1000

        /** The Wiki's nesting order and each roll's own chance (1 in n). */
        public val CHAIN: List<Pair<String, Int>> =
            listOf(
                "dragon_thrownaxe" to 2000,
                "dragon_knife" to 2000,
                "hydra_claw" to 1000,
                "hydra_tail" to 512,
                "hydra_leather" to 512,
                RING_PIECE to 180,
            )

        /** Where his drops fall: the middle of his 6x6 at [sw]. */
        public fun dropTile(sw: CoordGrid): CoordGrid = sw.translate(3, 3)
    }
}

/** The ring piece a player gets next: 0 eye, 1 fang, 2 heart. */
internal var Player.ringPieces: Int by intVarp(HydraDropVarps.ring_pieces)

/** Custom varp 65845 (world range; saved: Perm by default). */
internal object HydraDropVarpBuilds : VarpBuilder() {
    init {
        build("hydra_ring_pieces")
    }
}

internal object HydraDropVarps : VarpReferences() {
    val ring_pieces = find("hydra_ring_pieces")
}

internal object HydraDropObjs : ObjReferences() {
    val dragon_thrownaxe = find("dragon_thrownaxe")
    val dragon_knife = find("dragon_knife")
    val hydra_claw = find("hydra_claw")
    val hydra_tail = find("hydra_tail")
    val hydra_leather = find("hydra_leather")
    val ringPieces = listOf(find("hydra_eye"), find("hydra_fang"), find("hydra_heart"))
    val stacks: Set<ObjType> by lazy { setOf(dragon_thrownaxe, dragon_knife) }
    val mystic_water_staff = find("mystic_water_staff")
    val rune_platelegs = find("rune_platelegs")
    val rune_plateskirt = find("rune_plateskirt")
    val mystic_robe_bottom_light = find("mystic_robe_bottom_light")
    val super_restore_3 = find("3dose2restore")
    val byName: Map<String, ObjType> by lazy {
        mapOf(
            "dragon_thrownaxe" to dragon_thrownaxe,
            "dragon_knife" to dragon_knife,
            "hydra_claw" to hydra_claw,
            "hydra_tail" to hydra_tail,
            "hydra_leather" to hydra_leather,
        )
    }
}
