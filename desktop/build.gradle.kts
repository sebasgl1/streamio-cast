import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Streamio Cast para Windows: el mismo catálogo que la app de Android, con mpv como reproductor
// (decodificación por hardware, RTX Video Super Resolution, RTX Video HDR y fluidez con RIFE).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(17)
}

// Número de la compilación de GitHub Actions (0 = compilada a mano).
val buildNumber = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 0

// La versión queda escrita en un recurso para mostrarla en Ajustes.
val writeVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    outputs.dir(out)
    inputs.property("build", buildNumber)
    doLast {
        val file = out.get().file("streamio-version.txt").asFile
        file.parentFile.mkdirs()
        file.writeText(buildNumber.toString())
    }
}
sourceSets.main {
    resources.srcDir(writeVersion)
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    // Carátulas y fondos
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")

    // Motor de torrents: binario nativo de Windows x64
    runtimeOnly("org.libtorrent4j:libtorrent4j-windows:2.1.0-39")

    testImplementation("junit:junit:4.13.2")
}

// Copia la DLL de libtorrent4j (viene dentro de un .jar) junto a los recursos de la app.
val copyLibtorrentDll by tasks.registering(Copy::class) {
    val runtime = configurations.named("runtimeClasspath")
    from({ runtime.get().filter { it.name.startsWith("libtorrent4j-windows") }.map { zipTree(it) } }) {
        include("**/libtorrent4j.dll")
        eachFile { path = name }
    }
    includeEmptyDirs = false
    into(layout.projectDirectory.dir("resources/windows"))
}

compose.desktop {
    application {
        mainClass = "com.sebasgl1.streamiocast.desktop.MainKt"
        jvmArgs += listOf("-Xmx1g", "-Dfile.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Streamio Cast"
            // Windows exige MAYOR.MENOR.COMPILACIÓN con la compilación hasta 65535.
            packageVersion = "1.0.${maxOf(1, buildNumber)}"
            description = "Catálogo de Stremio con reproductor mpv para tarjetas NVIDIA"
            vendor = "sebasgl1"
            // mpv, su configuración y los scripts van junto a la app (resources/windows/…).
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            includeAllModules = true

            windows {
                iconFile.set(project.layout.projectDirectory.file("icons/icono.ico"))
                menuGroup = "Streamio Cast"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Fijo: así cada versión nueva se instala encima de la anterior.
                upgradeUuid = "5b0f5a43-9f1e-4f43-9a3b-2a6e3f0c7d11"
            }
        }
    }
}
