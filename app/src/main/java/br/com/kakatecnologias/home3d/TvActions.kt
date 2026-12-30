package br.com.kakatecnologias.home3d

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.provider.Settings
import java.text.Collator
import java.util.Locale

class TvActions(private val activity: Activity) {

    private data class ActionEntry(
        val item: HomeItem,
        val primaryIntent: Intent?,
        val fallbackIntent: Intent? = null,
        val voiceAliases: List<String> = emptyList(),
    )

    private data class CatalogSnapshot(
        val items: List<HomeItem>,
        val entriesById: Map<String, ActionEntry>,
        val voiceEntries: List<TvActionVoiceMatcher.VoiceEntry>,
    )

    @Volatile
    private var snapshot: CatalogSnapshot = CatalogSnapshot(
        items = emptyList(),
        entriesById = emptyMap(),
        voiceEntries = emptyList(),
    )

    /**
     * Loads the Android TV catalog on a worker thread.
     * Returns fixed pinned items first (Aflix, Spotify, YouTube, Settings, TCL Quick Panel,
     * validatable HDMI inputs, Voice), followed by other available Leanback apps.
     */
    fun loadItems(): List<HomeItem> {
        val pm = activity.packageManager
        val selfPackage = activity.packageName
        val entries = ArrayList<ActionEntry>(24)
        val pinnedPackages = HashSet<String>(8)
        pinnedPackages.add(selfPackage)

        // 1. Pinned streaming apps (only included when genuinely resolvable on the TV)
        addPinnedApp(
            entries = entries,
            pinnedPackages = pinnedPackages,
            pm = pm,
            id = ID_AFLIX,
            packageName = PKG_AFLIX,
            fallbackTitle = "Aflix",
            accent = ACCENT_AFLIX,
            fallbackKind = TvActionIcons.FallbackKind.AFLIX,
            aliases = listOf("aflix", "a flix", "aflix lume", "lume", "afix", "afilix"),
        )
        addPinnedApp(
            entries = entries,
            pinnedPackages = pinnedPackages,
            pm = pm,
            id = ID_SPOTIFY,
            packageName = PKG_SPOTIFY,
            fallbackTitle = "Spotify",
            accent = ACCENT_SPOTIFY,
            fallbackKind = TvActionIcons.FallbackKind.SPOTIFY,
            aliases = listOf("spotify", "spotifi", "espotify", "espotifi", "musica", "musicas"),
        )
        addPinnedApp(
            entries = entries,
            pinnedPackages = pinnedPackages,
            pm = pm,
            id = ID_YOUTUBE,
            packageName = PKG_YOUTUBE,
            fallbackTitle = "YouTube",
            accent = ACCENT_YOUTUBE,
            fallbackKind = TvActionIcons.FallbackKind.YOUTUBE,
            aliases = listOf("youtube", "you tube", "yt", "iutube", "iutubi", "videos"),
        )

        // 2. Native Android TV Settings
        pinnedPackages.add(PKG_TV_SETTINGS)
        val settingsIntent = resolveSettingsIntent(pm)
        if (settingsIntent != null) {
            val settingsIcon = TvActionIcons.loadPackageIcon(pm, PKG_TV_SETTINGS, activity.resources)
                ?: TvActionIcons.createFallbackIcon(TvActionIcons.FallbackKind.SETTINGS, ACCENT_SETTINGS, "ConfiguraÃ§Ãµes")
            entries.add(
                ActionEntry(
                    item = HomeItem(
                        id = ID_SETTINGS,
                        title = "ConfiguraÃ§Ãµes",
                        icon = settingsIcon,
                        accent = ACCENT_SETTINGS,
                    ),
                    primaryIntent = settingsIntent,
                    voiceAliases = listOf(
                        "configuracoes",
                        "configuracao",
                        "ajustes",
                        "ajuste",
                        "definicoes",
                        "definicao",
                        "opcoes",
                        "settings",
                        "config",
                        "sistema",
                    ),
                )
            )
        }

        // 3. Device quick panel via public resolvable launch intent
        pinnedPackages.add(PKG_TCL_QUICK)
        val quickIntent = resolveAppLaunchIntent(pm, PKG_TCL_QUICK)
        if (quickIntent != null) {
            val quickIcon = TvActionIcons.loadPackageIcon(pm, PKG_TCL_QUICK, activity.resources)
                ?: TvActionIcons.createFallbackIcon(TvActionIcons.FallbackKind.QUICK, ACCENT_QUICK, "Painel RÃ¡pido")
            entries.add(
                ActionEntry(
                    item = HomeItem(
                        id = ID_QUICK,
                        title = "Painel RÃ¡pido",
                        icon = quickIcon,
                        accent = ACCENT_QUICK,
                    ),
                    primaryIntent = quickIntent,
                    voiceAliases = listOf(
                        "painel rapido",
                        "painel",
                        "atalhos",
                        "menu rapido",
                        "quick panel",
                        "quick",
                        "painel tcl",
                        "barra rapida",
                    ),
                )
            )
        }

        // 4. HDMI inputs via Android TV Input Framework (direct passthrough or supported source picker)
        val hdmiInputs = TvActionHdmi.discoverInputs(activity, pm)
        for (hdmi in hdmiInputs) {
            val accent = when (hdmi.portNumber) {
                1 -> ACCENT_HDMI1
                2 -> ACCENT_HDMI2
                else -> ACCENT_HDMI3
            }
            val hdmiAliases = ArrayList<String>(8).apply {
                add("hdmi ${hdmi.portNumber}")
                add("hdmi${hdmi.portNumber}")
                add("entrada ${hdmi.portNumber}")
                add("porta ${hdmi.portNumber}")
                add("fonte ${hdmi.portNumber}")
                when (hdmi.portNumber) {
                    1 -> {
                        add("hdmi um")
                        add("hdmi primeiro")
                    }
                    2 -> {
                        add("hdmi dois")
                        add("hdmi segundo")
                    }
                    3 -> {
                        add("hdmi tres")
                        add("hdmi terceiro")
                    }
                }
                if (!hdmi.customLabel.isNullOrBlank()) {
                    add(hdmi.customLabel)
                }
            }
            entries.add(
                ActionEntry(
                    item = HomeItem(
                        id = hdmi.id,
                        title = hdmi.title,
                        icon = TvActionIcons.createFallbackIcon(
                            kind = TvActionIcons.FallbackKind.HDMI,
                            accent = accent,
                            label = hdmi.portNumber.toString(),
                        ),
                        accent = accent,
                    ),
                    primaryIntent = hdmi.primaryIntent,
                    fallbackIntent = hdmi.fallbackIntent,
                    voiceAliases = hdmiAliases,
                )
            )
        }

        // 5. Voice action tile (handled by MainActivity/Codex, including unavailable detection)
        entries.add(
            ActionEntry(
                item = HomeItem(
                    id = ID_VOICE,
                    title = "Voz",
                    icon = TvActionIcons.createFallbackIcon(
                        kind = TvActionIcons.FallbackKind.VOICE,
                        accent = ACCENT_VOICE,
                        label = "Voz",
                    ),
                    accent = ACCENT_VOICE,
                ),
                primaryIntent = null,
                voiceAliases = listOf(
                    "voz",
                    "comando de voz",
                    "microfone",
                    "pesquisa por voz",
                    "busca por voz",
                    "assistente",
                ),
            )
        )

        // 6. Other available Leanback apps (excluding self and already-pinned packages)
        val otherApps = loadOtherLeanbackApps(pm, pinnedPackages)
        entries.addAll(otherApps)

        val items = entries.map { it.item }
        val entriesById = entries.associateBy { it.item.id }
        val voiceEntries = entries.map { entry ->
            TvActionVoiceMatcher.VoiceEntry(
                item = entry.item,
                aliases = entry.voiceAliases,
            )
        }

        snapshot = CatalogSnapshot(
            items = items,
            entriesById = entriesById,
            voiceEntries = voiceEntries,
        )
        return items
    }

