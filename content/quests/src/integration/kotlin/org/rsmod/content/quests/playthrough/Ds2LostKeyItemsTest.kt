package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.dragonslayer2.Ds2Maze
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.playthrough.Ds2Chapters.NORTH_LAND
import org.rsmod.content.quests.playthrough.Ds2Chapters.climbNorth
import org.rsmod.content.quests.playthrough.VorkathStrictRouteTest.Companion.climbIn
import org.rsmod.content.quests.playthrough.VorkathStrictRouteTest.Companion.toUngael
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.inv.UnpackedInvType
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's key items, lost (dropped or destroyed) while the quest still needs them. Wiki, each piece's destroy
 * text: "You'll have to recover it from" its place, and the key's: "You'll have to recover the individual key pieces and
 * remake it." Dragon_Slayer_II.wiki:340, of Ungael: "If you forget one of these items, you will need to return;
 * fortunately, you do not need to fight Vorkath again."
 *
 * - At the forge (130), Brundt's part done (ds2_frem 35): Torfinn's trip, the crater (the boss's own, asleep), the
 *   laboratory's chest again. A lost piece or ancient key comes back, one a player owns anywhere (held or banked) never
 *   twice, and a pack with no room for what the chest still holds takes nothing and counts nothing.
 * - The key remade (135) and then destroyed: each of the four pieces at its place again (Ava's spare orb for the Mort Myre
 *   spot), the forge's anvil makes a new key, the state stays 135, and once the key is owned again every place is shut.
 *
 * Strict (every live script), with the release open as it is for players. Between the places the player is put by each
 * (the routes are the chapters' own tests); Ungael is walked, its gate being the point.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2LostKeyItemsTest {
    /** The release flag as this test found it: put back afterwards, whether the flag ships on or off. */
    private var found = false

    @BeforeEach
    fun openRelease() {
        found = DragonSlayerII.Ds2Release.open
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = found
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`dragon slayer ii at the forge a lost fremennik piece or ancient key comes back from ungael, never twice`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            var world: GameTestScope? = null
            val bankType = cacheTypes.invs[invs.bank]
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *UNGAEL_SCRIPTS, VorkathMultiwayScript::class) {
                    requirements()
                    setVarbit("ds2", DragonSlayerII.FORGE)
                    setVarbit("ds2_frem", Ds2Ungael.PIECE)
                    setLevel("hitpoints", 99)
                    emptyInventory()
                    // Torfinn's trip: the boss's own (his quest talk is the keys' only), not refused at 130.
                    with(VorkathStrictRouteTest) {
                        standAt(RELLEKKA, teleport = true)
                        worldNpc(TORFINN, TORFINN_AT)
                    }
                    toUngael()
                    // Over the south chunks onto the crater's floor: Vorkath asleep, no second fight.
                    climbIn()
                    standAt(NORTH_LAND)
                    climbNorth(out = true)
                    toChest()
                    // Both lost, one free slot: nothing taken, nothing dropped, nothing counted.
                    give("lobster", FULL_PACK - 1)
                    searchChest()
                    expectMessage(Ds2Ungael.CHEST_NO_ROOM)
                    expectNotCarrying(PIECE)
                    expectNotCarrying(ANCIENT_KEY)
                    expectNotOnFloor(PIECE, near = CHEST)
                    expectNotOnFloor(ANCIENT_KEY, near = CHEST)
                    expectVarbit("ds2_frem", Ds2Ungael.PIECE)
                    expectState(DragonSlayerII.FORGE)
                    // Two free: both, and the state stays.
                    server("room for both") { it.inv[FULL_PACK - 2] = null }
                    searchChest()
                    onlyOne(PIECE)
                    onlyOne(ANCIENT_KEY)
                    expectVarbit("ds2_frem", Ds2Ungael.PIECE)
                    expectState(DragonSlayerII.FORGE)
                    // Both owned: the chest is empty.
                    searchChest()
                    expectMessage("The chest is empty.")
                    onlyOne(PIECE)
                    onlyOne(ANCIENT_KEY)
                    // The ancient key banked, the piece lost: the piece only.
                    banked(bankType, { checkNotNull(world) }, ANCIENT_KEY)
                    server("the piece is gone") { player -> remove(player, PIECE) }
                    searchChest()
                    onlyOne(PIECE)
                    expectNotCarrying(ANCIENT_KEY)
                    // The piece banked, the ancient key lost (out of the bank too): the ancient key only.
                    server("the ancient key is gone") { player -> removeBanked(player, bankType, ANCIENT_KEY) }
                    banked(bankType, { checkNotNull(world) }, PIECE)
                    searchChest()
                    onlyOne(ANCIENT_KEY)
                    expectNotCarrying(PIECE)
                    expectState(DragonSlayerII.FORGE)
                }
            ) {
                world = this
            }
        }
    }

    /** The first search with a full pack: before, the key went to the floor and the piece was counted; now nothing. */
    @Test
    fun GameTestState.`dragon slayer ii the first chest search with a full pack takes and counts nothing`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *UNGAEL_SCRIPTS, VorkathMultiwayScript::class) {
                    requirements()
                    setVarbit("ds2", DragonSlayerII.KEYS)
                    setVarbit("ds2_frem", Ds2Ungael.DEFEATED)
                    emptyInventory()
                    toChest(staged = true)
                    give("lobster", FULL_PACK)
                    searchChest()
                    expectMessage(Ds2Ungael.CHEST_NO_ROOM)
                    expectNotOnFloor(PIECE, near = CHEST)
                    expectNotOnFloor(ANCIENT_KEY, near = CHEST)
                    expectVarbit("ds2_frem", Ds2Ungael.DEFEATED)
                    expectState(DragonSlayerII.KEYS)
                    server("room for both") { player -> for (slot in FULL_PACK - 2 until FULL_PACK) player.inv[slot] = null }
                    searchChest()
                    onlyOne(PIECE)
                    onlyOne(ANCIENT_KEY)
                    expectVarbit("ds2_frem", Ds2Ungael.PIECE)
                    expectState(DragonSlayerII.KEYS + 1)
                }
            )
        }
    }

    @Test
    fun GameTestState.`dragon slayer ii a destroyed dragon key is remade from the four pieces again, and only once`() {
        with(DragonSlayerIIPlaythroughTest) {
            PlaythroughMode.strict = true
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *(UNGAEL_SCRIPTS + PIECE_SCRIPTS + FORGE_SCRIPTS).distinct().toTypedArray(), VorkathMultiwayScript::class) {
                    requirements()
                    // The key remade (135), every piece's own part done, the forge lit; the key and the orb destroyed.
                    setVarbit("ds2", DragonSlayerII.KEY_FORGED)
                    setVarbit("ds2_frem", Ds2Ungael.OPENED_DOOR)
                    setVarbit("ds2_zeah", Ds2Crypt.PIECE)
                    setVarbit("ds2_karam", Ds2Maze.PIECE)
                    setVarbit("ds2_mory", Ds2Keys.PIECE)
                    setVarbit("ds2_mory_coord", 1)
                    for (head in HEADS) setVarbit(head, 1)
                    setLevel("hitpoints", 99)
                    emptyInventory()

                    // Ungael: the trip, the crater asleep, the chest gives the piece (the ancient key is spent: frem 40).
                    with(VorkathStrictRouteTest) {
                        standAt(RELLEKKA, teleport = true)
                        worldNpc(TORFINN, TORFINN_AT)
                    }
                    toUngael()
                    climbIn()
                    standAt(NORTH_LAND)
                    climbNorth(out = true)
                    toChest()
                    searchChest()
                    onlyOne(PIECE)
                    expectNotCarrying(ANCIENT_KEY)

                    // Camorra's tomb.
                    give("torch_lit")
                    standAt(IN_CAMORRAS_DOORS, teleport = true)
                    locOp("ds2_tombstone_camorra", "Search", near = TOMB, expectDialogue = true)
                    onlyOne("dragonkin_key_zeah")

                    // The Karamjan maze's centre plinth hands its piece back.
                    standAt(Ds2Maze.BY_CENTRE, teleport = true)
                    locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                    expectMessage("You recover the dragon key piece from the plinth.")
                    onlyOne("dragonkin_key_karam")

                    // Mort Myre: Ava's spare orb (orb and piece both gone), its pull, the spade.
                    talk("anma_assistant", at = AVA, options = listOf("I need your help with a key piece."))
                    expectHeard("You lost it, didn't you?")
                    onlyOne("ds2_orb")
                    standAt(Ds2Keys.DIG_SPOTS[0], teleport = true)
                    heldOp("ds2_orb", "Feel")
                    expectMessage("The orb is pulling you down. The key piece must be buried right here.")
                    give("spade")
                    heldOp("spade", "Dig")
                    expectMessage("You dig up a dragon key piece!")
                    onlyOne("dragonkin_key_mory")
                    expectState(DragonSlayerII.KEY_FORGED)

                    // The forge: a new key, the state stays 135 (nothing counted twice).
                    give("hammer")
                    standAt(Ds2Forge.BY_ANVIL, teleport = true)
                    useOnLoc("dragonkin_key_zeah", "ds2_ac_forge_anvil", near = FORGE_ANVIL, radius = 1, options = listOf("Yes"))
                    expectHeard("You successfully remake the key.")
                    onlyOne("dragonkin_key")
                    for (piece in PIECES) expectNotCarrying(piece)
                    expectState(DragonSlayerII.KEY_FORGED)

                    // The key owned again: the anvil, the tomb, the plinth, the spot and the chest give nothing more.
                    locOp("ds2_ac_forge_anvil", "Smith", near = FORGE_ANVIL, radius = 1)
                    expectMessage("Nothing interesting happens.")
                    standAt(IN_CAMORRAS_DOORS, teleport = true)
                    locOp("ds2_tombstone_camorra", "Search", near = TOMB)
                    expectMessage("You find nothing else in the tomb.")
                    standAt(Ds2Maze.BY_CENTRE, teleport = true)
                    locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                    expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                    standAt(Ds2Keys.DIG_SPOTS[0], teleport = true)
                    heldOp("spade", "Dig")
                    toChest(staged = true)
                    searchChest()
                    expectMessage("The chest is empty.")
                    for (piece in PIECES) expectNotCarrying(piece)
                    onlyOne("dragonkin_key")
                    expectState(DragonSlayerII.KEY_FORGED)
                }
            )
        }
    }

    /** The laboratory from the lab side's landing: in, the lever, the door, by the chest. Staged: put by each. */
    private fun PlaythroughBuilder.toChest(staged: Boolean = false) {
        standAt(Ds2Ungael.LAB_OUT, teleport = staged)
        locOp("ungael_lab_entrance", DragonSlayerIIPlaythroughTest.UNGAEL_ENTER, near = DragonSlayerIIPlaythroughTest.UNGAEL_LAB_DOOR)
        expectNear(Ds2Ungael.LAB_IN, radius = 2)
        standAt(CoordGrid(2260, 10463, 0), teleport = staged)
        locOp("ungael_lab_lever_off", "Pull", near = CoordGrid(2260, 10464, 0), radius = 1)
        standAt(CoordGrid(2287, 10465, 0), teleport = staged)
        locOp("ungael_lab_door", "Open", near = CoordGrid(2288, 10465, 0), radius = 1)
        standAt(BY_CHEST, teleport = staged)
    }

    private fun PlaythroughBuilder.searchChest() {
        locOp("ungael_lab_chest_open_quest", "Search", near = CHEST, radius = 1)
    }

    private fun PlaythroughBuilder.emptyInventory() {
        server("an empty inventory") { player -> for (slot in 0 until FULL_PACK) player.inv[slot] = null }
    }

    /** Exactly one in the pack. */
    private fun PlaythroughBuilder.onlyOne(obj: String) {
        server("one $obj, not two") { player ->
            val id = PlaythroughNames.obj(obj)
            val count = (0 until FULL_PACK).sumOf { slot -> player.inv[slot]?.takeIf { it.id == id }?.count ?: 0 }
            check(count == 1) { "$count of $obj" }
        }
    }

    /** From the pack into the bank, as a deposit leaves it: owned, not carried. */
    private fun PlaythroughBuilder.banked(bankType: UnpackedInvType, world: () -> GameTestScope, obj: String) {
        server("$obj into the bank") { player ->
            remove(player, obj)
            val bank = player.invMap.getOrPut(bankType)
            val type = world().objTypes.types.getValue(PlaythroughNames.obj(obj))
            bank[bank.indices.first { bank[it] == null }] = InvObj(type, 1)
        }
    }

    private fun remove(player: Player, obj: String) {
        val id = PlaythroughNames.obj(obj)
        for (slot in 0 until FULL_PACK) if (player.inv[slot]?.id == id) player.inv[slot] = null
    }

    private fun removeBanked(player: Player, bankType: UnpackedInvType, obj: String) {
        val id = PlaythroughNames.obj(obj)
        val bank = player.invMap.getOrPut(bankType)
        for (slot in bank.indices) if (bank[slot]?.id == id) bank[slot] = null
    }

    private companion object {
        const val PIECE = "dragonkin_key_frem"
        const val ANCIENT_KEY = "ancient_cavern_key"
        val PIECES = listOf("dragonkin_key_frem", "dragonkin_key_zeah", "dragonkin_key_mory", "dragonkin_key_karam")
        val HEADS = listOf("ds2_dragon_head_west", "ds2_dragon_head_north", "ds2_dragon_head_east")
        const val FULL_PACK = 28
        /** The laboratory's chest (map) and the tile south of it (Ds2Chapters.ungaelLab's). */
        val CHEST = CoordGrid(2292, 10466, 0)
        val BY_CHEST = CoordGrid(2292, 10465, 0)
        /** Inside Camorra's doors, where the crypt's way down ends (Ds2KeyPiecesTest's). */
        val IN_CAMORRAS_DOORS = CoordGrid(1504, 9943, 1)
    }
}
