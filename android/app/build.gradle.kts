plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// UrbanClay's Supabase project. The publishable key is designed to be public (it ships inside apps);
// data is protected by each salesperson's login and the database's row-level security rules.
// GitHub secrets with these names override the built-in values if the project ever moves.
fun envOrNull(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
val supabaseUrl: String = envOrNull("SUPABASE_URL") ?: "https://ttdqcqzdfpqlonbiftwg.supabase.co"
val supabaseAnonKey: String = envOrNull("SUPABASE_PUBLISHABLE_KEY") ?: envOrNull("SUPABASE_ANON_KEY")
    ?: "sb_publishable_aLBHJHcOABKL2G7IG5Uepg_L-pf8ABF"

android {
    namespace = "com.urbanclay.sales"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.urbanclay.sales"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Installed directly on team phones (not the Play Store), so the standard debug key signs it.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
