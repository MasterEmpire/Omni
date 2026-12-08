package com.omni.hub.loader

import android.content.Context
import com.omni.hub.api.OmniLogger
import com.omni.hub.api.PluginEntry
import dalvik.system.DexClassLoader
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class LoadedPlugin(
    val id: String,
    val name: String,
    val entryClass: String,
    val instance: PluginEntry,
    val baseDir: File,
    val dataDir: File,
    val classLoader: ClassLoader,
    val icon: String? = null,
    val loadedAt: Long = System.currentTimeMillis()
)

object PluginLoader {

    private val pluginCache = java.util.concurrent.ConcurrentHashMap<String, LoadedPlugin>()

    fun invalidate(pluginId: String) {
        pluginCache.remove(pluginId)
        OmniLogger.log("LOADER", "🧹 Invalidated singleton cache for plugin [$pluginId]")
    }

    fun clearCache() {
        pluginCache.clear()
        OmniLogger.log("LOADER", "🧹 Cleared entire plugin singleton cache")
    }

    /**
     * Unpacks a bundle.zip into an isolated directory, parses the auto-discovery plugin.json,
     * enforces Android 14 DCL read-only security, and instantiates the PluginEntry class.
     */
    fun loadFromZip(
        context: Context,
        zipFile: File,
        fallbackPluginId: String? = null,
        fallbackEntryClass: String? = null
    ): LoadedPlugin {
        val tempUnpackDir = File(context.cacheDir, "unpack_${System.currentTimeMillis()}")
        tempUnpackDir.mkdirs()

        // 1. Unzip Bundle Archive to temp folder to read manifest
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(tempUnpackDir, entry.name)
                // Zip-Slip Security Protection
                if (!outFile.canonicalPath.startsWith(tempUnpackDir.canonicalPath)) {
                    throw SecurityException("Malicious zip entry path traversal: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                }
                entry = zis.nextEntry
            }
        }

        val manifestFile = File(tempUnpackDir, PluginManifest.MANIFEST_FILE_NAME)
        val manifest = PluginManifest.parse(manifestFile)

        val finalId = manifest?.id ?: fallbackPluginId ?: "plugin_${System.currentTimeMillis()}"
        val finalClass = manifest?.entryClass ?: fallbackEntryClass
            ?: throw IllegalArgumentException("Missing plugin.json manifest and no fallback entry class provided.")
        val finalName = manifest?.name ?: finalId

        // Purge active in-memory tasks & background engines holding old bytecode in RAM
        PluginTaskEngine.stopForPluginReload(context, finalId)
        val activeSession = OmniTaskManager.activeSessions.find { it.pluginId == finalId }
        if (activeSession != null) {
            OmniTaskManager.killTask(context, activeSession.taskId)
        }
        invalidate(finalId)

        val targetBaseDir = context.getDir("plugins", Context.MODE_PRIVATE)
        val pluginDir = File(targetBaseDir, finalId)

        if (pluginDir.exists()) {
            pluginDir.deleteRecursively()
        }
        tempUnpackDir.renameTo(pluginDir)

        val dexFile = File(pluginDir, "classes.dex")
        if (!dexFile.exists()) {
            throw IllegalArgumentException("Invalid plugin bundle: classes.dex missing from archive root.")
        }

        // 2. Android 14+ DCL Security Hardening: Make DEX file read-only
        dexFile.setReadOnly()

        // 3. Assemble Multi-DEX Path including persistent shared runtime packs
        val sharedPaths = SharedLibManager.getSharedDexPaths(context)
        val combinedDexPath = if (sharedPaths.isNotEmpty()) {
            (listOf(dexFile.absolutePath) + sharedPaths).joinToString(File.pathSeparator)
        } else {
            dexFile.absolutePath
        }

        OmniLogger.log("LOADER", "Initializing DexClassLoader for [$finalId]")

        val optDir = context.getDir("dex_opt", Context.MODE_PRIVATE)
        if (!optDir.exists()) {
            optDir.mkdirs()
        } else {
            optDir.listFiles()?.filter { it.name.startsWith(finalId) }?.forEach { it.delete() }
        }

        val dataBaseDir = context.getDir("plugins_data", Context.MODE_PRIVATE)
        val dataDir = File(dataBaseDir, finalId).apply { if (!exists()) mkdirs() }

        val loader = DexClassLoader(
            combinedDexPath,
            optDir.absolutePath,
            null,
            context.classLoader
        )

        val clazz = loader.loadClass(finalClass)
        val instance = clazz.getDeclaredConstructor().newInstance() as? PluginEntry
            ?: throw ClassCastException("Class $finalClass does not extend PluginEntry contract.")

        if (manifest?.autoStart == true) {
            PluginTaskEngine.setDaemonEnabled(context, finalId, finalClass, true)
        }

        val loaded = LoadedPlugin(
            id = finalId,
            name = finalName,
            entryClass = finalClass,
            instance = instance,
            baseDir = pluginDir,
            dataDir = dataDir,
            classLoader = loader,
            icon = manifest?.iconPath
        )
        pluginCache[finalId] = loaded
        return loaded
    }

