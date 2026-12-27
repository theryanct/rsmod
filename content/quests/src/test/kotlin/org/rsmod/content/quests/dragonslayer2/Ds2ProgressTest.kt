package org.rsmod.content.quests.dragonslayer2

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Dragon Slayer II's saved progress numbers mean what Quest Helper's DragonSlayerII.java says: a step the player does
 * next. 125 to 128 are the same there, any key piece still missing; here one of the four each.
 * Not pinned: 129, all four pieces found. Quest Helper has it too, but no step for our next one, Dallas and Bob.
 */
class Ds2ProgressTest {
    @Test
    fun `dragon slayer ii follows quest helper`() =
        pinned(
            "dragonslayerii",
            DragonSlayerII.STARTED to "talkToDallas",
            DragonSlayerII.LAIR to "talkToDallasOnCrandor",
            DragonSlayerII.LOOK_AROUND to "usePickaxeOnBlockage",
            DragonSlayerII.BLOCKAGE to "usePickaxeOnBlockage",
            DragonSlayerII.TUNNEL to "enterBlockage",
            DragonSlayerII.LAB_FOUND to "investigateMural",
            DragonSlayerII.SPAWN to "killSpawn",
            DragonSlayerII.SPAWN_KILLED to "investigateMuralAgain",
            DragonSlayerII.MURAL_SEEN to "talkToDallasAfterMural",
            DragonSlayerII.FOSSIL to "talkToDallasInHouse",
            DragonSlayerII.PIECES to "talkToDallasWithMapPieces",
            DragonSlayerII.PUZZLE to "startMapPuzzle",
            DragonSlayerII.MAP_SOLVED to "talkToDallasAfterSolvingMap",
            DragonSlayerII.JARDRIC to "talkToJardricInMuseumCamp",
            DragonSlayerII.BUILD_BOAT to "buildRowBoat",
            DragonSlayerII.BOAT_BUILT to "talkToDallasAfterBoatRepair",
            DragonSlayerII.DOORS to "talkToDallasInLithkren",
            DragonSlayerII.LOOK_AROUND_DOORS to "searchSkeleton",
            DragonSlayerII.DIARY_FOUND to "readDiary",
            DragonSlayerII.DIARY_READ to "talkToDallasAfterDiary",
            DragonSlayerII.FIND_BOB to "talkToBob",
            DragonSlayerII.SOPHANEM to "talkToSphinx",
            DragonSlayerII.ONEIROMANCER to "talkToOneiromancer",
            DragonSlayerII.POTION to "fillDreamVial",
            DragonSlayerII.IN_DREAM to "talkToBobInDream",
            DragonSlayerII.ROBERT to "killRobertTheStrong",
            DragonSlayerII.ROBERT_KILLED to "talkToBobAfterRobertFight",
            DragonSlayerII.MEMORIES to "talkToBobAfterRobertFight",
            DragonSlayerII.KEYS to "talkToReldo",
            DragonSlayerII.ONE_PIECE to "talkToAmelia",
            DragonSlayerII.TWO_PIECES to "talkToBrundt",
            DragonSlayerII.THREE_PIECES to "enterKharaziMaze",
            DragonSlayerII.FORGE to "forgeDragonKey",
            DragonSlayerII.KEY_FORGED to "useKeyOnGrandioseDoors",
            DragonSlayerII.DOORS_OPEN to "talkToDallasAfterDoors",
            DragonSlayerII.BOB_ESCAPED to "talkToBobAfterRelease",
            DragonSlayerII.SEE_ROALD to "talkToRoald",
            DragonSlayerII.RECRUIT to "talkToAmik",
            DragonSlayerII.LEADERS_GATHERED to "enterVarrockDiningRoom",
            DragonSlayerII.MEETING_DONE to "talkToBobAfterDiningRoom",
            DragonSlayerII.TO_THE_FLEET to "takeBoatToUngael",
            Ds2Voyage.VOYAGE to "keepShipAfloat",
            Ds2Voyage.WRECKED to "getToMainShip",
            Ds2Battle.RED_KILLED to "getToMainShip",
            Ds2Battle.IRON_KILLED to "getToMainShip",
            Ds2Battle.BRUTAL_KILLED to "getToMainShip",
            Ds2Battle.AT_GRAND_SHIP to "getToMainShip",
            Ds2Voyage.GRAND_SHIP to "kill2Blue2Green",
            Ds2Battle.WAVE_ONE to "killBlackSteelBrutalRedDragon",
            Ds2Battle.WAVE_ONE_FIGHTING to "killBlackSteelBrutalRedDragon",
            Ds2Battle.WAVE_TWO to "killMithAddyAndRuneDragons",
            Ds2Finale.READY to "killGalvek",
            Ds2Finale.FIGHTING to "killGalvek",
            DragonSlayerII.FINISHING to "talkToAlecToFinish",
            DragonSlayerII.ALEC_TOLD to "talkToAlecToFinish",
        )
}
