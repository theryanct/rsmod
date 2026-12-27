package org.rsmod.content.quests.framework

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertInstanceOf
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.worn.EquipRequirements
import org.rsmod.api.player.worn.HeldEquipOp
import org.rsmod.api.player.worn.HeldEquipResult
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.teleportjewellery.MythicalCapeGate
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Ds2Release
import org.rsmod.events.EventBus
import org.rsmod.game.inv.InvObj

/** Quest equip requirements: refused before the quest, allowed after; off with QuestGates off. */
@Execution(ExecutionMode.SAME_THREAD)
class QuestEquipRequirementsTest {
    @Test
    fun GameTestState.`every gated obj exists in the cache and is equipable`() = runBasicGameTest {
        QuestEquipRequirements.install()
        val missing = QuestEquipRequirements.questFor.keys.filter { n -> cacheTypes.objs.values.none { it.internalName == n } }
        assertEquals(emptyList<String>(), missing, "obj names not in the cache")
        val registered = EquipRequirements.registered()
        QuestEquipRequirements.questFor.keys.forEach { assertTrue(it in registered, "$it not registered") }
    }

    @Test
    fun GameTestState.`each gated obj is refused before its quest and worn after`() = runBasicGameTest {
        QuestEquipRequirements.install()
        withPlayerInit {
            setMaxLevels(this)
            setFeature(Feature.QuestGates, true) // explicit: the test doesn't depend on the default
            val op = HeldEquipOp(cacheTypes.objs, EventBus())
            for ((name, quest) in QuestEquipRequirements.questFor) {
                val type = cacheTypes.objs.values.first { it.internalName == name }
                for (i in worn.indices) worn[i] = null
                for (i in inv.indices) inv[i] = null
                setQuestState(quest, 0)
                inv[4] = InvObj(type)
                val refused = op.equip(this, invSlot = 4, inventory = inv)
                assertInstanceOf<HeldEquipResult.Fail.QuestRequirements>(refused, name)
                assertTrue(refused.messages.any { quest.name in it }, "$name: ${refused.messages}")
                assertEquals(InvObj(type), inv[4], "$name stays in the inventory")

                setQuestState(quest, quest.complete)
                val allowed = op.equip(this, invSlot = 4, inventory = inv)
                assertInstanceOf<HeldEquipResult.Success>(allowed, name)
            }
        }
    }

