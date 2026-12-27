plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// All variants ship the exact notices from this checkout, including debug and Preview.
val noticeAssets = layout.buildDirectory.dir("generated/noticeAssets")
val decoderSource by configurations.creating
val bundleNotices by tasks.registering(Sync::class) {
    val repo = rootDir.parentFile
    from(repo.resolve("NOTICE"), repo.resolve("LICENSE"), repo.resolve("LICENSE-ADDENDUM.md"))
    from(rootDir.resolve("desktop/src/dist/third-party")) {
        include("JetBrains.txt", "JLayer.txt", "LGPL-2.txt")
    }
    from(decoderSource)
    into(noticeAssets.map { it.dir("legal") })
}

android {
    namespace = "com.openwbd3.app"
    compileSdk = 34
    sourceSets.getByName("main").assets.srcDir(noticeAssets)

    defaultConfig {
        applicationId = "com.openwbd3.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "0.4.0"
    }

    buildTypes {
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
        }
        // A local signing key cannot update either of the published 0.4.0 installs.
        create("hdPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".hdpreview"
            versionNameSuffix = "-hd-preview"
        }
        release {
            isMinifyEnabled = false
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

tasks.named("preBuild") { dependsOn(bundleNotices) }

dependencies {
    decoderSource("javazoom:jlayer:1.0.1:sources") { isTransitive = false }
    implementation(project(":core"))
    testImplementation(testFixtures(project(":core")))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
