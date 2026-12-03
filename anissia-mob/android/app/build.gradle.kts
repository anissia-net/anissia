import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("dev.flutter.flutter-gradle-plugin")
}

val releaseKeystore = providers.environmentVariable("ANISSIA_ANDROID_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("ANISSIA_ANDROID_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANISSIA_ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ANISSIA_ANDROID_KEY_PASSWORD").orNull
val canSignRelease = listOf(releaseKeystore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }
val firebaseConfig = providers.environmentVariable("ANISSIA_FIREBASE_CONFIG").orNull
    ?.let(::file) ?: rootProject.file("../../ailog/runtime/firebase/google-services.json")
val firebaseResources = if (firebaseConfig.isFile) {
    val config = JsonSlurper().parse(firebaseConfig) as Map<*, *>
    val project = config["project_info"] as Map<*, *>
    val client = (config["client"] as List<*>).filterIsInstance<Map<*, *>>().firstOrNull {
        val info = it["client_info"] as? Map<*, *>
        (info?.get("android_client_info") as? Map<*, *>)?.get("package_name") == "anissia.android"
    } ?: throw GradleException("Firebase config must contain the anissia.android app.")
    val info = client["client_info"] as Map<*, *>
    val apiKey = (client["api_key"] as List<*>).filterIsInstance<Map<*, *>>().first()["current_key"]
    mapOf(
        "google_app_id" to info["mobilesdk_app_id"],
        "google_api_key" to apiKey,
        "gcm_defaultSenderId" to project["project_number"],
        "project_id" to project["project_id"],
    ).mapValues { (_, value) ->
        value?.toString()?.takeIf { it.isNotBlank() }
            ?: throw GradleException("Firebase config is missing a required value.")
    }
} else emptyMap()

android {
    namespace = "anissia.android"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    buildFeatures {
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "anissia.android"
        minSdk = 31
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName.replace(Regex("""^(\d+\.\d+)\.0$"""), "$1")
        firebaseResources.forEach { (name, value) -> resValue("string", name, value) }
    }

    if (canSignRelease) {
        signingConfigs.create("production") {
            storeFile = file(releaseKeystore!!)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        release {
            if (canSignRelease) signingConfig = signingConfigs.getByName("production")
        }
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.work:work-runtime:2.12.0")
    testImplementation("junit:junit:4.13.2")
}

gradle.taskGraph.whenReady {
    if (allTasks.any { it.project == project && it.name.contains("Release") } && !canSignRelease) {
        throw GradleException("Release signing requires ANISSIA_ANDROID_KEYSTORE, ANISSIA_ANDROID_STORE_PASSWORD, ANISSIA_ANDROID_KEY_ALIAS and ANISSIA_ANDROID_KEY_PASSWORD.")
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter { source = "../.." }
