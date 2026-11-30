plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.fastutil)
    implementation(libs.rsprot.api)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    implementation(projects.content.interfaces.bank)
    implementation(projects.content.other.skillcapes)
    implementation(projects.content.generic.genericFood)
    implementation(projects.content.skills.cooking)
    implementation(projects.content.skills.crafting)
    implementation(projects.content.skills.farming)
    implementation(projects.content.skills.fishing)
    implementation(projects.content.skills.magic.utility)
    implementation(projects.content.skills.mining)
    implementation(projects.content.skills.runecraft)
    implementation(projects.content.skills.sailing)
    implementation(projects.content.skills.thieving)
    implementation(projects.content.travel.fairyRings)
    implementation(projects.content.travel.ships)
    // Quest playthrough runner (src/integration/.../playthrough).
    integrationImplementation(libs.fastutil)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.death)
    integrationImplementation(projects.content.other.teleportJewellery)
    integrationImplementation(projects.content.other.xpLamps)
    integrationImplementation(projects.content.other.achievementDiaries)
    // Lumbridge & Draynor diary: Hans + Mikasi (LumbridgeDiaryEasyTest).
    integrationImplementation(projects.content.areas.city.lumbridge)
    integrationImplementation(projects.content.generic.genericLocs)
    // Varrock diary: the Lumber Yard's dying tree (VarrockDiaryEasyTest).
    integrationImplementation(projects.content.skills.woodcutting)
    integrationImplementation(projects.content.skills.slayer)
    // Falador Easy blurite limbs at Doric's anvil (FaladorDiaryEasyTest).
    integrationImplementation(projects.content.skills.smithing)
    // The Sawmill operator across his hut counter: Buy-plank (construction) and Trade (shops).
    integrationImplementation(projects.content.generic.genericShops)
    integrationImplementation(projects.content.skills.construction)
    integrationImplementation(projects.content.areas.misc.worldSpawns)
    // Barbarian Training: bow lighting and the pyre bone bonus run through the real skill scripts.
    integrationImplementation(projects.content.skills.firemaking)
    integrationImplementation(projects.content.skills.prayer)
    // The Depths of Despair: the Crabclaw Caves obstacles are agility.tsv shortcut rows.
    integrationImplementation(projects.content.skills.agility)
    // Fairytale II: the magic essence is made through the real herblore scripts.
    integrationImplementation(projects.content.skills.herblore)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.objPlugin)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.engine.module)
    integrationImplementation(projects.server.shared)
    // Strict playthrough mode: the gameplay-problems listener is a logback appender.
    integrationImplementation(libs.logback.classic)
    // Strict mode's planner uses the charter ships (TransportGraph).
    integrationImplementation(projects.content.travel.charter)
    integrationImplementation(projects.content.minigames.gnomeBall)
    integrationImplementation(projects.content.travel.magicCarpets)
    integrationImplementation(projects.content.skills.fletching)
    // Strict mode loads every live PluginScript (StrictScripts: the server's ClassGraph scan;
    // server:shared already puts every content/api plugin module on this classpath).
    integrationImplementation(libs.classgraph)
}

// Strict quest report (StrictQuestReportTest): `-Pstrict=true` turns it on (or env STRICT_QUESTS=1).
tasks.withType<Test>().configureEach {
    providers.gradleProperty("strict").orNull?.let { systemProperty("strict", it) }
}
