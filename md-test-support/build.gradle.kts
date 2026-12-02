description = "Test helpers shared across modules (allocation gate, temp dirs, fixtures)."

dependencies {
    api(project(":md-transport-api"))
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
}
