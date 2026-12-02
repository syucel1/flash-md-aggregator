description = "Normaliser: raw venue events -> canonical md.normalised events."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
}
