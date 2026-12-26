plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// All variants ship the exact notices from this checkout, including debug and Preview.
val noticeAssets = layout.buildDirectory.dir("generated/noticeAssets")
val bundleNotices by tasks.registering(Sync::class) {
    val repo = rootDir.parentFile
    from(repo.resolve("NOTICE"), repo.resolve("LICENSE"), repo.resolve("LICENSE-ADDENDUM.md"))
    from(rootDir.resolve("desktop/src/dist/third-party/JetBrains.txt"))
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
    implementation(project(":core"))
    testImplementation(testFixtures(project(":core")))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