    /** While Dragon Slayer II's release is closed nobody can finish it here, so the cape is locked for everyone. */
    @Test
    fun GameTestState.`mythical cape stays locked while dragon slayer ii's release is closed`() = runBasicGameTest {
        QuestEquipRequirements.install()
        val found = Ds2Release.open
        Ds2Release.open = false
        try {
            withPlayerInit {
                setMaxLevels(this)
                setFeature(Feature.QuestGates, true)
                val op = HeldEquipOp(cacheTypes.objs, EventBus())
                val type = cacheTypes.objs.values.first { it.internalName == "mythical_cape" }
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER, DragonSlayerII.COMPLETE)) {
                    for (i in worn.indices) worn[i] = null
                    setQuestState(DRAGON_SLAYER_II, state)
                    inv[4] = InvObj(type)
                    val refused = op.equip(this, invSlot = 4, inventory = inv)
                    assertInstanceOf<HeldEquipResult.Fail.QuestRequirements>(refused, "state $state")
                    assertEquals(listOf(QuestEquipRequirements.DS2_MESSAGE), refused.messages)
                    assertEquals(InvObj(type), inv[4])
                }
            }
        } finally {
            Ds2Release.open = found
        }
    }

    /** Wiki "Mythical cape": "can only be worn by those who have completed the Dragon Slayer II quest". */
    @Test
    fun GameTestState.`with the release open the mythical cape is worn only after dragon slayer ii`() = runBasicGameTest {
        QuestEquipRequirements.install()
        val found = Ds2Release.open
        Ds2Release.open = true
        try {
            withPlayerInit {
                setMaxLevels(this)
                setFeature(Feature.QuestGates, true)
                val op = HeldEquipOp(cacheTypes.objs, EventBus())
                val type = cacheTypes.objs.values.first { it.internalName == "mythical_cape" }
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER, DragonSlayerII.ALEC_TOLD)) {
                    for (i in worn.indices) worn[i] = null
                    setQuestState(DRAGON_SLAYER_II, state)
                    inv[4] = InvObj(type)
                    val refused = op.equip(this, invSlot = 4, inventory = inv)
                    assertInstanceOf<HeldEquipResult.Fail.QuestRequirements>(refused, "state $state")
                    assertEquals(listOf(QuestEquipRequirements.DS2_MESSAGE), refused.messages)
                    assertEquals(InvObj(type), inv[4], "state $state: the cape stays in the inventory")
                }
                setQuestState(DRAGON_SLAYER_II, DragonSlayerII.COMPLETE)
                assertInstanceOf<HeldEquipResult.Success>(op.equip(this, invSlot = 4, inventory = inv))
            }
        } finally {
            Ds2Release.open = found
        }
    }

    /**
     * The cape's teleports (MythicalCapeGate, read by every held, worn and mounted Teleport): with the release open, refused
     * with its line before the quest is done and let through after; with the release closed, or QuestGates off, nobody is
     * refused.
     */
    @Test
    fun GameTestState.`with the release open the mythical cape's teleports are refused until dragon slayer ii is done`() = runBasicGameTest {
        QuestEquipRequirements.install()
        val found = Ds2Release.open
        Ds2Release.open = true
        try {
            withPlayerInit {
                setFeature(Feature.QuestGates, true)
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER, DragonSlayerII.ALEC_TOLD)) {
                    setQuestState(DRAGON_SLAYER_II, state)
                    assertEquals(QuestEquipRequirements.DS2_TELEPORT_MESSAGE, MythicalCapeGate.refusal(this), "state $state")
                }
                setQuestState(DRAGON_SLAYER_II, DragonSlayerII.COMPLETE)
                assertEquals(null, MythicalCapeGate.refusal(this), "completed")
                setQuestState(DRAGON_SLAYER_II, 0)
                setFeature(Feature.QuestGates, false)
                assertEquals(null, MythicalCapeGate.refusal(this), "QuestGates off")
                setFeature(Feature.QuestGates, true)
                Ds2Release.open = false
                assertEquals(null, MythicalCapeGate.refusal(this), "the release closed")
            }
        } finally {
            Ds2Release.open = found
        }
    }

    @Test
    fun GameTestState.`crystal bow needs 50 agility after roving elves`() = runBasicGameTest {
        QuestEquipRequirements.install()
        withPlayerInit {
            setMaxLevels(this)
            setFeature(Feature.QuestGates, true) // explicit: the test doesn't depend on the default
            val op = HeldEquipOp(cacheTypes.objs, EventBus())
            val type = cacheTypes.objs.values.first { it.internalName == "crystal_bow" }
            setQuestState(QuestEquipRequirements.questFor.getValue("crystal_bow"), QuestEquipRequirements.questFor.getValue("crystal_bow").complete)
            statMap.setBaseLevel(org.rsmod.api.config.refs.stats.agility, 49.toByte())
            inv[4] = InvObj(type)
            val refused = op.equip(this, invSlot = 4, inventory = inv)
            assertInstanceOf<HeldEquipResult.Fail.QuestRequirements>(refused)
            assertEquals(listOf("You need an Agility level of 50 to wield this."), refused.messages)
            statMap.setBaseLevel(org.rsmod.api.config.refs.stats.agility, 50.toByte())
            assertInstanceOf<HeldEquipResult.Success>(op.equip(this, invSlot = 4, inventory = inv))
        }
    }

    @Test
    fun GameTestState.`with quest gates off the requirement is not checked`() = runBasicGameTest {
        QuestEquipRequirements.install()
        withPlayerInit {
            setMaxLevels(this)
            setFeature(Feature.QuestGates, false)
            val op = HeldEquipOp(cacheTypes.objs, EventBus())
            val type = cacheTypes.objs.values.first { it.internalName == "dragon_scimitar" }
            setQuestState(QuestEquipRequirements.questFor.getValue("dragon_scimitar"), 0)
            inv[4] = InvObj(type)
            assertInstanceOf<HeldEquipResult.Success>(op.equip(this, invSlot = 4, inventory = inv))
        }
    }
}
