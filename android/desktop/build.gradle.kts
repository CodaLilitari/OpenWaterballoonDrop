plugins {
    application
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(17) }

val decoderSource by configurations.creating

dependencies {
    decoderSource("javazoom:jlayer:1.0.1:sources") { isTransitive = false }
    implementation(project(":core"))
    implementation("javazoom:jlayer:1.0.1")
    testImplementation(testFixtures(project(":core")))
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("com.openwbd3.desktop.DesktopAppKt")
    applicationName = "OpenWaterballoonDrop"
    applicationDistribution.from(decoderSource) { into("third-party") }
    applicationDistribution.from(rootDir.parentFile) {
        include(
            "LICENSE", "LICENSE-ADDENDUM.md", "NOTICE", "README.md", "CHANGELOG.md",
            "docs/formats.md", "docs/mechanics.md", "docs/porting-analysis.md", "docs/first-game.md",
            "docs/android.png", "docs/desktop.png", "docs/screenshots/*.png", "data/known-files.json",
        )
    }
}

tasks.distZip {
    archiveFileName.set("OpenWaterballoonDrop-desktop.zip")
}

tasks.test {
    inputs.property("windowSmokeTest", System.getenv("WBD_WINDOW_TEST").orEmpty())
    inputs.property("isolatedWindow", System.getenv("WBD_XVFB_TEST").orEmpty())
}
