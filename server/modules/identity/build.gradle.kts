// Identity module: users (Firebase UID as id), profiles, consents, devices and data requests (V001 + V003),
// and the /v1/me* routes over them. Request/response bodies are the shared DTOs from :shared (model/account).

plugins {
    id("yb.jvm-library")
}

dependencies {
    api(libs.exposed.core)
    api(libs.exposed.java.time) // timestamp columns are part of the table objects other modules query
    implementation(project(":server:core")) // auth (call.user), idempotency, ApiException, Exposed JDBC
    api(project(":shared")) // the account DTOs routes speak (MeResponse, ConsentDto, ...)

    testImplementation(libs.kotlinx.coroutines.test)
}
