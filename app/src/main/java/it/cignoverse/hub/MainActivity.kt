package it.cignoverse.hub

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class AppEntry(
    val id: String, val name: String, val pkg: String, val status: String,
    val description: String, val versionName: String, val versionCode: Long,
    val apkUrl: String, val pageUrl: String, val icon: String, val color: Int
)

data class House(val name: String, val icon: String, val traits: String, val role: String, val color: Int)

class MainActivity : Activity() {

    // Palette del sito (src/styles/global.css)
    private val bg = Color.parseColor("#050816")
    private val ink = Color.parseColor("#F4F7FF")
    private val muted = Color.parseColor("#A8B3CC")
    private val blue = Color.parseColor("#5EA8E8")
    private val violet = Color.parseColor("#8B7CF6")
    private val gold = Color.parseColor("#F2C14E")
    private val green = Color.parseColor("#6FE3A5")
    private val line = Color.parseColor("#26305E")
    private val cardBg = Color.parseColor("#0D1330")
    private val cardBg2 = Color.parseColor("#111A42")

    private lateinit var content: FrameLayout
    private lateinit var header: LinearLayout
    private lateinit var navWrap: FrameLayout
    private lateinit var nav: LinearLayout
    private var catalog: List<AppEntry> = defaultCatalog()
    private var current = "Home"
    private var needsRefresh = false

    // Aggiornamenti automatici: controllo all'avvio, al massimo ogni 6 ore.
    private val prefs by lazy { getSharedPreferences("cignoverse", MODE_PRIVATE) }
    private var pendingUpdates: List<AppEntry> = emptyList()
    private var downloadingUpdate: String? = null
    private var downloadedUpdate: Pair<AppEntry, File>? = null
    private var bannerBar: ProgressBar? = null
    private var bannerBtn: TextView? = null
    private var bannerNote: TextView? = null
    @Volatile private var catalogLoading = false
    private val catalogCallbacks = mutableListOf<(Boolean) -> Unit>()

