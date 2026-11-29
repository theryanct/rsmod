plugins {
    id("base-conventions")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.type.typeSymbols)
    implementation(projects.content.skills.magic.utility)
}
