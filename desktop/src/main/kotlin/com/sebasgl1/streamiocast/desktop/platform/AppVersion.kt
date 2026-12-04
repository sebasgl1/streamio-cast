package com.sebasgl1.streamiocast.desktop.platform

/** Número de compilación de GitHub Actions ("windows-v1.0.N"); 0 si se compiló a mano. */
object AppVersion {
    val build: Int by lazy {
        runCatching {
            AppVersion::class.java.getResourceAsStream("/streamio-version.txt")?.use { it.readBytes().decodeToString().trim().toInt() }
        }.getOrNull() ?: 0
    }

    val label: String get() = if (build > 0) "1.0.$build" else "compilada a mano"
}
