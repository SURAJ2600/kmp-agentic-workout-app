// Training module: the user's synced training data (V009: training.* + sync.*) and the /v1/sync push/pull routes
// over it. Bodies are the shared sync DTOs from :shared (model/sync), so the server and the apps speak one JSON shape.

plugins {
    id("yb.jvm-library")
}

dependencies {
    api(libs.exposed.core)
    api(libs.exposed.java.time) // timestamp columns
    implementation(project(":server:core")) // auth (call.user), ApiException, Exposed JDBC
    implementation(project(":server:modules:identity")) // identity.users (account status)
    implementation(project(":server:modules:catalog")) // catalog.exercises / programs (existence, exercise names)
    api(project(":shared")) // PushRequest, PullResult and the row DTOs
}