    private val animationsEnabled: Boolean
        get() = try {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        } catch (e: Exception) { true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupSystemBars()

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0A1030"), bg, Color.parseColor("#070B24"))
            )
        }
        // Alone decorativo in alto, dietro a tutto
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#332A63B8"), Color.TRANSPARENT)
            ).apply { shape = GradientDrawable.OVAL }
        }, FrameLayout.LayoutParams(dp(340), dp(340), Gravity.TOP or Gravity.END).apply {
            topMargin = -dp(150); rightMargin = -dp(110)
        })

        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header = buildHeader()
        main.addView(header, LinearLayout.LayoutParams(-1, -2))
        content = FrameLayout(this)
        main.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#101736")); cornerRadius = dp(28).toFloat()
                setStroke(dp(1), line)
            }
            elevation = dp(10).toFloat()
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
            header.setPadding(dp(20) + left, top + dp(14), dp(20) + right, dp(10))
            navWrap.setPadding(dp(16) + left, dp(8), dp(16) + right, bottom + dp(12))
            WindowInsets.CONSUMED
        }
        setContentView(root)
        root.requestApplyInsets()
        show("Home")
        // Controllo aggiornamenti all'avvio (con limite di frequenza).
        checkUpdates(force = false)
    }

    private fun setupSystemBars() {
      try {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(
                0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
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
        if (::content.isInitialized && needsRefresh) { needsRefresh = false; show(current) }
        // Rientro nell'app dopo ore: ricontrolla solo se è passato l'intervallo.
        if (::content.isInitialized) checkUpdates(force = false)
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
        background = rounded(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)), 999)
        setPadding(dp(11), dp(6), dp(11), dp(6))
        layoutParams = LinearLayout.LayoutParams(-2, -2)
    }

    private fun button(s: String, kind: String = "secondary", onClick: () -> Unit): TextView =
        text(s, 15f, when (kind) {
            "gold" -> Color.parseColor("#241A02"); else -> ink
        }, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(56); minimumHeight = dp(56)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            maxLines = 2
            isClickable = true; isFocusable = true
            contentDescription = s
            background = rippleBg(when (kind) {
                "primary" -> gradient(Color.parseColor("#3D7FC4"), violet, 999)
                "gold" -> gradient(Color.parseColor("#FFD977"), gold, 999)
                else -> rounded(Color.parseColor("#161F4D"), 999, line)
            })
            setOnClickListener { onClick() }
        }

    private fun card(block: LinearLayout.() -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(cardBg2, cardBg)
        ).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(1), line) }
        elevation = dp(3).toFloat()
        setPadding(dp(20), dp(18), dp(20), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        block()
    }

    private fun iconBadge(iconName: String, color: Int): FrameLayout = FrameLayout(this).apply {
        background = rounded(Color.argb(40, Color.red(color), Color.green(color), Color.blue(color)), 16)
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        addView(icon(iconName, 30, color), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
    }

    private fun sectionTitle(eyebrow: String, title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10); bottomMargin = dp(14)
            }
            addView(text(eyebrow.uppercase(), 11.5f, gold, bold = true).apply {
                letterSpacing = 0.14f
            })
            addView(text(title, 24f, ink, bold = true).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }

    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(14), dp(20), dp(10))
        addView(logoTile(44))
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) }
            addView(text("Cignoverse", 19f, ink, bold = true))
            addView(text("Hub del Club del Cigno", 12.5f, muted))
        })
        addView(chip("v${installedVersion(packageName)?.second ?: "1.2.1"}", blue))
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
                child.alpha = 0f; child.translationY = dp(16).toFloat()
                child.animate().alpha(1f).translationY(0f)
                    .setStartDelay(minOf(i * 45L, 270L)).setDuration(320)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
        }
        buildNav()
    }

    private fun buildNav() {
        nav.removeAllViews()
        val items = listOf(
            "Home" to "ic_home", "App" to "ic_apps", "Casate" to "ic_crown",
            "Community" to "ic_users", "Profilo" to "ic_user"
        )
        items.forEach { (name, iconName) ->
            val selected = name == current
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                minimumHeight = dp(64); isClickable = true; isFocusable = true
                contentDescription = if (selected) "Sezione $name, selezionata" else "Vai alla sezione $name"
                background = rippleBg(
                    if (selected) gradient(Color.parseColor("#2A3A8F"), Color.parseColor("#3D2E7A"), 22)
                    else rounded(Color.TRANSPARENT, 22)
                )
                setPadding(dp(2), dp(8), dp(2), dp(7))
                addView(icon(iconName, 23, if (selected) gold else muted).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(23), dp(23)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                })
                addView(text(name, 12f, if (selected) ink else muted, bold = selected).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0); maxLines = 1
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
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
        when (section) {
            "Home" -> page {
                updateBanner()?.let { addView(it) }
                addView(heroCard())
                addView(sectionTitle("Progetti", "Le app del Cignoverse"))
                catalog.filter { it.id != "hub" }.forEach { addView(appCard(it, compact = true)) }
                addView(button("Apri l'app manager", "primary") { show("App") }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                })
            }
            "App" -> page {
                updateBanner()?.let { addView(it) }
                addView(sectionTitle("App manager", "Scarica e aggiorna"))
                addView(text("Tutte le app del Cignoverse in un unico posto: installa, apri e aggiorna quando esce una versione nuova.",
                    14.5f, muted).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }
                })
                catalog.forEach { addView(appCard(it, compact = false)) }
                addView(text("Le app senza APK sono in arrivo: appena una versione sarà pronta, qui comparirà il pulsante per installarla.",
                    13f, muted).apply { setPadding(dp(4), dp(2), dp(4), 0) })
            }
            "Casate" -> page {
                addView(sectionTitle("Le Cinque Corone", "Le quattro Casate"))
                houses().forEach { addView(houseCard(it)) }
                addView(button("Conosci le Casate sul sito", "primary") {
                    openUrl("https://www.cignoverse.it/casate")
                }.apply { layoutParams = LinearLayout.LayoutParams(-1, -2) })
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
            }
            else -> page {
                addView(sectionTitle("Profilo", "Il tuo account"))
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
                            addView(text("Versione ${installedVersion(packageName)?.second ?: "1.2.1"}",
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
                        addView(chip(if (on) "Attivi" else "Disattivi", if (on) green else muted).apply {
                            isClickable = true; isFocusable = true
                            contentDescription = "Aggiornamenti automatici: " + if (on) "attivi, tocca per disattivare" else "disattivi, tocca per attivare"
                            setOnClickListener {
                                prefs.edit().putBoolean("auto_updates", !on).apply()
                                toast(if (!on) "Aggiornamenti automatici attivi." else "Aggiornamenti automatici disattivi: usa Controlla aggiornamenti.")
                                show(current)
                                if (!on) checkUpdates(force = true)
                            }
                        })
                    })
                    addView(button("Controlla aggiornamenti") { checkUpdates(force = true, manual = true) }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
                    })
                    val last = prefs.getLong("last_update_check", 0L)
                    addView(text(if (last > 0) "Ultimo controllo: " + java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale.ITALIAN).format(java.util.Date(last))
                                 else "Nessun controllo ancora effettuato.",
                        12.5f, muted).apply { setPadding(dp(4), dp(10), 0, 0) })
                })
            }
        }
    }

    private fun heroCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#1D3A7A"), Color.parseColor("#3D2E7A"), Color.parseColor("#141A42"))
        ).apply { cornerRadius = dp(28).toFloat(); setStroke(dp(1), Color.parseColor("#3A4A96")) }
        elevation = dp(6).toFloat()
        setPadding(dp(22), dp(22), dp(22), dp(22))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(logoTile(56))
            addView(chip("Club del Cigno", gold).apply {
                (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(14)
            })
        })
        addView(text("Benvenuto nel\nCignoverse", 30f, ink, bold = true, spacing = 1.12f).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        addView(text("Progetti, Casate e lore della community, più l'app manager per scaricare e aggiornare tutte le app.",
            15f, Color.parseColor("#C9D4F5")))
        addView(button("Fai il test di Smistamento", "gold") {
            openUrl("https://www.cignoverse.it/smistamento")
        }.apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) } })
    }

    private fun appCard(app: AppEntry, compact: Boolean): LinearLayout = card {
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(iconBadge(app.icon, app.color))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                addView(text(app.name, 18f, ink, bold = true))
                addView(text(app.status, 12.5f, app.color, bold = true).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            })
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
        if (intent != null) startActivity(intent) else toast("Non riesco ad aprire ${app.name}.")
    }


    // ---------- aggiornamenti automatici ----------

    private fun checkUpdates(force: Boolean, manual: Boolean = false) {
        // Il catalogo (JSON leggero) si ricarica a ogni apertura/rientro,
        // così nuove app e stati sono subito visibili. Il limite di 6 ore
        // vale solo per controllo/download automatici e banner.
        val now = System.currentTimeMillis()
        val last = prefs.getLong("last_update_check", 0L)
        val updateCheckDue = force ||
            (prefs.getBoolean("auto_updates", true) && now - last >= 6 * 60 * 60 * 1000L)
        loadCatalog { ok ->
            if (!updateCheckDue) return@loadCatalog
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
            maybeAutoDownload()
        }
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
        }
        if (pendingUpdates.isNotEmpty() && (current == "Home" || current == "App"))
            runOnUiThread { if (!isFinishing && !isDestroyed) show(current) }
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
                bannerBar?.progress = pct
                bannerNote?.text = "Scarico ${app.name} ${app.versionName} in background… $pct%"
            } },
            onDone = { file ->
                downloadingUpdate = null
                downloadedUpdate = app to file
                runOnUiThread {
                    bannerBar?.progress = 100
                    bannerNote?.text = "${app.name} ${app.versionName} è pronta: Android ti chiederà conferma per installarla."
                    bannerBtn?.text = "Installa aggiornamento"
                    bannerBtn?.isEnabled = true; bannerBtn?.alpha = 1f
                    if (!isFinishing && !isDestroyed && bannerBtn == null) show(current)
                }
            },
            onError = {
                downloadingUpdate = null
                prefs.edit().putLong("failed_${app.id}_${app.versionCode}", System.currentTimeMillis()).apply()
                runOnUiThread {
                    bannerNote?.text = "Download di ${app.name} non riuscito: riproverò più tardi, oppure aggiorna dall'app manager."
                    bannerBtn?.text = "Riprova ora"; bannerBtn?.isEnabled = true; bannerBtn?.alpha = 1f
                }
            })
    }

    private fun updateBanner(): LinearLayout? {
        val app = pendingUpdates.firstOrNull() ?: return null
        val ready = downloadedUpdate?.first?.id == app.id
        val others = pendingUpdates.drop(1)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#4A3808"), Color.parseColor("#2A2105"))).apply {
                cornerRadius = dp(24).toFloat(); setStroke(dp(1), gold)
            }
            elevation = dp(4).toFloat()
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(iconBadge("ic_download", gold))
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) }
                    addView(text("Aggiornamento disponibile", 17.5f, ink, bold = true))
                    addView(text("${app.name} ${app.versionName}" +
                        if (others.isNotEmpty()) " · e " + others.joinToString { it.name } else "",
                        13.5f, Color.parseColor("#E8D9A8")).apply { setPadding(0, dp(2), 0, 0) })
                })
            })
            bannerNote = text(when {
                ready -> "${app.name} ${app.versionName} è pronta: Android ti chiederà conferma per installarla."
                downloadingUpdate == app.id -> "Scarico ${app.name} ${app.versionName} in background…"
                else -> "La scarico in background; per installarla Android ti chiederà conferma."
            }, 13.5f, Color.parseColor("#E8D9A8")).apply { setPadding(0, dp(12), 0, dp(10)) }
            addView(bannerNote)
            bannerBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = if (ready) 100 else 0
                progressTintList = ColorStateList.valueOf(gold)
                layoutParams = LinearLayout.LayoutParams(-1, dp(6)).apply { bottomMargin = dp(14) }
            }
            addView(bannerBar)
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            bannerBtn = button(if (ready) "Installa aggiornamento" else "Aggiorna ora", "gold") {
                val dl = downloadedUpdate
                if (dl != null && dl.first.id == app.id) {
                    if (ensureInstallPermission()) installApk(dl.first, dl.second)
                } else if (downloadingUpdate == null) {
                    prefs.edit().remove("failed_${app.id}_${app.versionCode}").apply()
                    bannerBtn?.text = "Scarico…"; bannerBtn?.isEnabled = false; bannerBtn?.alpha = 0.6f
                    startUpdateDownload(app)
                }
            }.apply {
                if (!ready && downloadingUpdate == app.id) { text = "Scarico…"; isEnabled = false; alpha = 0.6f }
            }
            row.addView(bannerBtn, LinearLayout.LayoutParams(0, -2, 1.6f))
            row.addView(button("Più tardi") {
                prefs.edit().putLong("snooze_${app.id}_${app.versionCode}", System.currentTimeMillis()).apply()
                pendingUpdates = pendingUpdates.drop(1)
                show(current)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            addView(row)
        }
    }

    private fun ensureInstallPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Permesso di installazione")
                .setMessage("Per installare le app del Cignoverse, Android chiede di consentire a Cignoverse l'installazione di app. Ti porto nelle impostazioni: attiva il consenso e torna qui.")
                .setPositiveButton("Vai alle impostazioni") { _, _ ->
                    needsRefresh = true
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Annulla", null).show()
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
                conn.setRequestProperty("User-Agent", "CignoverseHub/1.2.1")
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
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Scarico ${app.name}")
            .setMessage("Download in corso…")
            .setView(FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(bar) })
            .setCancelable(false).create()
        dialog.show()
        downloadApk(app,
            onProgress = { pct -> runOnUiThread { bar.progress = pct } },
            onDone = { file -> runOnUiThread { dialog.dismiss(); installApk(app, file) } },
            onError = { runOnUiThread {
                dialog.dismiss()
                if (!isFinishing && !isDestroyed) AlertDialog.Builder(this)
                    .setTitle("Download non riuscito")
                    .setMessage("Non sono riuscito a scaricare ${app.name}. Controlla la connessione e riprova.")
                    .setPositiveButton("Riprova") { _, _ -> downloadAndInstall(app) }
                    .setNegativeButton("Chiudi", null).show()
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
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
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
                        icon = fallback?.icon ?: "ic_sparkle", color = fallback?.color ?: gold
                    ))
                }
                if (list.isNotEmpty()) {
                    val changed = list != catalog
                    catalog = list
                    if (changed) runOnUiThread { if (!isFinishing && !isDestroyed) show(current) }
                }
                finishCatalogLoad(onDone, list.isNotEmpty())
            } catch (e: Exception) { finishCatalogLoad(onDone, false) /* catalogo locale già mostrato */ }
        }
    }

    private fun defaultCatalog() = listOf(
        AppEntry("hub", "Cignoverse Hub", "it.cignoverse.hub", "Disponibile",
            "Il portale del Club del Cigno e l'app manager: da qui scarichi e aggiorni tutte le app.",
            "1.2.1", 8, "https://www.cignoverse.it/downloads/Cignoverse-Hub.apk",
            "https://www.cignoverse.it/", "ic_sparkle", gold),
        AppEntry("ecocigno", "EcoCigno", "it.cignoverse.ecocigno", "In sviluppo",
            "Raccolta differenziata: calendario personalizzabile per la tua città e promemoria.",
            "", 0, "", "https://www.cignoverse.it/progetti/ecocigno", "ic_leaf", green),
        AppEntry("cignolauncher", "CignoLauncher", "it.cignoverse.cignolauncher", "Alpha Test",
            "Launcher di Minecraft moderno e multi-instanza: modpack, account multipli e prestazioni ottimizzate.",
            "", 0, "", "https://www.cignoverse.it/progetti/cignolauncher", "ic_rocket",
            Color.parseColor("#5EC8E6")),
        AppEntry("cignuroid", "Cignuroid", "com.swordfish.cignuroid", "Disponibile",
            "Retro console su Android: emulazione Libretro con interfaccia pulita, buone prestazioni e supporto ai controller. I core si scaricano alla prima apertura.",
            "1.17.3", 258, "https://raw.githubusercontent.com/Baloreg/Lemuroid/master/Cignuroid.apk",
            "https://www.cignoverse.it/progetti/cignuroid", "ic_gamepad", violet)
    )

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (e: Exception) { toast("Non riesco ad aprire il link.") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
