package com.shaowenfu.bookkeeper.ui

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import java.io.File
import com.shaowenfu.bookkeeper.settings.BatteryGuide
import com.shaowenfu.bookkeeper.R
import com.shaowenfu.bookkeeper.capture.CaptureTileService

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    /** 从通知点进来时直接打开那笔交易 / 那条识别记录 */
    private val nav = NavState()

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    /** 正在给哪一笔补明细（拍小票 / 选图返回时用）；null = 自动匹配 */
    private var targetTxId: Long? = null
    private var receiptFile: File? = null
    /** 这次拍的是小票还是商品 */
    private var photoIsProduct = false

    private val pickImages =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
            if (uris.isNotEmpty()) vm.importImages(uris, targetTxId)
        }

    /** 调系统相机拍小票：照片直接写进 App 私有目录，不需要相机和存储权限 */
    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val f = receiptFile
            if (ok && f != null && f.length() > 0) {
                if (photoIsProduct) vm.importProductPhoto(f, targetTxId) else vm.importReceiptPhoto(f, targetTxId)
            } else f?.delete()
            receiptFile = null
        }

    private val pickBackup =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.restore(uri) }

    private fun takeReceipt(txId: Long?) = takePhoto(txId, product = false)

    /** 拍商品：拍买到的东西本身，认出是什么，补到这一笔（不传就补到最近一笔没明细的） */
    private fun takeProduct(txId: Long?) = takePhoto(txId, product = true)

    private fun takePhoto(txId: Long?, product: Boolean) {
        targetTxId = txId
        photoIsProduct = product
        try {
            val f = File(filesDir, "shots/${if (product) "product" else "receipt"}-${System.currentTimeMillis()}.jpg")
            f.parentFile?.mkdirs()
            receiptFile = f
            takePicture.launch(FileProvider.getUriForFile(this, "$packageName.files", f))
        } catch (e: Exception) {
            Toast.makeText(this, "打不开相机：${e.message}。可以先用系统相机拍，再“从相册选”", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("receipt_file")?.let { receiptFile = File(it) }
        savedInstanceState?.takeIf { it.containsKey("target_tx_id") }?.let { targetTxId = it.getLong("target_tx_id") }
        photoIsProduct = savedInstanceState?.getBoolean("photo_is_product") ?: false
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            BkTheme {
                MainScreen(
                    vm = vm,
                    nav = nav,
                    actions = ScreenActions(
                        openAccessibilitySettings = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        openAppDetails = {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName")))
                        },
                        openBatterySettings = { BatteryGuide.open(this) },
                        requestPostNotifications = { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        addTile = ::addTile,
                        pickImages = { txId ->
                            targetTxId = txId
                            pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        takeReceipt = ::takeReceipt,
                        takeProduct = ::takeProduct,
                        // 有的文件管理器把 .json 认成别的类型，所以不限制类型，恢复时再校验内容
                        pickBackup = { pickBackup.launch(arrayOf("*/*")) },
                        share = { uri, mime ->
                            val send = Intent(Intent.ACTION_SEND).setType(mime)
                                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            startActivity(Intent.createChooser(send, "分享导出文件"))
                        },
                    ),
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // 拍照时本页可能被系统回收，回来后要知道照片在哪、补到哪一笔
        receiptFile?.let { outState.putString("receipt_file", it.absolutePath) }
        targetTxId?.let { outState.putLong("target_tx_id", it) }
        outState.putBoolean("photo_is_product", photoIsProduct)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val tx = intent?.getLongExtra(EXTRA_TX_ID, -1L) ?: -1L
        val ev = intent?.getLongExtra(EXTRA_EVENT_ID, -1L) ?: -1L
        when {
            tx > 0 && intent?.getStringExtra(EXTRA_ACTION) == ACTION_PRODUCT_PHOTO -> {
                // 从屏幕上的记账卡片点“拍商品”进来：打开这笔，直接开相机
                intent.removeExtra(EXTRA_ACTION)
                nav.openTx(tx)
                window.decorView.post { takeProduct(tx) }
            }
            tx > 0 -> nav.openTx(tx)
            ev > 0 -> nav.openEvent(ev)
            intent?.hasExtra(EXTRA_EVENT_ID) == true -> nav.openEvents()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        vm.refreshHealth(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, CaptureTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_stat_notify),
                mainExecutor,
            ) { result ->
                val msg = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "磁贴已添加"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "磁贴已经在了"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "没有添加"
                    else -> "系统不支持一键添加，请下拉通知栏 → 编辑，手动拖入“细账”"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "请下拉通知栏 → 编辑，手动拖入“细账”", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val EXTRA_TX_ID = "tx_id"
        const val EXTRA_EVENT_ID = "event_id"
        const val EXTRA_ACTION = "action"
        const val ACTION_PRODUCT_PHOTO = "product_photo"
    }
}
