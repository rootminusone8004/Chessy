package com.mhrahmankwoshik.chessy.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.mhrahmankwoshik.chessy.data.OpeningDatabase
import com.mhrahmankwoshik.chessy.data.model.GameStatus
import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.MoveRecord
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.data.model.Square
import com.mhrahmankwoshik.chessy.engine.EngineCheckStatus
import com.mhrahmankwoshik.chessy.engine.EngineManager
import com.mhrahmankwoshik.chessy.engine.EvalEngine
import com.mhrahmankwoshik.chessy.engine.Evaluation
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.ChessGame
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import com.mhrahmankwoshik.chessy.review.MoveClassification
import com.mhrahmankwoshik.chessy.review.MoveReviewer
import com.mhrahmankwoshik.chessy.util.PreferencesManager
import com.mhrahmankwoshik.chessy.util.SoundPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChessViewModel(application: Application) : AndroidViewModel(application) {

    val prefs = PreferencesManager(application)
    val engineManager = EngineManager(application)

    private val chessGame = ChessGame(playerColor = prefs.playerColor)
    private var engineJob: kotlinx.coroutines.Job? = null

    private val evalEngine = EvalEngine()
    private var evalJob: kotlinx.coroutines.Job? = null
    private var evalFen: String? = null

    private val _evaluation = MutableLiveData<Evaluation?>(null)
    val evaluation: LiveData<Evaluation?> = _evaluation

    /** True when the eval bridge could not be reached for the current position. */
    private val _isEvalUnavailable = MutableLiveData(false)
    val isEvalUnavailable: LiveData<Boolean> = _isEvalUnavailable

    private val moveReviewer = MoveReviewer(evalEngine)
    private var reviewJob: kotlinx.coroutines.Job? = null
    private var reviewKey: String? = null
    /** Labels for the first moves of [classifiedHistory]; a ply's label depends only on earlier plies. */
    private var classifications: List<MoveClassification?> = emptyList()
    private var classifiedHistory: List<String> = emptyList()
    private var classifiedStart: String? = null

    /** Classification of the most recent move, with its SAN; null while not (yet) known. */
    private val _lastMoveClassification = MutableLiveData<Pair<String, MoveClassification>?>(null)
    val lastMoveClassification: LiveData<Pair<String, MoveClassification>?> = _lastMoveClassification

    private val _isEvalBarEnabled = MutableLiveData(prefs.isEvalBarEnabled)
    val isEvalBarEnabled: LiveData<Boolean> = _isEvalBarEnabled

    // Observable UI states
    private val _board = MutableLiveData<ChessBoard>()
    val board: LiveData<ChessBoard> = _board

    private val _gameStatus = MutableLiveData<GameStatus>()
    val gameStatus: LiveData<GameStatus> = _gameStatus

    private val _lastMove = MutableLiveData<Move?>()
    val lastMove: LiveData<Move?> = _lastMove

    private val _isKingInCheck = MutableLiveData<Boolean>()
    val isKingInCheck: LiveData<Boolean> = _isKingInCheck

    private val _checkKingSquare = MutableLiveData<Square?>()
    val checkKingSquare: LiveData<Square?> = _checkKingSquare

    private val _moveRecords = MutableLiveData<List<MoveRecord>>()
    val moveRecords: LiveData<List<MoveRecord>> = _moveRecords

    private val _isEngineThinking = MutableLiveData<Boolean>(false)
    val isEngineThinking: LiveData<Boolean> = _isEngineThinking

    private val _engineStatusText = MutableLiveData<String>("Stockfish Ready")
    val engineStatusText: LiveData<String> = _engineStatusText

    // Default to Stockfish's point of view (if Stockfish is Black / player is White, flip so Stockfish is at bottom)
    private val _isBoardFlipped = MutableLiveData<Boolean>(prefs.playerColor == PieceColor.WHITE)
    val isBoardFlipped: LiveData<Boolean> = _isBoardFlipped

    private val _pendingPromotion = MutableLiveData<Pair<Square, Square>?>()
    val pendingPromotion: LiveData<Pair<Square, Square>?> = _pendingPromotion

    private val _currentOpening = MutableLiveData<Opening?>()
    val currentOpening: LiveData<Opening?> = _currentOpening

    private val _isLastMoveBookMove = MutableLiveData<Boolean>(false)
    val isLastMoveBookMove: LiveData<Boolean> = _isLastMoveBookMove

    // Engine requirement state: if Termux engine is missing, app won't run!
    private val _engineCheckStatus = MutableLiveData<EngineCheckStatus>()
    val engineCheckStatus: LiveData<EngineCheckStatus> = _engineCheckStatus

    private val _engineMissingError = MutableLiveData<String?>()
    val engineMissingError: LiveData<String?> = _engineMissingError

    private val currentTurnExcludedMoves = mutableListOf<String>()

    private val _canRequestDifferentMove = MutableLiveData<Boolean>(false)
    val canRequestDifferentMove: LiveData<Boolean> = _canRequestDifferentMove

    private val _isManualEngineMoveMode = MutableLiveData<Boolean>(false)
    val isManualEngineMoveMode: LiveData<Boolean> = _isManualEngineMoveMode

    private val _canMoveForEngine = MutableLiveData<Boolean>(false)
    val canMoveForEngine: LiveData<Boolean> = _canMoveForEngine

    private var manualEngineMoveFallback: Move? = null

    private val _userFeedbackMessage = MutableLiveData<String?>()
    val userFeedbackMessage: LiveData<String?> = _userFeedbackMessage

    /**
     * True once the game-over popup has been shown for the current game ending, so
     * re-renders of the same finished status (or a new game starting) don't show it again.
     * Reset whenever the game becomes active again (new game, undo).
     */
    private var gameOverDialogShown = false

    /** Returns true exactly once per game ending; the caller should then show the popup. */
    fun consumeGameOverDialog(): Boolean {
        if (_gameStatus.value == GameStatus.ACTIVE || gameOverDialogShown) return false
        gameOverDialogShown = true
        return true
    }

    fun clearUserFeedbackMessage() {
        _userFeedbackMessage.value = null
    }

    /**
     * The game saved last time the app ran, while it's still up to the user whether to go
     * on with it. Nothing is saved over it, and Stockfish doesn't move, until they choose.
     */
    private var pendingSavedGame: PreferencesManager.SavedGame? = prefs.savedGame
        ?.takeIf { it.movesUci.isNotEmpty() || it.startFen != null }

    /** Set when the user is to be asked whether to continue [pendingSavedGame]. */
    private val _savedGameOffer = MutableLiveData<PreferencesManager.SavedGame?>(null)
    val savedGameOffer: LiveData<PreferencesManager.SavedGame?> = _savedGameOffer

    init {
        updateGameState()
        checkTermuxEngineRequirement()
        viewModelScope.launch(Dispatchers.IO) {
            OpeningDatabase.getOpenings(application)
        }
    }

    fun checkTermuxEngineRequirement() {
        viewModelScope.launch {
            if (!engineManager.isTermuxAppInstalled()) {
                _engineCheckStatus.value = EngineCheckStatus.TermuxAppMissing
                _engineStatusText.value = "Termux App Not Found"
                return@launch
            }

            _engineStatusText.value = "Verifying Stockfish in Termux…"
            val status = engineManager.checkEngineStatus(prefs.getEngineConfig())
            _engineCheckStatus.value = status

            when (status) {
                is EngineCheckStatus.Ready -> {
                    _engineStatusText.value = "Stockfish Ready (Termux)"
                    _engineMissingError.value = null
                    if (pendingSavedGame == null && chessGame.isEngineTurn()) {
                        triggerEngineMove()
                    }
                }
                is EngineCheckStatus.TermuxAppMissing -> {
                    _engineStatusText.value = "Termux App Not Found"
                }
                is EngineCheckStatus.StockfishNotResponding -> {
                    _engineStatusText.value = "Stockfish Not Installed in Termux"
                }
            }
        }
    }

    var lockedOpening: Opening? = null
        private set

    /**
     * Called when the game screen opens. [restoredBySystem]: Android is bringing the screen
     * back after closing the app in the background (say while you were in Termux), so the
     * saved game simply carries on. Otherwise the user opened the app afresh and is asked.
     */
    fun onScreenOpened(restoredBySystem: Boolean) {
        val saved = pendingSavedGame ?: return
        if (_savedGameOffer.value != null) return
        if (restoredBySystem) {
            continueSavedGame()
        } else {
            _savedGameOffer.value = saved
        }
    }

    /** Puts the saved game back on the board, as it was. */
    fun continueSavedGame() {
        val saved = pendingSavedGame ?: return
        pendingSavedGame = null
        _savedGameOffer.value = null
        engineJob?.cancel()
        _isEngineThinking.value = false
        chessGame.resetGame(saved.playerColor, saved.movesUci, startFen = saved.startFen)
        prefs.playerColor = saved.playerColor
        lockedOpening = saved.lockedOpeningId?.let { OpeningDatabase.getOpeningById(it, getApplication()) }
        _isBoardFlipped.value = saved.isBoardFlipped
        _isLastMoveBookMove.value = false
        _currentOpening.value = openingToShow()
        updateGameState()
        if (chessGame.status == GameStatus.ACTIVE && chessGame.isEngineTurn() &&
            _engineCheckStatus.value is EngineCheckStatus.Ready
        ) {
            triggerEngineMove()
        }
    }

    /** Drops the saved game and starts a new one from the initial position. */
    fun discardSavedGame() {
        pendingSavedGame = null
        _savedGameOffer.value = null
        prefs.savedGame = null
        startNewGame()
    }

    /** Keeps the game on the board in storage, or clears it once the game is over. */
    private fun saveGame() {
        if (pendingSavedGame != null) return
        val moves = chessGame.getMoveHistoryUci()
        prefs.savedGame = if (chessGame.status == GameStatus.ACTIVE &&
            (moves.isNotEmpty() || chessGame.startingFen != null)
        ) {
            PreferencesManager.SavedGame(
                playerColor = chessGame.playerColor,
                startFen = chessGame.startingFen,
                movesUci = moves,
                lockedOpeningId = lockedOpening?.id,
                isBoardFlipped = _isBoardFlipped.value ?: false
            )
        } else {
            null
        }
    }

    fun startNewGame(
        playerColor: PieceColor = prefs.playerColor,
        initialOpening: Opening? = null,
        lockedOpening: Opening? = null,
        startFen: String? = null
    ) {
        this.lockedOpening = if (startFen != null) null else lockedOpening
        engineJob?.cancel()
        _isEngineThinking.value = false
        _isManualEngineMoveMode.value = false
        manualEngineMoveFallback = null
        currentTurnExcludedMoves.clear()

        if (_engineCheckStatus.value !is EngineCheckStatus.Ready) {
            checkTermuxEngineRequirement()
            return
        }

        prefs.playerColor = playerColor
        if (startFen != null) {
            chessGame.resetGame(playerColor, startFen = startFen)
            _currentOpening.value = null
        } else if (initialOpening != null) {
            chessGame.resetGame(playerColor, initialOpening.movesUci)
            _currentOpening.value = namedYet(initialOpening)
        } else {
            chessGame.resetGame(playerColor)
            _currentOpening.value = lockedOpening?.let(::namedYet)
        }

        // Default to Stockfish's point of view: Stockfish at bottom
        _isBoardFlipped.value = (playerColor == PieceColor.WHITE)
        _isLastMoveBookMove.value = false
        updateGameState()

        if (chessGame.isEngineTurn()) {
            triggerEngineMove()
        }
    }

    /**
     * [opening], if its name may be shown yet: not before the game reaches its file's
     * `# Shows from:` point, so the name doesn't give the opening away early.
     */
    private fun namedYet(opening: Opening): Opening? =
        opening.takeIf { OpeningDatabase.isNamedYet(it, chessGame.getMoveHistoryUci(), getApplication()) }

    /** The opening to name now: the one Stockfish is set to play, else the one detected. */
    private fun openingToShow(): Opening? {
        val locked = lockedOpening ?: return detectCurrentOpening()
        return namedYet(locked)
    }

    /** Opening detection only makes sense for games that started from the standard position. */
    private fun detectCurrentOpening(): Opening? {
        if (chessGame.isCustomPosition) return null
        return OpeningDatabase.detectOpening(chessGame.getMoveHistoryUci(), getApplication())
    }

    fun getLegalMovesForSquare(square: Square): List<Move> {
        if (_engineCheckStatus.value !is EngineCheckStatus.Ready) return emptyList()
        val isManualEngine = _isManualEngineMoveMode.value == true
        if (!chessGame.isPlayerTurn() && !isManualEngine) return emptyList()
        return chessGame.getLegalMovesForSquare(square)
    }

    fun attemptMove(from: Square, to: Square) {
        if (_engineCheckStatus.value !is EngineCheckStatus.Ready) {
            checkTermuxEngineRequirement()
            return
        }
        val isManualEngine = _isManualEngineMoveMode.value == true
        if (!chessGame.isPlayerTurn() && !isManualEngine) return

        val piece = chessGame.board.getPiece(from) ?: return
        val isPawn = piece.type == PieceType.PAWN
        val isPromoRank = (piece.color == PieceColor.WHITE && to.rank == 7) ||
                (piece.color == PieceColor.BLACK && to.rank == 0)

        // Check if pawn promotion
        if (isPawn && isPromoRank) {
            val hasPromoMove = chessGame.getLegalMoves().any { it.from == from && it.to == to && it.promotion != null }
            if (hasPromoMove) {
                _pendingPromotion.value = Pair(from, to)
                return
            }
        }

        val move = Move(from = from, to = to)
        if (isManualEngine) {
            val executed = chessGame.makeEngineMove(move.uci)
            if (executed != null) {
                handleManualEngineMoveMade(executed)
            }
        } else if (chessGame.makeMove(move)) {
            handleMoveMade(move)
        }
    }

    fun confirmPromotion(promotionType: PieceType) {
        val pending = _pendingPromotion.value ?: return
        _pendingPromotion.value = null

        val move = Move(from = pending.first, to = pending.second, promotion = promotionType)
        val isManualEngine = _isManualEngineMoveMode.value == true
        if (isManualEngine) {
            val executed = chessGame.makeEngineMove(move.uci)
            if (executed != null) {
                handleManualEngineMoveMade(executed)
            }
        } else if (chessGame.makeMove(move)) {
            handleMoveMade(move)
        }
    }

    private fun handleManualEngineMoveMade(move: Move) {
        _isManualEngineMoveMode.value = false
        manualEngineMoveFallback = null
        currentTurnExcludedMoves.clear()
        _isLastMoveBookMove.value = false

        if (move.capturedPiece != null) {
            SoundPlayer.playCapture()
        } else {
            SoundPlayer.playMove()
        }

        _engineStatusText.value = "Stockfish (Manual: ${move.san})"

        viewModelScope.launch {
            _currentOpening.value = withContext(Dispatchers.Default) {
                openingToShow()
            }
        }
        updateGameState()
    }

    fun cancelPromotion() {
        _pendingPromotion.value = null
    }

    private fun handleMoveMade(move: Move) {
        currentTurnExcludedMoves.clear()
        _isLastMoveBookMove.value = false
        if (move.capturedPiece != null) {
            SoundPlayer.playCapture()
        } else {
            SoundPlayer.playMove()
        }

        _currentOpening.value = openingToShow()
        updateGameState()

        if (chessGame.status == GameStatus.ACTIVE && chessGame.isEngineTurn()) {
            triggerEngineMove()
        }
    }

    private fun triggerEngineMove(
        candidateMoves: List<String>? = null,
        undoneFallbackMove: Move? = null
    ) {
        if (_engineCheckStatus.value !is EngineCheckStatus.Ready) {
            checkTermuxEngineRequirement()
            return
        }

        engineJob?.cancel()
        _isEngineThinking.value = true
        _engineStatusText.value = if (!candidateMoves.isNullOrEmpty()) "Stockfish finding alternative move…" else "Stockfish thinking…"
        updateGameState()

        engineJob = viewModelScope.launch {
            // 1. Check opening book first if enabled (only when not explicitly requesting an alternative candidate move)
            if (prefs.isOpeningBookEnabled && candidateMoves.isNullOrEmpty() && !chessGame.isCustomPosition) {
                val engineColor = if (chessGame.playerColor == PieceColor.WHITE) PieceColor.BLACK else PieceColor.WHITE
                val history = chessGame.getMoveHistoryUci()
                val bookResult = withContext(Dispatchers.Default) {
                    OpeningDatabase.findBookMove(
                        currentHistoryUci = history,
                        engineColor = engineColor,
                        selectedIds = prefs.selectedOpeningIds,
                        lockedOpening = lockedOpening,
                        context = getApplication()
                    )
                }
                if (bookResult != null) {
                    _isEngineThinking.value = false
                    val (bookUci, opening) = bookResult
                    val executed = chessGame.makeEngineMove(bookUci)
                    if (executed != null) {
                        if (executed.capturedPiece != null) {
                            SoundPlayer.playCapture()
                        } else {
                            SoundPlayer.playMove()
                        }
                        // Named only from the file's "# Shows from:" point on
                        val named = namedYet(opening)
                        _engineStatusText.value = if (named != null) "Stockfish (${named.name})" else "Stockfish (book move)"
                        _currentOpening.value = named
                        _isLastMoveBookMove.value = true
                        updateGameState()
                        return@launch
                    }
                } else {
                    // If book moves are finished or diverged, clear lockedOpening
                    lockedOpening = null
                }
            }

            // 2. Query Termux engine (restricted to candidateMoves if user requested alternative move)
            val fen = chessGame.board.toFen()
            val config = prefs.getEngineConfig()

            val bestMoveUci = engineManager.getBestMove(fen, config, candidateMoves)

            _isEngineThinking.value = false

            if (bestMoveUci != null) {
                val executed = chessGame.makeEngineMove(bestMoveUci)
                if (executed != null) {
                    if (executed.capturedPiece != null) {
                        SoundPlayer.playCapture()
                    } else {
                        SoundPlayer.playMove()
                    }
                }
                _engineStatusText.value = if (!candidateMoves.isNullOrEmpty()) {
                    "Stockfish (Alternative Move)"
                } else {
                    engineManager.activeEngineDescription
                }
                _isLastMoveBookMove.value = false
                _currentOpening.value = withContext(Dispatchers.Default) {
                    detectCurrentOpening()
                }
                if (!candidateMoves.isNullOrEmpty() && executed != null) {
                    _userFeedbackMessage.value = "Stockfish played alternative: ${executed.san}"
                }
                updateGameState()
            } else {
                if (undoneFallbackMove != null) {
                    // Restore previous move if engine failed to provide alternative
                    chessGame.makeEngineMove(undoneFallbackMove.uci)
                    updateGameState()
                }
                _engineStatusText.value = "Stockfish Engine Error"
                _engineMissingError.value = "Stockfish engine in Termux did not return a move. Please verify Termux is running and Stockfish is installed."
            }
        }
    }

    /**
     * Rolls back Stockfish's last move and forces Stockfish to calculate and play a different (alternative) move.
     */
    fun requestDifferentEngineMove() {
        if (_isManualEngineMoveMode.value == true) {
            cancelManualEngineMove()
        }
        if (_isEngineThinking.value == true) return
        if (chessGame.status != GameStatus.ACTIVE) return
        if (!chessGame.isPlayerTurn() || chessGame.moveHistory.isEmpty()) return

        val undone = chessGame.undoEngineMoveOnly() ?: return
        currentTurnExcludedMoves.add(undone.uci)

        val legalMoves = chessGame.getLegalMoves()
        val candidateMoves = legalMoves.map { it.uci }.filter { it !in currentTurnExcludedMoves }

        if (candidateMoves.isEmpty()) {
            // Restore undone move since no alternative legal move exists
            chessGame.makeEngineMove(undone.uci)
            updateGameState()
            _userFeedbackMessage.value = "No other legal moves available for Stockfish"
            return
        }

        SoundPlayer.playMove()
        updateGameState()

        triggerEngineMove(candidateMoves = candidateMoves, undoneFallbackMove = undone)
    }

    /** What asking the reviewer engine to play would do right now. */
    sealed class ReviewerMoveSituation {
        /** Stockfish's last move [san] would be taken back and replaced. */
        data class ReplaceLastMove(val san: String) : ReviewerMoveSituation()
        /** It is Stockfish's move (possibly while it is thinking); the reviewer would play it. */
        object PlayNow : ReviewerMoveSituation()
    }

    /** Null when there is no Stockfish move for the reviewer engine to play. */
    fun reviewerMoveSituation(): ReviewerMoveSituation? {
        if (chessGame.status != GameStatus.ACTIVE) return null
        if (isReviewerMoving) return null
        val manualFallback = manualEngineMoveFallback
        return when {
            _isManualEngineMoveMode.value == true && manualFallback != null ->
                ReviewerMoveSituation.ReplaceLastMove(manualFallback.san)
            _isEngineThinking.value == true || chessGame.isEngineTurn() -> ReviewerMoveSituation.PlayNow
            chessGame.isPlayerTurn() && chessGame.moveHistory.isNotEmpty() ->
                ReviewerMoveSituation.ReplaceLastMove(chessGame.moveHistory.last().san)
            else -> null
        }
    }

    /** True while the reviewer engine is choosing a move on Stockfish's behalf. */
    private var isReviewerMoving = false

    /**
     * Rare rescue: the reviewer engine (the eval bridge) plays Stockfish's move instead of it.
     * Works when it is Stockfish's turn (stopping Stockfish if it is thinking), or right after
     * Stockfish moved (that move is taken back first). If the reviewer can't be reached, the
     * taken-back move is restored, or Stockfish plays as usual.
     */
    fun requestReviewerEngineMove() {
        val situation = reviewerMoveSituation() ?: return

        // Take back the move being replaced, remembering it in case the reviewer fails.
        var fallback: Move? = null
        if (_isManualEngineMoveMode.value == true) {
            fallback = manualEngineMoveFallback
            _isManualEngineMoveMode.value = false
            manualEngineMoveFallback = null
        } else if (situation is ReviewerMoveSituation.ReplaceLastMove) {
            fallback = chessGame.undoEngineMoveOnly() ?: return
            SoundPlayer.playMove()
        }

        engineJob?.cancel()
        currentTurnExcludedMoves.clear()
        isReviewerMoving = true
        _isEngineThinking.value = true
        _engineStatusText.value = "Reviewer engine thinking…"
        updateGameState()

        val fen = chessGame.board.toFen()
        val port = prefs.evalPort
        engineJob = viewModelScope.launch {
            try {
                val uci = evalEngine.bestMove(fen, port, REVIEWER_MOVE_DEPTH, REVIEWER_MOVE_TIME_MS)
                _isEngineThinking.value = false
                val executed = uci?.let { chessGame.makeEngineMove(it) }
                if (executed != null) {
                    if (executed.capturedPiece != null) SoundPlayer.playCapture() else SoundPlayer.playMove()
                    _engineStatusText.value = "Reviewer engine played ${executed.san}"
                    _isLastMoveBookMove.value = false
                    _currentOpening.value = withContext(Dispatchers.Default) { detectCurrentOpening() }
                    _userFeedbackMessage.value = if (fallback != null && fallback.uci == executed.uci) {
                        "Reviewer engine also chose ${executed.san}"
                    } else {
                        "Reviewer engine played ${executed.san}"
                    }
                    updateGameState()
                } else {
                    _userFeedbackMessage.value = "Reviewer engine on port $port did not give a move"
                    if (fallback != null) {
                        chessGame.makeEngineMove(fallback.uci)
                        _engineStatusText.value = engineManager.activeEngineDescription
                        updateGameState()
                    } else {
                        isReviewerMoving = false
                        // Nothing to restore: let Stockfish play its own move.
                        triggerEngineMove()
                    }
                }
            } finally {
                isReviewerMoving = false
            }
        }
    }

    /**
     * Toggles manual move mode on behalf of Stockfish.
     * Can be invoked when Stockfish has just played (rolls back Stockfish's move),
     * or when Stockfish is currently thinking (cancels thinking to let user play),
     * or anytime it is Stockfish's turn.
     */
    fun toggleManualEngineMove() {
        if (_isManualEngineMoveMode.value == true) {
            cancelManualEngineMove()
            return
        }

        if (chessGame.status != GameStatus.ACTIVE) return

        if (_isEngineThinking.value == true) {
            engineJob?.cancel()
            _isEngineThinking.value = false
            manualEngineMoveFallback = null
            _isManualEngineMoveMode.value = true
            _engineStatusText.value = "Choose Stockfish's move…"
            updateGameState()
            return
        }

        if (chessGame.isEngineTurn()) {
            manualEngineMoveFallback = null
            _isManualEngineMoveMode.value = true
            _engineStatusText.value = "Choose Stockfish's move…"
            updateGameState()
            return
        }

        if (!chessGame.isPlayerTurn() || chessGame.moveHistory.isEmpty()) return

        val undone = chessGame.undoEngineMoveOnly() ?: return
        manualEngineMoveFallback = undone
        _isManualEngineMoveMode.value = true
        _engineStatusText.value = "Choose Stockfish's move…"
        SoundPlayer.playMove()
        updateGameState()
    }

    fun cancelManualEngineMove() {
        if (_isManualEngineMoveMode.value != true) return
        _isManualEngineMoveMode.value = false
        val fallback = manualEngineMoveFallback
        manualEngineMoveFallback = null

        if (fallback != null) {
            chessGame.makeEngineMove(fallback.uci)
            _engineStatusText.value = engineManager.activeEngineDescription
            updateGameState()
        } else if (chessGame.status == GameStatus.ACTIVE && chessGame.isEngineTurn()) {
            triggerEngineMove()
        } else {
            updateGameState()
        }
    }

    fun undoMove() {
        if (_isManualEngineMoveMode.value == true) {
            _isManualEngineMoveMode.value = false
            manualEngineMoveFallback = null
        }
        if (_isEngineThinking.value == true) {
            engineJob?.cancel()
            _isEngineThinking.value = false
        }
        currentTurnExcludedMoves.clear()
        _isLastMoveBookMove.value = false
        if (chessGame.undoMove()) {
            SoundPlayer.playMove()
            _currentOpening.value = detectCurrentOpening()
            updateGameState()
            if (chessGame.isEngineTurn()) {
                triggerEngineMove()
            }
        }
    }

    fun flipBoard() {
        _isBoardFlipped.value = !(_isBoardFlipped.value ?: false)
        saveGame()
    }

    fun resign() {
        chessGame.resign()
        updateGameState()
    }

    fun getPgn(): String = chessGame.toPgn()
    fun getFen(): String = chessGame.board.toFen()

    private fun updateGameState() {
        saveGame()
        _board.value = chessGame.board.copy()
        if (chessGame.status == GameStatus.ACTIVE) gameOverDialogShown = false
        _gameStatus.value = chessGame.status
        _lastMove.value = chessGame.lastMove
        publishClassifications()

        val inCheck = MoveGenerator.isKingInCheck(chessGame.board, chessGame.board.activeColor)
        _isKingInCheck.value = inCheck
        _checkKingSquare.value = if (inCheck) chessGame.board.findKing(chessGame.board.activeColor) else null

        _canRequestDifferentMove.value = (
            chessGame.status == GameStatus.ACTIVE &&
            chessGame.isPlayerTurn() &&
            chessGame.moveHistory.isNotEmpty() &&
            _isEngineThinking.value != true &&
            _isManualEngineMoveMode.value != true
        )

        _canMoveForEngine.value = (
            chessGame.status == GameStatus.ACTIVE &&
            (
                _isManualEngineMoveMode.value == true ||
                _isEngineThinking.value == true ||
                (chessGame.isPlayerTurn() && chessGame.moveHistory.isNotEmpty()) ||
                chessGame.isEngineTurn()
            )
        )

        if (inCheck && chessGame.status == GameStatus.ACTIVE) {
            SoundPlayer.playCheck()
        }

        requestEvaluation()
        requestReview()
    }

    /**
     * Pushes the move list, and the last move's label, using [classifications] when they belong
     * to the current move history.
     */
    private fun publishClassifications() {
        val count = chessGame.moveHistory.size
        val labels = List(count) { classifications.getOrNull(it) }
        _moveRecords.value = chessGame.getMoveRecords(labels)
        val last = chessGame.moveHistory.lastOrNull()
        val lastLabel = labels.lastOrNull()
        _lastMoveClassification.value = if (last != null && lastLabel != null) last.san to lastLabel else null
    }

    /** Starts (re)classifying the game's moves when the move history has changed. */
    private fun requestReview() {
        if (!prefs.isMoveClassificationEnabled) {
            reviewJob?.cancel()
            reviewKey = null
            if (classifications.isNotEmpty()) {
                classifications = emptyList()
                publishClassifications()
            }
            return
        }
        val history = chessGame.getMoveHistoryUci()
        val key = (chessGame.startingFen ?: "") + "|" + history.joinToString(" ")
        if (key == reviewKey) return
        reviewKey = key
        reviewJob?.cancel()

        // Keep labels only for the moves both histories share (e.g. after an undo).
        val shared = if (classifiedStart != chessGame.startingFen) 0 else
            history.zip(classifiedHistory).takeWhile { (a, b) -> a == b }.size
        classifications = classifications.take(shared)
        classifiedHistory = history
        classifiedStart = chessGame.startingFen
        publishClassifications()

        val positions = chessGame.movePositions()
        val moves = chessGame.moveHistory.toList()
        val isCustom = chessGame.isCustomPosition
        val port = prefs.evalPort
        reviewJob = viewModelScope.launch {
            val bookDepth = if (isCustom) 0 else withContext(Dispatchers.Default) {
                OpeningDatabase.bookDepth(history, getApplication())
            }
            val plies = moves.mapIndexed { i, move ->
                MoveReviewer.Ply(positions[i].first, positions[i].second, move, isBook = i < bookDepth)
            }
            val reached = moveReviewer.review(plies, port, REVIEW_DEPTH) { labels ->
                classifications = labels
                publishClassifications()
            }
            if (!reached) {
                // Let the next position change retry once the bridge is up.
                reviewKey = null
            }
        }
    }

    /** Re-reads eval bar settings (after the settings sheet is saved) and re-evaluates. */
    fun refreshEvalSettings() {
        _isEvalBarEnabled.value = prefs.isEvalBarEnabled
        evalFen = null
        requestEvaluation()
        reviewKey = null
        requestReview()
    }

    /**
     * Starts analysing the current position on the eval bridge, abandoning any analysis of an
     * earlier position. Does nothing if this position is already being (or was) analysed.
     */
    private fun requestEvaluation() {
        if (!prefs.isEvalBarEnabled) {
            evalJob?.cancel()
            evalFen = null
            return
        }
        val fen = chessGame.board.toFen()
        if (fen == evalFen) return
        evalFen = fen
        evalJob?.cancel()

        // Finished games need no engine: the result is known.
        when (chessGame.status) {
            GameStatus.CHECKMATE -> {
                _evaluation.value = if (chessGame.board.activeColor == PieceColor.WHITE) {
                    Evaluation.blackMates()
                } else {
                    Evaluation.whiteMates()
                }
                return
            }
            GameStatus.STALEMATE,
            GameStatus.DRAW_INSUFFICIENT_MATERIAL,
            GameStatus.DRAW_FIFTY_MOVES,
            GameStatus.DRAW_REPETITION -> {
                _evaluation.value = Evaluation()
                return
            }
            else -> Unit
        }

        val port = prefs.evalPort
        evalJob = viewModelScope.launch {
            val reached = evalEngine.analyse(fen, port, EVAL_DEPTH) { eval ->
                withContext(Dispatchers.Main) {
                    _isEvalUnavailable.value = false
                    _evaluation.value = eval
                }
            }
            if (!reached) {
                _isEvalUnavailable.value = true
                _evaluation.value = null
                // Let the next position change retry the connection.
                evalFen = null
            }
        }
    }

    override fun onCleared() {
        evalJob?.cancel()
        reviewJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val EVAL_DEPTH = 18
        private const val REVIEW_DEPTH = 14

        /** The reviewer's move is a rare rescue, so it may think deeper than the playing engine. */
        private const val REVIEWER_MOVE_DEPTH = 20
        private const val REVIEWER_MOVE_TIME_MS = 6_000
    }
}
