plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.scriptAdvanced)
    implementation(projects.content.skills.mining)
    implementation(projects.content.skills.woodcutting)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
}
