import net.thebrokenscript.gradle.CompressAudioTask

plugins {
    id("java")
}

tasks.jar {
    entryCompression = ZipEntryCompression.DEFLATED
}

// this aint workin :(
tasks.register<CompressAudioTask>("compressAudio") {
    group = "Optimization"
    resFolder = file("src/main/resources")
}
