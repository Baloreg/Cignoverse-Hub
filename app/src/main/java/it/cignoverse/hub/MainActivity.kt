package it.cignoverse.hub

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.Outline
import android.graphics.drawable.RippleDrawable
import android.view.ViewOutlineProvider
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class AppEntry(
    val id: String, val name: String, val pkg: String, val status: String,
    val description: String, val versionName: String, val versionCode: Long,
    val apkUrl: String, val pageUrl: String, val icon: String, val color: Int,
    val changelog: String = ""
)

data class ReleaseEntry(val app: String, val version: String, val date: String, val notes: String,
    val title: String = "", val importance: String = "")

data class House(val name: String, val icon: String, val traits: String, val role: String, val color: Int)

class MainActivity : Activity() {

    // Material 3: palette tonale Cignoverse, chiaro e scuro di sistema.
    private val dark: Boolean get() =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    private fun c(light: String, darkHex: String) = Color.parseColor(if (dark) darkHex else light)
    private val bg get() = c("#F7F9FF", "#0B1020")
    private val surface get() = c("#FFFFFF", "#141A2E")
    private val surfaceLow get() = c("#EEF2FB", "#11172A")
    private val surfaceHigh get() = c("#E3E9F7", "#1D2542")
    private val ink get() = c("#141B2D", "#E3E8F8")
    private val muted get() = c("#4A5570", "#A8B3CC")
    private val primary get() = c("#2F5FB3", "#A8C7FA")
    private val onPrimary get() = c("#FFFFFF", "#0A2F5C")
    private val primaryContainer get() = c("#D7E3FF", "#1D3A7A")
    private val onPrimaryContainer get() = c("#0A2F5C", "#D7E3FF")
    private val secondaryContainer get() = c("#E1E5F5", "#2A3352")
    private val onSecondaryContainer get() = c("#1A2340", "#DCE3F7")
    private val tertiaryContainer get() = c("#FFE9B8", "#4A3808")
    private val onTertiaryContainer get() = c("#3A2A02", "#FFE9B8")
    private val blue get() = c("#2F6FB3", "#7FB8EC")
    private val violet get() = c("#5B4BC4", "#B4A7FA")
    private val gold get() = c("#8A6400", "#F2C14E")
    private val green get() = c("#146C43", "#6FE3A5")
    private val line get() = c("#C4CE E2".replace(" ",""), "#2E3860")
    private val cardBg get() = surfaceLow
    private val cardBg2 get() = surface

    private lateinit var content: FrameLayout
    private var animatedBg: AnimatedBackgroundView? = null
    private lateinit var header: LinearLayout
    private var gearButton: FrameLayout? = null
    private var floatingGear: FrameLayout? = null
    private var topInset = 0
    private var floatingGearShown = false
    private lateinit var navWrap: FrameLayout
    private lateinit var nav: LinearLayout
    // Niente defaultCatalog() qui: usa i colori chiaro/scuro, che leggono
    // resources, non ancora disponibili durante la costruzione dell'Activity
    // (crash all'avvio della 1.3.0). Il catalogo nasce in onCreate.
    private var catalog: List<AppEntry> = emptyList()
    private var releases: List<ReleaseEntry> = emptyList()
    private var current = "Home"
    private var appQuery = ""
    private var appFilter = "Tutte"
    private var needsRefresh = false

    // Aggiornamenti automatici: controllo all'avvio, al massimo ogni 6 ore.
    private val prefs by lazy { getSharedPreferences("cignoverse", MODE_PRIVATE) }
    private var pendingUpdates: List<AppEntry> = emptyList()
    private var downloadingUpdate: String? = null
    private var downloadedUpdate: Pair<AppEntry, File>? = null
    private var updateCardBar: ProgressBar? = null
    private var updateCardBtn: TextView? = null
    private var updateCardNote: TextView? = null
    // Dialogo aggiornamento all'apertura: una volta per versione in questa
    // sessione; «Salta» rimanda di 24 ore (stessa chiave dell'avviso in Impostazioni).
    private val updateDialogShown = mutableSetOf<String>()
    private var updateDialogShowing = false
    @Volatile private var catalogLoading = false
    private val catalogCallbacks = mutableListOf<(Boolean) -> Unit>()

    private val animationsEnabled: Boolean
        get() = try {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        } catch (e: Exception) { true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catalog = cachedCatalog() ?: defaultCatalog()
        releases = cachedReleases() ?: defaultNews()
        recordInstalledHistory()
        setupSystemBars()

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        // Sfondo animato dietro a tutto: aloni e stelle leggere.
        try {
            animatedBg = AnimatedBackgroundView(this, dark)
            root.addView(animatedBg, FrameLayout.LayoutParams(-1, -1))
        } catch (e: Throwable) { animatedBg = null }

        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Header fisso in alto, sempre visibile in ogni sezione (richiesta
        // di Luca del 31 dicembre 2026); il contenuto scorre sotto.
        header = buildHeader()
        main.addView(header, LinearLayout.LayoutParams(-1, -2))
        content = FrameLayout(this)
        main.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(surfaceHigh, 28)
            elevation = dp(3).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        navWrap = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(12))
            addView(nav, FrameLayout.LayoutParams(-1, -2))
        }
        main.addView(navWrap, LinearLayout.LayoutParams(-1, -2))
        root.addView(main, FrameLayout.LayoutParams(-1, -1))

