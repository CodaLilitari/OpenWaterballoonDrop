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

dependencies {
    implementation("javazoom:jlayer:1.0.1")
    testImplementation("junit:junit:4.13.2")
}