    /**
     * Loads a pre-extracted plugin directory directly from storage with auto-manifest detection.
     */
    fun loadFromDir(
        context: Context,
        pluginId: String,
        fallbackEntryClass: String? = null
    ): LoadedPlugin {
        var wasStaleReload = false
        // Fast-path: Return cached singleton instance only if disk bytecode has not been updated
        pluginCache[pluginId]?.let { cached ->
            val dexFile = File(cached.baseDir, "classes.dex")
            if (dexFile.exists() && dexFile.lastModified() > cached.loadedAt) {
                OmniLogger.log("LOADER", "🔄 [STALENESS_SENTRY] Newer classes.dex on disk for [$pluginId]. Tearing down & evicting cached classloader!")
                wasStaleReload = true
                PluginTaskEngine.stopForPluginReload(context, pluginId)
                try {
                    cached.instance.onSystemEvent("FORCE_TEARDOWN", emptyMap())
                } catch (_: Exception) {}
                invalidate(pluginId)
            } else {
                return cached
            }
        }

        val targetBaseDir = context.getDir("plugins", Context.MODE_PRIVATE)
        val pluginDir = File(targetBaseDir, pluginId)
        val dexFile = File(pluginDir, "classes.dex")

        if (!dexFile.exists()) {
            throw IllegalArgumentException("classes.dex missing in ${pluginDir.absolutePath}")
        }

        dexFile.setReadOnly()

        val manifestFile = File(pluginDir, PluginManifest.MANIFEST_FILE_NAME)
        val manifest = PluginManifest.parse(manifestFile)
        val finalClass = manifest?.entryClass ?: fallbackEntryClass
            ?: throw IllegalArgumentException("Cannot resolve entry class for plugin [$pluginId].")
        val finalName = manifest?.name ?: pluginId

        val optDir = context.getDir("dex_opt", Context.MODE_PRIVATE)
        if (!optDir.exists()) {
            optDir.mkdirs()
        } else {
            optDir.listFiles()?.filter { it.name.startsWith(pluginId) }?.forEach { it.delete() }
        }

        val sharedPaths = SharedLibManager.getSharedDexPaths(context)
        val combinedDexPath = if (sharedPaths.isNotEmpty()) {
            (listOf(dexFile.absolutePath) + sharedPaths).joinToString(File.pathSeparator)
        } else {
            dexFile.absolutePath
        }

        OmniLogger.log("LOADER", "Loading directory plugin [$pluginId]")

        val dataBaseDir = context.getDir("plugins_data", Context.MODE_PRIVATE)
        val dataDir = File(dataBaseDir, pluginId).apply { if (!exists()) mkdirs() }

        val loader = DexClassLoader(
            combinedDexPath,
            optDir.absolutePath,
            null,
            context.classLoader
        )

        val clazz = loader.loadClass(finalClass)
        val instance = clazz.getDeclaredConstructor().newInstance() as? PluginEntry
            ?: throw ClassCastException("Class $finalClass does not extend PluginEntry contract.")

        val loaded = LoadedPlugin(
            id = pluginId,
            name = finalName,
            entryClass = finalClass,
            instance = instance,
            baseDir = pluginDir,
            dataDir = dataDir,
            classLoader = loader,
            icon = manifest?.iconPath
        )
        pluginCache[pluginId] = loaded
        if (wasStaleReload && PluginTaskEngine.isDaemonEnabled(context, pluginId)) {
            PluginTaskEngine.executeHeadless(context.applicationContext, pluginId, finalClass)
        }
        return loaded
    }
}