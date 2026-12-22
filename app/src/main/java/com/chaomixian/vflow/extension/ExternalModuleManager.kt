package com.chaomixian.vflow.extension

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.IBinder
import com.chaomixian.vflow.core.logging.DebugLogger
import com.chaomixian.vflow.core.module.ActionModule
import com.chaomixian.vflow.core.module.ModuleRegistry
import com.chaomixian.vflow.core.module.ModuleRegistry.RegistrationOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object ExternalModuleManager {
    private const val TAG = "ExternalModuleManager"
    private const val PREFS_NAME = "external_module_providers"
    private const val KEY_KNOWN_PROVIDERS = "known_providers"
    private const val LOAD_TIMEOUT_MS = 3000L

    private val providerComponents = mutableMapOf<String, ComponentName>()
    private val ownedModules = mutableMapOf<String, ActionModule>()
    @Volatile
    private var rejectedModules: List<RejectedModule> = emptyList()
    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val loadMutex = Mutex()
    private var hasLoaded = false

    suspend fun loadModules(context: Context, force: Boolean = false) {
        loadMutex.withLock {
            if (hasLoaded && !force) return
            if (force) {
                releaseOwnedModules()
                providerComponents.clear()
            }
            rejectedModules = emptyList()
            val appContext = context.applicationContext
            val providers = discoverProviders(appContext)
            val discovered = coroutineScope {
                providers.map { component ->
                    async(Dispatchers.IO) {
                        loadProviderSafely(appContext, component)
                    }
                }.awaitAll().flatten()
            }
            val plan = planExternalRegistrations(discovered) { moduleId ->
                ModuleRegistry.getModule(moduleId)?.let { module ->
                    val existingComponent = providerComponents[moduleId]
                    ExistingRegistration(
                        source = existingComponent?.let {
                            "external provider ${it.packageName}/${it.className}"
                        } ?: ModuleRegistry.moduleSource(module),
                        providerPackage = existingComponent?.packageName,
                        providerClassName = existingComponent?.className
                    )
                }
            }

            val rejected = plan.rejected.toMutableList()
            rejected.forEach { rejection ->
                DebugLogger.w(
                    TAG,
                    "Rejected external module ${rejection.moduleId} from " +
                        "${rejection.providerPackage}/${rejection.providerClassName}: " +
                        rejection.reason
                )
            }
            plan.accepted.forEach { candidate ->
                val module = ExternalActionModule(candidate.manifest, candidate.spec)
                when (ModuleRegistry.register(module, appContext)) {
                    RegistrationOutcome.REGISTERED -> {
                        providerComponents[candidate.spec.moduleId] =
                            ComponentName(candidate.providerPackage, candidate.providerClassName)
                        ownedModules[candidate.spec.moduleId] = module
                        DebugLogger.d(
                            TAG,
                            "Loaded external module ${candidate.spec.moduleId} from " +
                                "${candidate.providerPackage}/${candidate.providerClassName}"
                        )
                    }

                    RegistrationOutcome.DUPLICATE -> {
                        val existing = ModuleRegistry.getModule(candidate.spec.moduleId)
                        val existingComponent = providerComponents[candidate.spec.moduleId]
                        val rejection = RejectedModule(
                            moduleId = candidate.spec.moduleId,
                            providerPackage = candidate.providerPackage,
                            providerClassName = candidate.providerClassName,
                            reason = "模块 ID 在加载过程中已被注册",
                            existingModuleSource = existing?.let(ModuleRegistry::moduleSource),
                            existingProviderPackage = existingComponent?.packageName,
                            existingProviderClassName = existingComponent?.className
                        )
                        rejected += rejection
                        DebugLogger.e(
                            TAG,
                            "Rejected external module ${rejection.moduleId} from " +
                                "${rejection.providerPackage}/${rejection.providerClassName}: " +
                                rejection.reason
                        )
                    }
                }
            }
            rejectedModules = rejected.toList()
            hasLoaded = true
        }
    }

    private suspend fun loadProviderSafely(
        context: Context,
        component: ComponentName
    ): List<DiscoveredExternalModule> = try {
        loadProvider(context, component)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLogger.e(TAG, "Failed to discover provider $component", e)
        emptyList()
    }

    fun loadModulesAsync(context: Context, force: Boolean = false) {
        managerScope.launch {
            loadModules(context, force)
        }
    }

    fun resolveProviderComponent(moduleId: String): ComponentName? = providerComponents[moduleId]

    fun getRejectedModules(): List<RejectedModule> = rejectedModules

    fun reset() {
        releaseOwnedModules()
        providerComponents.clear()
        rejectedModules = emptyList()
        hasLoaded = false
    }

    private fun discoverProviders(context: Context): List<ComponentName> {
        val intent = Intent(ExternalModuleProtocol.ACTION_MODULE_PROVIDER)
        val services: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentServices(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
        return services
            .mapNotNull { info ->
                val serviceInfo = info.serviceInfo ?: return@mapNotNull null
                val apiVersion = serviceInfo.metaData?.getInt(ExternalModuleProtocol.META_API_VERSION)
                    ?: ExternalModuleProtocol.API_VERSION
                if (apiVersion > ExternalModuleProtocol.API_VERSION) return@mapNotNull null
                ComponentName(serviceInfo.packageName, serviceInfo.name)
            }
            .sortedWith(compareBy({ it.packageName }, { it.className }))
    }

    private suspend fun loadProvider(
        context: Context,
        component: ComponentName
    ): List<DiscoveredExternalModule> {
        val service = withTimeoutOrNull(LOAD_TIMEOUT_MS) { bindProvider(context, component) }
        if (service == null) {
            DebugLogger.w(TAG, "Provider bind timed out: $component")
            return emptyList()
        }

        try {
            val manifest = withContext(Dispatchers.IO) {
                ExternalModuleProtocol.parseManifest(service.getProviderManifest())
            }
            markKnownProviderEnabled(context, component.packageName)
            if (!isProviderEnabled(context, component.packageName)) return emptyList()
            return manifest.modules.map { spec ->
                DiscoveredExternalModule(
                    providerPackage = component.packageName,
                    providerClassName = component.className,
                    manifest = manifest,
                    spec = spec
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to load provider $component", e)
            return emptyList()
        } finally {
            activeConnections.remove(component)?.let { connection ->
                runCatching { context.unbindService(connection) }
            }
        }
    }

    private fun releaseOwnedModules() {
        ownedModules.forEach { (moduleId, module) ->
            ModuleRegistry.unregisterIfSame(moduleId, module)
        }
        ownedModules.clear()
    }

    private val activeConnections = mutableMapOf<ComponentName, ServiceConnection>()

    private suspend fun bindProvider(
        context: Context,
        component: ComponentName
    ): IVFlowExtensionProvider? = suspendCancellableCoroutine { continuation ->
        val intent = Intent(ExternalModuleProtocol.ACTION_MODULE_PROVIDER).setComponent(component)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (continuation.isActive) {
                    continuation.resume(IVFlowExtensionProvider.Stub.asInterface(service))
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit

            override fun onBindingDied(name: ComponentName) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onNullBinding(name: ComponentName) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
        activeConnections[component] = connection
        val bound = runCatching {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            activeConnections.remove(component)
            continuation.resume(null)
        }
        continuation.invokeOnCancellation {
            activeConnections.remove(component)?.let { runCatching { context.unbindService(it) } }
        }
    }

    private fun markKnownProviderEnabled(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val known = prefs.getStringSet(KEY_KNOWN_PROVIDERS, emptySet()).orEmpty().toMutableSet()
        if (known.add(packageName)) {
            prefs.edit()
                .putStringSet(KEY_KNOWN_PROVIDERS, known)
                .putBoolean(providerEnabledKey(packageName), true)
                .apply()
        }
    }

    private fun isProviderEnabled(context: Context, packageName: String): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(providerEnabledKey(packageName), false)

    private fun providerEnabledKey(packageName: String) = "provider_enabled_$packageName"
}
