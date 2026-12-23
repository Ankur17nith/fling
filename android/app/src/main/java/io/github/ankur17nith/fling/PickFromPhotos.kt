package io.github.ankur17nith.fling

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Lets the user choose photos and videos in Google Photos. It also offers
 * those that are only backed up online; Google Photos downloads them.
 */
class PickFromPhotos : ActivityResultContracts.GetMultipleContents() {

    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input)
            .setPackage(PACKAGE)
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))

    companion object {
        private const val PACKAGE = "com.google.android.apps.photos"

        fun isInstalled(context: Context) = try {
            context.packageManager.getApplicationInfo(PACKAGE, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
