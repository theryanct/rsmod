plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.map)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(projects.api.net)
    integrationImplementation(libs.rsprot.api)
    // MuseumCampTest: the built camp locs' generic ops (bank chest, well, cooking pot, wheel, loom).
    integrationImplementation(projects.content.generic.genericLocs)
    integrationImplementation(projects.content.skills.cooking)
    integrationImplementation(projects.content.skills.crafting)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    // WildernessLevel: the one Wilderness check every teleport shares.
    implementation(projects.content.other.teleportJewellery)
    // MinigameTeleportScript.inHouse: Minigame Teleport refuses inside the house.
    implementation(projects.content.travel.minigameTeleports)
    implementation(projects.content.other.pets)
    implementation(projects.content.other.skillcapes)
    implementation(projects.content.quests)
}
