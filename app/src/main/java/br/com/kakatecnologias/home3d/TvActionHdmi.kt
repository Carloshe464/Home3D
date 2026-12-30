package br.com.kakatecnologias.home3d

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

internal object TvActionHdmi {

    private const val ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS"
    private val PORT_REGEX = Regex("\\bhdmi\\s*([1-3])\\b", RegexOption.IGNORE_CASE)

    data class HdmiInputEntry(
        val id: String,
        val portNumber: Int,
        val title: String,
        val customLabel: String?,
        val primaryIntent: Intent?,
        val fallbackIntent: Intent?,
    )

    fun discoverInputs(context: Context, pm: PackageManager): List<HdmiInputEntry> {
        val tvInputManager = try {
            context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        } catch (_: RuntimeException) {
            null
        } ?: return emptyList()

        val allInputs = try {
            tvInputManager.tvInputList
        } catch (_: RuntimeException) {
            null
        } ?: return emptyList()

        val hdmiInfos = allInputs.filter { info ->
            info.type == TvInputInfo.TYPE_HDMI && !isHiddenInput(context, info)
        }
        if (hdmiInfos.isEmpty()) {
            return emptyList()
        }

        val inputPickerIntent = resolveInputPickerIntent(pm)
        val assigned = LinkedHashMap<Int, TvInputInfo>(3)
        val unassigned = ArrayList<TvInputInfo>()

        // First pass: map inputs whose port number (1..3) is explicitly identifiable
        for (info in hdmiInfos) {
            val port = detectPortNumber(context, info)
            if (port != null && port in 1..3 && !assigned.containsKey(port)) {
                assigned[port] = info
            } else {
                unassigned.add(info)
            }
        }

        // Second pass: assign remaining HDMI inputs by input id order
        if (unassigned.isNotEmpty()) {
            unassigned.sortBy { it.id }
            for (info in unassigned) {
                val freePort = (1..3).firstOrNull { !assigned.containsKey(it) } ?: break
                assigned[freePort] = info
            }
        }

        val result = ArrayList<HdmiInputEntry>(assigned.size)
        for (port in 1..3) {
            val info = assigned[port] ?: continue
            val directIntent = resolvePassthroughIntent(pm, info.id)
            // Only expose HDMI entry if either direct TIF passthrough or public input picker is resolvable
            val primary = directIntent ?: inputPickerIntent ?: continue
            val fallback = if (directIntent != null) inputPickerIntent else null

            val customLabel = readCustomLabel(context, info)
            val id = when (port) {
                1 -> TvActions.ID_HDMI1
                2 -> TvActions.ID_HDMI2
                else -> TvActions.ID_HDMI3
            }

            result.add(
                HdmiInputEntry(
                    id = id,
                    portNumber = port,
                    title = "HDMI $port",
                    customLabel = customLabel,
                    primaryIntent = primary,
                    fallbackIntent = fallback,
                )
            )
        }

        return result
    }

    fun resolveInputPickerIntent(pm: PackageManager): Intent? {
        val intent = Intent(ACTION_VIEW_INPUTS)
        return TvActions.resolvePublicActivityIntent(pm, intent)
    }

    private fun resolvePassthroughIntent(pm: PackageManager, inputId: String): Intent? {
        val uri = try {
            TvContract.buildChannelUriForPassthroughInput(inputId)
        } catch (_: RuntimeException) {
            return null
        }

        // Primary: standard TIF channel MIME type for passthrough input
        val typedIntent = Intent(Intent.ACTION_VIEW).setDataAndType(
            uri,
            TvContract.Channels.CONTENT_ITEM_TYPE,
        )
        if (TvActions.resolvePublicActivityIntent(pm, typedIntent) != null) {
            return typedIntent
        }

        // Secondary: plain ACTION_VIEW with passthrough URI on firmwares that omit MIME filter
        val plainIntent = Intent(Intent.ACTION_VIEW, uri)
        if (TvActions.resolvePublicActivityIntent(pm, plainIntent) != null) {
            return plainIntent
        }

        return null
    }

    private fun detectPortNumber(context: Context, info: TvInputInfo): Int? {
        val label = try {
            info.loadLabel(context)?.toString()
        } catch (_: RuntimeException) {
            null
        }
        extractPortFromText(label)?.let { return it }

        val custom = readCustomLabel(context, info)
        extractPortFromText(custom)?.let { return it }

        return null
    }

    private fun extractPortFromText(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val match = PORT_REGEX.find(text) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()
    }

    private fun readCustomLabel(context: Context, info: TvInputInfo): String? {
        val raw = try {
            info.loadCustomLabel(context)?.toString()?.trim()
        } catch (_: RuntimeException) {
            null
        }
        return raw?.takeIf { it.isNotEmpty() }
    }

    private fun isHiddenInput(context: Context, info: TvInputInfo): Boolean {
        return try {
            info.isHidden(context)
        } catch (_: RuntimeException) {
            false
        }
    }
}
