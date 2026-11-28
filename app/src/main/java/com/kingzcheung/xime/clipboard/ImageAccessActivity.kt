package com.kingzcheung.xime.clipboard

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.kingzcheung.xime.platform.AndroidPlatform
import java.io.FileNotFoundException
import java.io.IOException

/** Permission and picker UI runs in an Activity, never steals focus inside the IME window. */
class ImageAccessActivity : ComponentActivity() {
    companion object {
        fun launch(context: Context, pickImage: Boolean = false) {
            val intent = Intent(context, ImageAccessActivity::class.java)
                .putExtra("pick_image", pickImage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "无法打开图片访问授权页面", Toast.LENGTH_SHORT).show()
            } catch (_: SecurityException) {
                Toast.makeText(context, "没有图片访问权限", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val images = ClipboardImages.getInstance(this)
        images.enableRecentScreenshots(images.hasPhotoAccess())
        finish()
    }
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) finish()
        else lifecycleScope.launch {
            try {
                ClipboardImages.getInstance(this@ImageAccessActivity).prepare(
                    ClipboardImage(uri.toString(), "image/png", System.currentTimeMillis())
                )
            } catch (_: SecurityException) {
                Toast.makeText(this@ImageAccessActivity, "图片访问权限已失效，请重新选择", Toast.LENGTH_LONG).show()
            } catch (_: FileNotFoundException) {
                Toast.makeText(this@ImageAccessActivity, "无法读取图片，文件不存在或已失效", Toast.LENGTH_LONG).show()
            } catch (_: IOException) {
                Toast.makeText(this@ImageAccessActivity, "无法读取图片，请重新选择（最大 32 MiB）", Toast.LENGTH_LONG).show()
            } catch (_: IllegalArgumentException) {
                Toast.makeText(this@ImageAccessActivity, "无法读取图片，请重新选择（最大 32 MiB）", Toast.LENGTH_LONG).show()
            } catch (_: IllegalStateException) {
                Toast.makeText(this@ImageAccessActivity, "图片已不可用，请重新选择", Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        if (intent.getBooleanExtra("pick_image", false)) picker.launch("image/*")
        else permission.launch(when {
            AndroidPlatform.partialPhotoAccess -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            AndroidPlatform.readMediaImages -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        })
    }
}
