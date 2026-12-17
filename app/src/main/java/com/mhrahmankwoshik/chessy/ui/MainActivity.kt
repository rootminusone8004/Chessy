package com.mhrahmankwoshik.chessy.ui

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mhrahmankwoshik.chessy.R
import com.mhrahmankwoshik.chessy.data.model.GameStatus
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.databinding.ActivityMainBinding
import com.mhrahmankwoshik.chessy.engine.EngineCheckStatus
import com.mhrahmankwoshik.chessy.review.MoveClassification
import com.mhrahmankwoshik.chessy.ui.dialog.ChooseSideBottomSheet
import com.mhrahmankwoshik.chessy.ui.dialog.CustomPositionBottomSheet
import com.mhrahmankwoshik.chessy.ui.dialog.GameOverDialog
import com.mhrahmankwoshik.chessy.ui.dialog.GameSettingsBottomSheet
import com.mhrahmankwoshik.chessy.ui.dialog.ManualEngineConfigBottomSheet
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.ui.dialog.OpeningsBottomSheet
import com.mhrahmankwoshik.chessy.ui.dialog.PawnPromotionDialog
import com.mhrahmankwoshik.chessy.ui.dialog.TermuxSetupBottomSheet
import com.mhrahmankwoshik.chessy.util.PreferencesManager
import com.mhrahmankwoshik.chessy.util.TermuxUtils
import com.mhrahmankwoshik.chessy.viewmodel.ChessViewModel

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: ChessViewModel by viewModels()
    private val moveHistoryAdapter = MoveHistoryAdapter()
    private var activeManualConfigSheet: ManualEngineConfigBottomSheet? = null

    // Storage file picker for locating engine in phone storage
    private val filePickerLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "stockfish"
            // Auto-translate to common Termux storage symlink
            val resolvedTermuxPath = "~/storage/shared/$fileName"
            Toast.makeText(this, "Selected: $fileName", Toast.LENGTH_SHORT).show()
            activeManualConfigSheet?.setPathFromFile(resolvedTermuxPath)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Don't let the screen dim or lock while the board is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setupRecyclerView()
        setupBoardListeners()
        setupButtons()
        setupPrerequisiteOverlay()
        observeViewModel()
        // A saved instance state means Android closed the app in the background and is
        // bringing it back: the game carries on by itself. A fresh start asks first.
        viewModel.onScreenOpened(restoredBySystem = savedInstanceState != null)
    }

    private var activeSavedGameDialog: androidx.appcompat.app.AlertDialog? = null

    /** Asks whether to go on with the game left unfinished when the app was closed. */
    private fun showSavedGameOffer(saved: PreferencesManager.SavedGame) {
        if (activeSavedGameDialog?.isShowing == true) return
        val side = if (saved.playerColor == PieceColor.WHITE) "White" else "Black"
        val plies = saved.movesUci.size
        val progress = when (plies) {
            0 -> "No moves were played yet"
            1 -> "1 move was played"
            else -> "$plies moves were played"
        }
        val from = if (saved.startFen != null) " from a custom position" else ""
        activeSavedGameDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Continue your last game?")
            .setMessage("You were playing $side$from. $progress.\n\nContinue from where you left off, or start a new game?")
            .setCancelable(false)
            .setPositiveButton("Continue") { _, _ -> viewModel.continueSavedGame() }
            .setNegativeButton("New Game") { _, _ -> viewModel.discardSavedGame() }
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (!viewModel.prefs.isManuallyVerified) {
            viewModel.checkTermuxEngineRequirement()
        }
    }

    private fun setupRecyclerView() {
        binding.rvMoveHistory.apply {
            adapter = moveHistoryAdapter
            layoutManager = LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
        }
    }

    private fun setupBoardListeners() {
        binding.chessBoardView.onSquareSelectedListener = { square ->
            val legalMoves = viewModel.getLegalMovesForSquare(square)
            binding.chessBoardView.legalMoves = legalMoves
        }

        binding.chessBoardView.onMoveAttemptListener = { from, to ->
            binding.chessBoardView.selectedSquare = null
            binding.chessBoardView.legalMoves = emptyList()
            viewModel.attemptMove(from, to)
        }
    }

    private fun setupButtons() {
        binding.btnNewGame.setOnClickListener {
            showChooseSideDialog()
        }

        binding.btnSideSelector.setOnClickListener {
            showChooseSideDialog()
        }

        binding.layoutBottomPlayer.setOnClickListener {
            showChooseSideDialog()
        }

        binding.btnUndo.setOnClickListener {
            viewModel.undoMove()
        }

        binding.btnDifferentMove.setOnClickListener {
            viewModel.requestDifferentEngineMove()
        }
        androidx.appcompat.widget.TooltipCompat.setTooltipText(
            binding.btnDifferentMove,
            getString(R.string.tooltip_different_move)
        )

        binding.btnMoveForEngine.setOnClickListener {
            viewModel.toggleManualEngineMove()
        }
        androidx.appcompat.widget.TooltipCompat.setTooltipText(
            binding.btnMoveForEngine,
            getString(R.string.tooltip_move_for_stockfish)
        )

        // Rarely needed, so it lives behind a tap on the engine's card rather than in the toolbar.
        binding.layoutTopPlayer.setOnClickListener {
            showReviewerMoveDialog()
        }

        binding.btnFlipBoard.setOnClickListener {
            viewModel.flipBoard()
        }

        binding.btnResign.setOnClickListener {
            showResignConfirmation()
        }

        binding.btnSharePgn.setOnClickListener {
            showCopyOptions()
        }

        binding.btnManualLocateTop.setOnClickListener {
            openManualEngineConfig()
        }

        binding.btnTermuxSetup.setOnClickListener {
            TermuxSetupBottomSheet().show(supportFragmentManager, TermuxSetupBottomSheet.TAG)
        }

        binding.btnSettings.setOnClickListener {
            GameSettingsBottomSheet { colorChanged ->
                viewModel.refreshEvalSettings()
                if (colorChanged) {
                    viewModel.startNewGame()
                }
            }.show(supportFragmentManager, GameSettingsBottomSheet.TAG)
        }

        binding.btnOpeningsBook.setOnClickListener {
            showOpeningsDialog()
        }

        binding.layoutOpeningBanner.setOnClickListener {
            showOpeningsDialog()
        }
    }

    private fun setupPrerequisiteOverlay() {
        binding.tvDirectSocketCommand.text = "socat TCP-LISTEN:${viewModel.prefs.socketPort},reuseaddr,fork EXEC:stockfish"
        binding.tvDirectInstallCommand.text = TermuxUtils.INSTALL_COMMAND

        binding.btnCopySocketCommand.setOnClickListener {
            TermuxUtils.copyToClipboard(this, "Termux Live Socket Command", binding.tvDirectSocketCommand.text.toString())
        }

        binding.btnCopyInstallCommandOverlay.setOnClickListener {
            TermuxUtils.copyToClipboard(this, "Termux Install Command", binding.tvDirectInstallCommand.text.toString())
        }

        binding.btnLocateManually.setOnClickListener {
            openManualEngineConfig()
        }

        binding.btnVerifyEngine.setOnClickListener {
            Toast.makeText(this, "Checking localhost Stockfish bridge on port ${viewModel.prefs.socketPort}…", Toast.LENGTH_SHORT).show()
            viewModel.checkTermuxEngineRequirement()
        }

        binding.btnProceedAnyway.setOnClickListener {
            viewModel.prefs.isManuallyVerified = true
            Toast.makeText(this, "Engine confirmed! Starting game…", Toast.LENGTH_SHORT).show()
            viewModel.checkTermuxEngineRequirement()
        }
    }

    private fun openManualEngineConfig() {
        val sheet = ManualEngineConfigBottomSheet(
            onPickFileRequested = {
                filePickerLauncher.launch("*/*")
            },
            onEngineSaved = {
                viewModel.checkTermuxEngineRequirement()
            }
        )
        activeManualConfigSheet = sheet
        sheet.show(supportFragmentManager, ManualEngineConfigBottomSheet.TAG)
    }

    private fun observeViewModel() {
        viewModel.board.observe(this) { board ->
            binding.chessBoardView.board = board
        }

        viewModel.lastMove.observe(this) { move ->
            binding.chessBoardView.lastMove = move
        }

        viewModel.isLastMoveBookMove.observe(this) { isBookMove ->
            binding.chessBoardView.isLastMoveBookMove = isBookMove
        }

        viewModel.isKingInCheck.observe(this) { inCheck ->
            binding.chessBoardView.isKingInCheck = inCheck
        }

        viewModel.checkKingSquare.observe(this) { square ->
            binding.chessBoardView.checkKingSquare = square
        }

        viewModel.isBoardFlipped.observe(this) { flipped ->
            binding.chessBoardView.isFlipped = flipped
            binding.evalBarView.isFlipped = flipped
            updatePlayerLabels(flipped)
        }

        viewModel.evaluation.observe(this) { eval ->
            binding.evalBarView.evaluation = eval
            binding.evalBarView.contentDescription = eval?.let {
                getString(R.string.eval_bar_description) + " " + it.label
            } ?: getString(R.string.eval_bar_description)
        }

        viewModel.lastMoveClassification.observe(this) { labelled ->
            binding.chessBoardView.lastMoveClassification = labelled?.second
            val view = binding.tvLastMoveClassification
            if (labelled == null) {
                view.visibility = View.GONE
            } else {
                val (san, classification) = labelled
                view.visibility = View.VISIBLE
                view.text = describeClassification(san, classification)
                view.setTextColor(classification.color)
            }
        }

        viewModel.isEvalUnavailable.observe(this) { unavailable ->
            binding.evalBarView.isUnavailable = unavailable
        }

        viewModel.isEvalBarEnabled.observe(this) { enabled ->
            binding.evalBarView.visibility = if (enabled) View.VISIBLE else View.GONE
        }

        viewModel.moveRecords.observe(this) { records ->
            moveHistoryAdapter.submitList(records) {
                if (records.isNotEmpty()) {
                    binding.rvMoveHistory.smoothScrollToPosition(records.size - 1)
                }
            }
        }

        viewModel.isEngineThinking.observe(this) { thinking ->
            binding.pbEngineThinking.visibility = if (thinking) View.VISIBLE else View.GONE
            binding.btnUndo.isEnabled = !thinking
            val canRequest = !thinking && (viewModel.canRequestDifferentMove.value ?: false)
            binding.btnDifferentMove.isEnabled = canRequest
            binding.btnDifferentMove.alpha = if (canRequest) 1.0f else 0.35f
            binding.btnNewGame.isEnabled = !thinking
            binding.chessBoardView.isEnabled = !thinking
            if (thinking) {
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card_active)
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
            }
        }

        viewModel.canRequestDifferentMove.observe(this) { canRequest ->
            val enabled = canRequest && (viewModel.isEngineThinking.value != true)
            binding.btnDifferentMove.isEnabled = enabled
            binding.btnDifferentMove.alpha = if (enabled) 1.0f else 0.35f
        }

        viewModel.isManualEngineMoveMode.observe(this) { isManual ->
            if (isManual) {
                binding.btnMoveForEngine.setColorFilter(getColor(R.color.primaryOrange))
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card_active)
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.tvGameTurnStatus.text = getString(R.string.action_move_for_stockfish)
                binding.tvGameTurnStatus.setTextColor(getColor(R.color.primaryOrange))
            } else {
                binding.btnMoveForEngine.setColorFilter(getColor(R.color.white))
                if (viewModel.isEngineThinking.value != true) {
                    viewModel.gameStatus.value?.let { updateGameStatusUi(it) }
                }
            }
        }

        viewModel.canMoveForEngine.observe(this) { canMove ->
            binding.btnMoveForEngine.isEnabled = canMove
            binding.btnMoveForEngine.alpha = if (canMove) 1.0f else 0.35f
        }

        viewModel.userFeedbackMessage.observe(this) { message ->
            if (!message.isNullOrBlank()) {
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                viewModel.clearUserFeedbackMessage()
            }
        }

        viewModel.engineStatusText.observe(this) { statusText ->
            binding.tvEngineStatus.text = statusText
        }

        viewModel.gameStatus.observe(this) { status ->
            updateGameStatusUi(status)
        }

        viewModel.savedGameOffer.observe(this) { saved ->
            if (saved != null) showSavedGameOffer(saved)
        }

        viewModel.engineCheckStatus.observe(this) { checkStatus ->
            handleEngineCheckStatus(checkStatus)
        }

        viewModel.engineMissingError.observe(this) { errorMsg ->
            if (errorMsg != null) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Termux Engine Notice")
                    .setMessage(errorMsg)
                    .setPositiveButton("Locate Engine") { _, _ ->
                        openManualEngineConfig()
                    }
                    .setNeutralButton("Open Termux") { _, _ ->
                        TermuxUtils.openTermux(this)
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }

        viewModel.pendingPromotion.observe(this) { pending ->
            if (pending != null) {
                val piece = viewModel.board.value?.getPiece(pending.first)
                val color = piece?.color ?: PieceColor.WHITE
                val dialog = PawnPromotionDialog(
                    context = this,
                    color = color,
                    onCancel = { viewModel.cancelPromotion() }
                ) { chosenType ->
                    viewModel.confirmPromotion(chosenType)
                }
                dialog.show()
            }
        }

        viewModel.currentOpening.observe(this) { opening ->
            if (opening != null) {
                binding.layoutOpeningBanner.visibility = View.VISIBLE
                binding.tvCurrentOpeningEco.text = opening.eco
                binding.tvCurrentOpeningName.text = opening.name
            } else {
                binding.layoutOpeningBanner.visibility = View.GONE
            }
        }
    }

    private fun describeClassification(san: String, classification: MoveClassification): String {
        val phrase = when (classification) {
            MoveClassification.BRILLIANT -> "is brilliant"
            MoveClassification.GREAT -> "is a great move"
            MoveClassification.BEST -> "is best"
            MoveClassification.EXCELLENT -> "is excellent"
            MoveClassification.GOOD -> "is good"
            MoveClassification.BOOK -> "is a book move"
            MoveClassification.INACCURACY -> "is an inaccuracy"
            MoveClassification.MISTAKE -> "is a mistake"
            MoveClassification.MISS -> "is a miss"
            MoveClassification.BLUNDER -> "is a blunder"
        }
        return "$san $phrase ${classification.symbol}".trimEnd()
    }

    private fun handleEngineCheckStatus(status: EngineCheckStatus) {
        when (status) {
            is EngineCheckStatus.Ready -> {
                binding.layoutEngineMissingOverlay.visibility = View.GONE
                binding.layoutGameContainer.visibility = View.VISIBLE
            }
            is EngineCheckStatus.TermuxAppMissing -> {
                binding.layoutGameContainer.visibility = View.GONE
                binding.layoutEngineMissingOverlay.visibility = View.VISIBLE
                binding.tvMissingTitle.text = "Termux App Required"
                binding.tvMissingMessage.text = "Chessy strictly relies on the Stockfish chess engine in Termux. The Termux app is not currently installed. Please install Termux from F-Droid to play."
                binding.btnInstallOrOpenTermux.text = "Install Termux"
                binding.btnInstallOrOpenTermux.setOnClickListener {
                    TermuxUtils.openOrInstallTermux(this)
                }
                binding.tvOverlayErrorLog.visibility = View.GONE
            }
            is EngineCheckStatus.StockfishNotResponding -> {
                binding.layoutGameContainer.visibility = View.GONE
                binding.layoutEngineMissingOverlay.visibility = View.VISIBLE
                binding.tvMissingTitle.text = "Connect Chessy to Termux"
                binding.tvMissingMessage.text = "Stockfish socket bridge is not reachable on localhost port ${viewModel.prefs.socketPort}. Run the command in Termux to start the bridge, or tap 'I\\'ve Installed It' if ready."
                binding.tvDirectSocketCommand.text = "socat TCP-LISTEN:${viewModel.prefs.socketPort},reuseaddr,fork EXEC:stockfish"
                binding.tvDirectInstallCommand.text = TermuxUtils.INSTALL_COMMAND
                binding.btnInstallOrOpenTermux.text = "Open Termux"
                binding.btnInstallOrOpenTermux.setOnClickListener {
                    TermuxUtils.openTermux(this)
                }

                val socketError = status.socketError
                if (!socketError.isNullOrBlank()) {
                    binding.tvOverlayErrorLog.visibility = View.VISIBLE
                    binding.tvOverlayErrorLog.text = "Bridge status: $socketError (Port: ${viewModel.prefs.socketPort})"
                } else {
                    binding.tvOverlayErrorLog.visibility = View.GONE
                }
            }
        }
    }

    private fun updatePlayerLabels(flipped: Boolean) {
        val playerColor = viewModel.prefs.playerColor
        val isPlayerWhite = playerColor == PieceColor.WHITE

        if (isPlayerWhite) {
            binding.ivPlayerIcon.setImageResource(R.drawable.ic_chess_wn)
            binding.tvPlayerName.text = "You (White)"
            binding.ivOpponentIcon.setImageResource(R.drawable.ic_chess_bn)
            binding.tvOpponentName.text = "Stockfish (Black)"
            binding.btnSideSelector.text = "White"
            binding.btnSideSelector.setIconResource(R.drawable.ic_chess_wn)
        } else {
            binding.ivPlayerIcon.setImageResource(R.drawable.ic_chess_bn)
            binding.tvPlayerName.text = "You (Black)"
            binding.ivOpponentIcon.setImageResource(R.drawable.ic_chess_wn)
            binding.tvOpponentName.text = "Stockfish (White)"
            binding.btnSideSelector.text = "Black"
            binding.btnSideSelector.setIconResource(R.drawable.ic_chess_bn)
        }
    }

    private fun updateGameStatusUi(status: GameStatus) {
        val board = viewModel.board.value ?: return
        val isPlayerTurn = (board.activeColor == viewModel.prefs.playerColor)

        when (status) {
            GameStatus.ACTIVE -> {
                if (isPlayerTurn) {
                    val checkPrefix = if (viewModel.isKingInCheck.value == true) "Check! " else ""
                    binding.tvGameTurnStatus.text = "${checkPrefix}Your Turn"
                    binding.tvGameTurnStatus.setTextColor(getColor(R.color.primaryOrange))
                    binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card_active)
                    binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                } else {
                    if (viewModel.isManualEngineMoveMode.value == true) {
                        binding.tvGameTurnStatus.text = getString(R.string.action_move_for_stockfish)
                        binding.tvGameTurnStatus.setTextColor(getColor(R.color.primaryOrange))
                    } else {
                        binding.tvGameTurnStatus.text = "Stockfish's Turn"
                        binding.tvGameTurnStatus.setTextColor(getColor(R.color.textSecondary))
                    }
                    binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card_active)
                    binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                }
            }
            GameStatus.CHECKMATE -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                val won = !isPlayerTurn
                val message = if (won) getString(R.string.status_checkmate_win) else getString(R.string.status_checkmate_loss)
                binding.tvGameTurnStatus.text = message
                showGameOverDialog(message)
            }
            GameStatus.STALEMATE -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                val message = getString(R.string.status_stalemate)
                binding.tvGameTurnStatus.text = message
                showGameOverDialog(message)
            }
            GameStatus.DRAW_INSUFFICIENT_MATERIAL -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                val message = getString(R.string.status_draw_insufficient)
                binding.tvGameTurnStatus.text = message
                showGameOverDialog(message)
            }
            GameStatus.DRAW_FIFTY_MOVES -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                val message = getString(R.string.status_draw_50_moves)
                binding.tvGameTurnStatus.text = message
                showGameOverDialog(message)
            }
            GameStatus.RESIGNED -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                val message = getString(R.string.status_resigned)
                binding.tvGameTurnStatus.text = message
                showGameOverDialog(message)
            }
            else -> {
                binding.layoutBottomPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
                binding.layoutTopPlayer.setBackgroundResource(R.drawable.bg_rounded_card)
            }
        }
    }

    private var activeGameOverDialog: GameOverDialog? = null

    private fun showGameOverDialog(message: String) {
        // Only once per game ending: this is reached on every status re-render
        if (!viewModel.consumeGameOverDialog()) return
        if (activeGameOverDialog?.isShowing == true) {
            activeGameOverDialog?.dismiss()
        }
        activeGameOverDialog = GameOverDialog(
            context = this,
            message = message,
            onCopyPgn = {
                TermuxUtils.copyToClipboard(this, "Game PGN", viewModel.getPgn())
            },
            onNewGame = {
                showChooseSideDialog()
            }
        ).also { it.show() }
    }

    private fun showChooseSideDialog() {
        val isGameInProgress = (viewModel.gameStatus.value == GameStatus.ACTIVE) && (viewModel.moveRecords.value?.isNotEmpty() == true)
        ChooseSideBottomSheet(
            isGameInProgress = isGameInProgress,
            onCustomPosition = { showCustomPositionDialog() }
        ) { chosenColor ->
            viewModel.startNewGame(chosenColor)
        }.show(supportFragmentManager, ChooseSideBottomSheet.TAG)
    }

    private fun showCustomPositionDialog() {
        CustomPositionBottomSheet(
            currentFen = viewModel.getFen(),
            defaultColor = viewModel.prefs.playerColor
        ) { fen, chosenColor ->
            viewModel.startNewGame(chosenColor, startFen = fen)
        }.show(supportFragmentManager, CustomPositionBottomSheet.TAG)
    }

    /** Offers to let the reviewer engine (eval bridge) play Stockfish's move. */
    private fun showReviewerMoveDialog() {
        val port = viewModel.prefs.evalPort
        val message = when (val situation = viewModel.reviewerMoveSituation()) {
            null -> {
                Toast.makeText(this, "No Stockfish move for the reviewer engine to play right now", Toast.LENGTH_SHORT).show()
                return
            }
            is ChessViewModel.ReviewerMoveSituation.ReplaceLastMove ->
                "Stockfish's last move, ${situation.san}, will be taken back, and the reviewer engine " +
                    "(port $port) will play instead.\n\nIf the reviewer engine can't be reached, ${situation.san} is kept."
            ChessViewModel.ReviewerMoveSituation.PlayNow ->
                "The reviewer engine (port $port) will play Stockfish's move" +
                    (if (viewModel.isEngineThinking.value == true) ", stopping Stockfish's search." else ".") +
                    "\n\nIf the reviewer engine can't be reached, Stockfish plays as usual."
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.reviewer_move_title)
            .setMessage(message)
            .setPositiveButton(R.string.reviewer_move_confirm) { _, _ ->
                viewModel.requestReviewerEngineMove()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showResignConfirmation() {
        if (viewModel.gameStatus.value != GameStatus.ACTIVE) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_resign)
            .setMessage("Are you sure you want to resign this game?")
            .setPositiveButton("Resign") { _, _ ->
                viewModel.resign()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showOpeningsDialog() {
        OpeningsBottomSheet { opening ->
            val playerColor = if (opening.targetColor == PieceColor.WHITE) PieceColor.BLACK else PieceColor.WHITE
            val playerSide = if (playerColor == PieceColor.WHITE) "White" else "Black"
            val engineSide = if (opening.targetColor == PieceColor.WHITE) "White" else "Black"

            val options = arrayOf(
                "Start from Move 1 (Stockfish plays this line)",
                "Jump to Gambit Position (Face ${opening.name})"
            )

            MaterialAlertDialogBuilder(this)
                .setTitle("Face ${opening.name}")
                .setMessage("Stockfish will play as $engineSide (${opening.name}).\nYou will play as $playerSide.\n\nChoose starting mode:")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            viewModel.startNewGame(
                                playerColor = playerColor,
                                lockedOpening = opening
                            )
                            Toast.makeText(this, "Facing Stockfish's ${opening.name} from Move 1", Toast.LENGTH_SHORT).show()
                        }
                        1 -> {
                            viewModel.startNewGame(
                                playerColor = playerColor,
                                initialOpening = opening
                            )
                            Toast.makeText(this, "Facing Stockfish's ${opening.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }.show(supportFragmentManager, OpeningsBottomSheet.TAG)
    }

    private fun showCopyOptions() {
        val options = arrayOf("Copy PGN Notation", "Copy FEN Position")
        MaterialAlertDialogBuilder(this)
            .setTitle("Export Game")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> TermuxUtils.copyToClipboard(this, "PGN", viewModel.getPgn())
                    1 -> TermuxUtils.copyToClipboard(this, "FEN", viewModel.getFen())
                }
            }
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        activeGameOverDialog?.dismiss()
        activeGameOverDialog = null
        activeSavedGameDialog?.dismiss()
        activeSavedGameDialog = null
    }
}
