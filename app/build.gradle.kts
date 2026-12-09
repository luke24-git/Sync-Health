import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Chiavi sviluppatore incorporate (facoltative): file chiavi.properties nella cartella principale,
// non incluso nella repository. Con le chiavi, gli utenti accedono ai servizi solo con il loro account.
val chiavi = Properties().apply {
    val f = rootProject.file("chiavi.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun chiave(nome: String) = "\"" + chiavi.getProperty(nome, "").trim().replace("\\", "").replace("\"", "") + "\""

android {
    namespace = "it.pontesalute"
    compileSdk = 36

    defaultConfig {
        applicationId = "it.pontesalute"
        minSdk = 28
        targetSdk = 36
        versionCode = 22
        versionName = "3.10"
        for (s in listOf("STRAVA", "OURA", "POLAR", "WITHINGS")) {
            buildConfigField("String", "${s}_ID", chiave("${s.lowercase()}.client_id"))
            buildConfigField("String", "${s}_SECRET", chiave("${s.lowercase()}.client_secret"))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Zip con password (ZipCrypto e AES) dell'esportazione di Zepp
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    testImplementation("junit:junit:4.13.2")
}
