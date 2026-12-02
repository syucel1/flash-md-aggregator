description = "Aggregation engine: source books, aggregated books, views, publication."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
}
