package com.mhrahmankwoshik.chessy.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.view.MotionEvent
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mhrahmankwoshik.chessy.R
import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.Square
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.databinding.ActivityScanBoardBinding
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.scan.BoardDetector
import com.mhrahmankwoshik.chessy.scan.BoardFinder
import com.mhrahmankwoshik.chessy.scan.BoardScanner
import com.mhrahmankwoshik.chessy.scan.Perspective
import com.mhrahmankwoshik.chessy.scan.PieceStyle
import com.mhrahmankwoshik.chessy.scan.Pt
import com.mhrahmankwoshik.chessy.scan.ScanImage
import com.mhrahmankwoshik.chessy.util.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Reads a position from a photo of a screen or a screenshot showing a lichess or chess.com
 * board in its default theme, the way a document scanner reads a page: the board is found
 * automatically (live in the camera preview, then again in the picture taken), straightened,
 * its lighting evened out, and its squares read. Each site's pieces are learned once from a picture of its
 * starting position. Returns the position's FEN in [EXTRA_FEN].
 */
class ScanBoardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScanBoardBinding
    private lateinit var prefs: PreferencesManager

    private var image: ScanImage? = null
    private var pieces: Array<Array<Piece?>>? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    /** Runs live board detection on camera frames, one at a time. */
    private var analysisExecutor: ExecutorService? = null

    /** The board found in the latest camera frame, as fractions of the frame; null if none. */
    @Volatile
    private var liveBoard: List<Pt>? = null

    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else showStatus("Chessy needs the camera to photograph the board. You can pick a screenshot instead.")
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScanBoardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PreferencesManager(this)

        binding.btnBack.setOnClickListener { finish() }
        binding.toggleSite.check(if (prefs.scanSite == SITE_CHESSCOM) R.id.btnSiteChessCom else R.id.btnSiteLichess)
        binding.toggleSite.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            prefs.scanSite = if (checkedId == R.id.btnSiteChessCom) SITE_CHESSCOM else SITE_LICHESS
            updateStatus()
        }

        binding.btnTakePhoto.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                openCamera()
            } else {
                requestCamera.launch(Manifest.permission.CAMERA)
            }
        }
        binding.btnCapture.setOnClickListener { capture() }
        binding.sliderExposure.addOnChangeListener { _, value, fromUser ->
            if (fromUser) camera?.cameraControl?.setExposureCompensationIndex(value.toInt())
        }
        binding.btnCancelCamera.setOnClickListener { showStep(Step.CORNERS) }
        setUpTapToFocus()
        binding.btnPickImage.setOnClickListener { pickImage.launch("image/*") }
        binding.btnLearnPieces.setOnClickListener { learnPieces() }
        binding.btnReadPosition.setOnClickListener { readPosition() }

        binding.resultBoard.isEnabled = false
        binding.toggleResultView.check(R.id.btnShowPosition)
        binding.toggleResultView.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val scan = checkedId == R.id.btnShowScan
            binding.resultScan.visibility = if (scan) View.VISIBLE else View.INVISIBLE
            binding.resultBoard.visibility = if (scan) View.INVISIBLE else View.VISIBLE
        }
        binding.switchBlackAtBottom.setOnCheckedChangeListener { _, _ -> showResultBoard() }
        binding.btnSwapColors.addOnCheckedChangeListener { _, swapping ->
            binding.resultBoard.isEnabled = swapping
            binding.btnSwapColors.text = if (swapping) "Done Swapping" else "Swap Colors"
            if (swapping) {
                // Swapping is done on the position, not the picture
                binding.toggleResultView.check(R.id.btnShowPosition)
                showStatus("Tap any piece whose color is wrong to swap it between white and black.")
            } else {
                showResultBoard()
            }
        }
        binding.resultBoard.onSquareTapListener = ::swapColorAt
        binding.btnAdjustCorners.setOnClickListener { showStep(Step.CORNERS) }
        binding.btnUsePosition.setOnClickListener { usePosition() }

        updateStatus()
    }

    private fun site() = if (binding.toggleSite.checkedButtonId == R.id.btnSiteChessCom) SITE_CHESSCOM else SITE_LICHESS
    private fun siteName() = if (site() == SITE_CHESSCOM) "Chess.com" else "Lichess"
    private fun styleFile() = File(filesDir, "scan_styles/${site()}.bin")

    private fun loadStyle(): PieceStyle? = runCatching { styleFile().inputStream().use(PieceStyle::read) }.getOrNull()

    private fun updateStatus() {
        val learned = styleFile().exists()
        val hasImage = image != null
        binding.btnLearnPieces.isEnabled = hasImage
        binding.btnReadPosition.isEnabled = hasImage && learned
        showStatus(
            when {
                !learned -> "${siteName()} pieces aren't learned yet. Take a photo or screenshot of " +
                    "${siteName()}'s starting position, check the corners, then tap Learn Pieces."
                !hasImage -> "Take a photo of the screen or pick a screenshot."
                else -> "Drag the four corners onto the board's corners until the grid lines up " +
                    "with the squares, then tap Read Position."
            }
        )
    }

    private fun showStatus(text: String) {
        binding.tvScanStatus.text = text
    }

    private enum class Step { CORNERS, CAMERA, RESULT }

    private fun showStep(step: Step) {
        binding.cornerStep.visibility = if (step == Step.CORNERS) View.VISIBLE else View.GONE
        binding.cameraStep.visibility = if (step == Step.CAMERA) View.VISIBLE else View.GONE
        binding.resultStep.visibility = if (step == Step.RESULT) View.VISIBLE else View.GONE
        binding.toggleSite.isEnabled = step != Step.CAMERA
        if (step != Step.CAMERA) closeCamera()
        if (step == Step.CORNERS) updateStatus()
    }

    // region Camera

    private fun openCamera() {
        showStep(Step.CAMERA)
        liveBoard = null
        binding.boardGuide.detected = null
        showStatus(SEARCHING)
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull()
            if (provider == null || binding.cameraStep.visibility != View.VISIBLE) return@addListener
            cameraProvider = provider
            // The view port is known once the preview is laid out
            binding.cameraPreview.post { bindCamera(provider) }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(provider: ProcessCameraProvider) {
        val viewPort = binding.cameraPreview.viewPort ?: return
        // Plenty for reading 64 squares, without decoding a full 12+ MP picture
        val resolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(2048, 1536), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            )
            .build()
        val preview = Preview.Builder().setResolutionSelector(resolution).build().also {
            it.setSurfaceProvider(binding.cameraPreview.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(resolution)
            .build()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    )
                    .build()
            )
            .build()
        val executor = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }
        analysis.setAnalyzer(executor, ::findBoardLive)
        // Sharing the preview's view port makes the captured picture's and frames' crops match
        // what's on screen
        try {
            provider.unbindAll()
            camera = try {
                val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(capture).addUseCase(analysis)
                    .setViewPort(viewPort).build()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
            } catch (e: IllegalArgumentException) {
                // A camera that can't stream frames for analysis alongside: capture without the live outline
                provider.unbindAll()
                val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(capture).setViewPort(viewPort).build()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
            }
            imageCapture = capture
            setUpExposure()
        } catch (e: Exception) {
            showStatus("Couldn't start the camera: ${e.message}")
        }
    }

    /** Looks for the board in a camera frame and shows its outline over the preview. */
    private fun findBoardLive(frame: ImageProxy) {
        val found = frame.use {
            val plane = it.planes[0]
            val buffer = plane.buffer
            val data = ByteArray(buffer.remaining()).also(buffer::get)
            val crop = it.cropRect
            val luma = BoardDetector.Luma.fromPlane(
                data, plane.rowStride, crop.left, crop.top, crop.width(), crop.height(),
                it.imageInfo.rotationDegrees, BoardDetector.WORK_LIVE
            )
            BoardDetector.detect(luma, work = BoardDetector.WORK_LIVE)
                ?.takeIf { r -> r.confidence >= BoardDetector.CONFIDENT }
                ?.corners?.map { p -> Pt(p.x / luma.width, p.y / luma.height) }
        }
        liveBoard = found
        runOnUiThread {
            if (binding.cameraStep.visibility != View.VISIBLE) return@runOnUiThread
            val w = binding.boardGuide.width.toDouble()
            val h = binding.boardGuide.height.toDouble()
            binding.boardGuide.detected = found?.map { Pt(it.x * w, it.y * h) }
            showStatus(if (found != null) FOUND else SEARCHING)
        }
    }

    /**
     * A lit screen in a dimmer room fools auto-exposure into brightening the picture until white
     * pieces on light squares wash out. So exposure is metered on the board (the guide square)
     * and starts [DEFAULT_EXPOSURE_EV] darker; the Brightness slider adjusts from there.
     */
    private fun setUpExposure() {
        val cam = camera ?: return
        val state = cam.cameraInfo.exposureState
        if (!state.isExposureCompensationSupported) {
            binding.exposureRow.visibility = View.GONE
        } else {
            val range = state.exposureCompensationRange
            val step = state.exposureCompensationStep.toFloat()
            val start = if (step > 0) (DEFAULT_EXPOSURE_EV / step).toInt() else 0
            val index = start.coerceIn(range.lower, range.upper)
            binding.exposureRow.visibility = View.VISIBLE
            binding.sliderExposure.valueFrom = range.lower.toFloat()
            binding.sliderExposure.valueTo = range.upper.toFloat()
            binding.sliderExposure.value = index.toFloat()
            cam.cameraControl.setExposureCompensationIndex(index)
        }
        // Metering asked for while the camera is still starting can be dropped: ask again once it runs
        val guide = binding.boardGuide.guideRect
        val meterOnBoard = { meterOn(guide.centerX(), guide.centerY(), guide.width() / binding.boardGuide.width) }
        meterOnBoard()
        binding.cameraPreview.postDelayed({ if (camera === cam) meterOnBoard() }, 800)
    }

    /** Focuses, exposes and white-balances on the area around (x, y), and keeps it that way. */
    private fun meterOn(x: Float, y: Float, size: Float) {
        val point = binding.cameraPreview.meteringPointFactory.createPoint(x, y, size.coerceIn(0.05f, 1f))
        camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(
                point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
            ).disableAutoCancel().build()
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setUpTapToFocus() {
        binding.boardGuide.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) meterOn(event.x, event.y, 0.25f)
            true
        }
    }

    private fun capture() {
        val capture = imageCapture ?: return
        binding.btnCapture.isEnabled = false
        // Where the guide square sits, as fractions of the preview (= of the captured crop)
        val guide = binding.boardGuide.guideRect
        val w = binding.boardGuide.width.toFloat()
        val h = binding.boardGuide.height.toFloat()
        val fractions = listOf(
            guide.left / w to guide.top / h, guide.right / w to guide.top / h,
            guide.right / w to guide.bottom / h, guide.left / w to guide.bottom / h
        )
        lifecycleScope.launch {
            try {
                val live = liveBoard
                val proxy = takePicture(capture)
                showStatus("Finding the board…")
                val bitmap = withContext(Dispatchers.Default) { proxy.use(::uprightCrop) }
                fun toPicture(f: List<Pair<Float, Float>>) =
                    f.map { (fx, fy) -> Pt(fx * bitmap.width.toDouble(), fy * bitmap.height.toDouble()) }
                val guideCorners = toPicture(fractions)
                val liveCorners = live?.let { l -> toPicture(l.map { it.x.toFloat() to it.y.toFloat() }) }
                val scan = toScanImage(bitmap)
                val found = withContext(Dispatchers.Default) {
                    BoardDetector.detect(scan, listOfNotNull(liveCorners, guideCorners))
                }
                val confident = found != null && found.confidence >= BoardDetector.CONFIDENT
                showImage(bitmap, if (confident) found!!.corners else liveCorners ?: guideCorners, scan)
                showStatus(if (confident) FOUND_IN_PICTURE else NOT_FOUND)
            } catch (e: Exception) {
                showStatus("Couldn't take the picture: ${e.message}")
            } finally {
                binding.btnCapture.isEnabled = true
            }
        }
    }

    private suspend fun takePicture(capture: ImageCapture): ImageProxy = suspendCancellableCoroutine { cont ->
        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                if (cont.isActive) cont.resume(image) else image.close()
            }

            override fun onError(exception: ImageCaptureException) {
                if (cont.isActive) cont.resumeWithException(exception)
            }
        })
    }

    /** The part of the picture that was on screen, upright, at most [MAX_SIDE] pixels a side. */
    private fun uprightCrop(image: ImageProxy): Bitmap {
        val full = image.toBitmap()
        val crop = image.cropRect
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(crop.width(), crop.height()))
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(image.imageInfo.rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
    }

    private fun closeCamera() {
        cameraProvider?.unbindAll()
        camera = null
        imageCapture = null
        liveBoard = null
        binding.boardGuide.detected = null
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor?.shutdown()
    }

    // endregion

    private fun showImage(bitmap: Bitmap, corners: List<Pt>, scan: ScanImage = toScanImage(bitmap)) {
        image = scan
        binding.cornerView.bitmap = bitmap
        binding.cornerView.corners = corners
        showStep(Step.CORNERS)
    }

    private fun loadImage(uri: Uri) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { runCatching { decode(uri) }.getOrNull() }
            if (bitmap == null) {
                showStatus("Couldn't open that picture.")
                return@launch
            }
            val scan = toScanImage(bitmap)
            showStatus("Finding the board…")
            // A screenshot in a site's default colors is found exactly by them; otherwise fit the grid
            val found = withContext(Dispatchers.Default) {
                BoardFinder.find(scan) ?: BoardDetector.detect(scan)
                    ?.takeIf { it.confidence >= BoardDetector.CONFIDENT }?.corners
            }
            showImage(bitmap, found ?: centeredSquare(scan), scan)
            showStatus(if (found != null) FOUND_IN_PICTURE else NOT_FOUND)
        }
    }

    /** Decodes [uri] at most [MAX_SIDE] pixels a side, upright as the camera's EXIF says. */
    private fun decode(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val rotation = contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (rotation == 0f) return decoded
        val matrix = Matrix().apply { postRotate(rotation) }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }

    private fun toScanImage(bitmap: Bitmap): ScanImage {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ScanImage(bitmap.width, bitmap.height, pixels)
    }

    private fun toBitmap(img: ScanImage): Bitmap =
        Bitmap.createBitmap(img.pixels, img.width, img.height, Bitmap.Config.ARGB_8888)

    /** First guess for a photo: a centered square covering most of the picture. */
    private fun centeredSquare(img: ScanImage): List<Pt> {
        val side = minOf(img.width, img.height) * 0.8
        val left = (img.width - side) / 2
        val top = (img.height - side) / 2
        return listOf(Pt(left, top), Pt(left + side, top), Pt(left + side, top + side), Pt(left, top + side))
    }

    private suspend fun straightenedBoard(): ScanImage? {
        val img = image ?: return null
        val corners = binding.cornerView.corners
        return withContext(Dispatchers.Default) { Perspective.warp(img, corners, BoardScanner.BOARD) }
    }

    private fun learnPieces() {
        lifecycleScope.launch {
            val board = straightenedBoard() ?: return@launch
            val style = withContext(Dispatchers.Default) { runCatching { BoardScanner.learnStyle(board) } }
            style.onSuccess { learned ->
                withContext(Dispatchers.IO) {
                    styleFile().parentFile?.mkdirs()
                    styleFile().outputStream().use(learned::write)
                }
                updateStatus()
                showStatus("${siteName()} pieces learned. Now take a photo or pick a screenshot of the position to read.")
            }.onFailure {
                showStatus(it.message ?: "Couldn't learn the pieces from this picture.")
            }
        }
    }

    private fun readPosition() {
        lifecycleScope.launch {
            val style = withContext(Dispatchers.IO) { loadStyle() }
            if (style == null) {
                updateStatus()
                return@launch
            }
            val board = straightenedBoard() ?: return@launch
            val (read, enhanced) = withContext(Dispatchers.Default) {
                BoardScanner.read(board, style) to toBitmap(BoardScanner.prepare(board))
            }
            pieces = read
            binding.resultScan.setImageBitmap(enhanced)
            binding.toggleResultView.check(R.id.btnShowPosition)
            binding.btnSwapColors.isChecked = false
            binding.switchBlackAtBottom.isChecked = BoardScanner.looksFlipped(read)
            showResultBoard()
            showStep(Step.RESULT)
        }
    }

    /** Turns the piece on [square] (as shown on the result board) to the other color. */
    private fun swapColorAt(square: Square) {
        val read = pieces ?: return
        // The inverse of how [BoardScanner.toFen] lays the picture's rows onto ranks
        val (row, file) = if (binding.switchBlackAtBottom.isChecked) square.rank to 7 - square.file
        else 7 - square.rank to square.file
        val piece = read[row][file] ?: return
        read[row][file] = Piece(piece.type, piece.color.opposite())
        showResultBoard(keepStatus = true)
    }

    private fun resultFen(): String? {
        val read = pieces ?: return null
        return BoardScanner.toFen(read, binding.switchBlackAtBottom.isChecked)
    }

    private fun showResultBoard(keepStatus: Boolean = false) {
        val fen = resultFen() ?: return
        binding.resultBoard.isFlipped = binding.switchBlackAtBottom.isChecked
        binding.resultBoard.board = ChessBoard().apply { loadFen(fen) }
        val kings = kingCounts()
        binding.btnUsePosition.isEnabled = kings == 1 to 1
        if (keepStatus && kings == 1 to 1) return
        showStatus(
            if (kings == 1 to 1) "Check the board below against your picture."
            else "Both kings must be found once each (found ${kings.first} white and ${kings.second} black). " +
                "Adjust the corners or take a sharper picture."
        )
    }

    /** How many white and black kings were read; the editor needs exactly one of each. */
    private fun kingCounts(): Pair<Int, Int> {
        val all = pieces?.flatten().orEmpty()
        return all.count { it == Piece(PieceType.KING, PieceColor.WHITE) } to
            all.count { it == Piece(PieceType.KING, PieceColor.BLACK) }
    }

    private fun usePosition() {
        val fen = resultFen() ?: return
        setResult(RESULT_OK, Intent().putExtra(EXTRA_FEN, fen))
        finish()
    }

    companion object {
        const val EXTRA_FEN = "fen"
        private const val SITE_LICHESS = "lichess"
        private const val SITE_CHESSCOM = "chesscom"
        private const val MAX_SIDE = 1600

        private const val SEARCHING = "Point the camera at the board, holding the phone straight in front of " +
            "the screen. If white pieces on light squares fade away, slide Brightness left."
        private const val FOUND = "Board found. Hold still and tap Capture."
        private const val FOUND_IN_PICTURE = "Board found. Check that the grid sits on the squares " +
            "(drag a corner if not), then tap Read Position or Learn Pieces."
        private const val NOT_FOUND = "Couldn't find the board by itself. Drag the four corners onto the " +
            "board's corners until the grid lines up with the squares."

        /** Starting exposure compensation, in EV, for photographing a screen. */
        private const val DEFAULT_EXPOSURE_EV = -1f
    }
}