    /**
     * Launches the target associated with [item] on the UI thread.
     * Uses only validated public intents. Returns false cleanly when no valid destination exists
     * or for the [ID_VOICE] tile (handled by the host activity).
     */
    fun launch(item: HomeItem): Boolean {
        if (item.id == ID_VOICE) {
            return false
        }

        val entry = snapshot.entriesById[item.id]
        if (entry != null) {
            if (tryStartPublicIntent(entry.primaryIntent)) {
                return true
            }
            if (tryStartPublicIntent(entry.fallbackIntent)) {
                return true
            }
            return false
        }

        // Fallback if launch() is called with an item outside the current snapshot
        val pm = activity.packageManager
        val dynamicIntent = when {
            item.id == ID_AFLIX -> resolveAppLaunchIntent(pm, PKG_AFLIX)
            item.id == ID_SPOTIFY -> resolveAppLaunchIntent(pm, PKG_SPOTIFY)
            item.id == ID_YOUTUBE -> resolveAppLaunchIntent(pm, PKG_YOUTUBE)
            item.id == ID_SETTINGS -> resolveSettingsIntent(pm)
            item.id == ID_QUICK -> resolveAppLaunchIntent(pm, PKG_TCL_QUICK)
            item.id == ID_HDMI1 || item.id == ID_HDMI2 || item.id == ID_HDMI3 ->
                TvActionHdmi.resolveInputPickerIntent(pm)
            item.id.startsWith(PKG_PREFIX) -> {
                val pkg = item.id.removePrefix(PKG_PREFIX)
                if (pkg.isNotEmpty() && pkg != activity.packageName) {
                    resolveAppLaunchIntent(pm, pkg)
                } else {
                    null
                }
            }
            else -> null
        }
        return tryStartPublicIntent(dynamicIntent)
    }

