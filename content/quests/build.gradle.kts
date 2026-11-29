plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.fastutil)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    implementation(projects.content.interfaces.bank)
    implementation(projects.content.other.skillcapes)
    implementation(projects.content.skills.cooking)
    implementation(projects.content.skills.crafting)
    implementation(projects.content.skills.magic.utility)
    implementation(projects.content.skills.mining)
    implementation(projects.content.skills.sailing)
    implementation(projects.content.travel.ships)
    // Quest playthrough runner (src/integration/.../playthrough).
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.death)
    integrationImplementation(projects.content.other.teleportJewellery)
    integrationImplementation(projects.content.other.xpLamps)
    integrationImplementation(projects.content.generic.genericLocs)
    // Barbarian Training: bow lighting and the pyre bone bonus run through the real skill scripts.
    integrationImplementation(projects.content.skills.firemaking)
    integrationImplementation(projects.content.skills.prayer)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.engine.module)
    integrationImplementation(projects.server.shared)
}
