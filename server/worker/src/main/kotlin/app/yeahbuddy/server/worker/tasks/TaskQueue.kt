// The seam between "a job decides who needs work" and "the work runs". Like handing WorkManager a OneTimeWorkRequest
// per item instead of looping inside one Worker: each user is its own task, so one slow or failing user never holds
// up the rest. Now: InProcessTaskQueue (bounded, in this JVM). M19: Cloud Tasks, which POSTs each task to
// /tasks/memory/consolidate with an OIDC token (max attempts = 1: nothing is retried, the next night reads again).
package app.yeahbuddy.server.worker.tasks

/** One unit of background work. Only ids travel in a task: never memory text or prompts. */
sealed interface WorkerTask {
    data class ConsolidateMemory(val userId: String) : WorkerTask
}

interface TaskQueue {
    /** Accepts [tasks] to run once each, in the background. False = the queue is shutting down (nothing accepted). */
    fun enqueue(tasks: List<WorkerTask>): Boolean
}