    /**
     * Matches recognized Portuguese speech text against the loaded catalog.
     * Never captures audio and never executes free commands or arbitrary intents.
     */
    fun matchVoice(text: String): HomeItem? {
        val current = snapshot
        if (current.voiceEntries.isEmpty()) {
            return null
        }
        return TvActionVoiceMatcher.match(text, current.voiceEntries)
    }

    private fun addPinnedApp(
        entries: MutableList<ActionEntry>,
        pinnedPackages: MutableSet<String>,
        pm: PackageManager,
        id: String,
        packageName: String,
        fallbackTitle: String,
        accent: Int,
        fallbackKind: TvActionIcons.FallbackKind,
        aliases: List<String>,
    ) {
        pinnedPackages.add(packageName)
        val launchIntent = resolveAppLaunchIntent(pm, packageName) ?: return
        val icon = TvActionIcons.loadPackageIcon(pm, packageName, activity.resources)
            ?: TvActionIcons.createFallbackIcon(fallbackKind, accent, fallbackTitle)
        entries.add(
            ActionEntry(
                item = HomeItem(
                    id = id,
                    title = fallbackTitle,
                    icon = icon,
                    accent = accent,
                ),
                primaryIntent = launchIntent,
                voiceAliases = aliases,
            )
        )
    }

    private fun loadOtherLeanbackApps(
        pm: PackageManager,
        excludedPackages: Set<String>,
    ): List<ActionEntry> {
        val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val resolvedList: List<ResolveInfo> = try {
            pm.queryIntentActivities(queryIntent, 0)
        } catch (_: RuntimeException) {
            emptyList()
        }

        val seenPackages = HashSet<String>(excludedPackages)
        val discovered = ArrayList<ActionEntry>(resolvedList.size)

        for (info in resolvedList) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (!activityInfo.enabled || !activityInfo.exported) continue
            if (!seenPackages.add(pkg)) continue
            if (isNonUsefulSystemStub(pkg)) continue

            val launchIntent = resolveAppLaunchIntent(pm, pkg) ?: continue
            val rawLabel = try {
                info.loadLabel(pm)?.toString()?.trim().orEmpty()
            } catch (_: RuntimeException) {
                ""
            }
            if (rawLabel.isEmpty()) continue

            val accent = TvActionIcons.accentForPackage(pkg)
            val icon = TvActionIcons.loadResolveInfoIcon(pm, info, activity.resources)
                ?: TvActionIcons.createFallbackIcon(TvActionIcons.FallbackKind.APP, accent, rawLabel)

            discovered.add(
                ActionEntry(
                    item = HomeItem(
                        id = "$PKG_PREFIX$pkg",
                        title = rawLabel,
                        icon = icon,
                        accent = accent,
                    ),
                    primaryIntent = launchIntent,
                    voiceAliases = emptyList(),
                )
            )
        }

