package com.sarotech.lteditor.gallery

import android.Manifest
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.sarotech.lteditor.editor.PhotoEditorActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val imageUris = mutableListOf<Uri>()
    private lateinit var adapter: PhotoAdapter

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) openEditor(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 44, 24, 20)
            setBackgroundColor(Color.parseColor("#0B0B0F"))
        }

        val title = TextView(this).apply {
            text = "▲  LT Editor"
            setTextColor(Color.parseColor("#F5C518"))
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnPick = Button(this).apply {
            text = "Pick File"
            setTextColor(Color.BLACK)
            isAllCaps = false
            textSize = 12f
            setPadding(24, 8, 24, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5C518"))
                cornerRadius = 36f
            }
            setOnClickListener { pickImageLauncher.launch("image/*") }
        }

        val btnAbout = Button(this).apply {
            text = "About"
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 12f
            setPadding(20, 8, 20, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#24242C"))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = 10
            }
            setOnClickListener {
                AlertDialog.Builder(this@GalleryActivity)
                    .setTitle("LT Editor v1.0.0")
                    .setMessage("Developer: Prashant Latta (SAROTECH)\n\nPro DSLR Portrait Engine (Edge-to-Edge AI Bokeh) + GCam HDR+ + Lightroom Offline Manual Masking (Radial, Linear, Subject, Background).")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }

        topBar.addView(title)
        topBar.addView(btnPick)
        topBar.addView(btnAbout)
        root.addView(topBar)

        val subTitle = TextView(this).apply {
            text = "Tap any photo to Edit  •  Long-press for Share / EXIF"
            setTextColor(Color.parseColor("#9A9AA6"))
            textSize = 11.5f
            setPadding(26, 8, 26, 12)
        }
        root.addView(subTitle)

        val recycler = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@GalleryActivity, 3)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        adapter = PhotoAdapter(
            items = imageUris,
            onClick = { uri -> openEditor(uri) },
            onLongClick = { uri -> showPhotoActions(uri) }
        )
        recycler.adapter = adapter
        root.addView(recycler)
        setContentView(root)

        ensurePermission()
    }

    override fun onResume() {
        super.onResume()
        if (hasImagePermission()) {
            loadPhotos()
        }
    }

    private fun requiredPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun hasImagePermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, requiredPermission()) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensurePermission() {
        if (!hasImagePermission()) {
            ActivityCompat.requestPermissions(this, arrayOf(requiredPermission()), 201)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 201 && hasImagePermission()) {
            loadPhotos()
        }
    }

    private fun openEditor(uri: Uri) {
        val intent = Intent(this, PhotoEditorActivity::class.java).apply {
            putExtra("image_uri", uri)
        }
        startActivity(intent)
    }

    private fun showPhotoActions(uri: Uri) {
        val items = arrayOf("Edit in LT Editor Studio", "Share Photo", "Photo EXIF Info")
        AlertDialog.Builder(this)
            .setTitle("Photo Options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openEditor(uri)
                    1 -> {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, "Share via"))
                    }
                    2 -> showExifInfo(uri)
                }
            }
            .show()
    }

    private fun showExifInfo(uri: Uri) {
        val info = try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val model = exif.getAttribute(ExifInterface.TAG_MODEL) ?: "Unknown"
                val w = exif.getAttribute(ExifInterface.TAG_IMAGE_WIDTH) ?: "?"
                val h = exif.getAttribute(ExifInterface.TAG_IMAGE_LENGTH) ?: "?"
                val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY) ?: "Auto"
                val exp = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME) ?: "Auto"
                "Device: $model\nResolution: ${w}x${h}\nISO: $iso\nShutter: $exp s"
            } ?: "No EXIF data"
        } catch (_: Exception) {
            "EXIF unavailable"
        }

        AlertDialog.Builder(this)
            .setTitle("EXIF Details")
            .setMessage(info)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun loadPhotos() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                val result = mutableListOf<Uri>()
                val projection = arrayOf(MediaStore.Images.Media._ID)
                val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
                contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection, null, null, sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    var count = 0
                    while (cursor.moveToNext() && count < 240) {
                        val id = cursor.getLong(idCol)
                        result.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id))
                        count++
                    }
                }
                result
            }
            imageUris.clear()
            imageUris.addAll(list)
            adapter.notifyDataSetChanged()
        }
    }

    inner class PhotoAdapter(
        private val items: List<Uri>,
        private val onClick: (Uri) -> Unit,
        private val onLongClick: (Uri) -> Unit
    ) : RecyclerView.Adapter<PhotoAdapter.Holder>() {

        inner class Holder(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val size = parent.resources.displayMetrics.widthPixels / 3
            val iv = ImageView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setPadding(3, 3, 3, 3)
                setBackgroundColor(Color.parseColor("#141418"))
            }
            return Holder(iv)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val uri = items[position]
            holder.img.setImageDrawable(null)
            holder.img.tag = uri
            scope.launch {
                val thumb: Bitmap? = withContext(Dispatchers.IO) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            contentResolver.loadThumbnail(uri, Size(320, 320), null)
                        } else {
                            @Suppress("DEPRECATION")
                            MediaStore.Images.Media.getBitmap(contentResolver, uri)
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (holder.img.tag == uri && thumb != null) {
                    holder.img.setImageBitmap(thumb)
                }
            }
            holder.img.setOnClickListener { onClick(uri) }
            holder.img.setOnLongClickListener {
                onLongClick(uri)
                true
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