        // Insets: la barra app sta sempre SOPRA la barra di navigazione del
        // telefono. Il padding inferiore del contenitore nav assorbe l'inset
        // della barra di sistema (gesti o pulsanti) e l'header quello in alto.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int; val left: Int; val right: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right
            } else {
                @Suppress("DEPRECATION")
                run {
                    top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom
                    left = insets.systemWindowInsetLeft; right = insets.systemWindowInsetRight
                }
            }
            topInset = top
            header.setPadding(dp(20) + left, top + dp(14), dp(20) + right, dp(10))
            navWrap.setPadding(dp(16) + left, dp(8), dp(16) + right, bottom + dp(12))
            WindowInsets.CONSUMED
        }
        setContentView(root)
        root.requestApplyInsets()
        show("Home")
        UpdateNotifier.ensureChannel(this)
        scheduleUpdateJob()
        askNotificationsOnFirstLaunch()
        // Controllo aggiornamenti automatico a ogni apertura, senza clic.
        checkUpdates(force = true)
    }

    private fun setupSystemBars() {
      try {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val lightBars = if (dark) 0 else
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                lightBars, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
      } catch (e: Exception) { /* barre di sistema predefinite */ }
    }

    override fun onResume() {
        super.onResume()
        try { animatedBg?.start() } catch (e: Throwable) { }
        if (::content.isInitialized && needsRefresh) { needsRefresh = false; show(current) }
        // Rientro nell'app dopo ore: ricontrolla solo se è passato l'intervallo.
        if (::content.isInitialized) checkUpdates(force = true)
    }

    override fun onPause() {
        try { animatedBg?.stop() } catch (e: Throwable) { }
        super.onPause()
    }

    // ---------- componenti ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun resId(name: String) = resources.getIdentifier(name, "drawable", packageName)

    private fun text(s: String, size: Float, color: Int = ink, bold: Boolean = false,
                     spacing: Float = 1.25f): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD)
                   else Typeface.create("sans-serif", Typeface.NORMAL)
        setLineSpacing(0f, spacing)
        includeFontPadding = true
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun gradient(c1: Int, c2: Int, radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)
    ).apply { cornerRadius = dp(radius).toFloat() }

    private fun rippleBg(bgDrawable: GradientDrawable) = RippleDrawable(
        ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), bgDrawable, null
    )

    private fun icon(name: String, sizeDp: Int, tint: Int): ImageView = ImageView(this).apply {
        val id = resId(name)
        if (id != 0) try { setImageResource(id) } catch (e: Exception) { setImageDrawable(null) }
        setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun logoTile(sizeDp: Int): FrameLayout = FrameLayout(this).apply {
        background = rounded(Color.parseColor("#EEF3FF"), 14)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        addView(ImageView(this@MainActivity).apply {
            val id = resId("logo_cignoverse")
            if (id != 0) try { setImageResource(id) } catch (e: Exception) { setImageDrawable(null) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo Cignoverse"
        }, FrameLayout.LayoutParams(dp(sizeDp - 10), dp(sizeDp - 10), Gravity.CENTER))
    }

    private fun chip(s: String, color: Int): TextView = text(s, 11.5f, color, bold = true).apply {
        background = rounded(secondaryContainer, 8, line)
        setPadding(dp(11), dp(6), dp(11), dp(6))
        layoutParams = LinearLayout.LayoutParams(-2, -2)
    }

    private fun button(s: String, kind: String = "secondary", onClick: () -> Unit): TextView =
        text(s, 15f, when (kind) {
            "primary" -> onPrimary
            "gold" -> onTertiaryContainer
            else -> primary
        }, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(52); minimumHeight = dp(52)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            maxLines = 2
            isClickable = true; isFocusable = true
            contentDescription = s
            background = rippleBg(when (kind) {
                "primary" -> rounded(primary, 999)
                "gold" -> rounded(tertiaryContainer, 999)
                else -> rounded(Color.TRANSPARENT, 999, line)
            })
            setOnClickListener { onClick() }
            pressFeedback(this)
        }

    // Micro-interazione: leggero schiacciamento alla pressione.
    private fun pressFeedback(v: View) {
        if (!animationsEnabled) return
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
    }

    private fun card(block: LinearLayout.() -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(surfaceLow, 28)
        elevation = dp(1).toFloat()
        setPadding(dp(20), dp(18), dp(20), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        block()
    }

    private fun iconBadge(iconName: String, color: Int): FrameLayout = FrameLayout(this).apply {
        background = rounded(secondaryContainer, 16)
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        addView(icon(iconName, 30, color), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
    }

    // Icona vera dell'app (bitmap/vector dai progetti), senza tinta:
    // Cignuroid e CignoLauncher sono le loro icone reali, Hub è il logo
    // Cignoverse.
    private fun appIconBadge(app: AppEntry): FrameLayout = FrameLayout(this).apply {
        background = rounded(Color.parseColor("#EEF3FF"), 16, line)
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat())
            }
        }
        clipToOutline = true
        val isLogo = app.icon == "logo_cignoverse"
        addView(ImageView(this@MainActivity).apply {
            val id = resId(app.icon)
            if (id != 0) try { setImageResource(id) } catch (e: Exception) { setImageDrawable(null) }
            scaleType = if (isLogo) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            contentDescription = "Icona di ${app.name}"
        }, if (isLogo) FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
           else FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
    }

    private fun sectionTitle(eyebrow: String, title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10); bottomMargin = dp(14)
            }
            addView(text(eyebrow.uppercase(), 11.5f, primary, bold = true).apply {
                letterSpacing = 0.14f
            })
            addView(text(title, 24f, ink, bold = true).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }

    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(bg)
        elevation = dp(2).toFloat()
        setPadding(dp(20), dp(14), dp(20), dp(10))
        addView(logoTile(44))
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) }
            addView(text("Cignoverse", 19f, ink, bold = true))
            addView(text("Hub del Club del Cigno", 12.5f, muted))
        })
        gearButton = buildGear().apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(10) }
        }
        addView(gearButton)
    }

    private fun buildGear(): FrameLayout = FrameLayout(this).apply {
        isClickable = true; isFocusable = true
        contentDescription = "Apri le impostazioni"
        background = rippleBg(rounded(surfaceHigh, 999))
        addView(icon("ic_settings", 24, ink).apply {
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
        })
        setOnClickListener {
            if (animationsEnabled) getChildAt(0).animate().rotationBy(90f).setDuration(280)
                .setInterpolator(DecelerateInterpolator()).start()
            if (current != "Impostazioni") show("Impostazioni")
        }
    }

    private fun updateGear(gear: FrameLayout) {
        gear.background = rippleBg(rounded(if (current == "Impostazioni") primaryContainer else surfaceHigh, 999))
        gear.contentDescription = if (pendingUpdates.isNotEmpty())
            "Apri le impostazioni, ${pendingUpdates.size} aggiornamenti disponibili" else "Apri le impostazioni"
        if (gear.childCount > 1) gear.removeViewAt(1)
        if (pendingUpdates.isNotEmpty()) gear.addView(text(pendingUpdates.size.toString(), 11f, onTertiaryContainer, bold = true).apply {
            gravity = Gravity.CENTER; background = rounded(tertiaryContainer, 999)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
            if (animationsEnabled) {
                scaleX = 0.4f; scaleY = 0.4f
                animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
            }
        })
    }

    private fun setFloatingGear(showIt: Boolean) {
        val gear = floatingGear ?: return
        if (showIt == floatingGearShown) return
        floatingGearShown = showIt
        if (!animationsEnabled) {
            gear.visibility = if (showIt) View.VISIBLE else View.GONE
            gear.alpha = if (showIt) 1f else 0f; gear.translationY = 0f; return
        }
        if (showIt) {
            gear.visibility = View.VISIBLE
            gear.animate().alpha(1f).translationY(0f).setDuration(240)
                .setInterpolator(DecelerateInterpolator()).start()
        } else {
            gear.animate().alpha(0f).translationY(-dp(16).toFloat()).setDuration(200)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { if (!floatingGearShown) gear.visibility = View.GONE }.start()
        }
    }

    private fun page(block: LinearLayout.() -> Unit) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(16))
            block()
        }
        val scroll = ScrollView(this).apply {
            addView(col); isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
        }
        content.removeAllViews(); content.addView(scroll)
        if (animationsEnabled) {
            for (i in 0 until col.childCount) {
                val child = col.getChildAt(i)
                child.alpha = 0f; child.translationY = dp(22).toFloat()
                child.scaleX = 0.98f; child.scaleY = 0.98f
                child.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(minOf(i * 50L, 300L)).setDuration(360)
                    .setInterpolator(DecelerateInterpolator(1.4f)).start()
            }
        }
        buildNav()
    }

    private fun buildNav() {
        nav.removeAllViews()
        val items = listOf(
            "Home" to "ic_home", "App" to "ic_apps", "Community" to "ic_users"
        )
        gearButton?.let { updateGear(it) }
        floatingGear?.let { updateGear(it) }
        items.forEach { (name, iconName) ->
            val selected = name == current
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                minimumHeight = dp(64); isClickable = true; isFocusable = true
                contentDescription = if (selected) "Sezione $name, selezionata" else "Vai alla sezione $name"
                background = rippleBg(
                    if (selected) rounded(primaryContainer, 999)
                    else rounded(Color.TRANSPARENT, 999)
                )
                setPadding(dp(2), dp(8), dp(2), dp(7))
                addView(icon(iconName, 23, if (selected) onPrimaryContainer else muted).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(23), dp(23)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                })
                addView(text(name, 12f, if (selected) onPrimaryContainer else muted, bold = selected).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0); maxLines = 1
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                val appBadge = pendingUpdates.count { it.pkg != packageName }
                if (name == "App" && appBadge > 0) {
                    addView(text(appBadge.toString(), 11f, onTertiaryContainer, bold = true).apply {
                        gravity = Gravity.CENTER; background = rounded(tertiaryContainer, 999)
                        setPadding(dp(7), dp(1), dp(7), dp(1))
                        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(2) }
                        contentDescription = "$appBadge aggiornamenti disponibili"
                    })
                }
                pressFeedback(this)
                if (selected && animationsEnabled) {
                    scaleX = 0.94f; scaleY = 0.94f
                    animate().scaleX(1f).scaleY(1f).setDuration(300)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
                }
                setOnClickListener { if (name != current) show(name) }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(2); rightMargin = dp(2)
            })
        }
    }

    // ---------- schermate ----------

    private fun show(section: String) {
        current = section
        // Riferimenti dell'avviso Impostazioni: azzerati a ogni schermata,
        // così download in background non aggiorna viste non più a schermo.
        updateCardBar = null; updateCardBtn = null; updateCardNote = null
        when (section) {
            "Home" -> page {
                // Niente banner aggiornamento in Home (richiesta di Luca,
                // 1 gennaio 2027): resta il dialogo a schermo all'apertura,
                // il badge discreto sull'ingranaggio e l'avviso completo
                // nelle Impostazioni.
                addView(heroCard())
                addView(sectionTitle("Ultime usate", "Riprendi da dove eri"))
                addView(recentAppsRow())
                addView(sectionTitle("Notizie", "Notizie importanti"))
                if (releases.isEmpty()) {
                    addView(card { addView(text("Nessuna notizia importante per ora: qui compaiono solo le novità che contano davvero.", 14.5f, muted)) })
                } else {
                    releases.filter { it.importance == "alta" }.take(3).forEach { addView(newsCard(it)) }
                    addView(button("Notizie importanti sul sito") { openUrl("https://www.cignoverse.it/novita") }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                    })
                }
                addView(sectionTitle("Scorciatoie", "Dove vuoi andare?"))
                addView(button("App manager: scarica e aggiorna", "primary") { show("App") }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                })
                addView(button("Community e Casate") { show("Community") }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                })
                addView(button("Impostazioni e aggiornamenti") { show("Impostazioni") }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                })
            }
            "App" -> page {
                // Niente banner ingombrante nemmeno qui: gli aggiornamenti
                // delle altre app si vedono su badge, filtro «Da aggiornare»
                // e pulsante sulla scheda; quello dell'Hub sta nelle
                // Impostazioni (e nel dialogo all'apertura).
                addView(sectionTitle("App manager", "Scarica e aggiorna"))
                addView(text("Tutte le app del Cignoverse in un unico posto: installa, apri e aggiorna quando esce una versione nuova.",
                    14.5f, muted).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }
                })
                if (favoriteIds().isNotEmpty()) addView(text("★ Preferite in cima, nell'ordine scelto da te. Usa ↑ e ↓ per riordinarle.",
                    13f, muted).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) } })
                // Ricerca e filtri rapidi: la lista si aggiorna mentre
                // scrivi, senza ricaricare la pagina (il campo resta a fuoco).
                val results = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                val countLine = text("", 13f, muted, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
                }
                fun refreshResults() {
                    results.removeAllViews()
                    val found = filteredCatalog()
                    val updates = updateCount()
                    countLine.text = when {
                        appFilter == "Da aggiornare" && found.isEmpty() -> "Nessun aggiornamento in attesa: tutto aggiornato."
                        updates > 0 -> "${found.size} app mostrate · $updates da aggiornare"
                        else -> "${found.size} app mostrate · nessun aggiornamento in attesa"
                    }
                    if (found.isEmpty()) results.addView(card {
                        addView(text("Nessuna app trovata con questa ricerca e questo filtro. Prova a cancellare la ricerca o a scegliere «Tutte».", 14.5f, muted))
                    }) else found.forEach { results.addView(appCard(it, compact = false)) }
                }
                addView(EditText(this@MainActivity).apply {
                    hint = "Cerca un'app per nome…"
                    setText(appQuery); setSelection(appQuery.length)
                    textSize = 15.5f; setTextColor(ink); setHintTextColor(muted)
                    inputType = InputType.TYPE_CLASS_TEXT
                    isSingleLine = true
                    background = rounded(surface, 999, line)
                    setPadding(dp(20), dp(14), dp(20), dp(14))
                    contentDescription = "Cerca un'app per nome"
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun afterTextChanged(e: Editable?) {
                            appQuery = e?.toString().orEmpty(); refreshResults()
                        }
                    })
                })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
                    listOf("Tutte", "Installate", "Da aggiornare").forEachIndexed { i, f ->
                        val label = if (f == "Da aggiornare" && updateCount() > 0)
                            "Da aggiornare (${updateCount()})" else f
                        addView(button(label, if (appFilter == f) "primary" else "secondary") {
                            appFilter = f; show("App")
                        }.apply {
                            minHeight = dp(48); minimumHeight = dp(48); textSize = 13.5f
                            setPadding(dp(8), dp(10), dp(8), dp(10))
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(8) })
                    }
                })
                addView(countLine)
                // Niente Cigno Hub nel manager: è l'app stessa, sarebbe una
                // ripetizione. I suoi aggiornamenti arrivano con dialogo,
                // avviso nelle Impostazioni e notifica.
                addView(results)
                refreshResults()
                addView(text("Le app senza APK sono in arrivo: appena una versione sarà pronta, qui comparirà il pulsante per installarla.",
                    13f, muted).apply { setPadding(dp(4), dp(2), dp(4), 0) })
            }
            "Community" -> page {
                addView(sectionTitle("Community", "Clan, lore e sfide"))
                addView(linkCard("ic_users", violet, "Clan e classifica",
                    "Fonda un clan, guadagna punti per la tua Casata e scala la classifica delle guerre tra clan.",
                    "Apri la community", "https://www.cignoverse.it/community", primary = true))
                addView(linkCard("ic_book", blue, "Wiki del Cignoverse",
                    "La lore completa: Casate, portali, città orbitali e storia delle Cinque Corone.",
                    "Leggi la wiki", "https://www.cignoverse.it/wiki"))
                addView(linkCard("ic_sparkle", gold, "Il Rito di Smistamento",
                    "Otto scelte per scoprire a quale Casata appartieni.",
                    "Fai il test", "https://www.cignoverse.it/smistamento"))
                addView(sectionTitle("Le Cinque Corone", "Le quattro Casate"))
                houses().forEach { addView(houseCard(it)) }
                addView(button("Conosci le Casate sul sito", "primary") {
                    openUrl("https://www.cignoverse.it/casate")
                }.apply { layoutParams = LinearLayout.LayoutParams(-1, -2) })
            }
            else -> page {
                addView(sectionTitle("Impostazioni", "Account e aggiornamenti"))
                addView(updateSettingsCard())
                addView(linkCard("ic_user", blue, "Accedi o registrati",
                    "Con l'account la tua Casata dello Smistamento resta custodita nel profilo.",
                    "Accedi / Registrati", "https://www.cignoverse.it/accedi", primary = true))
                addView(linkCard("ic_crown", gold, "La tua Casata",
                    "Apri il profilo sul sito per vedere Casata, clan e impostazioni.",
                    "Apri il profilo", "https://www.cignoverse.it/profilo"))
                addView(card {
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(logoTile(48))
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                            addView(text("Cignoverse Hub", 17f, ink, bold = true))
                            addView(text("Versione ${installedVersion(packageName)?.second ?: "1.5.2"}",
                                13.5f, muted))
                        })
                    })
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(16), 0, 0)
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                            addView(text("Aggiornamenti automatici", 15.5f, ink, bold = true))
                            addView(text("Controllo all'apertura e download in background: Android chiede comunque la tua conferma per installare.",
                                13f, muted).apply { setPadding(0, dp(3), dp(10), 0) })
                        })
                        val on = prefs.getBoolean("auto_updates", true)
                        addView(Switch(this@MainActivity).apply {
                            isChecked = on
                            contentDescription = "Aggiornamenti automatici"
                            thumbTintList = ColorStateList(
                                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                                intArrayOf(onPrimary, muted))
                            trackTintList = ColorStateList(
                                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                                intArrayOf(primary, surfaceHigh))
                            setOnCheckedChangeListener { _, checked ->
                                prefs.edit().putBoolean("auto_updates", checked).apply()
                                toast(if (checked) "Aggiornamenti automatici attivi." else "Aggiornamenti automatici disattivi: usa Controlla aggiornamenti.")
                                if (checked) checkUpdates(force = true)
                            }
                        })
                    })
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(16), 0, 0)
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                            addView(text("Notifiche aggiornamenti", 15.5f, ink, bold = true))
                            addView(text("Quando esce una nuova versione ti avviso con una notifica anche ad app chiusa: controllo in background ogni ora circa, più dialogo e badge quando apri l'app.",
                                13f, muted).apply { setPadding(0, dp(3), dp(10), 0) })
                        })
                        addView(Switch(this@MainActivity).apply {
                            isChecked = prefs.getBoolean("update_notifications", true)
                            contentDescription = "Notifiche aggiornamenti"
                            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(onPrimary, muted))
                            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(primary, surfaceHigh))
                            setOnCheckedChangeListener { _, checked ->
                                prefs.edit().putBoolean("update_notifications", checked).apply()
                                if (checked) { requestNotificationPermission(); scheduleUpdateJob() }
                                toast(if (checked) "Notifiche aggiornamenti attive." else "Notifiche aggiornamenti disattive.")
                            }
                        })
                    })
                    addView(button("Controlla aggiornamenti") { checkUpdates(force = true, manual = true) }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
                    })
                    val notifOk = UpdateNotifier.canNotify(this@MainActivity)
                    addView(text(if (notifOk)
                        "Notifiche sul telefono: attive. Controllo in background ogni ora circa, anche ad app chiusa e dopo il riavvio."
                        else "Notifiche sul telefono: NON attive (permesso mancante). Senza permesso la notifica di aggiornamento non può arrivare.",
                        13f, if (notifOk) muted else gold).apply {
                        setPadding(0, dp(12), 0, 0)
                    })
                    addView(button(if (notifOk) "Prova notifica" else "Attiva notifiche") {
                        if (UpdateNotifier.canNotify(this@MainActivity)) {
                            if (UpdateNotifier.notifyTest(this@MainActivity))
                                toast("Notifica di prova inviata: controlla la tendina del telefono.")
                            else toast("Notifica non inviata: controlla il permesso nelle impostazioni del telefono.")
                        } else {
                            requestNotificationPermission()
                            try {
                                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                            } catch (e: Exception) { }
                            needsRefresh = true
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                    })
                    addView(button("Prova controllo in background") {
                        UpdateScheduler.scheduleBackgroundTest(this@MainActivity)
                        toast("Controllo programmato tra circa un minuto: chiudi l'app e aspetta la notifica «Controllo in background riuscito».")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                    })
                    val lastBg = prefs.getLong("last_background_check", 0L)
                    addView(text(if (lastBg > 0) "Ultimo controllo in background: " + java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.ITALIAN).format(java.util.Date(lastBg))
                                 else "Controllo in background: in attesa del primo giro (entro circa un'ora, con rete).",
                        12.5f, muted).apply { setPadding(dp(4), dp(10), 0, 0) })
                    val last = prefs.getLong("last_update_check", 0L)
                    addView(text(if (last > 0) "Ultimo controllo: " + java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.ITALIAN).format(java.util.Date(last))
                                 else "Nessun controllo ancora effettuato.",
                        12.5f, muted).apply { setPadding(dp(4), dp(10), 0, 0) })
                })
                addView(sectionTitle("Cronologia", "Aggiornamenti installati"))
                val history = updateHistory()
                if (history.isEmpty()) addView(card {
                    addView(text("Nessun aggiornamento registrato ancora: quando installi una versione nuova, qui trovi data e novità.", 14.5f, muted))
                }) else history.forEach { h ->
                    addView(card {
                        addView(text("${h.optString("name")} ${h.optString("version")}", 16.5f, ink, bold = true))
                        addView(text(java.text.SimpleDateFormat("d MMMM yyyy, HH:mm", java.util.Locale.ITALIAN)
                            .format(java.util.Date(h.optLong("date"))), 12.5f, muted).apply { setPadding(0, dp(3), 0, 0) })
                        val notes = h.optString("notes")
                        if (notes.isNotEmpty()) addView(text(notes, 14f, muted).apply { setPadding(0, dp(8), 0, 0) })
                    })
                }
            }
        }
    }

    private fun heroCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(primaryContainer, 28)
        elevation = dp(1).toFloat()
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(logoTile(42))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) }
                addView(text("Benvenuto nel Cignoverse", 20f, onPrimaryContainer, bold = true, spacing = 1.08f))
                addView(text("Club del Cigno · app, Casate e community", 13f, onPrimaryContainer).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            })
        })
        addView(button("Fai il test di Smistamento", "gold") {
            openUrl("https://www.cignoverse.it/smistamento")
        }.apply {
            minHeight = dp(46); minimumHeight = dp(46)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        })
    }

    private fun newsCard(rel: ReleaseEntry): LinearLayout = card {
        isClickable = true; isFocusable = true
        contentDescription = "Notizia importante: ${rel.title.ifBlank { rel.app }}. ${rel.notes}"
        setOnClickListener { openUrl("https://www.cignoverse.it/novita") }
        pressFeedback(this)
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(text(rel.title.ifBlank { rel.app }, 16f, ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            addView(chip(if (rel.version.isNotBlank()) "${rel.app} v${rel.version}" else rel.app, gold))
        })
        if (rel.date.isNotBlank()) addView(text(formatReleaseDate(rel.date), 12.5f, primary, bold = true).apply {
            setPadding(0, dp(4), 0, 0)
        })
        if (rel.notes.isNotBlank()) addView(text(rel.notes, 14f, muted).apply {
            setPadding(0, dp(7), 0, 0)
        })
    }

    private fun formatReleaseDate(raw: String): String = try {
        val parsed = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ITALIAN).parse(raw)
        if (parsed == null) raw else java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.ITALIAN).format(parsed)
    } catch (e: Exception) { raw }

    private fun appCard(app: AppEntry, compact: Boolean): LinearLayout = card {
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(appIconBadge(app))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                addView(text(app.name, 18f, ink, bold = true))
                addView(text(app.status, 12.5f, app.color, bold = true).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            })
            val fav = isFavorite(app.id)
            addView(text(if (fav) "★" else "☆", 26f, if (fav) gold else muted, bold = true).apply {
                gravity = Gravity.CENTER; minWidth = dp(48); minHeight = dp(48)
                contentDescription = if (fav) "Togli ${app.name} dalle preferite" else "Fissa ${app.name} tra le preferite"
                isClickable = true; isFocusable = true
                setOnClickListener { toggleFavorite(app.id); show("App") }
            })
        })
        if (isFavorite(app.id)) addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0)
            addView(button("↑ Sposta su") { moveFavorite(app.id, -1); show("App") },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("↓ Sposta giù") { moveFavorite(app.id, 1); show("App") },
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        })
        addView(text(app.description, 14.5f, muted).apply {
            setPadding(0, dp(12), 0, 0)
        })
        val installed = installedVersion(app.pkg)
        val (dotColor, statusLine) = when {
            installed == null && app.apkUrl.isEmpty() -> muted to "In arrivo · APK non ancora disponibile"
            installed == null -> blue to "Versione disponibile ${app.versionName}"
            app.versionCode > installed.first -> gold to "Installata ${installed.second} · aggiornamento ${app.versionName} disponibile"
            else -> green to "Installata e aggiornata · versione ${installed.second}"
        }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(16))
            addView(View(this@MainActivity).apply {
                background = rounded(dotColor, 999)
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
            })
            addView(text(statusLine, 13f, muted).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) }
            })
        })
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        val mainBtn: TextView? = when {
            app.apkUrl.isNotEmpty() && installed == null ->
                button("Scarica e installa", "primary") { downloadAndInstall(app) }
            app.apkUrl.isNotEmpty() && app.versionCode > installed!!.first ->
                button("Aggiorna a ${app.versionName}", "gold") { downloadAndInstall(app) }
            installed != null && app.pkg != packageName ->
                button("Apri", "primary") { launchApp(app) }
            app.apkUrl.isEmpty() ->
                button("In arrivo") { toast("${app.name} è in arrivo: l'APK non è ancora disponibile.") }
            else -> null
        }
        if (mainBtn != null) row.addView(mainBtn, LinearLayout.LayoutParams(0, -2, 1.6f))
        if (app.pageUrl.isNotEmpty()) {
            row.addView(button("Scheda") { openUrl(app.pageUrl) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (mainBtn != null) leftMargin = dp(10) })
        }
        addView(row)
    }

    private fun houseCard(house: House): LinearLayout = card {
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(iconBadge(house.icon, house.color))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                addView(text(house.name, 18f, ink, bold = true))
                addView(text(house.traits, 12.5f, house.color, bold = true).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            })
        })
        addView(text(house.role, 14.5f, muted).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun linkCard(iconName: String, color: Int, title: String, body: String,
                         action: String, url: String, primary: Boolean = false): LinearLayout = card {
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(iconBadge(iconName, color))
            addView(text(title, 18f, ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
            })
            addView(icon("ic_chevron", 20, muted))
        })
        addView(text(body, 14.5f, muted).apply { setPadding(0, dp(14), 0, dp(16)) })
        addView(button(action, if (primary) "primary" else "secondary") { openUrl(url) }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        })
    }

    private fun houses() = listOf(
        House("Casata Veyr", "ic_scale", "Ordine · Precisione · Costanza",
            "Custodi dell'energia: reattori stellari, nodi Veyr e un senso dell'ordine che non lascia nulla al caso.",
            Color.parseColor("#5EC8E6")),
        House("Casata Veth", "ic_compass", "Esplorazione · Intuito · Movimento",
            "Signori delle rotte: navigatori e custodi dei portali Veth, sempre in movimento verso la prossima destinazione.",
            green),
        House("Casata Deneb", "ic_crown", "Responsabilità · Guida · Fermezza",
            "Discendenti della dinastia imperiale: portano il peso della guida e la pretesa legittima al Trono della Croce del Nord.",
            gold),
        House("I Liberi della Frattura", "ic_bolt", "Libertà · Condivisione · Indipendenza",
            "Fuori dal sistema feudale: spiriti liberi che rifiutano troni e dogmi e condividono ciò che sanno.",
            violet)
    )

    // ---------- logica app manager (invariata) ----------

    private fun installedVersion(pkg: String): Pair<Long, String>? = try {
        val info = packageManager.getPackageInfo(pkg, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
                   else @Suppress("DEPRECATION") info.versionCode.toLong()
        code to (info.versionName ?: code.toString())
    } catch (e: Exception) { null }

    private fun launchApp(app: AppEntry) {
        val intent = packageManager.getLaunchIntentForPackage(app.pkg)
        if (intent != null) {
            recordRecent(app.id)
            try { startActivity(intent) } catch (e: Exception) { toast("Non riesco ad aprire ${app.name}.") }
        } else toast("Non riesco ad aprire ${app.name}.")
    }

    // ---------- ricerca, filtri e ultime usate ----------
    private fun needsUpdate(app: AppEntry): Boolean {
        if (app.apkUrl.isEmpty() || app.versionCode <= 0) return false
        val installed = installedVersion(app.pkg) ?: return false
        return app.versionCode > installed.first
    }
    private fun updateCount(): Int =
        catalog.count { it.pkg != packageName && needsUpdate(it) }
    private fun filteredCatalog(): List<AppEntry> {
        val q = appQuery.trim().lowercase()
        return sortedCatalog().filter { it.pkg != packageName }.filter { app ->
            val byFilter = when (appFilter) {
                "Installate" -> installedVersion(app.pkg) != null
                "Da aggiornare" -> needsUpdate(app)
                else -> true
            }
            val byQuery = q.isEmpty() || app.name.lowercase().contains(q) ||
                app.description.lowercase().contains(q) || app.status.lowercase().contains(q)
            byFilter && byQuery
        }
    }
    private fun recentIds(): List<String> =
        prefs.getString("recent_apps", "")!!.split(",").filter { it.isNotBlank() }
    private fun recordRecent(id: String) {
        val ids = (listOf(id) + recentIds().filter { it != id }).take(8)
        prefs.edit().putString("recent_apps", ids.joinToString(",")).apply()
    }
    private fun removeRecent(id: String) {
        prefs.edit().putString("recent_apps",
            recentIds().filter { it != id }.joinToString(",")).apply()
    }
    private fun recentAppsRow(): View {
        val recents = recentIds().mapNotNull { id -> catalog.firstOrNull { it.id == id } }
            .filter { it.pkg != packageName && installedVersion(it.pkg) != null }
        if (recents.isEmpty()) return card {
            addView(text("Qui trovi le app che apri dall'Hub, per riaprirle con un tocco. Apri la prima dall'App manager.", 14.5f, muted))
            addView(button("Vai all'App manager", "primary") { show("App") }.apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
            })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recents.forEach { app ->
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = rippleBg(rounded(surfaceLow, 24))
                setPadding(dp(12), dp(14), dp(12), dp(12))
                isClickable = true; isFocusable = true
                contentDescription = "Apri ${app.name}. Pressione lunga per toglierla dalle ultime usate."
                layoutParams = LinearLayout.LayoutParams(dp(104), -2).apply { rightMargin = dp(12) }
                addView(appIconBadge(app))
                addView(text(app.name, 13.5f, ink, bold = true).apply {
                    gravity = Gravity.CENTER; maxLines = 2; setPadding(0, dp(8), 0, 0)
                })
                if (needsUpdate(app)) addView(chip("Aggiorna", gold).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                        gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6)
                    }
                })
                pressFeedback(this)
                setOnClickListener { launchApp(app) }
                setOnLongClickListener {
                    removeRecent(app.id)
                    toast("${app.name} tolta dalle ultime usate.")
                    show("Home"); true
                }
            })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            addView(row)
        }
    }


    // ---------- aggiornamenti automatici ----------

    private fun checkUpdates(force: Boolean, manual: Boolean = false) {
        // Rilevamento sempre, a ogni apertura/rientro: catalogo ricaricato,
        // badge/notifica tempestivi senza clic manuale (avviso completo
        // solo nelle Impostazioni). Solo il
        // download automatico resta legato all'interruttore in Impostazioni.
        loadCatalog { ok ->
            if (ok) prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply()
            refreshPending()
            if (manual) runOnUiThread {
                toast(when {
                    !ok -> "Non riesco a controllare: connessione o catalogo non raggiungibile."
                    pendingUpdates.isEmpty() -> "Tutto aggiornato: nessuna versione nuova."
                    else -> "Aggiornamento disponibile: " + pendingUpdates.joinToString { it.name + " " + it.versionName }
                })
                if (!isFinishing && !isDestroyed) show(current)
            }
            // Appena aperta l'app, se c'è una versione nuova la dico a
            // schermo con un dialogo chiaro: scarica e installa, o salta.
            // Il download automatico in background parte solo se non c'è
            // un dialogo da mostrare (già visto in questa sessione).
            runOnUiThread {
                if (!maybeShowUpdateDialog(force = manual)) maybeAutoDownload()
            }
        }
    }

    // Prima apertura (installazione pulita): spiegazione breve e richiesta
    // permesso notifiche, così gli aggiornamenti arrivano subito.
    private fun askNotificationsOnFirstLaunch() {
        if (Build.VERSION.SDK_INT < 33) return
        if (!prefs.getBoolean("update_notifications", true)) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) return
        // Senza permesso la notifica non arriva proprio: lo richiedo a
        // ogni avvio finché manca (anche dopo un aggiornamento dell'app,
        // non solo all'installazione pulita). Se Android lo ha bloccato
        // in modo permanente, nelle Impostazioni c'è il pulsante per
        // aprire le impostazioni notifiche del telefono.
        if (prefs.getBoolean("notifications_asked", false)) {
            requestNotificationPermission(); return
        }
        try {
            android.app.AlertDialog.Builder(this)
                .setTitle("Avvisi di aggiornamento")
                .setMessage("Vuoi ricevere una notifica quando esce una nuova versione delle app Cignoverse? Così la installi subito, senza dover controllare a mano.")
                .setPositiveButton("Sì, avvisami") { _, _ ->
                    prefs.edit().putBoolean("notifications_asked", true).apply()
                    requestNotificationPermission()
                }
                .setNegativeButton("Non ora") { _, _ ->
                    prefs.edit().putBoolean("notifications_asked", true).apply()
                }
                .show()
        } catch (e: Exception) { requestNotificationPermission() }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
    }
    private fun scheduleUpdateJob() {
        // WorkManager, politica KEEP: riaprire l'app NON azzera il timer
        // del controllo in background (era il difetto del vecchio job:
        // riprogrammato a ogni apertura, rimandato di continuo).
        UpdateScheduler.schedule(this)
    }

    private fun refreshPending() {
        val now = System.currentTimeMillis()
        pendingUpdates = catalog.filter { app ->
            if (app.apkUrl.isEmpty() || app.versionCode <= 0) return@filter false
            val installed = installedVersion(app.pkg) ?: return@filter false
            if (app.versionCode <= installed.first) return@filter false
            // «Più tardi»: non riproporre la stessa versione per 24 ore.
            val snoozed = prefs.getLong("snooze_${app.id}_${app.versionCode}", 0L)
            if (now - snoozed < 24 * 60 * 60 * 1000L) return@filter false
            // Download già fallito per questa versione: niente loop, riprova domani o a mano.
            val failed = prefs.getLong("failed_${app.id}_${app.versionCode}", 0L)
            now - failed >= 24 * 60 * 60 * 1000L
        }.sortedBy { if (it.pkg == packageName) 0 else 1 }
        if (pendingUpdates.isNotEmpty()) {
            UpdateNotifier.notifyIfNew(this, pendingUpdates.map { Triple(it.id, it.name, it.versionName to it.versionCode) })
            runOnUiThread { if (!isFinishing && !isDestroyed) show(current) }
        }
    }

    // Dialogo a schermo all'apertura quando c'è una versione nuova:
    // prima l'Hub stesso, poi le altre app del catalogo, una alla volta.
    // «Scarica e installa» scarica con avanzamento e passa a Android per
    // la conferma; «Salta» rimanda la stessa versione di 24 ore senza
    // insistere a ogni apertura. Non blocca l'uso dell'app.
    private fun maybeShowUpdateDialog(force: Boolean = false): Boolean {
        if (isFinishing || isDestroyed || updateDialogShowing) return updateDialogShowing
        val app = pendingUpdates.firstOrNull {
            force || "${it.id}_${it.versionCode}" !in updateDialogShown
        } ?: return false
        updateDialogShown.add("${app.id}_${app.versionCode}")
        updateDialogShowing = true
        val installed = installedVersion(app.pkg)
        val others = pendingUpdates.filter { it.id != app.id }
        val ready = downloadedUpdate?.first?.id == app.id
        val message = buildString {
            append("È stato trovato un nuovo aggiornamento")
            append(if (app.pkg == packageName) " dell'app" else " per ${app.name}")
            append(": ${app.name} ${app.versionName}")
            if (installed != null) append(" (hai la ${installed.second})")
            append(".")
            if (app.changelog.isNotBlank()) append("\n\nNovità: ${app.changelog}")
            if (others.isNotEmpty()) append("\n\nCi sono aggiornamenti anche per " +
                others.joinToString { it.name + " " + it.versionName } + ".")
            append("\n\nVuoi scaricarlo e installarlo adesso? " +
                "Se salti, te lo ripropongo domani; lo trovi comunque nelle Impostazioni" +
                (if (app.pkg == packageName) "." else " e nell'app manager."))
        }
        val dialog = materialDialog(
            title = "Nuovo aggiornamento trovato",
            message = message,
            positive = if (ready) "Installa aggiornamento" else "Scarica e installa",
            onPositive = {
                updateDialogShowing = false
                val dl = downloadedUpdate
                if (dl != null && dl.first.id == app.id) {
                    if (ensureInstallPermission()) installApk(dl.first, dl.second)
                } else if (downloadingUpdate == app.id) {
                    toast("Sto già scaricando ${app.name} ${app.versionName}: a fine download ti chiedo conferma per installarla.")
                    show(current)
                } else {
                    prefs.edit().remove("failed_${app.id}_${app.versionCode}").apply()
                    downloadAndInstall(app)
                }
            },
            negative = "Salta",
            onNegative = {
                updateDialogShowing = false
                snoozeUpdate(app)
                // Se c'è un'altra app da aggiornare, la propongo subito dopo.
                if (!maybeShowUpdateDialog()) show(current)
            },
            onCancel = {
                updateDialogShowing = false
                snoozeUpdate(app)
                show(current)
            })
        dialog.show()
        return true
    }

    private fun snoozeUpdate(app: AppEntry) {
        prefs.edit().putLong("snooze_${app.id}_${app.versionCode}",
            System.currentTimeMillis()).apply()
        pendingUpdates = pendingUpdates.filter { it.id != app.id }
    }

    private fun maybeAutoDownload() {
        if (!prefs.getBoolean("auto_updates", true)) return
        val app = pendingUpdates.firstOrNull() ?: return
        if (downloadingUpdate != null || downloadedUpdate?.first?.id == app.id) return
        startUpdateDownload(app)
    }

    private fun startUpdateDownload(app: AppEntry) {
        if (downloadingUpdate != null) return
        downloadingUpdate = app.id
        downloadApk(app,
            onProgress = { pct -> runOnUiThread {
                updateCardBar?.progress = pct
                updateCardNote?.text = "Scarico ${app.name} ${app.versionName} in background… $pct%"
            } },
            onDone = { file ->
                downloadingUpdate = null
                downloadedUpdate = app to file
                runOnUiThread {
                    updateCardBar?.progress = 100
                    updateCardNote?.text = "${app.name} ${app.versionName} è pronta: Android ti chiederà conferma per installarla."
                    updateCardBtn?.text = "Installa aggiornamento"
                    updateCardBtn?.isEnabled = true; updateCardBtn?.alpha = 1f
                    if (!isFinishing && !isDestroyed && updateCardBtn == null) {
                        toast("${app.name} ${app.versionName} è pronta: apri le Impostazioni per installarla.")
                        show(current)
                    }
                }
            },
            onError = {
                downloadingUpdate = null
                prefs.edit().putLong("failed_${app.id}_${app.versionCode}", System.currentTimeMillis()).apply()
                runOnUiThread {
                    updateCardNote?.text = "Download di ${app.name} non riuscito: riproverò più tardi, oppure aggiorna dalle Impostazioni."
                    updateCardBtn?.text = "Riprova ora"; updateCardBtn?.isEnabled = true; updateCardBtn?.alpha = 1f
                    if (!isFinishing && !isDestroyed && updateCardBtn == null)
                        toast("Download di ${app.name} non riuscito: riprova dalle Impostazioni.")
                }
            })
    }

    // Avviso aggiornamento: solo nelle Impostazioni (richiesta di Luca,
    // 1 gennaio 2027). In Home e App niente banner ingombrante: restano
    // dialogo a schermo all'apertura, badge discreti e, per le altre
    // app, filtro e pulsante sulla scheda nell'App manager.
    private fun lastUpdateCheckText(): String {
        val last = prefs.getLong("last_update_check", 0L)
        return if (last > 0) "Ultimo controllo: " +
            java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.ITALIAN)
                .format(java.util.Date(last))
        else "Ultimo controllo: non ancora effettuato."
    }

    private fun updateSettingsCard(): LinearLayout {
        val app = pendingUpdates.firstOrNull()
        if (app == null) {
            // Nessun aggiornamento in attesa: stato chiaro anche così.
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(surface, 28, line)
                elevation = dp(1).toFloat()
                setPadding(dp(20), dp(18), dp(20), dp(18))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(iconBadge("ic_check", green))
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                        addView(text("Tutto aggiornato", 17.5f, ink, bold = true))
                        addView(text("Cignoverse Hub ${installedVersion(packageName)?.second ?: "1.5.2"} · nessuna versione nuova.",
                            13.5f, muted).apply { setPadding(0, dp(2), 0, 0) })
                    })
                })
                addView(text(lastUpdateCheckText(), 12.5f, muted).apply {
                    setPadding(0, dp(12), 0, 0)
                })
            }
        }
        val ready = downloadedUpdate?.first?.id == app.id
        val others = pendingUpdates.drop(1)
        val installed = installedVersion(app.pkg)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tertiaryContainer, 28)
            elevation = dp(1).toFloat()
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            contentDescription = "Aggiornamento disponibile: ${app.name} ${app.versionName}"
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(iconBadge("ic_download", gold))
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                    addView(text("Aggiornamento disponibile", 17.5f, onTertiaryContainer, bold = true))
                    addView(text("${app.name} ${app.versionName} disponibile" +
                        (if (installed != null) " · hai la ${installed.second}" else "") +
                        if (others.isNotEmpty()) "\nAnche: " +
                            others.joinToString { it.name + " " + it.versionName } else "",
                        13.5f, onTertiaryContainer).apply { setPadding(0, dp(2), 0, 0) })
                })
            })
            if (app.changelog.isNotBlank()) addView(
                text("Novità: ${app.changelog}", 13.5f, onTertiaryContainer).apply {
                    setPadding(0, dp(12), 0, 0)
                })
            updateCardNote = text(when {
                ready -> "${app.name} ${app.versionName} è pronta: Android ti chiederà conferma per installarla."
                downloadingUpdate == app.id -> "Scarico ${app.name} ${app.versionName} in background…"
                else -> "Tocca «Scarica e installa»: scarico in background e per installarla Android ti chiederà conferma."
            }, 13.5f, onTertiaryContainer).apply { setPadding(0, dp(12), 0, dp(10)) }
            addView(updateCardNote)
            updateCardBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = if (ready) 100 else 0
                progressTintList = ColorStateList.valueOf(primary)
                progressBackgroundTintList = ColorStateList.valueOf(surfaceHigh)
                layoutParams = LinearLayout.LayoutParams(-1, dp(6)).apply { bottomMargin = dp(14) }
            }
            addView(updateCardBar)
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            updateCardBtn = button(if (ready) "Installa aggiornamento" else "Scarica e installa", "gold") {
                val dl = downloadedUpdate
                if (dl != null && dl.first.id == app.id) {
                    if (ensureInstallPermission()) installApk(dl.first, dl.second)
                } else if (downloadingUpdate == null) {
                    prefs.edit().remove("failed_${app.id}_${app.versionCode}").apply()
                    updateCardBtn?.text = "Scarico…"; updateCardBtn?.isEnabled = false; updateCardBtn?.alpha = 0.6f
                    startUpdateDownload(app)
                }
            }.apply {
                if (!ready && downloadingUpdate == app.id) { text = "Scarico…"; isEnabled = false; alpha = 0.6f }
            }
            row.addView(updateCardBtn, LinearLayout.LayoutParams(0, -2, 1.6f))
            row.addView(button("Più tardi") {
                prefs.edit().putLong("snooze_${app.id}_${app.versionCode}", System.currentTimeMillis()).apply()
                pendingUpdates = pendingUpdates.drop(1)
                show(current)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            addView(row)
            addView(text(lastUpdateCheckText(), 12.5f, onTertiaryContainer).apply {
                setPadding(0, dp(12), 0, 0)
            })
        }
    }

    // Dialogo Material 3: stessa superficie, forme e pulsanti del resto dell'app.
    private fun materialDialog(title: String, message: String,
                               positive: String? = null, onPositive: (() -> Unit)? = null,
                               negative: String? = null, onNegative: (() -> Unit)? = null,
                               onCancel: (() -> Unit)? = null,
                               extra: View? = null, cancelable: Boolean = true): AlertDialog {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surfaceHigh, 28)
            setPadding(dp(24), dp(24), dp(24), dp(16))
            addView(text(title, 20f, ink, bold = true))
            if (message.isNotEmpty()) addView(text(message, 14.5f, muted).apply {
                setPadding(0, dp(12), 0, 0)
            })
            if (extra != null) addView(extra)
        }
        val dialog = AlertDialog.Builder(this).setView(col).setCancelable(cancelable).create()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            setPadding(0, dp(20), 0, 0)
        }
        if (onCancel != null) dialog.setOnCancelListener { onCancel.invoke() }
        if (negative != null) row.addView(button(negative) {
            dialog.dismiss(); onNegative?.invoke()
        }.apply {
            minHeight = dp(48); minimumHeight = dp(48)
        }, LinearLayout.LayoutParams(-2, -2))
        if (positive != null) row.addView(button(positive, "primary") {
            dialog.dismiss(); onPositive?.invoke()
        }.apply { minHeight = dp(48); minimumHeight = dp(48) },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        if (negative != null || positive != null) col.addView(row)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        return dialog
    }

    private fun ensureInstallPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            materialDialog("Permesso di installazione",
                "Per installare le app del Cignoverse, Android chiede di consentire a Cignoverse l'installazione di app. Ti porto nelle impostazioni: attiva il consenso e torna qui.",
                positive = "Vai alle impostazioni", onPositive = {
                    needsRefresh = true
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }, negative = "Annulla").show()
            return false
        }
        return true
    }

    private fun downloadApk(app: AppEntry, onProgress: (Int) -> Unit,
                            onDone: (File) -> Unit, onError: () -> Unit) {
        thread {
            try {
                val file = File(cacheDir, "${app.id}-${app.versionName}.apk")
                val conn = URL(app.apkUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 30000
                conn.setRequestProperty("User-Agent", "CignoverseHub/1.4.11")
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                            }
                        }
                    }
                }
                // Integrità: il file deve essere l'APK atteso, pacchetto e versione giusti.
                val info = packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                    ?: throw Exception("APK non valido")
                val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
                           else @Suppress("DEPRECATION") info.versionCode.toLong()
                if (info.packageName != app.pkg || code < app.versionCode) {
                    file.delete(); throw Exception("APK non corrispondente")
                }
                onDone(file)
            } catch (e: Exception) { onError() }
        }
    }

    private fun downloadAndInstall(app: AppEntry) {
        if (!ensureInstallPermission()) return
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(primary)
            progressBackgroundTintList = ColorStateList.valueOf(surface)
            layoutParams = LinearLayout.LayoutParams(-1, dp(8))
        }
        val pctLabel = text("Download in corso… 0%", 13.5f, muted).apply {
            setPadding(0, dp(10), 0, 0)
        }
        val extra = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(18), 0, dp(4))
            addView(bar); addView(pctLabel)
        }
        val dialog = materialDialog("Scarico ${app.name}",
            "Sto scaricando ${app.name} ${app.versionName}. Al termine Android ti chiederà conferma per installarla.",
            extra = extra, cancelable = false)
        dialog.show()
        downloadApk(app,
            onProgress = { pct -> runOnUiThread { bar.progress = pct; pctLabel.text = "Download in corso… $pct%" } },
            onDone = { file -> runOnUiThread { dialog.dismiss(); installApk(app, file) } },
            onError = { runOnUiThread {
                dialog.dismiss()
                if (!isFinishing && !isDestroyed) materialDialog("Download non riuscito",
                    "Non sono riuscito a scaricare ${app.name}. Controlla la connessione e riprova.",
                    positive = "Riprova", onPositive = { downloadAndInstall(app) },
                    negative = "Chiudi").show()
            } })
    }

    private fun installApk(app: AppEntry, file: File) {
        try {
            val uri = Uri.parse("content://it.cignoverse.hub.apks/${file.name}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            needsRefresh = true; startActivity(intent)
            toast("Conferma l'installazione di ${app.name} nella schermata di Android.")
        } catch (e: Exception) {
            toast("Installazione non avviata: riprova dall'app manager.")
        }
    }

    private fun finishCatalogLoad(onDone: ((Boolean) -> Unit)?, ok: Boolean) {
        val waiting: List<(Boolean) -> Unit>
        synchronized(catalogCallbacks) {
            catalogLoading = false
            waiting = catalogCallbacks.toList(); catalogCallbacks.clear()
        }
        onDone?.invoke(ok); waiting.forEach { it(ok) }
    }

    private fun loadCatalog(onDone: ((Boolean) -> Unit)? = null) {
        // Niente doppie richieste in parallelo (onCreate + onResume):
        // chi arriva durante un caricamento aspetta lo stesso esito.
        val nowMs = System.currentTimeMillis()
        synchronized(catalogCallbacks) {
            if (catalogLoading) { if (onDone != null) catalogCallbacks.add(onDone); return }
            catalogLoading = true
        }
        thread {
            try {
                // Cache-busting: mai una copia vecchia di Cloudflare/telefono.
                val conn = URL("https://www.cignoverse.it/apps.json?t=$nowMs").openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 15000
                conn.useCaches = false
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Pragma", "no-cache")
                if (conn.responseCode !in 200..299) { finishCatalogLoad(onDone, false); return@thread }
                val raw = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(raw)
                val arr = json.getJSONArray("apps")
                val list = mutableListOf<AppEntry>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val fallback = defaultCatalog().firstOrNull { it.id == o.optString("id") }
                    list.add(AppEntry(
                        id = o.optString("id"), name = o.optString("name"),
                        pkg = o.optString("package"), status = o.optString("status"),
                        description = o.optString("description"),
                        versionName = o.optString("versionName"),
                        versionCode = o.optLong("versionCode"),
                        apkUrl = o.optString("apkUrl"), pageUrl = o.optString("pageUrl"),
                        icon = fallback?.icon ?: "logo_cignoverse", color = fallback?.color ?: gold,
                        changelog = o.optString("changelog")
                    ))
                }
                val relList = parseReleases(json)
                if (list.isNotEmpty()) {
                    // Cache catalogo: avvio istantaneo anche offline.
                    try { File(filesDir, "catalog-cache.json").writeText(raw) } catch (e: Exception) { }
                    val changed = list != catalog || (relList.isNotEmpty() && relList != releases)
                    catalog = list
                    if (relList.isNotEmpty()) releases = relList
                    recordInstalledHistory()
                    if (changed) runOnUiThread { if (!isFinishing && !isDestroyed) show(current) }
                }
                finishCatalogLoad(onDone, list.isNotEmpty())
            } catch (e: Exception) { finishCatalogLoad(onDone, false) /* catalogo locale già mostrato */ }
        }
    }


    // ---------- preferite, cronologia, cache catalogo ----------
    private fun favoriteIds(): List<String> =
        prefs.getString("favorite_apps", "")!!.split(",").filter { it.isNotBlank() }
    private fun isFavorite(id: String) = favoriteIds().contains(id)
    private fun toggleFavorite(id: String) {
        val favs = favoriteIds().toMutableList()
        if (favs.contains(id)) favs.remove(id) else favs.add(id)
        prefs.edit().putString("favorite_apps", favs.joinToString(",")).apply()
        toast(if (favs.contains(id)) "Aggiunta alle preferite, in cima al manager." else "Tolta dalle preferite.")
    }
    private fun moveFavorite(id: String, dir: Int) {
        val favs = favoriteIds().toMutableList(); val i = favs.indexOf(id); val j = i + dir
        if (i < 0 || j < 0 || j >= favs.size) return
        favs[i] = favs[j]; favs[j] = id
        prefs.edit().putString("favorite_apps", favs.joinToString(",")).apply()
    }
    private fun sortedCatalog(): List<AppEntry> {
        val favs = favoriteIds()
        return catalog.sortedWith(compareBy({ if (favs.contains(it.id)) 0 else 1 },
            { favs.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }))
    }
    // Solo notizie importanti: il catalogo le cura in "news" con
    // importance="alta" (nuove app, funzioni importanti, annunci).
    // I singoli cambiamenti di versione restano fuori da home e Novità.
    private fun parseReleases(json: JSONObject): List<ReleaseEntry> = try {
        val arr = json.optJSONArray("news") ?: JSONArray()
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ReleaseEntry(o.optString("app"), o.optString("version"), o.optString("date"),
                o.optString("notes"), o.optString("title"), o.optString("importance"))
        }.filter { it.importance == "alta" && it.title.isNotBlank() }
    } catch (e: Exception) { emptyList() }
    private fun cachedReleases(): List<ReleaseEntry>? = try {
        val f = File(filesDir, "catalog-cache.json")
        if (!f.exists()) null else parseReleases(JSONObject(f.readText())).ifEmpty { null }
    } catch (e: Exception) { null }
    private fun defaultNews() = listOf(
        ReleaseEntry("Cignuroid", "1.18.5", "2026-12-31",
            "La retro console del Cignoverse è disponibile dall'app manager, con obiettivi RetroAchievements in originale inglese e traduzioni umane su segnalazione.",
            "Cignuroid è disponibile", "alta"),
        ReleaseEntry("Cignoverse Hub", "1.4.11", "2026-12-31",
            "L'hub controlla gli aggiornamenti in background e ti avvisa con una notifica col cigno, anche ad app chiusa.",
            "Aggiornamenti in background", "alta"),
        ReleaseEntry("Cignoverse", "", "2026-12-31",
            "Sul sito trovi la pagina delle notizie importanti e la ricerca globale tra progetti, Casate, wiki e documentazione.",
            "Novità e ricerca sul sito", "alta")
    )
    private fun cachedCatalog(): List<AppEntry>? = try {
        val f = File(filesDir, "catalog-cache.json")
        if (!f.exists()) null else {
            val arr = JSONObject(f.readText()).getJSONArray("apps")
            val list = mutableListOf<AppEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val fb = defaultCatalog().firstOrNull { it.id == o.optString("id") }
                list.add(AppEntry(o.optString("id"), o.optString("name"), o.optString("package"),
                    o.optString("status"), o.optString("description"), o.optString("versionName"),
                    o.optLong("versionCode"), o.optString("apkUrl"), o.optString("pageUrl"),
                    fb?.icon ?: "logo_cignoverse", fb?.color ?: gold, o.optString("changelog")))
            }
            if (list.isEmpty()) null else list
        }
    } catch (e: Exception) { null }
    private fun updateHistory(): List<JSONObject> = try {
        val arr = JSONArray(prefs.getString("update_history", "[]"))
        (0 until arr.length()).map { arr.getJSONObject(it) }
            .sortedByDescending { it.optLong("date") }
    } catch (e: Exception) { emptyList() }
    private fun recordInstalledHistory() {
        try {
            val arr = JSONArray(prefs.getString("update_history", "[]"))
            var changed = false
            catalog.forEach { app ->
                val installed = installedVersion(app.pkg) ?: return@forEach
                val known = (0 until arr.length()).any {
                    val h = arr.getJSONObject(it)
                    h.optString("id") == app.id && h.optLong("code") == installed.first
                }
                if (!known) {
                    val notes = when {
                        app.changelog.isNotEmpty() && app.versionCode == installed.first -> app.changelog
                        arr.length() == 0 -> "Versione rilevata sul dispositivo."
                        else -> "Aggiornamento installato."
                    }
                    arr.put(JSONObject().put("id", app.id).put("name", app.name)
                        .put("version", installed.second).put("code", installed.first)
                        .put("date", System.currentTimeMillis()).put("notes", notes))
                    changed = true
                }
            }
            if (changed) prefs.edit().putString("update_history", arr.toString()).apply()
        } catch (e: Exception) { }
    }

    private fun defaultCatalog() = listOf(
        AppEntry("hub", "Cignoverse Hub", "it.cignoverse.hub", "Disponibile",
            "Il portale del Club del Cigno e l'app manager: da qui scarichi e aggiorni tutte le app.",
            "1.5.2", 26, "https://www.cignoverse.it/downloads/Cignoverse-Hub.apk",
            "https://www.cignoverse.it/", "logo_cignoverse", gold),
        AppEntry("cignolauncher", "CignoLauncher", "it.cignoverse.cignolauncher", "Alpha Test",
            "Launcher di Minecraft moderno e multi-instanza: modpack, account multipli e prestazioni ottimizzate.",
            "", 0, "", "https://www.cignoverse.it/progetti/cignolauncher", "app_cignolauncher",
            Color.parseColor("#5EC8E6")),
        AppEntry("cignuroid", "Cignuroid", "com.swordfish.cignuroid", "Disponibile",
            "Retro console su Android: emulazione Libretro con interfaccia pulita, buone prestazioni e supporto ai controller. I core si scaricano alla prima apertura.",
            "1.19.0", 268, "https://raw.githubusercontent.com/Baloreg/Lemuroid/master/Cignuroid.apk",
            "https://www.cignoverse.it/progetti/cignuroid", "app_cignuroid", violet)
    )

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (e: Exception) { toast("Non riesco ad aprire il link.") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
