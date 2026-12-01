plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.familyarchive.core"
    compileSdk = 35

    defaultConfig { minSdk = 28 }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Exposed: ArchiveApi's signatures use Retrofit/OkHttp types and the DTOs are @Serializable.
    api(libs.retrofit)
    api(libs.okhttp)
    api(libs.serialization.json)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.security.crypto)
    implementation(libs.core.ktx)
    implementation(libs.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
