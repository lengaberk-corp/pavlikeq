package com.pavlikeq.equalizer.interception

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Helper class for interacting with the Shizuku framework and executing system dumps.
 *
 * Transport priority:
 * 1. Official `Shizuku.UserService` ([IShizukuDumpService]) — persistent privileged service
 *    avoiding private API reflection.
 * 2. Legacy `Shizuku.newProcess` reflection fallback — kept until UserService is verified
 *    across target devices.
 * 3. Local `Runtime.exec("dumpsys media.audio_flinger")` when `android.permission.DUMP`
 *    is granted directly (ADB/root).
 */
object ShizukuHelper {

    enum class DumpTransport {
        NONE,
        USER_SERVICE,
        REFLECTION_FALLBACK,
        LOCAL_RUNTIME
    }

    private const val TAG = "ShizukuHelper"
    const val SHIZUKU_REQUEST_CODE = 4101
    private const val SHIZUKU_PACKAGE_NAME = "moe.shizuku.privileged.api"
    private const val DUMP_TIMEOUT_MS = 3_500L
    private const val BIND_TIMEOUT_MS = 2_500L
    private const val USER_SERVICE_VERSION = 2
    private const val USER_SERVICE_SUFFIX = "dump"
    private const val USER_SERVICE_RETRY_COOLDOWN_MS = 30_000L

    private val bindMutex = Mutex()
    @Volatile
    private var dumpService: IShizukuDumpService? = null
    @Volatile
    private var pendingConnection: CompletableDeferred<IShizukuDumpService?>? = null
    @Volatile
    private var boundArgs: Shizuku.UserServiceArgs? = null
    @Volatile
    private var userServiceBackoffUntilMs = 0L

    private val _activeTransport = MutableStateFlow(DumpTransport.NONE)
    val activeTransport: StateFlow<DumpTransport> = _activeTransport.asStateFlow()

