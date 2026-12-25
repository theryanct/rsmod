plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.content.interfaces.bank)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.objCharges)
    integrationImplementation(projects.api.net)
    integrationImplementation(libs.rsprot.api)
}
