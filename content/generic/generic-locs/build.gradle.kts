plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.player)
    // KaruulmHeatTest: the heat's hits land through the player hit script.
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.engine.routefinder)
}
