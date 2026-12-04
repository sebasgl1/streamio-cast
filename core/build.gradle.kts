// Lógica compartida por la app de Android y la de Windows: addons, streams, seguimiento,
// sincronización con Stremio, subtítulos, torrents y servidor local. Sin nada de Android.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    // Solo la parte Java; cada app pone su binario nativo (Android arm64 o Windows x64).
    api("org.libtorrent4j:libtorrent4j:2.1.0-39")

    testImplementation("junit:junit:4.13.2")
}
