package br.com.kakatecnologias.home3d

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Abre a Home3D quando a tela inicial do sistema aparece em aparelhos compatíveis.
 * Observa a mudança de janela configurada no serviço, sem ler conteúdo, teclas nem gestos.
 * O serviço pode ser desativado nas configurações de acessibilidade.
 */
class HomeRedirectService : AccessibilityService() {

    private var lastOpen = -REPEAT_MS

    override fun onServiceConnected() {
        connected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName?.toString() != GOOGLE_TV.packageName) return
        if (event.className?.toString() != GOOGLE_TV.className) return
        // O Google TV Ã s vezes anuncia a mesma abertura duas vezes, com milissegundos entre elas.
        if (event.eventTime - lastOpen < REPEAT_MS) return
        lastOpen = event.eventTime
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        return super.onUnbind(intent)
    }

    internal companion object {
        /**
 * Abre a Home3D quando a tela inicial do sistema aparece em aparelhos compatíveis.
 * Observa a mudança de janela configurada no serviço, sem ler conteúdo, teclas nem gestos.
 * O serviço pode ser desativado nas configurações de acessibilidade.
 */
        var connected = false

        private const val REPEAT_MS = 200L

        val GOOGLE_TV = ComponentName(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.apps.tv.launcherx.home.HomeActivity",
        )
    }
}
