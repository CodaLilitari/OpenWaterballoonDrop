plugins {
    `java-test-fixtures`
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

// A fixed, data-only allowlist. Never copy the player's locally built packs.
sourceSets.main {
    resources.srcDir(rootDir.parentFile.resolve("packs"))
    resources.include((1..4).map { "hd/wbd$it.properties" })
}

dependencies {
    implementation("javazoom:jlayer:1.0.1")
    testImplementation("junit:junit:4.13.2")
}
