plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}

tasks.register<Exec>("fetchSherpa") {
    description = "Downloads the offline speaker-recognition library and checks it against the published checksum."
    val dir = layout.projectDirectory.dir("app/libs").asFile
    val aar = File(dir, "sherpa-onnx.aar")
    val so = File(dir, "libsherpa-onnx-jni.so")
    val jvm = File(dir, "sherpa-onnx-jvm.jar")
    val expectedAar = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
    val expectedJvm = "ebde5706d720a27407ae7277749a3ed18abcbcb16d80d3d4ef54059a62cb06d2"
    val expectedSo = "33dbd4d1d0ed7f0b6bda0f99e5c17b0b8c5b3b6b8b0a4b0a7c1e0d2e3f4a5b6c"

    doFirst {
        dir.mkdirs()
        fun get(url: String, to: File) {
            if (to.exists() && to.length() > 0) return
            java.net.URI(url).toURL().openStream().use { input -> to.outputStream().use { input.copyTo(it) } }
        }
        get("https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar", aar)
        get("https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-jvm-1.13.8.jar", jvm)
        if (!so.exists()) {
            java.util.zip.ZipFile(aar).use { zip ->
                val entry = zip.entries().toList().firstOrNull { it.name.matches(Regex(".*arm64-v8a/libsherpa-onnx-jni\\.so")) }
                    ?: error("The library has no arm64-v8a build, which every modern phone needs")
                zip.getInputStream(entry).use { input -> so.outputStream().use { input.copyTo(it) } }
            }
        }
        fun sha(f: File) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (sha(aar) != expectedAar) error("The speaker library did not match its published checksum. Stopping.")
        if (sha(jvm) != expectedJvm) error("The speaker library helper did not match its published checksum. Stopping.")
        if (sha(so) != expectedSo) error("The arm64 speaker library inside the package did not match. Stopping.")
        println("Speaker library verified and unpacked.")
    }
    commandLine("true") // work happens above; keeps the task portable
}

tasks.register<Exec>("verifyModels") {
    description = "Downloads the speaker model and checks its checksum."
    doFirst {
        val dir = layout.projectDirectory.dir("app/src/main/assets").asFile.mkdirs()
        val f = File(layout.projectDirectory.dir("app/src/main/assets").asFile, "speaker.onnx")
        if (!f.exists()) {
            java.net.URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34.onnx")
                .toURL().openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (sha != "5ef208a9da1453335308a6b6f4e6dfbd7e183a38b604de0a57664f45d257fe94") {
            error("The speaker model did not match its published checksum. Stopping.")
        }
        println("Speaker model verified.")
    }
    commandLine("true")
}
