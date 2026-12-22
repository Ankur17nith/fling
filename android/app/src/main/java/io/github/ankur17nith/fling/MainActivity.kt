package io.github.ankur17nith.fling

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var adapter: GalleryAdapter
    private val title by lazy { findViewById<TextView>(R.id.title) }
    private val empty by lazy { findViewById<View>(R.id.empty) }
    private val emptyText by lazy { findViewById<TextView>(R.id.empty_text) }
    private val allow by lazy { findViewById<Button>(R.id.allow) }

    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(::offerPairing) }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) send(it)
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // After repeated refusals Android stops asking; only settings can help.
        if (!canReadPhotos() && photoPermissions().none(::shouldShowRequestPermissionRationale)) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val sendButton = findViewById<ExtendedFloatingActionButton>(R.id.send)
        val hint = findViewById<TextView>(R.id.hint)
        val back = onBackPressedDispatcher.addCallback(this, enabled = false) { adapter.clearSelection() }
        adapter = GalleryAdapter(this, { count ->
            back.isEnabled = count > 0
            sendButton.isVisible = count > 0
            hint.text = if (count == 0) getString(R.string.hint) else resources.getQuantityString(R.plurals.selected, count, count)
        }, ::send)
        val grid = findViewById<RecyclerView>(R.id.grid)
        val columns = (resources.configuration.screenWidthDp / 120).coerceAtLeast(3)
        grid.layoutManager = GridLayoutManager(this, columns)
        grid.adapter = adapter

        sendButton.setOnClickListener { adapter.sendSelected() }
        allow.setOnClickListener { askPhotos.launch(photoPermissions()) }
        findViewById<View>(R.id.files).setOnClickListener { pick.launch(arrayOf("*/*")) }
        findViewById<View>(R.id.pair).setOnClickListener { showPairing() }
        findViewById<View>(R.id.todo).setOnClickListener { startActivity(Intent(this, TodoActivity::class.java)) }
        TodoSyncJob.schedule(this)
        if (savedInstanceState == null) openLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    override fun onResume() {
        super.onResume()
        showLaptop()
        refresh()
    }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) offerPairing(intent.dataString)
    }

    private fun showLaptop() {
        title.text = Laptop.load(this)?.name ?: getString(R.string.not_paired)
    }

    private fun refresh() {
        if (!canReadPhotos()) {
            adapter.submit(emptyList())
            showEmpty(R.string.need_photos, R.string.allow)
            return
        }
        thread {
            val media = loadMedia(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                adapter.submit(media)
                if (media.isEmpty()) showEmpty(R.string.no_photos, R.string.more_photos) else empty.isVisible = false
                allow.isVisible = !hasFullAccess()
            }
        }
    }

    private fun showEmpty(text: Int, button: Int) {
        emptyText.setText(text)
        allow.setText(button)
        allow.isVisible = true
        empty.isVisible = true
    }

    private fun send(uris: List<Uri>) {
        if (Laptop.load(this) == null) {
            showPairing()
            return
        }
        Toast.makeText(this, resources.getQuantityString(R.plurals.queued, uris.size, uris.size), Toast.LENGTH_SHORT).show()
        SendService.start(this, uris)
        adapter.clearSelection()
    }

    private fun showPairing() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pair)
            .setMessage(R.string.pair_intro)
            .setPositiveButton(R.string.scan) { _, _ ->
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setPrompt(""))
            }
            .setNeutralButton(R.string.paste) { _, _ ->
                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
                if (text.isNullOrBlank()) toast(getString(R.string.paste_empty)) else offerPairing(text)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Always asks, because a web page could also open a pairing link. */
    private fun offerPairing(link: String?) {
        val laptop = Laptop.fromLink(link) ?: return toast(getString(R.string.pair_bad))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pair)
            .setMessage(getString(R.string.pair_ask, laptop.name))
            .setPositiveButton(R.string.pair) { _, _ ->
                Laptop.save(this, laptop)
                TodoSyncJob.schedule(this)
                showLaptop()
                toast(getString(R.string.paired, laptop.name))
                if (Build.VERSION.SDK_INT >= 33 && !granted(POST_NOTIFICATIONS)) askNotifications.launch(POST_NOTIFICATIONS)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun photoPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    private fun canReadPhotos() = photoPermissions().any(::granted)

    private fun hasFullAccess() = granted(photoPermissions()[0])
}
