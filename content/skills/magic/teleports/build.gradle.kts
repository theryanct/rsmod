plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.spells)
    // WildernessLevel: the one Wilderness check every teleport shares.
    implementation(projects.content.other.teleportJewellery)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
}
