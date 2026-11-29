plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // TanningTest drives the tanner interface through the real If1ButtonHandler.
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.pluginCommons)
}
