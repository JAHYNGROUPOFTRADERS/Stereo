plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.jvm) apply false
}

// CI diagnostics: surface failure cause as a GitHub annotation (logs are
// not always accessible). Harmless locally.
gradle.buildFinished {
    val failure = this.failure
    if (failure != null) {
        val msg = generateSequence(failure as Throwable?) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" | ")
            .take(1500)
            .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
        println("::error::BUILD_FAILURE $msg")
    }
}

gradle.addListener(object : org.gradle.api.execution.TaskExecutionListener {
    override fun beforeExecute(task: org.gradle.api.Task) {}
    override fun afterExecute(task: org.gradle.api.Task, state: org.gradle.api.tasks.TaskState) {
        val failure = state.failure ?: return
        val trace = generateSequence(failure as Throwable?) { it.cause }
            .joinToString("\nCAUSE: ") { it.javaClass.name + ": " + (it.message ?: "") }
            .take(6000)
            .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
        println("::error::TASK_FAILURE ${task.path} $trace")
    }
})

val kotlinErrorListener = org.gradle.api.logging.StandardOutputListener { msg ->
    msg.toString().lines()
        .filter { it.startsWith("e:") || it.contains(": error:") }
        .forEach {
            val clean = it.take(1500).replace("%", "%25").replace("\n", "%0A")
            println("::error::KOTLIN $clean")
        }
}
gradle.projectsEvaluated {
    allprojects {
        logging.addStandardOutputListener(kotlinErrorListener)
        logging.addStandardErrorListener(kotlinErrorListener)
    }
}
