// Work every app start needs, whichever screen opens first. Both apps call start() once, right after Koin starts
// (Android: YeahBuddyApp.onCreate; iOS: setUpKoin in IosKoin.kt). It only launches background work, so the first
// frame never waits for it.
// M07: the bundled exercise catalog is seeded here. History joins it for each exercise's split and muscles, so a
// freshly signed-in phone that stays on Today would otherwise show its pulled workouts as "Workout" with no muscles
// until Workouts is opened. The history Flows re-emit once the seed writes the catalog.
package app.yeahbuddy.startup

import app.yeahbuddy.catalog.CatalogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppStartup(
    private val catalog: CatalogRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default), // app-wide
) {
    fun start() {
        scope.launch { catalog.seedIfNeeded() } // idempotent and lock-guarded: the Workouts tab may also call it
    }
}
