package com.mhrahmankwoshik.chessy.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mhrahmankwoshik.chessy.R
import com.mhrahmankwoshik.chessy.data.OpeningDatabase
import com.mhrahmankwoshik.chessy.data.OpeningFileManager
import com.mhrahmankwoshik.chessy.data.OpeningVariationParser
import com.mhrahmankwoshik.chessy.data.PositionIndex
import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.data.model.Square
import com.mhrahmankwoshik.chessy.databinding.ActivityTrainingBinding
import com.mhrahmankwoshik.chessy.databinding.DialogCreateRepertoireBinding
import com.mhrahmankwoshik.chessy.databinding.DialogTrainingFileViewBinding
import com.mhrahmankwoshik.chessy.game.ChessGame
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import com.mhrahmankwoshik.chessy.ui.dialog.PawnPromotionDialog
import com.mhrahmankwoshik.chessy.util.PreferencesManager
import com.mhrahmankwoshik.chessy.util.SoundPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TrainingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTrainingBinding
    private val moveHistoryAdapter = MoveHistoryAdapter()

    private var currentOpening: Opening? = null
    private var knownUciPaths = mutableListOf<List<String>>()
    private var positionIndex = PositionIndex.EMPTY

    private val chessGame = ChessGame(playerColor = PieceColor.WHITE)
    private var lastMoveWasAutoPlay = false
    private var isAutoPlaySuspendedAfterUndo = false
    private var autoPlayEnabled = true
    private var autoPlayJob: Job? = null
    private var pendingPromotion: Pair<Square, Square>? = null

    /** The file's `# Shows from:` moves, and the position they lead to; null when none. */
    private var namePoint: List<String>? = null
    private var namePointKey: String? = null

    private var pendingExportContent: String? = null
    private val exportFileLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        uri?.let { destUri ->
            val content = pendingExportContent ?: return@let
            try {
                OpeningFileManager.exportContentToUri(this, destUri, content)
                Toast.makeText(this, "File exported successfully!", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val EXTRA_OPENING_ID = "EXTRA_OPENING_ID"

        fun start(context: Context, openingId: String? = null) {
            val intent = Intent(context, TrainingActivity::class.java).apply {
                if (openingId != null) {
                    putExtra(EXTRA_OPENING_ID, openingId)
                }
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTrainingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Don't let the screen dim or lock while the board is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setupRecyclerView()
        setupBoardListeners()
        setupButtons()

        val openingId = intent.getStringExtra(EXTRA_OPENING_ID)
        val initialOpening = if (openingId != null) {
            OpeningDatabase.getOpeningById(openingId, this)
        } else null

        if (initialOpening != null) {
            loadOpening(initialOpening)
        } else {
            showCreateOpeningDialog()
        }
    }

    private fun setupRecyclerView() {
        binding.rvMoveHistory.apply {
            adapter = moveHistoryAdapter
            layoutManager = LinearLayoutManager(this@TrainingActivity, LinearLayoutManager.HORIZONTAL, false)
        }
    }

    private fun setupBoardListeners() {
        binding.chessBoardView.onSquareSelectedListener = { square ->
            val legalMoves = MoveGenerator.generateLegalMoves(chessGame.board)
                .filter { it.from == square }
            binding.chessBoardView.legalMoves = legalMoves
        }

        binding.chessBoardView.onMoveAttemptListener = { from, to ->
            binding.chessBoardView.selectedSquare = null
            binding.chessBoardView.legalMoves = emptyList()
            handleMoveAttempt(from, to)
        }
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnViewFile.setOnClickListener {
            showViewFileDialog()
        }

        binding.btnSwitchRepertoire.setOnClickListener {
            showSwitchOpeningDialog()
        }

        binding.btnUndo.setOnClickListener {
            undoMove()
        }

        binding.btnAutoPlay.setOnClickListener {
            autoPlayEnabled = !autoPlayEnabled
            if (autoPlayEnabled) {
                isAutoPlaySuspendedAfterUndo = false
                Toast.makeText(this, "Auto-play enabled", Toast.LENGTH_SHORT).show()
            } else {
                autoPlayJob?.cancel()
                Toast.makeText(this, "Auto-play paused (manual mode)", Toast.LENGTH_SHORT).show()
            }
            updateAutoPlayButtonState()
            updateStatusAndCheckAutoplay()
        }

        binding.btnFlipBoard.setOnClickListener {
            binding.chessBoardView.isFlipped = !binding.chessBoardView.isFlipped
            binding.chessBoardView.invalidate()
        }

        binding.btnResetLine.setOnClickListener {
            resetCurrentLine()
        }

        binding.btnSaveLine.setOnClickListener {
            saveCurrentLine()
        }

        binding.btnNameFromHere.setOnClickListener {
            setNamePointHere()
        }

        updateAutoPlayButtonState()
    }

    private fun updateAutoPlayButtonState() {
        if (autoPlayEnabled) {
            binding.btnAutoPlay.imageTintList = ContextCompat.getColorStateList(this, R.color.primaryOrange)
            binding.btnAutoPlay.contentDescription = "Auto-play: ON (Tap to pause)"
        } else {
            binding.btnAutoPlay.imageTintList = ContextCompat.getColorStateList(this, R.color.textSecondary)
            binding.btnAutoPlay.contentDescription = "Auto-play: OFF (Tap to enable)"
        }
    }

    private fun loadOpening(opening: Opening) {
        autoPlayJob?.cancel()
        currentOpening = opening

        // Update toolbar titles
        binding.tvTrainingTitle.text = opening.name
        val colorName = if (opening.targetColor == PieceColor.WHITE) "White" else "Black"
        val paths = OpeningFileManager.loadVariationPaths(this, opening)
        knownUciPaths = paths.toMutableList()
        positionIndex = PositionIndex.fromUciPaths(knownUciPaths)
        val lineCount = if (paths.size == 1 && paths[0].isEmpty()) 0 else paths.size
        binding.tvTrainingSubtitle.text = "$colorName • $lineCount variation line(s)"
        namePoint = OpeningFileManager.loadShowsFrom(this, opening)
        namePointKey = namePoint?.let { OpeningDatabase.positionAfter(it) }

        // Default board orientation to opening side (targetColor at bottom)
        binding.chessBoardView.isFlipped = (opening.targetColor == PieceColor.BLACK)

        resetCurrentLine()
    }

    private fun resetCurrentLine() {
        autoPlayJob?.cancel()
        chessGame.resetGame(newPlayerColor = PieceColor.WHITE)
        lastMoveWasAutoPlay = false
        isAutoPlaySuspendedAfterUndo = false
        pendingPromotion = null

        updateBoardView()
        updateStatusAndCheckAutoplay()
    }

    private fun handleMoveAttempt(from: Square, to: Square) {
        val piece = chessGame.board.getPiece(from) ?: return
        if (piece.color != chessGame.board.activeColor) return

        val isPawn = piece.type == PieceType.PAWN
        val isPromoRank = (piece.color == PieceColor.WHITE && to.rank == 7) ||
                (piece.color == PieceColor.BLACK && to.rank == 0)

        if (isPawn && isPromoRank) {
            val hasPromo = chessGame.getLegalMoves().any { it.from == from && it.to == to && it.promotion != null }
            if (hasPromo) {
                pendingPromotion = Pair(from, to)
                PawnPromotionDialog(this, piece.color) { promoType ->
                    confirmPromotion(promoType)
                }.show()
                return
            }
        }

        val move = Move(from = from, to = to)
        if (chessGame.makeMove(move)) {
            lastMoveWasAutoPlay = false
            onMoveExecuted(move)
        }
    }

    private fun confirmPromotion(promoType: PieceType) {
        val pending = pendingPromotion ?: return
        pendingPromotion = null
        val move = Move(from = pending.first, to = pending.second, promotion = promoType)
        if (chessGame.makeMove(move)) {
            lastMoveWasAutoPlay = false
            onMoveExecuted(move)
        }
    }

    private fun onMoveExecuted(move: Move) {
        isAutoPlaySuspendedAfterUndo = false
        if (move.capturedPiece != null) {
            SoundPlayer.playCapture()
        } else {
            SoundPlayer.playMove()
        }

        updateBoardView()
        updateStatusAndCheckAutoplay()
    }

    private fun updateBoardView() {
        binding.chessBoardView.board = chessGame.board.copy()
        binding.chessBoardView.lastMove = chessGame.lastMove
        val inCheck = MoveGenerator.isKingInCheck(chessGame.board, chessGame.board.activeColor)
        binding.chessBoardView.isKingInCheck = inCheck
        binding.chessBoardView.checkKingSquare = if (inCheck) chessGame.board.findKing(chessGame.board.activeColor) else null
        binding.chessBoardView.invalidate()

        moveHistoryAdapter.submitList(chessGame.getMoveRecords())
        binding.rvMoveHistory.scrollToPosition(maxOf(0, chessGame.getMoveRecords().size - 1))
    }

    private fun updateStatusAndCheckAutoplay() {
        val opening = currentOpening ?: return
        val activeColor = chessGame.board.activeColor
        val targetColor = opening.targetColor
        val historyUci = chessGame.getMoveHistoryUci()
        val currentPly = historyUci.size
        val moveNumber = (currentPly / 2) + 1

        binding.tvMoveCount.text = "Move $moveNumber (${currentPly} ply)"
        updateNamePoint()

        // Check matching variations in file
        val matchingPaths = knownUciPaths.filter { path ->
            path.size > currentPly && path.take(currentPly) == historyUci
        }
        // Transposition: move order not in file, but this board position is recorded
        val transposedCandidates = if (matchingPaths.isEmpty() && currentPly > 0) {
            positionIndex.candidateMoves(chessGame.board)
        } else emptyList()
        val isTransposition = transposedCandidates.isNotEmpty()
        val isExactEndOfKnownPath = knownUciPaths.any { it == historyUci && it.isNotEmpty() } ||
                (currentPly > 0 && matchingPaths.isEmpty() && !isTransposition &&
                        positionIndex.isKnown(chessGame.board))

        // Available candidate moves at this position
        val candidateMovesUci = if (isTransposition) {
            transposedCandidates
        } else {
            matchingPaths.map { it[currentPly] }.distinct()
        }
        val knownLineCount = if (isTransposition) {
            positionIndex.continuationsFrom(chessGame.board).size
        } else matchingPaths.size

        // Turn indicator
        val activeColorName = if (activeColor == PieceColor.WHITE) "White" else "Black"
        val isTargetColorTurn = (activeColor == targetColor)

        if (isTargetColorTurn) {
            binding.tvTurnIndicator.text = "$activeColorName to move (${opening.name} side)"
        } else {
            binding.tvTurnIndicator.text = "$activeColorName to move (Opponent side)"
        }

        // Branch chips setup: display recorded continuations if any exist
        updateBranchChips(candidateMovesUci)

        val inFileBadge = if (isTransposition) "TRANSPOSITION" else "IN FILE"
        val transpositionNote = if (isTransposition) {
            " Known position via a different move order — Save Line writes its $knownLineCount recorded continuation(s) here."
        } else ""

        if (candidateMovesUci.isNotEmpty()) {
            if (isAutoPlaySuspendedAfterUndo) {
                // User just stepped back to explore an alternative or create a branch!
                binding.tvStatusBadge.text = "BRANCH POINT"
                binding.tvStatusBadge.backgroundTintList = ContextCompat.getColorStateList(this, R.color.status_amber)
                binding.tvStatusDescription.text = "At variation point ($knownLineCount line(s) in file). Play a new move to branch, or tap a chip.$transpositionNote"
            } else if (isTargetColorTurn && autoPlayEnabled) {
                binding.tvStatusBadge.text = inFileBadge
                binding.tvStatusBadge.backgroundTintList = ContextCompat.getColorStateList(this, R.color.status_green)
                binding.tvStatusDescription.text = "Recorded reply found. Auto-playing response…$transpositionNote"

                autoPlayJob?.cancel()
                autoPlayJob = lifecycleScope.launch {
                    delay(300)
                    val nextUci = candidateMovesUci.first()
                    val executed = chessGame.makeEngineMove(nextUci)
                    if (executed != null) {
                        lastMoveWasAutoPlay = true
                        onMoveExecuted(executed)
                    }
                }
            } else {
                binding.tvStatusBadge.text = inFileBadge
                binding.tvStatusBadge.backgroundTintList = ContextCompat.getColorStateList(this, R.color.status_green)
                binding.tvStatusDescription.text = "Recorded moves available ($knownLineCount line(s)). Play next move or tap a chip.$transpositionNote"
            }
        } else if (isExactEndOfKnownPath) {
            binding.tvStatusBadge.text = "LINE COMPLETE"
            binding.tvStatusBadge.backgroundTintList = ContextCompat.getColorStateList(this, R.color.status_green)
            binding.tvStatusDescription.text = "Line complete in file. Tap Undo to branch from an earlier move, or New Line to start over."
        } else {
            binding.tvStatusBadge.text = "NEW LINE"
            binding.tvStatusBadge.backgroundTintList = ContextCompat.getColorStateList(this, R.color.primaryOrangeDark)
            binding.tvStatusDescription.text = "Recording new line: play moves on the board, then tap Save Line."
        }
    }

    /**
     * Shows the opening's name once this line has passed through the file's "Shows from"
     * position (as a game would), and offers to make the current position that point.
     */
    private fun updateNamePoint() {
        val opening = currentOpening ?: return
        val historyUci = chessGame.getMoveHistoryUci()
        val here = PositionIndex.positionKey(chessGame.board)
        val key = namePointKey
        val reached = OpeningDatabase.isNamedYet(opening, historyUci, this)
        binding.tvOpeningNameShown.text = when {
            reached -> "♟ ${opening.name}"
            else -> "Name shows from ${namePoint?.let(::sanOf).orEmpty()}"
        }
        binding.tvOpeningNameShown.setTextColor(
            ContextCompat.getColor(this, if (reached) R.color.primaryOrangeLight else R.color.textSecondary)
        )
        binding.btnNameFromHere.visibility =
            if (historyUci.isNotEmpty() && here != key) View.VISIBLE else View.GONE
    }

    /** [movesUci] from the start, written out as numbered SAN. */
    private fun sanOf(movesUci: List<String>): String {
        val board = com.mhrahmankwoshik.chessy.game.ChessBoard()
        val san = mutableListOf<String>()
        for (uci in movesUci) {
            val move = MoveGenerator.generateLegalMoves(board).find { it.uci == uci } ?: break
            san += move.san
            board.applyMove(move)
        }
        return OpeningVariationParser.formatSanMoves(san)
    }

    /** Writes the moves played so far into the file as the point the opening's name shows from. */
    private fun setNamePointHere() {
        val opening = currentOpening ?: return
        val moves = sanOf(chessGame.getMoveHistoryUci())
        if (moves.isEmpty()) return
        val write = {
            val content = OpeningFileManager.getOrInitializeOpeningContent(this, opening)
            val updated = OpeningVariationParser.withHeaders(
                content, mapOf(OpeningVariationParser.SHOWS_FROM_KEY to moves)
            )
            OpeningDatabase.saveOpening(this, opening, updated)
            namePoint = OpeningFileManager.loadShowsFrom(this, opening)
            namePointKey = namePoint?.let { OpeningDatabase.positionAfter(it) }
            updateNamePoint()
            Toast.makeText(this, "${opening.name} now shows from $moves", Toast.LENGTH_SHORT).show()
        }
        val current = namePoint
        if (current == null) {
            write()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle("Move the name point?")
                .setMessage("${opening.name} shows from ${sanOf(current)}.\n\nShow it from $moves instead?")
                .setPositiveButton("Move Here") { _, _ -> write() }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun updateBranchChips(candidateMovesUci: List<String>) {
        binding.chipGroupBranches.removeAllViews()
        if (candidateMovesUci.isNotEmpty()) {
            binding.scrollBranchChips.visibility = View.VISIBLE
            for (uci in candidateMovesUci) {
                val legalMove = chessGame.getLegalMoves().find { it.uci == uci }
                val label = legalMove?.san ?: uci
                val chip = Chip(this).apply {
                    text = label
                    isClickable = true
                    setOnClickListener {
                        autoPlayJob?.cancel()
                        isAutoPlaySuspendedAfterUndo = false
                        val executed = chessGame.makeEngineMove(uci)
                        if (executed != null) {
                            lastMoveWasAutoPlay = true
                            onMoveExecuted(executed)
                        }
                    }
                }
                binding.chipGroupBranches.addView(chip)
            }
        } else {
            binding.scrollBranchChips.visibility = View.GONE
        }
    }

    private fun undoMove() {
        autoPlayJob?.cancel()
        if (chessGame.getMoveRecords().isEmpty()) return

        // Undo exactly one half-move
        chessGame.undoSingleMove()
        lastMoveWasAutoPlay = false
        // Suspend automatic forward playback so user can freely make an alternative move
        isAutoPlaySuspendedAfterUndo = true
        SoundPlayer.playMove()

        updateBoardView()
        updateStatusAndCheckAutoplay()
    }

    private fun saveCurrentLine() {
        val opening = currentOpening ?: run {
            Toast.makeText(this, "Please select or create an opening first.", Toast.LENGTH_SHORT).show()
            return
        }

        val moveRecords = chessGame.getMoveRecords()
        if (moveRecords.isEmpty()) {
            Toast.makeText(this, "No moves played yet. Play a line on the board to save.", Toast.LENGTH_SHORT).show()
            return
        }

        // Build list of SAN moves in the played sequence
        val playedSanMoves = mutableListOf<String>()
        for (record in moveRecords) {
            record.whiteMove?.let { playedSanMoves.add(it) }
            record.blackMove?.let { playedSanMoves.add(it) }
        }

        if (playedSanMoves.isEmpty()) {
            Toast.makeText(this, "No moves played.", Toast.LENGTH_SHORT).show()
            return
        }

        // Reuse recorded continuations if this line transposed into a known position
        val expansion = positionIndex.expandWithTranspositions(chessGame.getMoveHistoryUci())

        val existingContent = OpeningFileManager.getOrInitializeOpeningContent(this, opening)
        val updatedContent = OpeningVariationParser.mergeNewVariations(existingContent, expansion.lines)

        val parseResult = OpeningFileManager.saveOpeningContent(this, opening, updatedContent)
        val leafPaths = OpeningVariationParser.getLeafVariationPaths(parseResult)

        // Update opening base line if empty
        val baseLine = parseResult.paths.firstOrNull { it.isBaseLine } ?: parseResult.paths.firstOrNull()
        val updatedOpening = if (baseLine != null && opening.movesUci.isEmpty()) {
            opening.copy(
                movesUci = baseLine.movesUci,
                movesSan = OpeningVariationParser.formatSanMoves(baseLine.movesSan)
            )
        } else {
            opening
        }

        OpeningDatabase.saveOpening(this, updatedOpening, updatedContent)
        currentOpening = updatedOpening

        val newPaths = OpeningFileManager.loadVariationPaths(this, updatedOpening)
        knownUciPaths = newPaths.toMutableList()
        positionIndex = PositionIndex.fromUciPaths(knownUciPaths)

        val linesCount = leafPaths.size
        val colorName = if (updatedOpening.targetColor == PieceColor.WHITE) "White" else "Black"
        binding.tvTrainingSubtitle.text = "$colorName • $linesCount variation line(s)"

        val transpositionMsg = if (expansion.graftedCount > 0) {
            " Transposition detected: reused ${expansion.graftedCount} recorded continuation(s)."
        } else ""
        Toast.makeText(
            this,
            "Saved! Line added to ${updatedOpening.name} ($linesCount variation lines total).$transpositionMsg",
            Toast.LENGTH_LONG
        ).show()

        isAutoPlaySuspendedAfterUndo = false

        updateStatusAndCheckAutoplay()
    }

    private fun showViewFileDialog() {
        val opening = currentOpening ?: return
        val content = OpeningFileManager.getOrInitializeOpeningContent(this, opening)
        val parseResult = OpeningVariationParser.parseFileContent(content)
        val leafCount = OpeningVariationParser.getLeafVariationPaths(parseResult).size
        val file = OpeningFileManager.getOpeningFile(this, opening.id)

        val dialog = Dialog(this)
        val dialogBinding = DialogTrainingFileViewBinding.inflate(layoutInflater)
        dialog.setContentView(dialogBinding.root)

        dialogBinding.tvFileName.text = "${opening.id}.txt"
        dialogBinding.tvFileSummary.text = "${opening.name} • $leafCount variation line(s)"
        dialogBinding.tvRawFileContent.text = if (content.isBlank()) "(Empty file - play and save moves to add lines)" else content
        dialogBinding.tvFilePath.text = "File: ${file.absolutePath}"

        dialogBinding.btnCopyFileContent.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("${opening.name} Opening File", content))
            Toast.makeText(this, "Copied file content to clipboard", Toast.LENGTH_SHORT).show()
        }

        dialogBinding.btnExportFile.setOnClickListener {
            pendingExportContent = content
            val exportFileName = "${opening.id}.txt"
            exportFileLauncher.launch(exportFileName)
            dialog.dismiss()
        }

        dialogBinding.btnCloseView.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showCreateOpeningDialog() {
        val dialog = Dialog(this)
        val dialogBinding = DialogCreateRepertoireBinding.inflate(layoutInflater)
        dialog.setContentView(dialogBinding.root)

        dialogBinding.chipGroupSide.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.contains(dialogBinding.chipSideWhite.id)) {
                dialogBinding.tvSideExplanation.text =
                    "White opening. When practicing, the app auto-plays White's recorded moves. You play Black's moves (and both sides for new lines)."
            } else {
                dialogBinding.tvSideExplanation.text =
                    "Black opening. When practicing, the app auto-plays Black's recorded moves. You play White's moves (and both sides for new lines)."
            }
        }

        dialogBinding.btnStartTraining.setOnClickListener {
            val name = dialogBinding.etRepertoireName.text?.toString()?.trim() ?: ""
            if (name.isEmpty()) {
                dialogBinding.tilRepertoireName.error = "Please enter an opening name"
                return@setOnClickListener
            }

            val isWhite = dialogBinding.chipSideWhite.isChecked
            val targetColor = if (isWhite) PieceColor.WHITE else PieceColor.BLACK
            val slug = name.lowercase().replace("'", "").replace(Regex("[^a-z0-9]+"), "_").trim('_')
            val id = "${slug}_${System.currentTimeMillis()}"

            val newOpening = Opening(
                id = id,
                name = name,
                targetColor = targetColor,
                movesUci = emptyList(),
                movesSan = "",
                description = "Recorded in Opening Studio"
            )

            val initialContent = OpeningFileManager.getOrInitializeOpeningContent(this, newOpening)
            OpeningDatabase.saveOpening(this, newOpening, initialContent)
            // New openings join Stockfish's opening book selection, like ones made in the editor
            val prefs = PreferencesManager(this)
            prefs.selectedOpeningIds = prefs.selectedOpeningIds + newOpening.id

            loadOpening(newOpening)
            dialog.dismiss()
        }

        dialogBinding.btnCancelCreate.setOnClickListener {
            dialog.dismiss()
            if (currentOpening == null) {
                finish()
            }
        }

        dialog.setCancelable(currentOpening != null)
        dialog.show()
    }

    private fun showSwitchOpeningDialog() {
        val openings = OpeningDatabase.getOpenings(this)
        val options = mutableListOf<String>()
        options.add("➕ Create New Opening File…")
        for (op in openings) {
            val colorStr = if (op.targetColor == PieceColor.WHITE) "White" else "Black"
            options.add("${op.name} ($colorStr)")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Switch Opening File")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) {
                    showCreateOpeningDialog()
                } else {
                    val chosen = openings[which - 1]
                    loadOpening(chosen)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
