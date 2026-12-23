package io.github.ankur17nith.fling

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var adapter: GalleryAdapter
    private val title by lazy { findViewById<TextView>(R.id.title) }
    private val empty by lazy { findViewById<View>(R.id.empty) }
    private val emptyText by lazy { findViewById<TextView>(R.id.empty_text) }
    private val notifications by lazy { findViewById<MaterialSwitch>(R.id.notifications) }
    private val receive by lazy { findViewById<MaterialSwitch>(R.id.receive) }
    private val allow by lazy { findViewById<Button>(R.id.allow) }
    private val gallery by lazy { findViewById<Button>(R.id.gallery) }
    private val photos by lazy { findViewById<View>(R.id.photos) }
    private val limited by lazy { findViewById<View>(R.id.limited) }
    private var media = emptyList<Media>()
    private var shelf: Shelf = Shelf.All

    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(::offerPairing) }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) send(it)
    }
    private val pickFromPhotos = registerForActivityResult(PickFromPhotos()) { if (it.isNotEmpty()) send(it) }
    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) send(it)
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // After repeated refusals Android stops asking; only settings can help.
        if (!canReadPhotos() && photoPermissions().none(::shouldShowRequestPermissionRationale)) {
            openAppInfo()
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
        gallery.setOnClickListener { if (canReadPhotos()) chooseShelf() else askPhotos.launch(photoPermissions()) }
        photos.setOnClickListener { openGooglePhotos() }
        limited.setOnClickListener { askPhotos.launch(photoPermissions()) }
        findViewById<View>(R.id.text).setOnClickListener { writeText() }
        findViewById<View>(R.id.files).setOnClickListener { pick.launch(arrayOf("*/*")) }
        findViewById<View>(R.id.pair).setOnClickListener { showPairing() }
        findViewById<View>(R.id.todo).setOnClickListener { startActivity(Intent(this, TodoActivity::class.java)) }
        notifications.setOnClickListener { switchNotifications(notifications.isChecked) }
        receive.setOnClickListener { ReceiveService.setOn(this, receive.isChecked) }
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
        ReceiveService.update(this)
        photos.isVisible = PickFromPhotos.isInstalled(this)
        refresh()
    }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) offerPairing(intent.dataString)
    }

    private fun showLaptop() {
        val laptop = Laptop.load(this)
        title.text = laptop?.name ?: getString(R.string.not_paired)
        // Access can be refused, or taken away in the settings.
        val on = PhoneNotifications.isOn(this)
        val allowed = PhoneNotifications.hasAccess(this)
        if (on && !allowed) PhoneNotifications.setOn(this, false)
        notifications.isChecked = on && allowed
        notifications.isVisible = laptop != null
        receive.isChecked = ReceiveService.isOn(this)
        receive.isVisible = laptop != null
    }

    private fun switchNotifications(on: Boolean) {
        PhoneNotifications.setOn(this, on)
        if (!on || PhoneNotifications.hasAccess(this)) return
        // Android 13 and newer block this setting at first for apps from outside a store.
        val blocked = Build.VERSION.SDK_INT >= 33
        val text = getString(R.string.access_ask) + if (blocked) "\n\n" + getString(R.string.access_blocked) else ""
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.access_title)
            .setMessage(text)
            .setPositiveButton(R.string.open_settings) { _, _ -> openNotificationAccess() }
            .apply { if (blocked) setNeutralButton(R.string.app_info) { _, _ -> openAppInfo() } }
            .setNegativeButton(R.string.cancel) { _, _ -> showLaptop() }
            .setOnCancelListener { showLaptop() }
            .show()
    }

    private fun openNotificationAccess() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT < 30) return startActivity(list)
        try {
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    PhoneNotifications.component(this).flattenToString(),
                ),
            )
        } catch (_: ActivityNotFoundException) {
            startActivity(list)
        }
    }

    private fun openAppInfo() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )

    private fun refresh() {
        limited.isVisible = canReadPhotos() && !hasFullAccess()
        if (!canReadPhotos()) {
            media = emptyList()
            adapter.submit(media)
            showEmpty(R.string.need_photos, R.string.allow)
            return
        }
        thread {
            val found = loadMedia(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                media = found
                adapter.submit(media)
                // The album may be gone, or its last photo deleted.
                if (media.none { it in shelf }) show(Shelf.All)
                if (media.isEmpty()) showEmpty(R.string.no_photos, R.string.more_photos) else empty.isVisible = false
                allow.isVisible = !hasFullAccess()
            }
        }
    }

    private fun chooseShelf() {
        val shelves = listOf(Shelf.All, Shelf.Videos) + albumsOf(media)
        PopupMenu(this, gallery).apply {
            shelves.forEachIndexed { i, shelf ->
                menu.add(0, i, i, getString(R.string.shelf_count, nameOf(shelf), media.count { it in shelf }))
            }
            setOnMenuItemClickListener { show(shelves[it.itemId]); true }
        }.show()
    }

    private fun show(shelf: Shelf) {
        this.shelf = shelf
        gallery.text = if (shelf == Shelf.All) getString(R.string.gallery) else nameOf(shelf)
        adapter.show { it in shelf }
        findViewById<RecyclerView>(R.id.grid).scrollToPosition(0)
    }

    private fun nameOf(shelf: Shelf) = when (shelf) {
        Shelf.All -> getString(R.string.everything)
        Shelf.Videos -> getString(R.string.videos)
        is Shelf.Album -> shelf.name
    }

    private fun openGooglePhotos() = try {
        pickFromPhotos.launch("*/*")
    } catch (_: ActivityNotFoundException) {
        // This version cannot be asked for photos, but Android's own picker can.
        pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))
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

    private fun writeText() {
        if (Laptop.load(this) == null) return showPairing()
        val view = layoutInflater.inflate(R.layout.dialog_text, null)
        val field = view.findViewById<EditText>(R.id.text)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_title)
            .setView(view)
            .setPositiveButton(R.string.send) { _, _ ->
                val text = field.text.toString()
                if (text.isNotBlank()) {
                    Toast.makeText(this, R.string.sending_text, Toast.LENGTH_SHORT).show()
                    SendService.start(this, emptyList(), text)
                }
            }
            .setNeutralButton(R.string.paste_text, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        // Set here, so that pasting leaves the dialog open.
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            field.text.replace(field.selectionStart.coerceAtLeast(0), field.selectionEnd.coerceAtLeast(0), copiedText().orEmpty())
        }
        field.requestFocus()
    }

    private fun copiedText(): String? = getSystemService(ClipboardManager::class.java).primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()

    private fun showPairing() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pair)
            .setMessage(R.string.pair_intro)
            .setPositiveButton(R.string.scan) { _, _ ->
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setPrompt(""))
            }
            .setNeutralButton(R.string.paste) { _, _ ->
                val text = copiedText()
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
                PhoneNotifications.resend()
                ReceiveService.update(this)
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
        // Older versions also need this to save files from the laptop.
        Build.VERSION.SDK_INT < 29 -> arrayOf(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    private fun canReadPhotos() = photoPermissions().any(::granted)

    /** On Android 14 and newer, people can allow only some of their photos. */
    private fun hasFullAccess() = photoPermissions().all { it == READ_MEDIA_VISUAL_USER_SELECTED || granted(it) }
}
