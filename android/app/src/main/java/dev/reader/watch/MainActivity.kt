package dev.reader.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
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
import android.widget.HorizontalScrollView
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

/**
 * Два режима: «Текст» (печатаешь, текст уходит на часы и сохраняется там) и «Галерея»
 * (выбираешь фото, выбранное показывается на часах). Связь с часами: WatchLink, второй
 * Bluetooth-клиент рядом с Nothing X; часы должны быть привязаны в Nothing X.
 */
@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private val scope = MainScope()
    private var link: WatchLink? = null
    private var devices: List<BluetoothDevice> = emptyList()
    private var busy = false

    private class Photo(val packed: ByteArray, val preview: Bitmap)

    private val photos = ArrayList<Photo>()
    private var selected = -1

    private lateinit var spinner: Spinner
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var input: EditText
    private lateinit var counter: TextView
    private lateinit var textPanel: LinearLayout
    private lateinit var galleryPanel: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var preview: ImageView
    private lateinit var caption: TextView
    private lateinit var btnTextTab: MaterialButton
    private lateinit var btnGalleryTab: MaterialButton
    private lateinit var btnConnect: MaterialButton
    private lateinit var btnSendText: MaterialButton
    private lateinit var btnPick: MaterialButton
    private lateinit var btnRemove: MaterialButton
    private lateinit var btnSendPhoto: MaterialButton

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        showTab(textTab = true)
        loadDevices()
    }

    override fun onDestroy() {
        link?.close()
        link = null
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

        btnTextTab = button("Текст") { showTab(true) }
        btnGalleryTab = button("Галерея") { showTab(false) }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnTextTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnGalleryTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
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
        btnPick = button("Выбрать фото") { pickPhotos() }
        strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val stripScroll = HorizontalScrollView(this).apply { addView(strip) }
        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        caption = text("Фото не выбрано")
        btnSendPhoto = button("Показать на часах") { sendPhoto() }
        btnRemove = button("Убрать из списка") { removeSelected() }
        galleryPanel.addView(btnPick)
        galleryPanel.addView(stripScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(80)))
        galleryPanel.addView(preview, LinearLayout.LayoutParams(dp(260), dp(260)).apply { topMargin = dp(8) })
        galleryPanel.addView(caption)
        galleryPanel.addView(btnSendPhoto)
        galleryPanel.addView(btnRemove)
        root.addView(galleryPanel)

        root.addView(
            text(
                "Перед отправкой открой приложение Reader на часах и не давай экрану погаснуть. " +
                    "Часы должны быть привязаны в Nothing X, на них нужна прошивка с App Loader. " +
                    "Текст остаётся на часах, фото нет: после выхода из Reader его надо отправить снова. " +
                    "Фото упрощаются до 233x233 и 16 оттенков серого, мелкий текст на них не прочитать: " +
                    "для учебного текста лучше вводить текст.",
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

    private fun showTab(textTab: Boolean) {
        textPanel.visibility = if (textTab) View.VISIBLE else View.GONE
        galleryPanel.visibility = if (textTab) View.GONE else View.VISIBLE
        btnTextTab.alpha = if (textTab) 1f else 0.5f
        btnGalleryTab.alpha = if (textTab) 0.5f else 1f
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
        WatchLink.STATUS_NO_APP -> "Открой приложение Reader на часах и повтори"
        WatchLink.STATUS_PAUSED -> "Часы на паузе: разбуди экран и повтори"
        WatchLink.STATUS_FULL -> "Часы не успевают принимать, повтори"
        WatchLink.STATUS_NO_REPLY -> "Часы не отвечают: подключись заново"
        else -> "Часы отказали (код $status)"
    }

    private fun sendMessages(msgs: List<ByteArray>, done: String) {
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
            try {
                for ((i, m) in msgs.withIndex()) {
                    val st = l.send(m)
                    if (st != WatchLink.STATUS_OK) {
                        error = explain(st)
                        break
                    }
                    progress.progress = i + 1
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
            setStatus(error ?: done)
        }
    }

    // ---------------------------------------------------------------- Текст

    private fun sendText() {
        sendMessages(ReaderProtocol.textMessages(input.text.toString()), "Текст отправлен. Листай на часах короной.")
    }

    // ---------------------------------------------------------------- Галерея

    private fun pickPhotos() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(Intent.createChooser(intent, "Выбери фото"), 7)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7 || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri
        }
        if (uris.isEmpty()) data.data?.let { uris += it }
        setStatus("Обрабатываю фото...")
        scope.launch {
            var failed = 0
            for (uri in uris) {
                val photo = withContext(Dispatchers.Default) { runCatching { loadPhoto(uri) }.getOrNull() }
                if (photo == null) failed++ else photos += photo
            }
            rebuildStrip()
            if (selected < 0 && photos.isNotEmpty()) select(0)
            setStatus(if (failed > 0) "Не удалось открыть фото: $failed" else "Фото добавлены: ${photos.size}")
        }
    }

    /** Фото -> квадрат 233x233 с чёрными полями -> 16 оттенков серого. */
    private fun loadPhoto(uri: Uri): Photo {
        val source = ImageDecoder.createSource(contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 1000))
        }
        val w = ReaderProtocol.IMG_W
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
        bitmap.recycle()
        val pixels = IntArray(w * w)
        square.getPixels(pixels, 0, w, 0, 0, w, w)
        square.recycle()
        val packed = ImagePack.pack(pixels)
        val shown = Bitmap.createBitmap(ImagePack.previewColors(packed), w, w, Bitmap.Config.ARGB_8888)
        return Photo(packed, shown)
    }

    private fun rebuildStrip() {
        strip.removeAllViews()
        photos.forEachIndexed { i, p ->
            val iv = ImageView(this).apply {
                setImageBitmap(p.preview)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setOnClickListener { select(i) }
            }
            strip.addView(iv, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        refreshSelection()
    }

    private fun select(i: Int) {
        selected = i
        refreshSelection()
    }

    private fun refreshSelection() {
        for (i in 0 until strip.childCount) strip.getChildAt(i).alpha = if (i == selected) 1f else 0.45f
        val p = photos.getOrNull(selected)
        if (p == null) {
            preview.setImageDrawable(null)
            caption.text = "Фото не выбрано"
        } else {
            preview.setImageBitmap(p.preview)
            caption.text = "Выбрано фото ${selected + 1} из ${photos.size}. Так его увидят часы."
        }
    }

    private fun removeSelected() {
        if (selected !in photos.indices) return
        photos.removeAt(selected)
        selected = if (photos.isEmpty()) -1 else minOf(selected, photos.size - 1)
        rebuildStrip()
    }

    private fun sendPhoto() {
        val p = photos.getOrNull(selected)
        if (p == null) {
            setStatus("Сначала выбери фото")
            return
        }
        sendMessages(ReaderProtocol.imageMessages(p.packed), "Фото отправлено. На часах оно после последней страницы текста.")
    }
}