        val collator = Collator.getInstance(Locale("pt", "BR")).apply {
            strength = Collator.PRIMARY
        }
        discovered.sortWith { a, b -> collator.compare(a.item.title, b.item.title) }
        return discovered
    }

    private fun isNonUsefulSystemStub(packageName: String): Boolean {
        return packageName == "com.tcl.partnercustomizer"
    }

    private fun tryStartPublicIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val pm = activity.packageManager
        val resolved = resolvePublicActivityIntent(pm, intent) ?: return false
        val launchIntent = Intent(resolved).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            activity.startActivity(launchIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val ID_AFLIX = "aflix"
        const val ID_SPOTIFY = "spotify"
        const val ID_YOUTUBE = "youtube"
        const val ID_SETTINGS = "settings"
        const val ID_QUICK = "quick"
        const val ID_HDMI1 = "hdmi1"
        const val ID_HDMI2 = "hdmi2"
        const val ID_HDMI3 = "hdmi3"
        const val ID_VOICE = "voice"
        const val PKG_PREFIX = "pkg:"

        private const val PKG_AFLIX = "pro.aflix.lume"
        private const val PKG_SPOTIFY = "com.spotify.tv.android"
        private const val PKG_YOUTUBE = "com.google.android.youtube.tv"
        private const val PKG_TCL_QUICK = "com.tcl.suspension"
        private const val PKG_TV_SETTINGS = "com.android.tv.settings"

        private const val ACCENT_AFLIX = 0xFFE50914.toInt()
        private const val ACCENT_SPOTIFY = 0xFF1DB954.toInt()
        private const val ACCENT_YOUTUBE = 0xFFFF1744.toInt()
        private const val ACCENT_SETTINGS = 0xFF607D8B.toInt()
        private const val ACCENT_QUICK = 0xFF00ACC1.toInt()
        private const val ACCENT_HDMI1 = 0xFF3949AB.toInt()
        private const val ACCENT_HDMI2 = 0xFF5E35B1.toInt()
        private const val ACCENT_HDMI3 = 0xFF00897B.toInt()
        private const val ACCENT_VOICE = 0xFF7C4DFF.toInt()

        internal fun resolveAppLaunchIntent(pm: PackageManager, packageName: String): Intent? {
            val leanback = try {
                pm.getLeanbackLaunchIntentForPackage(packageName)
            } catch (_: RuntimeException) {
                null
            }
            if (leanback != null && resolvePublicActivityIntent(pm, leanback) != null) {
                return leanback
            }

            val standard = try {
                pm.getLaunchIntentForPackage(packageName)
            } catch (_: RuntimeException) {
                null
            }
            if (standard != null && resolvePublicActivityIntent(pm, standard) != null) {
                return standard
            }
            return null
        }

        internal fun resolveSettingsIntent(pm: PackageManager): Intent? {
            val actionSettings = Intent(Settings.ACTION_SETTINGS)
            if (resolvePublicActivityIntent(pm, actionSettings) != null) {
                return actionSettings
            }
            return resolveAppLaunchIntent(pm, PKG_TV_SETTINGS)
        }

        internal fun resolvePublicActivityIntent(pm: PackageManager, intent: Intent): Intent? {
            val flags = if (intent.component != null) 0 else PackageManager.MATCH_DEFAULT_ONLY
            val info = try {
                pm.resolveActivity(intent, flags)
            } catch (_: RuntimeException) {
                null
            } ?: return null

            val activityInfo = info.activityInfo ?: return null
            if (!activityInfo.enabled || !activityInfo.exported) {
                return null
            }
            return intent
        }
    }
}
