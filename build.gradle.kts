import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    base
}

allprojects {
    group = "com.turing.md"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}

/**
 * JVM flags Chronicle needs on Java 17+ (module system opens/exports).
 * Kept here so every test / JavaExec task in the build gets the same set.
 */
val chronicleJvmArgs = listOf(
    "--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED",
    "--add-exports=java.base/sun.nio.ch=ALL-UNNAMED",
    "--add-exports=jdk.unsupported/sun.misc=ALL-UNNAMED",
    "--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED",
    "--add-opens=jdk.compiler/com.sun.tools.javac=ALL-UNNAMED",
    "--add-opens=java.base/java.lang=ALL-UNNAMED",
    "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
    "--add-opens=java.base/java.io=ALL-UNNAMED",
    "--add-opens=java.base/java.util=ALL-UNNAMED",
)
extra["chronicleJvmArgs"] = chronicleJvmArgs

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "checkstyle")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
        withSourcesJar()
    }

    extensions.configure<CheckstyleExtension> {
        toolVersion = catalog.findVersion("checkstyle").get().requiredVersion
        configFile = rootProject.file("config/checkstyle/checkstyle.xml")
        maxWarnings = 0
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing,-try", "-parameters"))
    }

    dependencies {
        "testImplementation"(platform(catalog.findLibrary("junit-bom").get()))
        "testImplementation"(catalog.findLibrary("junit-jupiter").get())
        "testRuntimeOnly"(catalog.findLibrary("junit-launcher").get())
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform {
            // "slow" = soak / long replay tests, run with ./gradlew slowTest
            excludeTags("slow")
        }
        jvmArgs(chronicleJvmArgs)
        maxHeapSize = "1g"
        testLogging {
            events("failed", "skipped")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }

    tasks.register<Test>("slowTest") {
        description = "Runs tests tagged 'slow' (soak, long replays)."
        group = "verification"
        val testSourceSet = project.extensions.getByType<SourceSetContainer>()["test"]
        testClassesDirs = testSourceSet.output.classesDirs
        classpath = testSourceSet.runtimeClasspath
        useJUnitPlatform { includeTags("slow") }
        jvmArgs(chronicleJvmArgs)
    }
}
