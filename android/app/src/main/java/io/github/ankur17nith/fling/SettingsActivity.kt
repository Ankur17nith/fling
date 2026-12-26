package io.github.ankur17nith.fling

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CompoundButton
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

fun Activity.openAppInfo() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
)

class SettingsActivity : AppCompatActivity() {

    private val receive by lazy { findViewById<CompoundButton>(R.id.receive) }
    private val notifications by lazy { findViewById<CompoundButton>(R.id.notifications) }
    private val pairing = Pairing(this) { show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPage(R.layout.activity_settings)
        onTap(R.id.laptop_row) { pairing.start() }
        onTap(R.id.receive_row, receive) { Receiving.setOn(this, !receive.isChecked) }
        onTap(R.id.anytime_row) { askAccess(R.string.anytime_ask) }
        onTap(R.id.notifications_row, notifications) { switchNotifications(!notifications.isChecked) }
        onTap(R.id.hidden_row) { chooseHidden() }
    }

    override fun onResume() {
        super.onResume()
        asking = false
        show()
    }

    /** Makes a whole line work, and tells screen readers about its switch. */
    private fun onTap(row: Int, switch: CompoundButton? = null, action: () -> Unit) {
        findViewById<View>(row).apply {
            setOnClickListener { action(); show() }
            if (switch == null) return
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Switch::class.java.name
                    info.isCheckable = true
                    @Suppress("DEPRECATION")
                    info.isChecked = switch.isChecked
                }
            }
        }
    }

    private fun show() {
        val laptop = Laptop.load(this)
        val allowed = PhoneNotifications.hasAccess(this)
        // Access can be refused, or taken away in the settings.
        if (PhoneNotifications.isOn(this) && !allowed && !asking) PhoneNotifications.setOn(this, false)
        receive.isChecked = Receiving.isOn(this)
        notifications.isChecked = PhoneNotifications.isOn(this) && allowed
        text(R.id.laptop_name).text = laptop?.name ?: getString(R.string.not_paired)
        text(R.id.laptop_about).setText(if (laptop == null) R.string.pair_about else R.string.paired_about)
        text(R.id.receive_about).setText(
            when {
                !receive.isChecked -> R.string.receive_off
                allowed -> R.string.receive_anytime
                else -> R.string.receive_open
            },
        )
        findViewById<View>(R.id.receive_row).isVisible = laptop != null
        findViewById<View>(R.id.notifications_row).isVisible = laptop != null
        findViewById<View>(R.id.anytime_row).isVisible = laptop != null && receive.isChecked && !allowed
        findViewById<View>(R.id.hidden_row).isVisible = canReadPhotos(this)
    }

    private fun text(id: Int) = findViewById<TextView>(id)

    // While the question is open, the switch may be on without the access.
    private var asking = false

    private fun switchNotifications(on: Boolean) {
        if (on && !PhoneNotifications.hasAccess(this)) {
            asking = true
            askAccess(R.string.access_ask)
        }
        PhoneNotifications.setOn(this, on)
    }

    private fun askAccess(why: Int) {
        // Android 13 and newer block this setting at first for apps from outside a store.
        val blocked = Build.VERSION.SDK_INT >= 33
        val text = getString(why) + if (blocked) "\n\n" + getString(R.string.access_blocked) else ""
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.access_title)
            .setMessage(text)
            .setPositiveButton(R.string.open_settings) { _, _ -> openNotificationAccess() }
            .apply { if (blocked) setNeutralButton(R.string.app_info) { _, _ -> openAppInfo() } }
            .setNegativeButton(R.string.cancel) { _, _ -> asking = false; show() }
            .setOnCancelListener { asking = false; show() }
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

    private fun chooseHidden() = thread {
        val media = loadMedia(this)
        runOnUiThread { if (!isDestroyed) HiddenAlbums.choose(this, media) {} }
    }
}
