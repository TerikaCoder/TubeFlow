package com.tubeflow.app.data.extraction

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class PythonInitializationException(message: String) : Exception(message)

class PythonExecutionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Owns the embedded CPython runtime (via Chaquopy) and serialises calls into the
 * Python extraction bridge. All calls run on [Dispatchers.IO]; the Python bridge
 * is never mocked and never fabricates successful results.
 */
class PythonExecutor(context: Context) {
    private val appContext = context.applicationContext
    private val initLock = Any()
    private val callMutex = Mutex()

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    var initializationError: String? = null
        private set

    val isReady: Boolean
        get() = initialized && Python.isStarted()

    /**
     * Starts the embedded Python interpreter exactly once per process. Safe to call
     * repeatedly and from any thread.
     */
    fun initialize(): Boolean {
        if (isReady) return true
        synchronized(initLock) {
            if (initialized && Python.isStarted()) return true
            return try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(appContext))
                }
                // Force module resolution so missing packaged requirements surface early.
                Python.getInstance().getModule(MODULE_NAME)
                initialized = true
                initializationError = null
                true
            } catch (t: Throwable) {
                initialized = false
                initializationError = t.message?.take(300) ?: t.javaClass.simpleName
                false
            }
        }
    }

    suspend fun call(function: String, requestJson: String): String = withContext(Dispatchers.IO) {
        if (!isReady && !initialize()) {
            throw PythonInitializationException(
                initializationError ?: "The embedded Python runtime could not be initialized."
            )
        }
        callMutex.withLock {
            try {
                val module = Python.getInstance().getModule(MODULE_NAME)
                module.callAttr(function, requestJson).toString()
            } catch (t: Throwable) {
                throw PythonExecutionException(
                    t.message?.take(300) ?: "The Python extraction bridge failed.",
                    t
                )
            }
        }
    }

    companion object {
        private const val MODULE_NAME = "tubeflow_bridge"
    }
}
