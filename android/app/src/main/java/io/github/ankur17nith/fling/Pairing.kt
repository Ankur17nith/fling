package io.github.ankur17nith.fling

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Pairs a laptop from any page. Create it together with the page. */
class Pairing(private val page: AppCompatActivity, private val onPaired: () -> Unit) {

    private val scan = page.registerForActivityResult(ScanContract()) { it.contents?.let(::offer) }
    private val askNotifications = page.registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun start() {
        MaterialAlertDialogBuilder(page)
            .setTitle(R.string.pair)
            .setMessage(R.string.pair_intro)
            .setPositiveButton(R.string.scan) { _, _ ->
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setPrompt(""))
            }
            .setNeutralButton(R.string.paste) { _, _ ->
                val text = page.copiedText()
                if (text.isNullOrBlank()) toast(page.getString(R.string.paste_empty)) else offer(text)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Always asks, because a web page could also open a pairing link. */
    fun offer(link: String?) {
        val laptop = Laptop.fromLink(link) ?: return toast(page.getString(R.string.pair_bad))
        MaterialAlertDialogBuilder(page)
            .setTitle(R.string.pair)
            .setMessage(page.getString(R.string.pair_ask, laptop.name))
            .setPositiveButton(R.string.pair) { _, _ -> pair(laptop) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pair(laptop: Laptop) {
        Laptop.save(page, laptop)
        TodoSyncJob.schedule(page)
        PhoneNotifications.resend()
        Receiving.startOver(page)
        onPaired()
        toast(page.getString(R.string.paired, laptop.name))
        val asked = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(page, POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!asked) askNotifications.launch(POST_NOTIFICATIONS)
    }

    private fun toast(text: String) = Toast.makeText(page, text, Toast.LENGTH_LONG).show()
}
