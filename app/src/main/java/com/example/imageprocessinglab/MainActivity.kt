package com.example.imageprocessinglab

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.activity.result.contract.ActivityResultContracts
import com.example.imageprocessinglab.benchmark.BenchmarkConfig
import com.example.imageprocessinglab.benchmark.BenchmarkController
import com.example.imageprocessinglab.benchmark.DecodeStrategy
import com.example.imageprocessinglab.benchmark.ExecutionModel
import com.example.imageprocessinglab.benchmark.ExperimentInfo
import com.example.imageprocessinglab.processing.NoImagesException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.imageprocessinglab.processing.ImageStore
import android.content.Intent
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var controller: BenchmarkController

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var runningJob: Job? = null

    private var pendingExperiment: String? = null

    /** Chọn thư mục ảnh nguồn (Storage Access Framework). */
    private val folderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val experiment = pendingExperiment
            pendingExperiment = null

            if (uri == null) {
                addLog("Chưa chọn thư mục ảnh nguồn.")
                return@registerForActivityResult
            }

            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                // Vẫn dùng được trong phiên hiện tại
            }
            controller.store.setSourceFolder(uri)
            refreshFolderLabel()
            addLog("Đã chọn thư mục ảnh nguồn: ${txtFolder.text}")

            // Nếu người dùng đang bấm chạy thí nghiệm thì chạy luôn
            if (experiment != null) startExperiment(experiment)
        }

    // Callback từ controller/runner (có thể gọi từ luồng nền) -> đẩy về UI thread
    private val listener = object : BenchmarkController.Listener {
        override fun onLog(message: String) {
            runOnUiThread { addLog(message) }
        }

        override fun onProgress(run: Int, runs: Int, done: Int, total: Int, label: String) {
            runOnUiThread {
                val safeTotal = if (total > 0) total else 1
                txtProgress.text = "Lần chạy $run/$runs · $done / $total ảnh"
                progressBar.progress =
                    ((run - 1) * 100 + done * 100 / safeTotal) / runs
            }
        }
    }

    // Navigation
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var btnMenu: TextView
    private lateinit var btnCloseDrawer: MaterialButton

    // Layout parts that need window insets
    private lateinit var topBar: LinearLayout
    private lateinit var scrollMain: ScrollView
    private lateinit var bottomBar: LinearLayout
    private lateinit var drawerHeader: LinearLayout
    private lateinit var closeButtonParams: LinearLayout.LayoutParams

    // Dashboard
    private lateinit var txtStatus: TextView
    private lateinit var txtProgress: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var txtLog: TextView
    private lateinit var logScrollView: ScrollView

    private lateinit var txtTotalTime: TextView
    private lateinit var txtThroughput: TextView
    private lateinit var txtPeakMemory: TextView
    private lateinit var txtGcCount: TextView
    private lateinit var txtMedian: TextView
    private lateinit var txtP95: TextView
    private lateinit var txtOutputSize: TextView
    private lateinit var txtQuality: TextView
    private lateinit var txtSpeedup: TextView
    private lateinit var txtInput: TextView
    private lateinit var txtOutput: TextView
    private lateinit var txtCsv: TextView
    private lateinit var txtFolder: TextView
    private lateinit var galleryCard: LinearLayout
    private lateinit var galleryList: LinearLayout
    private lateinit var txtGalleryTitle: TextView
    private lateinit var txtGalleryHint: TextView
    private var thumbJob: Job? = null
    private var lastCsvPath: String? = null

    // Settings
    private lateinit var spBatch: Spinner
    private lateinit var spThreads: Spinner
    private lateinit var spExecution: Spinner
    private lateinit var spDecode: Spinner
    private lateinit var spEngine: Spinner
    private lateinit var spFormat: Spinner
    private lateinit var spQuality: Spinner

    private lateinit var swBitmapPool: Switch
    private lateinit var swBufferPool: Switch

    // E1..E7 (bottom bar buttons)
    private lateinit var experimentButtons: List<View>

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(c("#1E1B4B")))

        controller = BenchmarkController(applicationContext)

        setContentView(buildUi())
        setupDrawer()
        setupInsets()
        setupSpinners()
        setupButtons()
        setupLogScroll()

        addLog("Ứng dụng đã khởi tạo.")
        addLog("Sẵn sàng. Bấm E1–E7 ở thanh dưới để xem mô tả và chạy thí nghiệm.")
    }

    // =====================================================================
    //  UI (Glassmorphism, built in code)
    // =====================================================================

    private fun buildUi(): View {

        // Material widgets (MaterialButton) need a Material theme,
        // so they get their own themed context.
        val mctx = ContextThemeWrapper(
            this,
            com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar
        )

        drawerLayout = DrawerLayout(this)

        // ---------- Main content ----------
        val content = CoordinatorLayout(mctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(c("#1E1B4B"), c("#4C1D95"), c("#1D4ED8"))
            )
        }

        content.addView(
            blob(c("#998B5CF6"), 320, Gravity.TOP or Gravity.END, 120, -60)
        )
        content.addView(
            blob(c("#883B82F6"), 360, Gravity.BOTTOM or Gravity.START, -140, 60)
        )

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = CoordinatorLayout.LayoutParams(MATCH, MATCH)
        }

        // Top bar
        btnMenu = TextView(this).apply {
            text = "☰"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Mở cài đặt"
            isClickable = true
            isFocusable = true
            background = RippleDrawable(
                ColorStateList.valueOf(c("#33FFFFFF")),
                glassOval(),
                null
            )
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }

        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(14)
            }
            addView(TextView(context).apply {
                text = "Ứng dụng xử lý ảnh"
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            addView(TextView(context).apply {
                text = "Bảng điều khiển đo hiệu năng"
                textSize = 12f
                setTextColor(c("#CCDDD6FE"))
            })
        }

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            addView(btnMenu)
            addView(titleBox)
        }
        column.addView(topBar, LinearLayout.LayoutParams(MATCH, WRAP))

        // Scrollable dashboard
        val cards = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Status card
        txtStatus = TextView(this).apply {
            text = "● ĐANG CHỜ"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(c("#C4B5FD"))
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(c("#338B5CF6"))
                cornerRadius = dpF(20)
                setStroke(dp(1), c("#66C4B5FD"))
            }
        }
        txtProgress = TextView(this).apply {
            text = "0 / 0 ảnh"
            textSize = 13f
            setTextColor(c("#CCDDD6FE"))
        }
        progressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            progressDrawable = glassProgressDrawable()
        }

        val statusCard = glassCard().apply {
            addView(cardTitle("TRẠNG THÁI"))
            addView(
                txtStatus,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) }
            )
            addView(
                txtProgress,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) }
            )
            addView(
                progressBar,
                LinearLayout.LayoutParams(MATCH, dp(10)).apply { topMargin = dp(8) }
            )
        }
        cards.addView(statusCard, LinearLayout.LayoutParams(MATCH, WRAP))

        // Results card
        txtTotalTime = metric("Tổng thời gian: --")
        txtThroughput = metric("Thông lượng: --")
        txtPeakMemory = metric("Bộ nhớ đỉnh: --")
        txtGcCount = metric("Số lần GC: --")
        txtMedian = metric("Độ trễ trung vị: --")
        txtP95 = metric("Độ trễ P95: --")
        txtOutputSize = metric("Dung lượng đầu ra: --")
        txtQuality = metric("PSNR / SSIM: --")
        txtSpeedup = metric("Tăng tốc: --")
        txtInput = metric("Ảnh vào: --").apply { textSize = 13f }
        txtOutput = metric("Ảnh ra: --").apply { textSize = 13f }
        txtCsv = metric("File kết quả: --").apply {
            textSize = 13f
            setTextColor(c("#C4B5FD"))
            setOnClickListener { lastCsvPath?.let { showCsvDialog(it) } }
        }

        // Thư mục ảnh nguồn
        txtFolder = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setLineSpacing(0f, 1.1f)
        }
        val btnPickFolder = MaterialButton(mctx).apply {
            text = "Chọn thư mục ảnh"
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(c("#8B5CF6"))
            cornerRadius = dp(14)
            setOnClickListener {
                if (runningJob?.isActive != true) folderLauncher.launch(null)
            }
        }
        val folderCard = glassCard().apply {
            addView(cardTitle("THƯ MỤC ẢNH NGUỒN"))
            addView(
                txtFolder,
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
            )
            addView(
                btnPickFolder,
                LinearLayout.LayoutParams(WRAP, dp(46)).apply { topMargin = dp(12) }
            )
        }
        cards.addView(
            folderCard,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )

        val resultsCard = glassCard().apply {
            addView(cardTitle("KẾT QUẢ"))
            addView(
                TextView(context).apply {
                    text = "ⓘ Giải thích các thông số"
                    textSize = 13f
                    setTextColor(c("#C4B5FD"))
                    setPadding(0, dp(6), 0, dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { showGlossaryDialog() }
                }
            )
            listOf(
                txtTotalTime, txtThroughput, txtPeakMemory, txtGcCount,
                txtMedian, txtP95, txtOutputSize, txtQuality, txtSpeedup,
                txtInput, txtOutput, txtCsv
            ).forEach { addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) }
        }
        cards.addView(
            resultsCard,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )

        // Danh sách 20 ảnh đầu tiên sau khi chạy
        txtGalleryTitle = cardTitle("CÁC ẢNH ĐÃ ĐƯỢC XỬ LÝ")
        txtGalleryHint = TextView(this).apply {
            text = "Bấm vào ảnh để phóng to"
            textSize = 12f
            setTextColor(c("#B8AEE8"))
        }
        galleryList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        galleryCard = glassCard().apply {
            visibility = View.GONE
            addView(txtGalleryTitle)
            addView(
                txtGalleryHint,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) }
            )
            addView(
                galleryList,
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
            )
        }
        cards.addView(
            galleryCard,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )

        refreshFolderLabel()

        // Log card
        txtLog = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(c("#DDD6FE"))
        }
        logScrollView = ScrollView(this).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = glassField()
            addView(txtLog, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        val logCard = glassCard().apply {
            addView(cardTitle("NHẬT KÝ"))
            addView(
                logScrollView,
                LinearLayout.LayoutParams(MATCH, dp(180)).apply { topMargin = dp(10) }
            )
        }
        cards.addView(
            logCard,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )

        scrollMain = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(120))
            addView(cards, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        column.addView(scrollMain, LinearLayout.LayoutParams(MATCH, 0, 1f))
        content.addView(column)

        // ---------- Bottom bar (E1..E7, all the same) ----------
        val buttons = (1..7).map { barButton("E$it") }

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(c("#38FFFFFF"), c("#14FFFFFF"))
            ).apply {
                cornerRadius = dpF(32)
                setStroke(dp(1), c("#4DFFFFFF"))
            }
            buttons.forEach { addView(it) }
            layoutParams = CoordinatorLayout.LayoutParams(MATCH, dp(64)).apply {
                gravity = Gravity.BOTTOM
                setMargins(dp(16), 0, dp(16), dp(12))
            }
        }
        content.addView(bottomBar)

        experimentButtons = buttons

        drawerLayout.addView(content, DrawerLayout.LayoutParams(MATCH, MATCH))

        // ---------- Side drawer (settings) ----------
        spBatch = glassSpinner()
        spThreads = glassSpinner()
        spExecution = glassSpinner()
        spDecode = glassSpinner()
        spEngine = glassSpinner()
        spFormat = glassSpinner()
        spQuality = glassSpinner()

        swBitmapPool = glassSwitch("Bitmap Pool")
        swBufferPool = glassSwitch("Buffer Pool")

        val settings = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun addSetting(label: String, spinner: Spinner) {
            settings.addView(
                TextView(this).apply {
                    text = label
                    textSize = 12f
                    letterSpacing = 0.04f
                    setTextColor(c("#CCDDD6FE"))
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    topMargin = dp(14)
                    bottomMargin = dp(6)
                }
            )
            settings.addView(spinner)
        }
        addSetting("Số lượng ảnh", spBatch)
        addSetting("Số luồng", spThreads)
        addSetting("Mô hình thực thi", spExecution)
        addSetting("Cách giải mã ảnh", spDecode)
        addSetting("Engine xử lý", spEngine)
        addSetting("Định dạng đầu ra", spFormat)
        addSetting("Chất lượng nén", spQuality)

        settings.addView(
            cardTitle("BỘ NHỚ ĐỆM (POOL)"),
            LinearLayout.LayoutParams(WRAP, WRAP).apply {
                topMargin = dp(24)
                bottomMargin = dp(8)
            }
        )
        settings.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = glassField()
                setPadding(dp(14), dp(4), dp(14), dp(4))
                addView(swBitmapPool)
                addView(swBufferPool)
            },
            LinearLayout.LayoutParams(MATCH, WRAP)
        )

        drawerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(8))
            addView(TextView(context).apply {
                text = "Cài đặt"
                textSize = 24f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            addView(TextView(context).apply {
                text = "Cấu hình"
                textSize = 13f
                setTextColor(c("#CCDDD6FE"))
            })
        }

        btnCloseDrawer = MaterialButton(mctx).apply {
            text = "Xong"
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(c("#8B5CF6"))
            cornerRadius = dp(16)
        }
        closeButtonParams = LinearLayout.LayoutParams(MATCH, dp(52)).apply {
            setMargins(dp(20), dp(20), dp(20), dp(20))
        }

        val drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(c("#E6312E81"), c("#E61E1B4B"))
            ).apply {
                val r = dpF(28)
                cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                setStroke(dp(1), c("#4DFFFFFF"))
            }
            addView(drawerHeader, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(
                ScrollView(context).apply {
                    isVerticalScrollBarEnabled = false
                    clipToPadding = false
                    setPadding(dp(20), 0, dp(20), dp(12))
                    addView(settings, ViewGroup.LayoutParams(MATCH, WRAP))
                },
                LinearLayout.LayoutParams(MATCH, 0, 1f)
            )
            addView(btnCloseDrawer, closeButtonParams)
        }
        drawerLayout.addView(
            drawerPanel,
            DrawerLayout.LayoutParams(dp(320), MATCH, Gravity.START)
        )

        return drawerLayout
    }

    // ---------- UI helpers ----------

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun dpF(v: Int): Float = v * resources.displayMetrics.density

    private fun c(hex: String): Int = Color.parseColor(hex)

    private fun blob(
        color: Int,
        sizeDp: Int,
        gravity: Int,
        tx: Int,
        ty: Int
    ): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dpF(sizeDp / 2)
            colors = intArrayOf(color, color and 0x00FFFFFF)
        }
        layoutParams = CoordinatorLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
            this.gravity = gravity
        }
        translationX = dpF(tx)
        translationY = dpF(ty)
    }

    private fun glassOval(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(c("#44FFFFFF"), c("#14FFFFFF"))
    ).apply {
        shape = GradientDrawable.OVAL
        setStroke(dp(1), c("#4DFFFFFF"))
    }

    private fun glassField(): GradientDrawable = GradientDrawable().apply {
        setColor(c("#26FFFFFF"))
        cornerRadius = dpF(14)
        setStroke(dp(1), c("#40FFFFFF"))
    }

    private fun glassCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(c("#38FFFFFF"), c("#12FFFFFF"))
        ).apply {
            cornerRadius = dpF(24)
            setStroke(dp(1), c("#4DFFFFFF"))
        }
    }

    private fun cardTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.12f
        setTextColor(c("#C4B5FD"))
    }

    private fun metric(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun glassProgressDrawable(): LayerDrawable {
        val bg = GradientDrawable().apply {
            setColor(c("#26FFFFFF"))
            cornerRadius = dpF(8)
        }
        val fg = ClipDrawable(
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(c("#8B5CF6"), c("#3B82F6"))
            ).apply { cornerRadius = dpF(8) },
            Gravity.START,
            ClipDrawable.HORIZONTAL
        )
        return LayerDrawable(arrayOf(bg, fg)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun barButton(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(
            ColorStateList(
                arrayOf(
                    intArrayOf(-android.R.attr.state_enabled),
                    intArrayOf()
                ),
                intArrayOf(c("#66FFFFFF"), Color.WHITE)
            )
        )
        background = RippleDrawable(
            ColorStateList.valueOf(c("#33FFFFFF")),
            null,
            GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dpF(16)
            }
        )
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(0, MATCH, 1f)
    }

    private fun glassSpinner(): Spinner = Spinner(this).apply {
        val arrow = ChevronDrawable(c("#C4B5FD"))
        background = LayerDrawable(arrayOf(glassField(), arrow)).apply {
            setLayerSize(1, dp(24), dp(24))
            setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
            setLayerInsetRight(1, dp(12))
        }
        setPopupBackgroundDrawable(
            GradientDrawable().apply {
                setColor(c("#FF2E1F78"))
                cornerRadius = dpF(14)
                setStroke(dp(1), c("#4DFFFFFF"))
            }
        )
        setPadding(0, 0, dp(40), 0)
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(48))
    }

    private fun glassSwitch(label: String): Switch = Switch(this).apply {
        text = label
        textSize = 15f
        setTextColor(Color.WHITE)
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(c("#C4B5FD"), c("#E5E7EB"))
        )
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(c("#8B5CF6"), c("#4DFFFFFF"))
        )
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(48))
    }

    private class ChevronDrawable(color: Int) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            paint.strokeWidth = w / 12f
            val path = Path().apply {
                moveTo(b.left + w * 0.30f, b.top + h * 0.40f)
                lineTo(b.left + w * 0.50f, b.top + h * 0.60f)
                lineTo(b.left + w * 0.70f, b.top + h * 0.40f)
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // =====================================================================
    //  Drawer / insets
    // =====================================================================

    private fun setupDrawer() {

        drawerLayout.setScrimColor(c("#66100A30"))

        btnMenu.setOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }

        btnCloseDrawer.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        drawerLayout.closeDrawer(GravityCompat.START)
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )
    }

    // Edge-to-edge: keep content clear of the status / navigation bars.
    private fun setupInsets() {

        ViewCompat.setOnApplyWindowInsetsListener(drawerLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )

            topBar.setPadding(dp(16), dp(12) + bars.top, dp(16), dp(8))

            scrollMain.setPadding(dp(16), dp(8), dp(16), dp(120) + bars.bottom)

            (bottomBar.layoutParams as CoordinatorLayout.LayoutParams)
                .bottomMargin = bars.bottom + dp(12)
            bottomBar.requestLayout()

            drawerHeader.setPadding(dp(24), dp(20) + bars.top, dp(24), dp(8))

            closeButtonParams.bottomMargin = dp(20) + bars.bottom
            btnCloseDrawer.layoutParams = closeButtonParams

            WindowInsetsCompat.CONSUMED
        }

        ViewCompat.requestApplyInsets(drawerLayout)
    }

    // =====================================================================
    //  Benchmark logic
    // =====================================================================

    private fun setupSpinners() {

        setupSpinner(
            spBatch,
            listOf("100", "250", "500", "1000")
        )

        setupSpinner(
            spThreads,
            (1..8).map { it.toString() }
        )

        setupSpinner(
            spExecution,
            ExecutionModel.values().map { it.label }
        )

        setupSpinner(
            spDecode,
            DecodeStrategy.values().map { it.label }
        )

        setupSpinner(
            spEngine,
            listOf(
                "Skia",
                "C++",
                "NEON"
            )
        )

        setupSpinner(
            spFormat,
            listOf(
                "JPEG",
                "WebP",
                "AVIF"
            )
        )

        setupSpinner(
            spQuality,
            listOf("60", "75", "85", "95", "100")
        )
    }

    private fun setupSpinner(
        spinner: Spinner,
        items: List<String>
    ) {

        val adapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            items
        ) {
            override fun getView(
                position: Int,
                convertView: View?,
                parent: ViewGroup
            ): View = (super.getView(position, convertView, parent) as TextView)
                .also { styleItem(it, false) }

            override fun getDropDownView(
                position: Int,
                convertView: View?,
                parent: ViewGroup
            ): View = (super.getDropDownView(position, convertView, parent) as TextView)
                .also { styleItem(it, true) }
        }

        adapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        )

        spinner.adapter = adapter
    }

    private fun styleItem(tv: TextView, dropdown: Boolean) {
        tv.setTextColor(Color.WHITE)
        tv.textSize = 15f
        tv.gravity = Gravity.CENTER_VERTICAL
        if (dropdown) {
            tv.setBackgroundColor(Color.TRANSPARENT)
            tv.minHeight = dp(48)
            tv.setPadding(dp(16), dp(12), dp(16), dp(12))
        } else {
            tv.setPadding(dp(14), dp(12), dp(14), dp(12))
        }
    }

    private fun setupButtons() {

        experimentButtons.forEachIndexed { index, button ->

            val experiment = "E${index + 1}"

            button.setOnClickListener {
                onExperimentClicked(experiment)
            }
        }
    }

    // The log box lives inside the page ScrollView: let it scroll on its own.
    @SuppressLint("ClickableViewAccessibility")
    private fun setupLogScroll() {
        logScrollView.setOnTouchListener { v, _ ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            false
        }
    }

    private fun onExperimentClicked(experiment: String) {
        showExperimentDialog(experiment)
    }

    private val materialContext by lazy {
        ContextThemeWrapper(
            this,
            com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar
        )
    }

    /** Hộp thoại mô tả thí nghiệm: làm gì, kết quả chính là gì, rồi mới cho chạy. */
    private fun showExperimentDialog(experiment: String) {

        if (runningJob?.isActive == true) {
            addLog("Đang xử lý hình ảnh, vui lòng đợi hoàn tất.")
            return
        }

        val info = ExperimentInfo.of(experiment)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(c("#FF3B2A8C"), c("#FF1E1B4B"))
            ).apply {
                cornerRadius = dpF(24)
                setStroke(dp(1), c("#66FFFFFF"))
            }
        }

        box.addView(cardTitle("THÍ NGHIỆM $experiment"))

        box.addView(
            TextView(this).apply {
                text = info.title
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        )

        box.addView(
            TextView(this).apply {
                text = info.description
                textSize = 14f
                setLineSpacing(0f, 1.15f)
                setTextColor(c("#DDD6FE"))
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
        )

        addDialogSection(box, "CỐ ĐỊNH", info.fixed)
        addDialogSection(box, "THAY ĐỔI", info.varies)

        box.addView(
            cardTitle("KẾT QUẢ CHÍNH"),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) }
        )

        box.addView(
            TextView(this).apply {
                text = info.mainOutputs
                textSize = 14f
                setTextColor(Color.WHITE)
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        )

        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .create()

        val closeButton = TextView(this).apply {
            text = "Đóng"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(c("#C4B5FD"))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { dialog.dismiss() }
        }

        val runButton = MaterialButton(materialContext).apply {
            text = "Xử lý ảnh"
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(c("#8B5CF6"))
            cornerRadius = dp(14)
            setOnClickListener {
                dialog.dismiss()
                requestRun(experiment)
            }
        }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(closeButton)
            addView(
                runButton,
                LinearLayout.LayoutParams(WRAP, dp(48)).apply { marginStart = dp(8) }
            )
        }
        box.addView(
            buttons,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) }
        )

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WRAP
        )
    }

    /** Thêm một mục (tiêu đề nhỏ + nội dung) vào hộp thoại mô tả thí nghiệm. */
    private fun addDialogSection(box: LinearLayout, title: String, text: String) {
        if (text.isBlank()) return
        box.addView(
            cardTitle(title),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) }
        )
        box.addView(
            TextView(this).apply {
                this.text = text
                textSize = 14f
                setLineSpacing(0f, 1.15f)
                setTextColor(Color.WHITE)
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        )
    }

    /** Hộp thoại thông tin / báo lỗi dùng chung (phong cách kính). */
    private fun showInfoDialog(
        tag: String,
        title: String,
        message: String,
        monospace: Boolean = false,
        buttonText: String = "Đã hiểu",
        onButton: (() -> Unit)? = null
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(c("#FF3B2A8C"), c("#FF1E1B4B"))
            ).apply {
                cornerRadius = dpF(24)
                setStroke(dp(1), c("#66FFFFFF"))
            }
        }

        box.addView(cardTitle(tag))

        box.addView(
            TextView(this).apply {
                text = title
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }
        )

        val body = TextView(this).apply {
            text = message
            textSize = if (monospace) 12f else 14f
            if (monospace) typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.15f)
            setTextColor(c("#DDD6FE"))
            setTextIsSelectable(true)
        }
        // Nội dung dài thì cho cuộn, giới hạn tối đa 50% chiều cao màn hình
        val bodyHeight = if (message.length > 500) {
            (resources.displayMetrics.heightPixels * 0.5f).toInt()
        } else {
            WRAP
        }
        box.addView(
            ScrollView(this).apply { addView(body, ViewGroup.LayoutParams(MATCH, WRAP)) },
            LinearLayout.LayoutParams(MATCH, bodyHeight).apply { topMargin = dp(12) }
        )

        val dialog = AlertDialog.Builder(this)
            .setView(box)
            .create()

        val okButton = MaterialButton(materialContext).apply {
            text = buttonText
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(c("#8B5CF6"))
            cornerRadius = dp(14)
            setOnClickListener {
                dialog.dismiss()
                onButton?.invoke()
            }
        }
        box.addView(
            okButton,
            LinearLayout.LayoutParams(WRAP, dp(48)).apply {
                topMargin = dp(20)
                gravity = Gravity.END
            }
        )

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WRAP
        )
    }

    private fun showErrorDialog(title: String, message: String) =
        showInfoDialog("LỖI", title, message)

    /** Giải thích ý nghĩa các thông số trong thẻ KẾT QUẢ. */
    private fun showGlossaryDialog() {
        val message = ExperimentInfo.METRICS.joinToString("\n\n") { (name, meaning) ->
            "• $name\n$meaning"
        }
        showInfoDialog("THÔNG SỐ", "Giải thích các thông số kết quả", message)
    }

    /** Đọc và hiển thị nội dung file CSV kết quả đầu ra. */
    private fun showCsvDialog(path: String) {
        val file = File(path)
        val content = try {
            file.readText(Charsets.UTF_8).removePrefix("\uFEFF")
        } catch (t: Throwable) {
            "Không đọc được file: ${t.message ?: t}"
        }
        showInfoDialog(
            "FILE KẾT QUẢ",
            file.name,
            "Đường dẫn:\n$path\n\n$content",
            monospace = true,
            buttonText = "Đóng"
        )
    }

    private fun requestRun(experiment: String) {

        if (runningJob?.isActive == true) return

        // Bắt buộc có thư mục ảnh nguồn để nạp ảnh
        if (controller.store.sourceFolder() == null) {
            pendingExperiment = experiment
            showInfoDialog(
                tag = "CẦN THƯ MỤC ẢNH",
                title = "Chưa chọn thư mục ảnh nguồn",
                message = "Cần chọn thư mục chứa ảnh để nạp vào thí nghiệm $experiment.\n\n" +
                    "Bấm \"Chọn thư mục\", chọn thư mục có ảnh JPEG, PNG hoặc WebP " +
                    "(thư mục con cũng được lấy).",
                buttonText = "Chọn thư mục",
                onButton = { folderLauncher.launch(null) }
            )
            return
        }
        startExperiment(experiment)
    }

    /** Hiện tên thư mục ảnh nguồn hiện tại. */
    private fun refreshFolderLabel() {
        val store = controller.store
        if (store.sourceFolder() == null) {
            txtFolder.text = "Chưa chọn thư mục. Bấm nút bên dưới để chọn thư mục chứa ảnh."
            return
        }
        txtFolder.text = "Đang đọc tên thư mục..."
        uiScope.launch {
            val name = withContext(Dispatchers.IO) { store.sourceFolderName() }
            txtFolder.text = "Thư mục: ${name ?: "đã chọn"}"
        }
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        experimentButtons.forEach { it.isEnabled = enabled }
    }

    private fun startExperiment(experiment: String) {

        if (runningJob?.isActive == true) return

        val imageCount = spBatch.selectedItem.toString().toInt()
        val threads = spThreads.selectedItem.toString().toInt()

        val execution = spExecution.selectedItem.toString()
        val decode = spDecode.selectedItem.toString()
        val engine = spEngine.selectedItem.toString()
        val format = spFormat.selectedItem.toString()
        val quality = spQuality.selectedItem.toString()

        val bitmapPool = swBitmapPool.isChecked
        val bufferPool = swBufferPool.isChecked

        val config = BenchmarkConfig(
            label = experiment,
            imageCount = imageCount,
            threads = threads,
            execution = ExecutionModel.fromLabel(execution),
            decode = DecodeStrategy.fromLabel(decode),
            engine = engine,
            format = format,
            quality = quality.toInt(),
            bitmapPool = bitmapPool,
            bufferPool = bufferPool
        )

        // Settings are read, so the drawer can be closed
        drawerLayout.closeDrawer(GravityCompat.START)

        // Update UI
        txtStatus.text = "● ĐANG CHẠY - $experiment"
        txtProgress.text = "0 / $imageCount ảnh"
        progressBar.progress = 0

        resetResults()
        setButtonsEnabled(false)

        addLog("--------------------------------")
        addLog("Bắt đầu $experiment · ${ExperimentInfo.of(experiment).title}")
        addLog("Số lượng ảnh: $imageCount")
        addLog("Số luồng: $threads")
        addLog("Mô hình thực thi: $execution")
        addLog("Cách giải mã: $decode")
        addLog("Engine: $engine")
        addLog("Định dạng: $format")
        addLog("Chất lượng nén: $quality")
        addLog("Bitmap Pool: ${if (bitmapPool) "bật" else "tắt"}")
        addLog("Buffer Pool: ${if (bufferPool) "bật" else "tắt"}")

        runningJob = uiScope.launch {
            try {
                val outcome = controller.runExperiment(experiment, config, listener)
                showResult(experiment, outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoImagesException) {
                txtStatus.text = "● KHÔNG CÓ ẢNH"
                txtProgress.text = "Không có ảnh để xử lý"
                progressBar.progress = 0
                addLog("LỖI: ${e.message?.substringBefore("\n")}")
                showErrorDialog("Không có ảnh", e.message ?: "Không tìm thấy ảnh nào để xử lý.")
            } catch (t: Throwable) {
                txtStatus.text = "● LỖI - $experiment"
                addLog("LỖI: ${t.message ?: t.toString()}")
            } finally {
                setButtonsEnabled(true)
            }
        }
    }

    private fun showResult(
        experiment: String,
        outcome: BenchmarkController.Outcome
    ) {
        val result = outcome.best

        progressBar.progress = 100
        txtProgress.text = "Hoàn tất ${outcome.results.size} lần chạy"

        txtTotalTime.text = "Tổng thời gian: ${result.totalTimeMs} ms"

        txtThroughput.text = String.format(
            Locale.US, "Thông lượng: %.2f ảnh/giây", result.throughput
        )

        txtPeakMemory.text = String.format(
            Locale.US, "Bộ nhớ đỉnh: %.1f MB", result.peakMemoryMb
        )

        txtGcCount.text = "Số lần GC: ${result.gcCount}"

        txtMedian.text = String.format(
            Locale.US, "Độ trễ trung vị: %.2f ms", result.medianLatencyMs
        )

        txtP95.text = String.format(
            Locale.US, "Độ trễ P95: %.2f ms", result.p95LatencyMs
        )

        val outputSize = if (result.outputSizeKb >= 1024) {
            String.format(Locale.US, "%.2f MB", result.outputSizeKb / 1024)
        } else {
            String.format(Locale.US, "%.2f KB", result.outputSizeKb)
        }
        txtOutputSize.text = "Dung lượng đầu ra: $outputSize"

        txtQuality.text = String.format(
            Locale.US, "PSNR / SSIM: %.2f dB / %.4f", result.psnr, result.ssim
        )

        txtSpeedup.text = String.format(
            Locale.US, "Tăng tốc: %.2fx (%s)", result.speedup, result.label
        )

        txtInput.text = "Ảnh vào: ${outcome.inputDescription}"
        txtOutput.text = "Ảnh ra: ${outcome.outputSummary}"
        val csv = outcome.csvPath
        lastCsvPath = csv
        txtCsv.text = if (csv != null) {
            "File kết quả: ${File(csv).name} (bấm để xem)"
        } else {
            "File kết quả: không ghi được"
        }

        txtStatus.text = "● HOÀN TẤT - $experiment"

        showGallery(outcome)

        addLog("$experiment hoàn tất.")
        addLog("Kết quả tốt nhất: ${result.label}")
        addLog(
            String.format(
                Locale.US, "Thông lượng: %.2f ảnh/giây", result.throughput
            )
        )
        addLog("Tổng thời gian: ${result.totalTimeMs} ms")
    }

    private fun resetResults() {

        txtTotalTime.text = "Tổng thời gian: --"
        txtThroughput.text = "Thông lượng: --"
        txtPeakMemory.text = "Bộ nhớ đỉnh: --"
        txtGcCount.text = "Số lần GC: --"
        txtMedian.text = "Độ trễ trung vị: --"
        txtP95.text = "Độ trễ P95: --"
        txtOutputSize.text = "Dung lượng đầu ra: --"
        txtQuality.text = "PSNR / SSIM: --"
        txtSpeedup.text = "Tăng tốc: --"
        txtInput.text = "Ảnh vào: --"
        txtOutput.text = "Ảnh ra: --"
        txtCsv.text = "File kết quả: --"
        lastCsvPath = null

        thumbJob?.cancel()
        galleryList.removeAllViews()
        galleryCard.visibility = View.GONE
    }

    // danh sách ảnh xem trước

    private fun showGallery(outcome: BenchmarkController.Outcome) {
        val items = outcome.previews
        galleryList.removeAllViews()
        if (items.isEmpty()) {
            galleryCard.visibility = View.GONE
            return
        }

        txtGalleryTitle.text = "CÁC ẢNH ĐÃ ĐƯỢC XỬ LÝ"
        txtGalleryHint.text = "Bấm vào ảnh để phóng to · kết quả của lần chạy cuối: ${outcome.previewLabel}"
        galleryCard.visibility = View.VISIBLE

        val thumbs = ArrayList<Pair<ImageView, String>>()
        for (item in items) {
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(c("#33FFFFFF"))
                    cornerRadius = dpF(12)
                }
                clipToOutline = true
            }
            thumbs.add(thumb to item.outputPath)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = item.sourceName
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                })
                addView(
                    TextView(context).apply {
                        text = "${item.outputWidth}×${item.outputHeight} · ${item.format} · " +
                            formatKb(item.outputKb)
                        textSize = 12f
                        setTextColor(c("#86EFAC"))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) }
                )
                addView(
                    TextView(context).apply {
                        text = String.format(Locale.US, "RAM ≈ %.2f MB", item.ramMb) +
                            if (item.sourceKb > 0) " · giảm ${item.reducedPercent}% dung lượng" else ""
                        textSize = 12f
                        setTextColor(c("#DDD6FE"))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) }
                )
                addView(
                    TextView(context).apply {
                        text = "Gốc: ${item.sourceWidth}×${item.sourceHeight}" +
                            if (item.sourceKb > 0) " · ${formatKb(item.sourceKb)}" else ""
                        textSize = 11f
                        setTextColor(c("#B8AEE8"))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) }
                )
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = glassField()
                isClickable = true
                isFocusable = true
                setOnClickListener { showImageZoom(item) }
                addView(thumb, LinearLayout.LayoutParams(dp(76), dp(76)))
                addView(
                    info,
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) }
                )
            }
            galleryList.addView(
                row,
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
            )
        }

        // Giải mã ảnh thu nhỏ ở luồng nền, gắn vào danh sách dần dần
        thumbJob?.cancel()
        thumbJob = uiScope.launch {
            for ((view, path) in thumbs) {
                val bmp = withContext(Dispatchers.IO) { decodeThumbnail(path, 240) }
                if (bmp != null) view.setImageBitmap(bmp)
            }
        }
    }

    /** Mở ảnh đã xử lý toàn màn hình: chụm 2 ngón để phóng to, kéo để di chuyển, bấm đúp để phóng/thu. */
    private fun showImageZoom(item: ImageStore.PreviewItem) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)

        val zoomView = ZoomImageView(this)

        val caption = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(64), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(c("#CC000000"), c("#00000000"))
            )
            addView(TextView(context).apply {
                text = item.sourceName
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })
            addView(TextView(context).apply {
                text = "${item.outputWidth}×${item.outputHeight} · ${item.format} · ${formatKb(item.outputKb)}" +
                    if (item.sourceKb > 0) "  (gốc ${item.sourceWidth}×${item.sourceHeight} · ${formatKb(item.sourceKb)})" else ""
                textSize = 12f
                setTextColor(c("#DDD6FE"))
            })
        }

        val btnClose = TextView(this).apply {
            text = "✕"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Đóng"
            isClickable = true
            isFocusable = true
            background = glassOval()
            setOnClickListener { dialog.dismiss() }
        }

        val hint = TextView(this).apply {
            text = "Chụm 2 ngón để phóng to · kéo để di chuyển · bấm đúp để phóng/thu"
            textSize = 12f
            setTextColor(c("#B3FFFFFF"))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(24))
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(zoomView, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(
                caption,
                FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP)
            )
            addView(
                btnClose,
                FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(32)
                    marginEnd = dp(12)
                }
            )
            addView(hint, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        }

        dialog.setContentView(root)
        dialog.show()

        // Giải mã ảnh ở luồng nền (tối đa ~2048px) rồi hiển thị
        uiScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeThumbnail(item.outputPath, 2048) }
            if (bmp != null) zoomView.setImage(bmp)
        }
    }

    private fun decodeThumbnail(path: String, targetPx: Int): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun formatKb(kb: Double): String =
        if (kb >= 1024) String.format(Locale.US, "%.2f MB", kb / 1024) else String.format(Locale.US, "%.0f KB", kb)

    private fun addLog(message: String) {
        txtLog.append("\n$message")

        logScrollView.post {
            logScrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    override fun onDestroy() {
        controller.cancel()
        uiScope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

/**
 * ImageView hỗ trợ phóng to: chụm 2 ngón, kéo để di chuyển, bấm đúp để phóng/thu.
 */
private class ZoomImageView(context: android.content.Context) : ImageView(context) {

    private val matrixValues = FloatArray(9)
    private val drawMatrix = Matrix()
    private var bitmapW = 0
    private var bitmapH = 0
    private var baseScale = 1f
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomBy(detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }
    )

    private val tapDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale() > baseScale * 1.05f) {
                    fitToView()
                } else {
                    zoomBy(3f, e.x, e.y)
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setImage(bitmap: Bitmap) {
        setImageBitmap(bitmap)
        bitmapW = bitmap.width
        bitmapH = bitmap.height
        fitToView()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToView()
    }

    private fun fitToView() {
        if (bitmapW == 0 || bitmapH == 0 || width == 0 || height == 0) return
        baseScale = minOf(width.toFloat() / bitmapW, height.toFloat() / bitmapH)
        drawMatrix.reset()
        drawMatrix.postScale(baseScale, baseScale)
        drawMatrix.postTranslate(
            (width - bitmapW * baseScale) / 2f,
            (height - bitmapH * baseScale) / 2f
        )
        imageMatrix = drawMatrix
    }

    private fun currentScale(): Float {
        drawMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MSCALE_X]
    }

    private fun zoomBy(factor: Float, px: Float, py: Float) {
        if (bitmapW == 0) return
        val current = currentScale()
        val target = (current * factor).coerceIn(baseScale, baseScale * 8f)
        val f = target / current
        drawMatrix.postScale(f, f, px, py)
        keepInside()
        imageMatrix = drawMatrix
    }

    /** Không cho kéo ảnh ra khỏi khung; ảnh nhỏ hơn khung thì căn giữa. */
    private fun keepInside() {
        val rect = RectF(0f, 0f, bitmapW.toFloat(), bitmapH.toFloat())
        drawMatrix.mapRect(rect)
        val vw = width.toFloat()
        val vh = height.toFloat()

        val dx = when {
            rect.width() <= vw -> (vw - rect.width()) / 2f - rect.left
            rect.left > 0f -> -rect.left
            rect.right < vw -> vw - rect.right
            else -> 0f
        }
        val dy = when {
            rect.height() <= vh -> (vh - rect.height()) / 2f - rect.top
            rect.top > 0f -> -rect.top
            rect.bottom < vh -> vh - rect.bottom
            else -> 0f
        }
        drawMatrix.postTranslate(dx, dy)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        tapDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1 && bitmapW > 0) {
                    drawMatrix.postTranslate(event.x - lastX, event.y - lastY)
                    keepInside()
                    imageMatrix = drawMatrix
                    lastX = event.x
                    lastY = event.y
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Còn lại 1 ngón: lấy vị trí ngón đó làm mốc để ảnh không bị giật
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining)
                lastY = event.getY(remaining)
            }
        }
        return true
    }
}
