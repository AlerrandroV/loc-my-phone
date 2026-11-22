package io.github.alerrandrov.locmyphone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.View
import android.view.WindowManager
import java.io.File

/**
 * Activity preta e rápida que abre sobre a tela de bloqueio, tira uma foto com a
 * Camera2 e devolve o arquivo ao serviço. (O Android só libera a câmera para apps
 * em primeiro plano, por isso a foto precisa passar por uma Activity.)
 */
class CaptureActivity : Activity() {

    companion object {
        const val EXTRA_FRONT = "front"
        const val EXTRA_FLASH = "flash"
    }

    private var flash = false
    private var hasFlash = false

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewReader: ImageReader? = null
    private var jpegReader: ImageReader? = null
    private var sensorOrientation = 0
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(View(this).apply { setBackgroundColor(Color.BLACK) })

        thread = HandlerThread("capture").apply { start() }
        handler = Handler(thread.looper)
        handler.postDelayed({ done(null, "tempo esgotado") }, 15_000)

        if (!Device.has(this, Manifest.permission.CAMERA)) {
            done(null, "sem permissão de câmera")
            return
        }
        flash = intent.getBooleanExtra(EXTRA_FLASH, false)
        handler.post { open(intent.getBooleanExtra(EXTRA_FRONT, true)) }
    }

    @SuppressLint("MissingPermission")
    private fun open(front: Boolean) {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val wanted = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wanted
            } ?: cm.cameraIdList.firstOrNull() ?: return done(null, "nenhuma câmera")

            val ch = cm.getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return done(null, "câmera sem configuração")
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

            val jpegSizes = map.getOutputSizes(ImageFormat.JPEG)
            val jpegSize = jpegSizes.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height }
                ?: jpegSizes.first()
            val prevSize = map.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it.width <= 640 }.maxByOrNull { it.width * it.height } ?: Size(320, 240)

            jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).apply {
                setOnImageAvailableListener({ r ->
                    val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    img.close()
                    val dir = createDeviceProtectedStorageContext().filesDir
                    val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
                    f.writeBytes(bytes)
                    done(f, null)
                }, handler)
            }
            // Fluxo de "preview" descartado: serve só para o autoexposição ajustar a luz.
            previewReader = ImageReader.newInstance(prevSize.width, prevSize.height, ImageFormat.YUV_420_888, 3).apply {
                setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, handler)
            }

            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    camera = d
                    startSession(d)
                }

                override fun onDisconnected(d: CameraDevice) {
                    d.close()
                    done(null, "câmera desconectada")
                }

                override fun onError(d: CameraDevice, error: Int) {
                    d.close()
                    done(null, "erro da câmera ($error)")
                }
            }, handler)
        } catch (e: Exception) {
            done(null, e.message ?: e.toString())
        }
    }

    @Suppress("DEPRECATION")
    private fun startSession(d: CameraDevice) {
        val prev = previewReader!!.surface
        val jpeg = jpegReader!!.surface
        d.createCaptureSession(listOf(prev, jpeg), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                session = s
                try {
                    val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(prev)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        if (flash && hasFlash) {
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                        }
                    }.build()
                    s.setRepeatingRequest(req, null, handler)
                    // Com flash, espera mais para o AE/pré-flash estabilizar.
                    handler.postDelayed({ still(d, s, jpeg) }, if (flash && hasFlash) 2_500 else 1_500)
                } catch (e: Exception) {
                    done(null, e.message ?: e.toString())
                }
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                done(null, "falha ao configurar a câmera")
            }
        }, handler)
    }

    private fun still(d: CameraDevice, s: CameraCaptureSession, target: android.view.Surface) {
        if (finished) return
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(target)
                set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                set(CaptureRequest.JPEG_QUALITY, 85.toByte())
                if (flash && hasFlash) {
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
                }
            }.build()
            s.capture(req, null, handler)
        } catch (e: Exception) {
            done(null, e.message ?: e.toString())
        }
    }

    private fun done(file: File?, error: String?) {
        if (finished) return
        finished = true
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { previewReader?.close() }
        runCatching { jpegReader?.close() }
        val caption = intent.getStringExtra(GuardService.EXTRA_CAPTION) ?: "📷"
        GuardService.start(this, GuardService.ACTION_PHOTO) {
            if (file != null) it.putExtra(GuardService.EXTRA_PATH, file.absolutePath)
            it.putExtra(GuardService.EXTRA_TEXT, error)
            it.putExtra(GuardService.EXTRA_CAPTION, caption)
        }
        runOnUiThread { finishAndRemoveTask() }
        thread.quitSafely()
    }

    override fun onDestroy() {
        if (!finished) done(null, "interrompido")
        super.onDestroy()
    }
}
