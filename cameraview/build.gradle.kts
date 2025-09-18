plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.otaliastudios.cameraview"
    compileSdk = 34

    defaultConfig {
        minSdk = 29

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {

    api(project(":rtmp"))

    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)



    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.play.services.tasks)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.annotation)
    implementation(libs.egloo)
    implementation(libs.appcenter.analytics)
    implementation(libs.appcenter.crashes)


    implementation(libs.androidx.core.ktx)

}