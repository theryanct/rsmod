plugins {
    id("base-conventions")
}

dependencies {
    implementation(libs.rsprot.api)
    implementation(projects.api.pluginCommons)
    implementation(projects.content.other.skillcapes)
}
