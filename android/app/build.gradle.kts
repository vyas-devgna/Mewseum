import java.net.HttpURLConnection
import java.net.URI
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

data class ModelAsset(val file: String, val repository: String, val path: String, val bytes: Long, val sha256: String)

val publicModels = listOf(
    ModelAsset("scenes.onnx", "onnx-community/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M-ONNX/resolve/3db5c5bb7947742868eaa7aa12ea4649f9d4f082",
        "onnx/model_quantized.onnx", 84_740_686, "cd682e9bd91142c5bc74ac53ac5cb5a87e0ee16a95ca33ffc902b8d4a3e1283a"),
    ModelAsset("tokenizer.json", "onnx-community/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M-ONNX/resolve/3db5c5bb7947742868eaa7aa12ea4649f9d4f082",
        "tokenizer.json", 3_642_073, "6d9109cc838977f3ca94a379eec36aecc7c807e1785cd729660ca2fc0171fb35"),
    ModelAsset("pets.onnx", "onnxmodelzoo/ssd_mobilenet_v1_12-int8/resolve/929618539097dbeb779c13aed75dfe346d016d48",
        "ssd_mobilenet_v1_12-int8.onnx", 9_540_809, "2b79e6a7fb1ec6a33f332b9b10d82d9de4b7b49dcd26b5946921bb356895c954"),
    ModelAsset("details.onnx", "Xenova/dinov2-small/resolve/c2bb04a51fab207c420665f1946016107bffc701",
        "onnx/model_quantized.onnx", 24_451_943, "3afdc8bc63b50558d6e5770f5b799bb82455c2311183a2de43803f343a29d917"),
    ModelAsset("portrait-encoder.onnx", "Acly/MobileSAM/resolve/0d3b403339b4674a82493d5e97964dd78089ddc8",
        "mobile_sam_image_encoder.onnx", 28_157_093, "580f5fb648ea1062c0aabc26217aed56921985f03f0cbbd852bba81d760cc749"),
    ModelAsset("portrait-mask.onnx", "Acly/MobileSAM/resolve/0d3b403339b4674a82493d5e97964dd78089ddc8",
        "sam_mask_decoder_single.onnx", 16_501_323, "93915fc7c993ab9d59ab8c9ccd3bce37f7509c81ab4150a74abd4d2abbd8570d"),
    ModelAsset("enhance.onnx", "skillsafe-ai/realesrgan-x2plus/resolve/8166b63ed4baafea3c2867a01050c6af919527d7",
        "model.onnx", 67_076_136, "7eb5e9eb507df603c0c04b49b23c86a362e0a01575bfbbac891d970f9c331888"),
)
val bundledModels = layout.buildDirectory.dir("generated/mewseum-models")
val prepareModelAssets = tasks.register("prepareModelAssets") {
    inputs.property("models", publicModels.map(ModelAsset::toString))
    outputs.dir(bundledModels)
    doLast {
        val directory = bundledModels.get().asFile.resolve("models").apply { mkdirs() }
        for (asset in publicModels) {
            val target = directory.resolve(asset.file)
            fun valid(file: File): Boolean {
                if (file.length() != asset.bytes) return false
                val digest = file.inputStream().use { MessageDigest.getInstance("SHA-256").let { md ->
                    DigestInputStream(it, md).transferTo(OutputStream.nullOutputStream())
                    md.digest().joinToString("") { byte -> "%02x".format(byte) }
                } }
                return digest == asset.sha256
            }
            if (valid(target)) continue
            val temporary = directory.resolve("${asset.file}.part")
            val connection = URI("https://huggingface.co/${asset.repository}/${asset.path}").toURL()
                .openConnection() as HttpURLConnection
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            try {
                connection.inputStream.use { source ->
                    temporary.outputStream().use { destination ->
                        val buffer = ByteArray(64 * 1024)
                        var written = 0L
                        while (true) {
                            val length = source.read(buffer)
                            if (length < 0) break
                            written += length
                            check(written <= asset.bytes) { "${asset.file} exceeded its pinned size." }
                            destination.write(buffer, 0, length)
                        }
                    }
                }
                check(valid(temporary)) { "${asset.file} failed its pinned integrity check." }
                Files.move(temporary.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE)
            } finally {
                connection.disconnect()
                temporary.delete()
            }
        }
    }
}

val releaseSigning = listOf("MEWSEUM_KEYSTORE", "MEWSEUM_KEYSTORE_PASSWORD", "MEWSEUM_KEY_ALIAS", "MEWSEUM_KEY_PASSWORD")
    .associateWith { name -> providers.environmentVariable(name).orElse(providers.gradleProperty(name)) }
    .mapValues { (_, value) -> value.orNull }

android {
    namespace = "app.mewseum"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.mewseum"
        minSdk = 28
        targetSdk = 36
        versionCode = 10
        versionName = "0.6.1"
    }

    testOptions {
        screenshotTests.create("screenshotTest") {
            engineVersion = "0.0.1-alpha16"
            targetVariants.add("debug")
            dependencies {
                implementation("androidx.compose.ui:ui-tooling")
                implementation("com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha16")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    val releaseKey = if (releaseSigning.values.all { !it.isNullOrBlank() }) {
        signingConfigs.create("mewseumRelease") {
            storeFile = file(requireNotNull(releaseSigning["MEWSEUM_KEYSTORE"]))
            storePassword = releaseSigning["MEWSEUM_KEYSTORE_PASSWORD"]
            keyAlias = releaseSigning["MEWSEUM_KEY_ALIAS"]
            keyPassword = releaseSigning["MEWSEUM_KEY_PASSWORD"]
        }
    } else null

    buildTypes {
        release {
            if (releaseKey != null) signingConfig = releaseKey
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    sourceSets["main"].assets.srcDir(bundledModels.get().asFile)
    androidResources.noCompress.add("onnx")

    buildFeatures {
        compose = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

tasks.named("preBuild").configure { dependsOn(prepareModelAssets) }

dependencies {
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material)
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.datastore)
    implementation(libs.exif)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.room)
    ksp(libs.room.compiler)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.serialization)
    implementation(libs.work)
    implementation(libs.onnx)
    implementation(libs.ocr)
    implementation(libs.telephoto.coil)
    implementation(libs.coil.gif)
    implementation(libs.haze.blur)
    testImplementation(libs.junit)
}