    // Cache reflective method lookup once to avoid repeated reflection overhead on fallback.
    private val newProcessMethod by lazy {
        runCatching {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
        }.getOrNull()
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val stub = if (service != null && service.pingBinder()) {
                IShizukuDumpService.Stub.asInterface(service)
            } else {
                null
            }
            dumpService = stub
            if (stub != null) {
                userServiceBackoffUntilMs = 0L
                Log.i(TAG, "Shizuku UserService connected")
            }
            pendingConnection?.complete(stub)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "Shizuku UserService disconnected")
            dumpService = null
            if (_activeTransport.value == DumpTransport.USER_SERVICE) {
                _activeTransport.value = DumpTransport.NONE
            }
            pendingConnection?.complete(null)
        }
    }

    private val internalBinderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder died; clearing cached UserService")
        dumpService = null
        boundArgs = null
        userServiceBackoffUntilMs = 0L
        _activeTransport.value = DumpTransport.NONE
        pendingConnection?.complete(null)
    }

    private val internalPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_REQUEST_CODE && grantResult != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Shizuku permission revoked/denied; clearing UserService")
                dumpService = null
                _activeTransport.value = DumpTransport.NONE
            }
        }

    @Volatile
    private var internalListenersRegistered = false

    private fun ensureInternalListeners() {
        if (internalListenersRegistered) return
        synchronized(this) {
            if (internalListenersRegistered) return
            try {
                Shizuku.addBinderDeadListener(internalBinderDeadListener)
                Shizuku.addRequestPermissionResultListener(internalPermissionListener)
                internalListenersRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register internal Shizuku listeners", e)
            }
        }
    }

    /**
     * Checks if the Shizuku standalone manager app is installed on this device.
     */
    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE_NAME, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (e: Exception) {
            Log.w(TAG, "Error checking if Shizuku is installed", e)
            false
        }
    }

    /**
     * Checks if the Shizuku server binder is currently active and responsive.
     */
    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Exception) {
            Log.w(TAG, "Error pinging Shizuku binder", e)
            false
        }
    }

    /**
     * Checks whether Shizuku permission has been granted to PavlikEQ.
     */
    fun isShizukuPermissionGranted(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            if (Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking Shizuku self permission", e)
            false
        }
    }

    /**
     * Checks whether the application has permission to dump audio flinger state.
     */
    fun hasDumpPermission(context: Context): Boolean {
        val hasDirectDump = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.DUMP
        ) == PackageManager.PERMISSION_GRANTED

        if (hasDirectDump) return true

        return isShizukuRunning() && isShizukuPermissionGranted()
    }

    /**
     * Requests Shizuku authorization from the user if Shizuku is active but permission is missing.
     */
    fun requestDumpViaShizuku(): Boolean {
        if (!isShizukuRunning()) {
            Log.w(TAG, "Cannot request Shizuku permission: Shizuku service is not running")
            return false
        }

        return try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                true
            } else {
                Log.d(TAG, "Shizuku permission already granted")
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request Shizuku permission", e)
            false
        }
    }

    /**
     * Unbinds the persistent Shizuku UserService when the equalizer service stops.
     */
    fun unbindUserService() {
        val args = boundArgs ?: return
        boundArgs = null
        dumpService = null
        if (_activeTransport.value == DumpTransport.USER_SERVICE) {
            _activeTransport.value = DumpTransport.NONE
        }
        try {
            if (isShizukuRunning()) {
                Shizuku.unbindUserService(args, userServiceConnection, true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unbind Shizuku UserService", e)
        }
    }

    /**
     * Executes `dumpsys media.audio_flinger`, preferring in-service parsing via
     * [IShizukuDumpService.dumpParsedSessions] so Binder payloads remain compact (`< 32 KiB`).
     */
    suspend fun executeAudioFlingerState(
        context: Context,
        packageResolver: ((uid: Int) -> String?)? = null
    ): DumpParser.ParsedDump? = withContext(Dispatchers.IO) {
        ensureInternalListeners()

        // Attempt 1 & 2: Shizuku (UserService compact IPC primary, reflection fallback secondary)
        if (isShizukuRunning() && isShizukuPermissionGranted()) {
            val userServiceParsed = executeParsedViaUserService(context.applicationContext, packageResolver)
            if (userServiceParsed != null) {
                _activeTransport.value = DumpTransport.USER_SERVICE
                return@withContext userServiceParsed
            }

            val shizukuOutput = executeViaShizukuReflection()
            if (!shizukuOutput.isNullOrBlank()) {
                _activeTransport.value = DumpTransport.REFLECTION_FALLBACK
                return@withContext DumpParser.parseAudioFlingerState(shizukuOutput, packageResolver)
            }
        } else {
            // Permission lost or Shizuku stopped: clear stale binder immediately.
            dumpService = null
        }

        // Attempt 3: Local Runtime fallback if app has DUMP permission directly
        val hasDirectDump = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.DUMP
        ) == PackageManager.PERMISSION_GRANTED

        if (hasDirectDump) {
            val runtimeOutput = executeViaRuntime()
            if (!runtimeOutput.isNullOrBlank()) {
                _activeTransport.value = DumpTransport.LOCAL_RUNTIME
                return@withContext DumpParser.parseAudioFlingerState(runtimeOutput, packageResolver)
            }
        }

        _activeTransport.value = DumpTransport.NONE
        null
    }

    /**
     * Executes `dumpsys media.audio_flinger` and returns capped command output.
     */
    suspend fun executeAudioFlingerDump(context: Context): String? = withContext(Dispatchers.IO) {
        ensureInternalListeners()

        if (isShizukuRunning() && isShizukuPermissionGranted()) {
            val userServiceOutput = executeViaUserService(context.applicationContext)
            if (!userServiceOutput.isNullOrBlank()) {
                _activeTransport.value = DumpTransport.USER_SERVICE
                return@withContext userServiceOutput
            }

            val shizukuOutput = executeViaShizukuReflection()
            if (!shizukuOutput.isNullOrBlank()) {
                _activeTransport.value = DumpTransport.REFLECTION_FALLBACK
                return@withContext shizukuOutput
            }
        } else {
            dumpService = null
        }

        val hasDirectDump = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.DUMP
        ) == PackageManager.PERMISSION_GRANTED

        if (hasDirectDump) {
            val runtimeOutput = executeViaRuntime()
            if (!runtimeOutput.isNullOrBlank()) {
                _activeTransport.value = DumpTransport.LOCAL_RUNTIME
                return@withContext runtimeOutput
            }
        }

        _activeTransport.value = DumpTransport.NONE
        null
    }

    private suspend fun executeParsedViaUserService(
        appContext: Context,
        packageResolver: ((uid: Int) -> String?)?
    ): DumpParser.ParsedDump? {
        val service = getOrBindUserService(appContext) ?: return null
        return withTimeoutOrNull(DUMP_TIMEOUT_MS) {
            try {
                val payload = service.dumpParsedSessions()
                val decoded = CompactDumpCodec.decode(payload, packageResolver)
                if (decoded == null && !payload.isNullOrBlank()) {
                    Log.w(TAG, "Malformed compact dump payload from UserService")
                }
                decoded
            } catch (e: RemoteException) {
                Log.w(TAG, "Shizuku UserService binder error; clearing binder", e)
                handleUserServiceFailure()
                null
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku UserService dumpParsedSessions failed; clearing binder", e)
                handleUserServiceFailure()
                null
            }
        }
    }

    private suspend fun executeViaUserService(appContext: Context): String? {
        val service = getOrBindUserService(appContext) ?: return null
        return withTimeoutOrNull(DUMP_TIMEOUT_MS) {
            try {
                service.dumpAudioFlinger()
            } catch (e: RemoteException) {
                Log.w(TAG, "Shizuku UserService binder error; clearing binder", e)
                handleUserServiceFailure()
                null
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku UserService dump failed; clearing binder", e)
                handleUserServiceFailure()
                null
            }
        }
    }

    private fun handleUserServiceFailure() {
        dumpService = null
        if (_activeTransport.value == DumpTransport.USER_SERVICE) {
            _activeTransport.value = DumpTransport.NONE
        }
        userServiceBackoffUntilMs = System.currentTimeMillis() + USER_SERVICE_RETRY_COOLDOWN_MS
    }

    private suspend fun getOrBindUserService(appContext: Context): IShizukuDumpService? {
        dumpService?.let { existing ->
            if (runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
                return existing
            }
            dumpService = null
        }

        if (System.currentTimeMillis() < userServiceBackoffUntilMs) {
            return null
        }

        return bindMutex.withLock {
            dumpService?.let { existing ->
                if (runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
                    return@withLock existing
                }
                dumpService = null
            }
            if (System.currentTimeMillis() < userServiceBackoffUntilMs) {
                return@withLock null
            }

            val deferred = CompletableDeferred<IShizukuDumpService?>()
            pendingConnection = deferred
            val args = Shizuku.UserServiceArgs(
                ComponentName(appContext.packageName, ShizukuDumpService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix(USER_SERVICE_SUFFIX)
                .version(USER_SERVICE_VERSION)
            boundArgs = args

            try {
                Shizuku.bindUserService(args, userServiceConnection)
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku.bindUserService failed; falling back", e)
                pendingConnection = null
                userServiceBackoffUntilMs = System.currentTimeMillis() + USER_SERVICE_RETRY_COOLDOWN_MS
                return@withLock null
            }

            val connected = withTimeoutOrNull(BIND_TIMEOUT_MS) { deferred.await() }
            pendingConnection = null
            if (connected == null) {
                userServiceBackoffUntilMs = System.currentTimeMillis() + USER_SERVICE_RETRY_COOLDOWN_MS
            }
            connected
        }
    }

    /**
     * Legacy fallback: executes dumpsys media.audio_flinger using Shizuku's private newProcess API.
     */
    private suspend fun executeViaShizukuReflection(): String? = withTimeoutOrNull(DUMP_TIMEOUT_MS) {
        val method = newProcessMethod ?: return@withTimeoutOrNull null
        try {
            val command = arrayOf("dumpsys", "media.audio_flinger")
            val process = method.invoke(null, command, null, null) as? Process
                ?: return@withTimeoutOrNull null
            readProcessOutput(process, "Shizuku reflection")
        } catch (e: Exception) {
            Log.e(TAG, "Execution via Shizuku reflection fallback failed", e)
            null
        }
    }

    /**
     * Executes dumpsys media.audio_flinger using standard Runtime.exec() when DUMP permission is held.
     */
    private suspend fun executeViaRuntime(): String? = withTimeoutOrNull(DUMP_TIMEOUT_MS) {
        try {
            val process = Runtime.getRuntime().exec(arrayOf("dumpsys", "media.audio_flinger"))
            readProcessOutput(process, "local Runtime")
        } catch (e: Exception) {
            Log.e(TAG, "Execution via local Runtime failed", e)
            null
        }
    }

    /**
     * Safely reads stdout and drains stderr concurrently with bounded caps and timeout reaping.
     */
    private fun readProcessOutput(process: Process, sourceLabel: String): String? {
        return when (val result = SafeProcessRunner.execute(process)) {
            is SafeProcessRunner.Result.Completed -> {
                if (result.stdoutTruncated) {
                    Log.w(TAG, "$sourceLabel stdout exceeded cap and was truncated")
                }
                if (result.stderrTruncated) {
                    Log.w(TAG, "$sourceLabel stderr exceeded cap and was truncated")
                }
                if (result.exitCode != 0) {
                    Log.w(TAG, "$sourceLabel exited with code ${result.exitCode}")
                }
                result.stdout.takeIf { it.isNotBlank() }
            }
            is SafeProcessRunner.Result.TimedOut -> {
                Log.w(TAG, "$sourceLabel timed out (reaped=${result.reaped})")
                null
            }
            is SafeProcessRunner.Result.Failed -> {
                Log.e(TAG, "$sourceLabel execution failed", result.error)
                null
            }
        }
    }

    /**
     * Registers Shizuku lifecycle listeners.
     */
    fun registerListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null
    ) {
        ensureInternalListeners()
        onBinderReceived?.let { Shizuku.addBinderReceivedListenerSticky(it) }
        onBinderDead?.let { Shizuku.addBinderDeadListener(it) }
        onPermissionResult?.let { Shizuku.addRequestPermissionResultListener(it) }
    }

    /**
     * Unregisters Shizuku lifecycle listeners.
     */
    fun unregisterListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null
    ) {
        onBinderReceived?.let { Shizuku.removeBinderReceivedListener(it) }
        onBinderDead?.let { Shizuku.removeBinderDeadListener(it) }
        onPermissionResult?.let { Shizuku.removeRequestPermissionResultListener(it) }
    }
}
