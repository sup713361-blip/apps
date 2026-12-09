package dev.reader.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Две вкладки: «Текст» (печатаешь, текст уходит в Reader на часах и сохраняется там) и «Галерея»
 * (библиотека фото, которая хранится в телефоне; выбранное фото уходит в Photo на часах и остаётся там).
 * Связь с часами: WatchLink, второй Bluetooth-клиент рядом с Nothing X; часы должны быть привязаны в Nothing X.
 */
@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private val scope = MainScope()
    private var link: WatchLink?
        get() = Connection.link
        set(value) {
            Connection.link = value
        }
    private var devices: List<BluetoothDevice> = emptyList()
    private var busy = false

    /** Фото в галерее: 126x126, 4 оттенка. Сам файл (3969 байт) лежит в памяти приложения. */
    private class Photo(val file: File, val mini: ByteArray, val preview: Bitmap)

    private val photos = ArrayList<Photo>()
    private var selected = -1
    private var saveCounter = 0
    private val libDir by lazy { File(filesDir, "photos").also { it.mkdirs() } }

    private lateinit var spinner: Spinner
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var input: EditText
    private lateinit var counter: TextView
    private lateinit var textPanel: LinearLayout
    private lateinit var galleryPanel: LinearLayout
    private lateinit var grid: GridLayout
    private lateinit var preview: ImageView
    private lateinit var caption: TextView
    private lateinit var btnTextTab: MaterialButton
    private lateinit var btnGalleryTab: MaterialButton
    private lateinit var btnAiTab: MaterialButton
    private lateinit var aiPanel: LinearLayout
    private lateinit var providerSpinner: Spinner
    private lateinit var aiUrl: EditText
    private lateinit var aiKey: EditText
    private lateinit var aiModel: EditText
    private lateinit var aiStatus: TextView
    private lateinit var btnChat: MaterialButton
    private lateinit var btnConnect: MaterialButton
    private lateinit var btnSendText: MaterialButton
    private lateinit var btnPick: MaterialButton
    private lateinit var btnRemove: MaterialButton
    private lateinit var btnSendPhoto: MaterialButton
    private lateinit var btnHd: MaterialButton
    private lateinit var btnTemplate: MaterialButton
    private lateinit var hdInfo: TextView
    private var pendingPackage: ByteArray? = null
    private val templateFile by lazy { File(filesDir, "photohd-template.wp2app") }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Connection.activityAlive = true
        setContentView(buildUi())
        showTab(0)
        loadDevices()
        loadLibrary()
        updateHdInfo()
        loadAiFields()
        if (link?.connected == true) setStatus("Подключено к часам")
    }

    override fun onResume() {
        super.onResume()
        refreshChatUi()
    }

    override fun onDestroy() {
        Connection.activityAlive = false
        // если служба чата работает, соединение с часами остаётся ей
        if (!BridgeService.running) {
            link?.close()
            link = null
        }
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun text(s: String, size: Float = 14f, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun button(s: String, onClick: () -> Unit) = MaterialButton(this).apply {
        text = s
        setOnClickListener { onClick() }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        root.addView(text("Reader для часов", 22f, bold = true))

        spinner = Spinner(this)
        btnConnect = button("Подключить") { connect() }
        val deviceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(spinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnConnect)
        }
        root.addView(deviceRow)

        status = text("Выбери часы и нажми «Подключить»")
        root.addView(status)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        btnTextTab = button("Текст") { showTab(0) }
        btnGalleryTab = button("Галерея") { showTab(1) }
        btnAiTab = button("ИИ") { showTab(2) }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnTextTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnGalleryTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnAiTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(tabs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })

        // --- Текст
        textPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        input = EditText(this).apply {
            hint = "Текст для часов"
            minLines = 8
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = updateCounter()
            })
        }
        counter = text("")
        btnSendText = button("Отправить текст на часы") { sendText() }
        textPanel.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        textPanel.addView(counter)
        textPanel.addView(btnSendText)
        root.addView(textPanel)

        // --- Галерея
        galleryPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        btnPick = button("Добавить фото в галерею") { pickPhotos() }
        grid = GridLayout(this).apply { columnCount = COLUMNS }
        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        caption = text("Галерея пуста. Добавь фото: они останутся в приложении.")
        btnSendPhoto = button("Быстро на часы (Photo, 126x126, серое)") { sendPhoto() }
        btnHd = button("Цветное HD: создать файл приложения") { createHd() }
        btnTemplate = button("Выбрать шаблон photohd.wp2app") { pickTemplate() }
        hdInfo = text("")
        btnRemove = button("Удалить из галереи") { removeSelected() }
        galleryPanel.addView(btnPick)
        galleryPanel.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        galleryPanel.addView(preview, LinearLayout.LayoutParams(dp(220), dp(220)).apply { topMargin = dp(8); gravity = Gravity.CENTER_HORIZONTAL })
        galleryPanel.addView(caption)
        galleryPanel.addView(btnSendPhoto)
        galleryPanel.addView(btnHd)
        galleryPanel.addView(btnTemplate)
        galleryPanel.addView(hdInfo)
        galleryPanel.addView(btnRemove)
        root.addView(galleryPanel)

        // --- ИИ (чат с часами)
        aiPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf("Claude (Anthropic)", "OpenAI-совместимый сервис")
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        aiUrl = EditText(this).apply {
            hint = "Адрес API (только для OpenAI-совместимого)"
            setSingleLine()
        }
        aiKey = EditText(this).apply {
            hint = "Ключ API"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        aiModel = EditText(this).apply {
            hint = "Модель (для Claude можно оставить пустым)"
            setSingleLine()
        }
        aiStatus = text("")
        btnChat = button("Запустить чат с часами") { toggleChat() }
        aiPanel.addView(text("Нейросеть для приложения Chat на часах", 16f, bold = true))
        aiPanel.addView(providerSpinner)
        aiPanel.addView(aiUrl)
        aiPanel.addView(aiKey)
        aiPanel.addView(aiModel)
        aiPanel.addView(button("Показать доступные модели") { showModels() })
        aiPanel.addView(button("Сохранить настройки") { saveAiFields() })
        aiPanel.addView(button("Проверить ИИ") { testAi() })
        aiPanel.addView(btnChat)
        aiPanel.addView(aiStatus)
        aiPanel.addView(
            text(
                "Ключ API берут у сервиса с нейросетью. У большинства сервисов аккаунт и оплата только с 18 лет, " +
                    "так что ключ получи вместе с родителями или взрослым. Ключ хранится только в этом телефоне. " +
                    "Запусти чат, подключись к часам, открой на часах приложение Chat и выбери предмет.",
                12f
            )
        )
        root.addView(aiPanel)

        root.addView(
            text(
                "Текст и быстрые фото отправляются по Bluetooth: открой на часах Reader (текст) или Photo (фото) " +
                    "и не давай экрану погаснуть. Часы должны быть привязаны в Nothing X, на них нужна прошивка с App Loader. " +
                    "Быстрое фото хранится в 4 КБ: 126x126 и 4 оттенка серого. " +
                    "Цветное HD (233x233, 256 цветов) в 4 КБ не влезает, поэтому оно зашивается в отдельное приложение для часов: " +
                    "создай файл и поставь его на часы через Sideloader, как ставил Reader. Одно фото = одно приложение в меню часов. " +
                    "Мелкий текст на фото всё равно не прочитать: для учебного текста лучше вводить текст.",
                12f
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            }
        )

        updateCounter()
        return ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
    }

    private fun showTab(tab: Int) {
        textPanel.visibility = if (tab == 0) View.VISIBLE else View.GONE
        galleryPanel.visibility = if (tab == 1) View.VISIBLE else View.GONE
        aiPanel.visibility = if (tab == 2) View.VISIBLE else View.GONE
        btnTextTab.alpha = if (tab == 0) 1f else 0.5f
        btnGalleryTab.alpha = if (tab == 1) 1f else 0.5f
        btnAiTab.alpha = if (tab == 2) 1f else 0.5f
    }

    private fun setStatus(s: String) {
        status.text = s
    }

    private fun setButtons(enabled: Boolean) {
        listOf(btnConnect, btnSendText, btnPick, btnRemove, btnSendPhoto).forEach { it.isEnabled = enabled }
    }

    private fun updateCounter() {
        val bytes = ReaderProtocol.clipText(input.text.toString()).size
        val full = input.text.toString().toByteArray(Charsets.UTF_8).size
        counter.text = if (full > bytes) {
            "$bytes из ${ReaderProtocol.TEXT_MAX} байт, лишнее будет обрезано"
        } else {
            "$bytes из ${ReaderProtocol.TEXT_MAX} байт (русская буква = 2 байта)"
        }
    }

    // ---------------------------------------------------------------- Bluetooth

    private fun hasBluetoothPermission() =
        Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun loadDevices() {
        if (!hasBluetoothPermission()) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        devices = adapter?.bondedDevices.orEmpty().sortedBy { it.name ?: "" }
        if (devices.isEmpty()) {
            setStatus("Нет привязанных Bluetooth-устройств. Сначала привяжи часы в Nothing X.")
            return
        }
        val names = devices.map { "${it.name ?: "?"} (${it.address})" }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val saved = getSharedPreferences("reader", MODE_PRIVATE).getString("addr", null)
        val pick = devices.indexOfFirst { it.address == saved }
            .takeIf { it >= 0 }
            ?: devices.indexOfFirst { (it.name ?: "").contains("CMF", true) || (it.name ?: "").contains("Watch", true) }
        if (pick >= 0) spinner.setSelection(pick)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 1) return
        if (hasBluetoothPermission()) loadDevices() else setStatus("Без разрешения на Bluetooth приложение не работает")
    }

    private fun connect() {
        val dev = devices.getOrNull(spinner.selectedItemPosition)
        if (dev == null) {
            setStatus("Нет часов в списке. Сначала привяжи их в Nothing X.")
            return
        }
        getSharedPreferences("reader", MODE_PRIVATE).edit().putString("addr", dev.address).apply()
        if (busy) return
        busy = true
        setButtons(false)
        scope.launch {
            link?.close()
            link = null
            setStatus("Подключаюсь...")
            val l = WatchLink(applicationContext, dev)
            try {
                withContext(Dispatchers.Default) { l.open() }
                link = l
                setStatus("Подключено: ${dev.name ?: dev.address}")
            } catch (e: TimeoutCancellationException) {
                l.close()
                setStatus("Часы не ответили вовремя. Проверь, что они рядом и Nothing X подключён.")
            } catch (e: CancellationException) {
                l.close()
                throw e
            } catch (e: Exception) {
                l.close()
                setStatus("Не удалось подключиться: ${e.message}")
            } finally {
                busy = false
                setButtons(true)
            }
        }
    }

    private fun explain(status: Int) = when (status) {
        WatchLink.STATUS_NO_APP -> "Открой нужное приложение на часах (Reader для текста, Photo для фото) и повтори"
        WatchLink.STATUS_PAUSED -> "Часы на паузе: разбуди экран и повтори"
        WatchLink.STATUS_FULL -> "Часы не успевают принимать, повтори"
        WatchLink.STATUS_NO_REPLY -> "Часы не отвечают: подключись заново"
        else -> "Часы отказали (код $status)"
    }

    /** Ждёт "r1K": приложение на часах приняло и сохранило всё. */
    private suspend fun waitForAck(l: WatchLink): Boolean {
        while (true) {
            val e = l.events.receive()
            if (e.size >= 3 && e[0] == 'r'.code.toByte() && e[1] == '1'.code.toByte() && e[2] == 'K'.code.toByte()) return true
        }
    }

    private fun sendMessages(msgs: List<ByteArray>, done: String, noAck: String) {
        val l = link
        if (l == null || !l.connected) {
            setStatus("Сначала нажми «Подключить»")
            return
        }
        if (busy) return
        busy = true
        setButtons(false)
        progress.max = msgs.size
        progress.progress = 0
        progress.visibility = View.VISIBLE
        setStatus("Отправляю...")
        scope.launch {
            var error: String? = null
            var note: String? = null
            try {
                // PING: какое приложение сейчас открыто на часах и можно ли ему писать.
                val ping = l.ping()
                if (ping == null) {
                    error = explain(WatchLink.STATUS_NO_REPLY)
                } else if (ping.first == 0xFF) {
                    error = explain(WatchLink.STATUS_NO_APP)
                } else if ((ping.second and 2) != 0) {
                    error = explain(WatchLink.STATUS_PAUSED)
                }
                if (error == null) {
                    while (l.events.tryReceive().isSuccess) { /* выбрасываем старые события */ }
                    for ((i, m) in msgs.withIndex()) {
                        val st = l.send(m)
                        if (st != WatchLink.STATUS_OK) {
                            error = explain(st)
                            break
                        }
                        progress.progress = i + 1
                    }
                }
                if (error == null) {
                    val acked = withTimeoutOrNull(4000) { waitForAck(l) } == true
                    if (!acked) note = noAck
                }
            } catch (e: TimeoutCancellationException) {
                error = "Часы не ответили вовремя"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Связь прервалась: ${e.message}"
            } finally {
                busy = false
                setButtons(true)
                progress.visibility = View.GONE
            }
            setStatus(error ?: note ?: done)
        }
    }

    // ---------------------------------------------------------------- Текст

    private fun sendText() {
        sendMessages(
            ReaderProtocol.textMessages(input.text.toString()),
            "Текст отправлен и сохранён на часах. Листай короной.",
            "Отправлено, но Reader не подтвердил приём. Проверь, что на часах открыт именно Reader."
        )
    }

    // ---------------------------------------------------------------- Галерея

    private fun toPhoto(file: File, mini: ByteArray): Photo {
        val w = ReaderProtocol.MINI_W
        return Photo(file, mini, Bitmap.createBitmap(ImagePack.previewColorsMini(mini), w, w, Bitmap.Config.ARGB_8888))
    }

    /** Фото, сохранённые раньше (по одному файлу на фото, 3969 байт). */
    private fun loadLibrary() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                libDir.listFiles { f -> f.name.endsWith(".mini") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
                    val bytes = runCatching { f.readBytes() }.getOrNull()
                    if (bytes != null && bytes.size == ReaderProtocol.MINI_BYTES) toPhoto(f, bytes) else null
                }
            }
            photos.addAll(loaded)
            if (photos.isNotEmpty()) selected = 0
            rebuildGrid()
        }
    }

    private fun pickPhotos() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(Intent.createChooser(intent, "Выбери фото"), REQ_PHOTOS)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_TEMPLATE -> {
                data.data?.let { saveTemplate(it) }
                return
            }
            REQ_SAVE_PACKAGE -> {
                data.data?.let { writePackage(it) }
                return
            }
        }
        if (requestCode != REQ_PHOTOS) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri
        }
        if (uris.isEmpty()) data.data?.let { uris += it }
        setStatus("Обрабатываю фото...")
        scope.launch {
            var failed = 0
            for (uri in uris) {
                val photo = withContext(Dispatchers.Default) { runCatching { importPhoto(uri) }.getOrNull() }
                if (photo == null) failed++ else photos += photo
            }
            if (photos.isNotEmpty()) selected = photos.size - 1
            rebuildGrid()
            setStatus(if (failed > 0) "Не удалось открыть фото: $failed" else "В галерее фото: ${photos.size}")
        }
    }

    /** Фото -> квадрат с чёрными полями -> пиксели ARGB. */
    private fun squarePixels(bitmap: Bitmap, w: Int): IntArray {
        val square = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        canvas.drawColor(Color.BLACK)
        val k = minOf(w.toFloat() / bitmap.width, w.toFloat() / bitmap.height)
        val dw = bitmap.width * k
        val dh = bitmap.height * k
        canvas.drawBitmap(
            bitmap,
            null,
            RectF((w - dw) / 2, (w - dh) / 2, (w + dw) / 2, (w + dh) / 2),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
        val pixels = IntArray(w * w)
        square.getPixels(pixels, 0, w, 0, 0, w, w)
        square.recycle()
        return pixels
    }

    /** Фото из галереи телефона -> 126x126 в 4 оттенка -> файл в памяти приложения. */
    private fun importPhoto(uri: Uri): Photo {
        val source = ImageDecoder.createSource(contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 1000))
        }
        val mini = ImagePack.packMini(squarePixels(bitmap, ReaderProtocol.MINI_W))
        val hd = HdPack.pack(squarePixels(bitmap, HdPack.W))
        bitmap.recycle()
        val base = "%013d_%04d".format(System.currentTimeMillis(), saveCounter++)
        File(libDir, "$base.hd").writeBytes(hd) // сначала HD, а .mini последним: по нему библиотека находит фото
        val file = File(libDir, "$base.mini")
        file.writeBytes(mini)
        return toPhoto(file, mini)
    }

    private fun rebuildGrid() {
        grid.removeAllViews()
        val cell = (resources.displayMetrics.widthPixels - dp(32)) / COLUMNS - dp(4)
        photos.forEachIndexed { i, p ->
            val iv = ImageView(this).apply {
                setImageBitmap(p.preview)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setOnClickListener { select(i) }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = cell
                height = cell
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            grid.addView(iv, lp)
        }
        refreshSelection()
    }

    private fun select(i: Int) {
        selected = i
        refreshSelection()
    }

    private fun refreshSelection() {
        for (i in 0 until grid.childCount) grid.getChildAt(i).alpha = if (i == selected) 1f else 0.45f
        val p = photos.getOrNull(selected)
        if (p == null) {
            preview.setImageDrawable(null)
            caption.text = "Галерея пуста. Добавь фото: они останутся в приложении."
        } else {
            val hd = runCatching { hdFileOf(p).takeIf { it.exists() }?.readBytes() }.getOrNull()
            if (hd != null && hd.size == HdPack.TOTAL) {
                preview.setImageBitmap(Bitmap.createBitmap(HdPack.previewColors(hd), HdPack.W, HdPack.W, Bitmap.Config.ARGB_8888))
            } else {
                preview.setImageBitmap(p.preview)
            }
            caption.text = "Фото ${selected + 1} из ${photos.size}. В превью цветная HD-версия; быстрая версия серая и меньше."
        }
    }

    private fun removeSelected() {
        val p = photos.getOrNull(selected) ?: return
        runCatching { p.file.delete() }
        runCatching { hdFileOf(p).delete() }
        photos.removeAt(selected)
        selected = if (photos.isEmpty()) -1 else minOf(selected, photos.size - 1)
        rebuildGrid()
    }

    private fun sendPhoto() {
        val p = photos.getOrNull(selected)
        if (p == null) {
            setStatus("Сначала выбери фото")
            return
        }
        sendMessages(
            ReaderProtocol.imageMessages(p.mini),
            "Фото сохранено на часах. В Photo оно открывается сразу.",
            "Отправлено, но Photo не подтвердил приём. Проверь, что на часах открыт именно Photo."
        )
    }

    // ---------------------------------------------------------------- ИИ: чат с часами

    private fun loadAiFields() {
        val p = getSharedPreferences("ai", MODE_PRIVATE)
        providerSpinner.setSelection(if (p.getString("provider", AiStore.CLAUDE) == AiStore.OPENAI) 1 else 0)
        aiUrl.setText(p.getString("url", ""))
        aiKey.setText(p.getString("key", ""))
        aiModel.setText(p.getString("model", ""))
    }

    private fun currentAiSettings() = AiSettings(
        if (providerSpinner.selectedItemPosition == 1) AiStore.OPENAI else AiStore.CLAUDE,
        aiUrl.text.toString().trim(),
        aiKey.text.toString().trim(),
        aiModel.text.toString().trim()
    )

    private fun saveAiFields() {
        AiStore.save(this, currentAiSettings())
        aiStatus.text = "Настройки сохранены"
    }

    private fun testAi() {
        saveAiFields()
        val s = AiStore.load(this)
        if (s == null) {
            aiStatus.text = "Сначала введи ключ"
            return
        }
        aiStatus.text = "Спрашиваю..."
        scope.launch {
            val r = runCatching { AiClient.ask(s, Subjects.systemPrompt(0), emptyList(), "Реши: 2 + 3 * 4") }
            aiStatus.text = r.fold(
                { "ИИ отвечает:\n" + ChatProtocol.forWatch(it) },
                { e ->
                    if (e is AiError) {
                        "Ошибка ${e.code}: ${e.shortMessage}" +
                            if (e.code == 404) "\nМодель недоступна ключу: нажми «Показать доступные модели»." else ""
                    } else {
                        "Не получилось: ${e.message}"
                    }
                }
            )
        }
    }

    /** Спрашивает у сервиса, какие модели доступны этому ключу, и даёт выбрать одну из них. */
    private fun showModels() {
        saveAiFields()
        val s = AiStore.load(this)
        if (s == null) {
            aiStatus.text = "Сначала введи ключ"
            return
        }
        aiStatus.text = "Спрашиваю список моделей..."
        scope.launch {
            val r = runCatching { AiClient.models(s) }
            r.onSuccess { list ->
                if (list.isEmpty()) {
                    aiStatus.text = "Сервис не вернул моделей"
                    return@onSuccess
                }
                aiStatus.text = "Доступно моделей: ${list.size}. Выбери одну."
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Модели, доступные ключу")
                    .setItems(list.toTypedArray()) { _, i ->
                        aiModel.setText(list[i])
                        saveAiFields()
                        aiStatus.text = "Выбрана модель ${list[i]}. Нажми «Проверить ИИ»."
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }.onFailure { e ->
                aiStatus.text = if (e is AiError) "Ошибка ${e.code}: ${e.shortMessage}" else "Не получилось: ${e.message}"
            }
        }
    }

    private fun toggleChat() {
        if (BridgeService.running) {
            stopService(Intent(this, BridgeService::class.java))
            btnChat.text = "Запустить чат с часами"
            aiStatus.text = "Чат остановлен"
            return
        }
        if (link?.connected != true) {
            aiStatus.text = "Сначала подключись к часам (вверху)"
            return
        }
        saveAiFields()
        if (AiStore.load(this) == null) {
            aiStatus.text = "Сначала введи ключ"
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        startForegroundService(Intent(this, BridgeService::class.java))
        btnChat.text = "Остановить чат"
        aiStatus.text = "Чат запущен. Открой на часах приложение Chat."
    }

    private fun refreshChatUi() {
        btnChat.text = if (BridgeService.running) "Остановить чат" else "Запустить чат с часами"
        if (BridgeService.running && BridgeService.status.isNotEmpty()) aiStatus.text = BridgeService.status
    }

    // ---------------------------------------------------------------- Цветное HD: файл приложения

    private fun hdFileOf(p: Photo) = File(p.file.path.removeSuffix(".mini") + ".hd")

    private fun updateHdInfo() {
        hdInfo.text = if (templateFile.exists()) "Шаблон photohd.wp2app выбран." else "Шаблон не выбран: возьми photohd.wp2app из сборки (watch-apps)."
    }

    private fun pickTemplate() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, REQ_TEMPLATE)
    }

    private fun saveTemplate(uri: Uri) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    if (!WatchPackage.hasPhotoSlot(bytes)) return@runCatching false
                    templateFile.writeBytes(bytes)
                    true
                }.getOrDefault(false)
            }
            updateHdInfo()
            setStatus(if (ok) "Шаблон принят" else "Это не photohd.wp2app: выбери файл из сборки watch-apps")
        }
    }

    private fun createHd() {
        val p = photos.getOrNull(selected)
        if (p == null) {
            setStatus("Сначала выбери фото")
            return
        }
        if (!templateFile.exists()) {
            setStatus("Сначала выбери шаблон photohd.wp2app (кнопка ниже)")
            return
        }
        if (!hdFileOf(p).exists()) {
            setStatus("У этого фото нет HD-версии: удали его из галереи и добавь заново")
            return
        }
        val prefs = getSharedPreferences("reader", MODE_PRIVATE)
        val n = prefs.getInt("hd_n", 0) + 1
        val input = EditText(this).apply {
            setText("Photo $n")
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Название в меню часов")
            .setView(input)
            .setPositiveButton("Создать") { _, _ -> buildHd(p, input.text.toString().trim(), n) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun buildHd(p: Photo, name: String, n: Int) {
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val payload = hdFileOf(p).readBytes()
                    require(payload.size == HdPack.TOTAL) { "Файл фото повреждён" }
                    // версия растёт со временем, чтобы повторная установка не считалась старой
                    val version = (System.currentTimeMillis() / 1000 - 1_767_225_600L).toInt()
                    WatchPackage.patch(templateFile.readBytes(), name, version, payload)
                }
            }
            result.onSuccess { bytes ->
                pendingPackage = bytes
                getSharedPreferences("reader", MODE_PRIVATE).edit().putInt("hd_n", n).apply()
                val fileName = name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "photo$n" } + ".wp2app"
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "application/octet-stream"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_TITLE, fileName)
                }
                startActivityForResult(intent, REQ_SAVE_PACKAGE)
            }.onFailure { setStatus("Не получилось: ${it.message}") }
        }
    }

    private fun writePackage(uri: Uri) {
        val bytes = pendingPackage ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(bytes) } }.isSuccess
            }
            pendingPackage = null
            setStatus(
                if (ok) "Файл сохранён. Открой Sideloader и поставь его на часы: фото появится как приложение в меню."
                else "Не удалось сохранить файл"
            )
        }
    }

    private companion object {
        const val COLUMNS = 3
        const val REQ_PHOTOS = 7
        const val REQ_TEMPLATE = 8
        const val REQ_SAVE_PACKAGE = 9
    }
}
