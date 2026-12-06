package com.sarotech.lteditor.editor

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PhotoEditorActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private lateinit var glView: GLSurfaceView
    private val renderer = EditorGlRenderer()
    private val segmenter = EdgeAwarePortraitSegmenter()

    private var sourceUri: Uri? = null
    private var fullResBitmap: Bitmap? = null
    private var previewBitmap: Bitmap? = null
    private var maskBitmap: Bitmap? = null

    private val params = EditParams()
    private lateinit var controlsContainer: LinearLayout
    private lateinit var statusLabel: TextView
    private lateinit var hintLabel: TextView
    private var currentTab: String = "HDR+"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceUri = extractImageUri(intent)

        if (sourceUri == null) {
            Toast.makeText(this, "Photo load failed", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        buildUi()
        loadImageAndMask(sourceUri!!)
    }

    private fun extractImageUri(i: Intent): Uri? {
        val extraUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            i.getParcelableExtra("image_uri", Uri::class.java)
                ?: i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            (i.getParcelableExtra<Uri>("image_uri") ?: i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        return extraUri ?: i.data
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 40, 20, 14)
            setBackgroundColor(Color.parseColor("#0A0A0D"))
        }

        val btnBack = makePillButton("Back", Color.parseColor("#24242A")) { finish() }
        statusLabel = TextView(this).apply {
            text = "LT Editor"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCompare = makePillButton("Before", Color.parseColor("#24242A")) {}
        btnCompare.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { renderer.showOriginal = true; glView.requestRender() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { renderer.showOriginal = false; glView.requestRender() }
            }
            true
        }
        val btnReset = makePillButton("Reset", Color.parseColor("#24242A")) {
            params.reset()
            syncRender()
            refreshCurrentTab()
        }
        val btnSave = makePillButton("Save", Color.parseColor("#F5C518"), Color.BLACK) {
            saveEditedPhoto()
        }

        topBar.addView(btnBack)
        topBar.addView(statusLabel)
        topBar.addView(btnCompare)
        topBar.addView(btnReset)
        topBar.addView(btnSave)
        root.addView(topBar)

        // Live GPU Preview Canvas
        val previewHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            setOnTouchListener { v, event ->
                val activeMask = params.masks[params.activeMaskIndex]
                val isMaskDragMode = (currentTab == "Masking" &&
                    (activeMask.type == MaskType.RADIAL || activeMask.type == MaskType.LINEAR))

                if (isMaskDragMode) {
                    when (event.action) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            activeMask.centerX = (event.x / v.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            activeMask.centerY = (event.y / v.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            syncRender()
                        }
                    }
                } else {
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> { renderer.showOriginal = true; requestRender() }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { renderer.showOriginal = false; requestRender() }
                    }
                }
                true
            }
        }
        previewHolder.addView(glView)

        hintLabel = TextView(this).apply {
            text = "Hold photo for Before/After"
            setTextColor(Color.parseColor("#CCFFFFFF"))
            textSize = 11f
            setPadding(20, 8, 20, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#77000000"))
                cornerRadius = 24f
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = 14 }
        }
        previewHolder.addView(hintLabel)
        root.addView(previewHolder)

        // Scrollable Dynamic Sliders Panel (cleanly bounded height so preview always stays large)
        val panelHeight = (resources.displayMetrics.heightPixels * 0.30f).toInt().coerceAtLeast(420)
        val controlScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelHeight)
            setBackgroundColor(Color.parseColor("#111116"))
        }
        controlsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 14, 24, 18)
        }
        controlScroll.addView(controlsContainer)
        root.addView(controlScroll)

        // Bottom Category Tabs
        val tabScroll = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#08080B"))
            setPadding(14, 12, 14, 26)
        }
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val tabs = listOf("HDR+", "Portrait Pro", "Masking", "Light", "Color", "Details", "Transform")
        tabs.forEach { tabName ->
            tabRow.addView(makeTab(tabName) {
                currentTab = tabName
                params.showMaskOverlay = (tabName == "Masking" && params.masks[params.activeMaskIndex].type != MaskType.OFF)
                syncRender()
                refreshCurrentTab()
            })
        }

        tabScroll.addView(tabRow)
        root.addView(tabScroll)
        setContentView(root)
        refreshCurrentTab()
    }

    private fun refreshCurrentTab() {
        when (currentTab) {
            "HDR+" -> showHdrControls()
            "Portrait Pro" -> showPortraitControls()
            "Masking" -> showMaskingControls()
            "Light" -> showLightControls()
            "Color" -> showColorControls()
            "Details" -> showDetailsControls()
            "Transform" -> showTransformControls()
        }
    }

    private fun loadImageAndMask(uri: Uri) {
        statusLabel.text = "AI Depth Loading..."
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val raw = decodeOrientedBitmap(uri, maxDim = 3072) ?: return@withContext null
                val prev = scaleDown(raw, 1280)
                Pair(raw, prev)
            }
            if (loaded == null) {
                Toast.makeText(this@PhotoEditorActivity, "Image open failed", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            fullResBitmap = loaded.first
            previewBitmap = loaded.second

            renderer.setBitmaps(loaded.second, null)
            glView.requestRender()

            try {
                val mask = withContext(Dispatchers.Default) {
                    segmenter.generateMask(loaded.second)
                }
                maskBitmap = mask
                renderer.setBitmaps(loaded.second, mask)
                glView.requestRender()
                statusLabel.text = "LT Editor • AI Ready"
            } catch (_: Exception) {
                statusLabel.text = "LT Editor"
            }
        }
    }

    private fun showHdrControls() {
        hintLabel.text = "Hold photo for Before/After"
        controlsContainer.removeAllViews()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 10)
        }
        row.addView(makePillButton("1-Tap GCam HDR+ Auto", Color.parseColor("#F5C518"), Color.BLACK) {
            params.applyGCamAutoPreset()
            syncRender()
            showHdrControls()
        })
        controlsContainer.addView(row)
        addSlider("GCam HDR+", params.gcamHdr, 0f, 1f) { params.gcamHdr = it }
        addSlider("Ambiance", params.ambiance, -1f, 1f) { params.ambiance = it }
        addSlider("Clarity / Pop", params.popStructure, 0f, 1f) { params.popStructure = it }
    }

    private fun showPortraitControls() {
        hintLabel.text = "Pro DSLR Portrait • Edge-to-Edge AI Bokeh"
        controlsContainer.removeAllViews()

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 8)
        }
        topRow.addView(
            makePillButton(
                if (params.portraitEnabled) "DSLR Bokeh: ON" else "DSLR Bokeh: OFF",
                if (params.portraitEnabled) Color.parseColor("#F5C518") else Color.parseColor("#2A2A32"),
                if (params.portraitEnabled) Color.BLACK else Color.WHITE
            ) {
                params.portraitEnabled = !params.portraitEnabled
                syncRender()
                showPortraitControls()
            }
        )
        topRow.addView(makePillButton("1-Tap Studio Look", Color.parseColor("#2A2A32")) {
            params.applyProPortraitPreset()
            syncRender()
            showPortraitControls()
        })
        topRow.addView(makePillButton(if (params.invertFocus) "Focus: BG" else "Focus: Subject", Color.parseColor("#2A2A32")) {
            params.invertFocus = !params.invertFocus
            syncRender()
            showPortraitControls()
        })
        controlsContainer.addView(topRow)

        val shapesScroll = HorizontalScrollView(this).apply { setPadding(0, 4, 0, 10) }
        val shapesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val shapeNames = listOf("Creamy DSLR", "Swirly Biotar", "Hexagonal", "Anamorphic", "Soap Bubble", "Cat-Eye")
        shapeNames.forEachIndexed { idx, name ->
            shapesRow.addView(
                makePillButton(
                    name,
                    if (params.bokehShape == idx) Color.parseColor("#F5C518") else Color.parseColor("#222228"),
                    if (params.bokehShape == idx) Color.BLACK else Color.WHITE
                ) {
                    params.portraitEnabled = true
                    params.bokehShape = idx
                    syncRender()
                    showPortraitControls()
                }
            )
        }
        shapesScroll.addView(shapesRow)
        controlsContainer.addView(shapesScroll)

        addSlider("Aperture (f/1.2-16)", params.apertureFStop, 1.2f, 16.0f) { params.apertureFStop = it }
        addSlider("Bokeh Light Balls", params.bokehHighlight, 0f, 1f) { params.bokehHighlight = it }
        addSlider("Bokeh Vibrance", params.bokehVibrance, -0.3f, 0.8f) { params.bokehVibrance = it }
        addSlider("Subject Relight", params.subjectRelight, -0.4f, 0.5f) { params.subjectRelight = it }
        addSlider("BG Dimming", params.bgDimming, 0f, 0.55f) { params.bgDimming = it }
        addSlider("Edge-to-Edge Refine", params.edgeRefine, 0f, 1f) { params.edgeRefine = it }
        addSlider("Depth Falloff", params.depthFalloff, 0f, 1f) { params.depthFalloff = it }
    }

    private fun showMaskingControls() {
        val m = params.masks[params.activeMaskIndex]
        hintLabel.text = when (m.type) {
            MaskType.RADIAL -> "Drag on photo to move Radial Circle"
            MaskType.LINEAR -> "Drag on photo to move Linear Gradient"
            MaskType.SUBJECT -> "AI Subject Mask active"
            MaskType.BACKGROUND -> "AI Background Mask active"
            else -> "Select Radial, Linear, Subject or BG Mask"
        }

        controlsContainer.removeAllViews()

        // Row 1: Mask Layer Selector (Mask 1, Mask 2, Mask 3) + Overlay + Invert
        val layerScroll = HorizontalScrollView(this).apply { setPadding(0, 0, 0, 8) }
        val layerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until 3) {
            val active = (params.activeMaskIndex == i)
            val used = params.masks[i].type != MaskType.OFF
            val tag = if (used) "Mask ${i + 1} ●" else "Mask ${i + 1}"
            layerRow.addView(
                makePillButton(
                    tag,
                    if (active) Color.parseColor("#F5C518") else Color.parseColor("#222228"),
                    if (active) Color.BLACK else Color.WHITE
                ) {
                    params.activeMaskIndex = i
                    syncRender()
                    showMaskingControls()
                }
            )
        }
        layerRow.addView(
            makePillButton(
                if (params.showMaskOverlay) "Red Overlay: ON" else "Red Overlay: OFF",
                if (params.showMaskOverlay) Color.parseColor("#DC2626") else Color.parseColor("#2A2A32")
            ) {
                params.showMaskOverlay = !params.showMaskOverlay
                syncRender()
                showMaskingControls()
            }
        )
        layerRow.addView(
            makePillButton(
                if (m.invert) "Invert: ON" else "Invert: OFF",
                if (m.invert) Color.parseColor("#38BDF8") else Color.parseColor("#2A2A32"),
                if (m.invert) Color.BLACK else Color.WHITE
            ) {
                m.invert = !m.invert
                syncRender()
                showMaskingControls()
            }
        )
        layerScroll.addView(layerRow)
        controlsContainer.addView(layerScroll)

        // Row 2: Mask Type (Off, Radial Circle, Linear Gradient, AI Subject, AI Background)
        val typeScroll = HorizontalScrollView(this).apply { setPadding(0, 0, 0, 8) }
        val typeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val typePairs = listOf(
            MaskType.OFF to "Off",
            MaskType.RADIAL to "Radial (Circle)",
            MaskType.LINEAR to "Linear (Line)",
            MaskType.SUBJECT to "AI Subject",
            MaskType.BACKGROUND to "AI Background"
        )
        typePairs.forEach { (typeId, label) ->
            typeRow.addView(
                makePillButton(
                    label,
                    if (m.type == typeId) Color.parseColor("#F5C518") else Color.parseColor("#222228"),
                    if (m.type == typeId) Color.BLACK else Color.WHITE
                ) {
                    m.type = typeId
                    params.showMaskOverlay = (typeId != MaskType.OFF)
                    syncRender()
                    showMaskingControls()
                }
            )
        }
        typeScroll.addView(typeRow)
        controlsContainer.addView(typeScroll)

        // Geometry Controls based on Mask Type
        if (m.type == MaskType.RADIAL) {
            addSectionTitle("Radial Geometry (Drag photo to reposition)")
            addSlider("Width (Radius X)", m.radiusX, 0.06f, 0.85f) { m.radiusX = it }
            addSlider("Height (Radius Y)", m.radiusY, 0.06f, 0.85f) { m.radiusY = it }
            addSlider("Feather (Softness)", m.feather, 0.05f, 1.0f) { m.feather = it }
        } else if (m.type == MaskType.LINEAR) {
            addSectionTitle("Linear Direction (Drag photo to reposition)")
            val dirRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 2, 0, 6)
            }
            listOf(90f to "Top ↓", 270f to "Bottom ↑", 0f to "Left →", 180f to "Right ←").forEach { (deg, txt) ->
                dirRow.addView(makePillButton(txt, Color.parseColor("#262630")) {
                    m.angleDeg = deg
                    syncRender()
                    showMaskingControls()
                })
            }
            controlsContainer.addView(dirRow)
            addSlider("Angle (0-360°)", m.angleDeg, 0f, 360f) { m.angleDeg = it }
            addSlider("Gradient Span", m.radiusX, 0.05f, 0.90f) { m.radiusX = it }
            addSlider("Feather (Softness)", m.feather, 0.05f, 1.0f) { m.feather = it }
        }

        // Local Color & Light Grading Sliders (Lightroom style)
        if (m.type != MaskType.OFF) {
            addSectionTitle("Local Mask Light & Color Grading")
            addSlider("Mask Exposure", m.exposure, -1.5f, 1.5f) { m.exposure = it }
            addSlider("Mask Contrast", m.contrast, -0.5f, 0.5f) { m.contrast = it }
            addSlider("Mask Highlights", m.highlights, -1f, 1f) { m.highlights = it }
            addSlider("Mask Shadows", m.shadows, -1f, 1f) { m.shadows = it }
            addSlider("Mask Warmth", m.warmth, -0.5f, 0.5f) { m.warmth = it }
            addSlider("Mask Tint", m.tint, -0.5f, 0.5f) { m.tint = it }
            addSlider("Mask Saturation", m.saturation, -1f, 1f) { m.saturation = it }
            addSlider("Mask Clarity", m.clarity, 0f, 1f) { m.clarity = it }

            val clearRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, 8, 0, 4)
            }
            clearRow.addView(makePillButton("Clear Mask ${params.activeMaskIndex + 1}", Color.parseColor("#3B1D1D")) {
                m.resetAll()
                params.showMaskOverlay = false
                syncRender()
                showMaskingControls()
            })
            controlsContainer.addView(clearRow)
        }
    }

    private fun showLightControls() {
        hintLabel.text = "Hold photo for Before/After"
        controlsContainer.removeAllViews()
        addSlider("Exposure", params.exposure, -1.5f, 1.5f) { params.exposure = it }
        addSlider("Contrast", params.contrast, -0.5f, 0.5f) { params.contrast = it }
        addSlider("Highlights", params.highlights, -1f, 1f) { params.highlights = it }
        addSlider("Shadows", params.shadows, -1f, 1f) { params.shadows = it }
        addSlider("Whites", params.whites, -0.5f, 0.5f) { params.whites = it }
        addSlider("Blacks", params.blacks, -0.5f, 0.5f) { params.blacks = it }
    }

    private fun showColorControls() {
        hintLabel.text = "Hold photo for Before/After"
        controlsContainer.removeAllViews()
        addSlider("Warmth (Temp)", params.warmth, -0.5f, 0.5f) { params.warmth = it }
        addSlider("Tint", params.tint, -0.5f, 0.5f) { params.tint = it }
        addSlider("Saturation", params.saturation, -1f, 1f) { params.saturation = it }
        addSlider("Vibrance", params.vibrance, -1f, 1f) { params.vibrance = it }
    }

    private fun showDetailsControls() {
        hintLabel.text = "Hold photo for Before/After"
        controlsContainer.removeAllViews()
        addSlider("Sharpness / Pop", params.popStructure, 0f, 1f) { params.popStructure = it }
        addSlider("Vignette", params.vignette, 0f, 1f) { params.vignette = it }
        addSlider("Film Grain", params.grain, 0f, 0.4f) { params.grain = it }
    }

    private fun showTransformControls() {
        hintLabel.text = "Rotate & Flip"
        controlsContainer.removeAllViews()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        row.addView(makePillButton("Rotate 90°", Color.parseColor("#2A2A32")) {
            params.rotationDegrees = (params.rotationDegrees + 90) % 360
            syncRender()
        })
        row.addView(makePillButton("Flip Horizontal", Color.parseColor("#2A2A32")) {
            params.flipHorizontal = !params.flipHorizontal
            syncRender()
        })
        controlsContainer.addView(row)
    }

    private fun addSectionTitle(title: String) {
        val tv = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#F5C518"))
            textSize = 11f
            setPadding(0, 8, 0, 4)
        }
        controlsContainer.addView(tv)
    }

    private fun addSlider(label: String, current: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 4)
        }
        val tv = TextView(this).apply {
            text = "$label: ${"%.2f".format(current)}"
            setTextColor(Color.LTGRAY)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(300, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seek = SeekBar(this).apply {
            this.max = 200
            progress = (((current - min) / (max - min)) * 200f).toInt().coerceIn(0, 200)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + (p / 200f) * (max - min)
                    tv.text = "$label: ${"%.2f".format(v)}"
                    onChange(v)
                    syncRender()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        row.addView(tv)
        row.addView(seek)
        controlsContainer.addView(row)
    }

    private fun syncRender() {
        renderer.params = params.deepCopy()
        glView.requestRender()
    }

    private fun saveEditedPhoto() {
        val full = fullResBitmap ?: return
        statusLabel.text = "Exporting Full-Res..."
        scope.launch {
            val saved = withContext(Dispatchers.Default) {
                val outBmp = renderer.exportFullResBitmap(full, maskBitmap, params.deepCopy())
                saveBitmapToGallery(outBmp)
            }
            statusLabel.text = "LT Editor"
            Toast.makeText(
                this@PhotoEditorActivity,
                if (saved) "Saved in Pictures/LTEditor!" else "Save failed",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun saveBitmapToGallery(bitmap: Bitmap): Boolean {
        return try {
            val filename = "LT_EDIT_${System.currentTimeMillis()}.jpg"
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LTEditor")
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
            contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            bitmap.recycle()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun decodeOrientedBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) } ?: return null

        val rot = contentResolver.openInputStream(uri)?.use {
            val exif = ExifInterface(it)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        if (rot == 0f) return bmp
        val m = Matrix().apply { postRotate(rot) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        bmp.recycle()
        return rotated
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val ratio = minOf(maxDim.toFloat() / src.width, maxDim.toFloat() / src.height, 1f)
        if (ratio >= 1f) return src
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true)
    }

    private fun makePillButton(text: String, bgColor: Int, textColor: Int = Color.WHITE, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(textColor)
            textSize = 11.5f
            isAllCaps = false
            setPadding(22, 8, 22, 8)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 8
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeTab(title: String, onClick: () -> Unit): View {
        return makePillButton(title, Color.parseColor("#1D1D24"), Color.WHITE, onClick)
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        segmenter.close()
    }
}
