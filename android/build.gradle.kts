plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.25" apply false
    id("org.jetbrains.kotlin.jvm") version "1.9.25" apply false
}

// Never reuse an asset-free result for a run with local game files.
subprojects {
    tasks.withType<Test>().configureEach {
        if (name != "test") return@configureEach
        for (key in listOf("WBD1_DCR", "WBD2_DCR", "WBD3_DCR", "WBD4_DCR")) {
            val path = System.getenv(key)?.takeIf { it.isNotBlank() }
            inputs.property(key, path.orEmpty())
            if (path != null) inputs.file(path).withPropertyName("${key}_file")
        }
    }
}
