package br.com.kakatecnologias.home3d

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Painel em tela cheia, dentro da própria janela (o mar continua animado atrás). */
private fun page(context: Context, u: Float, title: String, build: LinearLayout.() -> Unit): View {
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((84 * u).toInt(), (40 * u).toInt(), (84 * u).toInt(), (32 * u).toInt())
        addView(TextView(context).apply { text = title; style(u, 24f, family = "sans-serif-medium") })
        build()
    }
    return ScrollView(context).apply {
        setBackgroundColor(0xF0100C18.toInt())
        isClickable = true
        addView(column)
    }
}

private fun LinearLayout.note(u: Float, value: String) = TextView(context).also {
    it.text = value
    it.style(u, 13f, 0xFFD8D2E4.toInt())
    it.maxLines = 4
    it.setPadding(0, (10 * u).toInt(), 0, 0)
    addView(it)
}

private fun LinearLayout.action(u: Float, value: String, onClick: () -> Unit) = Button(context).also {
    it.text = value
    it.isAllCaps = false
    it.setTextColor(Color.WHITE)
    it.background = focusBackground(u)
    it.stateListAnimator = null
    it.setOnClickListener { onClick() }
    addView(it, LinearLayout.LayoutParams((420 * u).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
}

/** Mesmo destaque ciano dos painéis: legível à distância. */
private fun focusBackground(u: Float) = StateListDrawable().apply {
    fun shape(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = 10 * u
        setStroke((3 * u).toInt(), stroke)
    }
    addState(intArrayOf(android.R.attr.state_focused), shape(0xE6365A72.toInt(), CYAN))
    addState(intArrayOf(), shape(0xB3282330.toInt(), Color.TRANSPARENT))
}

/** Detalhes do clima, atribuição e busca de município. Devolve a página e o primeiro foco. */
internal fun weatherPage(
    context: Context,
    u: Float,
    controller: WeatherController,
    onDone: () -> Unit,
): Pair<View, View> {
    val state = controller.state
    val now = System.currentTimeMillis()
    lateinit var refresh: View
    val view = page(context, u, "Clima em ${state.city.label}") {
        note(u, "${state.headline()}\n${state.detail(now)}")
        state.report?.let { note(u, "Leitura do modelo: ${OpenMeteo.time(it.observedAt, now)} (a cada 15 min)") }
        note(
            u,
            "Dados meteorológicos por Open-Meteo.com (https://open-meteo.com), licença CC BY 4.0 " +
                "(creativecommons.org/licenses/by/4.0). Temperatura arredondada e condição traduzida pela Home3D.",
        )
        refresh = action(u, "Atualizar agora") {
            controller.refreshNow()
            onDone()
        }
        note(u, "Trocar cidade: digite o nome do município e escolha na lista.")
        val input = EditText(context).apply {
            hint = "Município"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(0x99FFFFFF.toInt())
        }
        addView(input, LinearLayout.LayoutParams((420 * u).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        val results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun search() {
            val name = input.text.toString().trim()
            results.removeAllViews()
            if (name.length < 2) {
                results.note(u, "Digite pelo menos duas letras.")
                return
            }
            results.note(u, "Buscando…")
            controller.search(name) { cities ->
                results.removeAllViews()
                when {
                    cities == null -> results.note(u, "Não foi possível buscar. Verifique a conexão.")
                    cities.isEmpty() -> results.note(u, "Nenhum município encontrado.")
                    else -> cities.map { city ->
                        val repeated = cities.count { it.label == city.label } > 1 && city.region.isNotBlank()
                        results.action(u, if (repeated) "${city.label} (${city.region})" else city.label) {
                            controller.select(city)
                            onDone()
                        }
                    }.first().requestFocus()
                }
            }
        }
        input.setOnEditorActionListener { _, _, _ ->
            search()
            false
        }
        action(u, "Buscar", ::search)
        addView(results)
    }
    return view to refresh
}

/** Explica o alcance do acesso antes de levar às configurações do sistema. */
internal fun musicAccessPage(context: Context, u: Float, onOpen: () -> Unit, onCancel: () -> Unit): Pair<View, View> {
    lateinit var cancel: View
    val view = page(context, u, "Faixa e controles do Spotify") {
        note(
            u,
            "O Android só entrega a música tocando em outro app a quem tem o Acesso a notificações. " +
                "Essa permissão é ampla: ela também permitiria ler notificações.",
        )
        note(
            u,
            "A Home3D usa somente faixa, artista e comandos da sessão do Spotify. Não lê notificações " +
                "nem controla outros apps. Você pode desligar quando quiser.",
        )
        cancel = action(u, "Agora não", onCancel)
        action(u, "Abrir configurações do sistema", onOpen)
    }
    return view to cancel
}
