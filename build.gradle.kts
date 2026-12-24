plugins {
    alias(libs.plugins.android.application) apply false
    // Só define a versão do Kotlin embutido no AGP; não é aplicado no módulo.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
