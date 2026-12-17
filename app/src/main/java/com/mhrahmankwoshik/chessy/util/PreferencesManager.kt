package com.mhrahmankwoshik.chessy.util

import android.content.Context
import android.content.SharedPreferences
import com.mhrahmankwoshik.chessy.data.model.EngineConfig
import com.mhrahmankwoshik.chessy.data.model.EngineMode
import com.mhrahmankwoshik.chessy.data.model.PieceColor

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("chessy_prefs", Context.MODE_PRIVATE)

    var playerColor: PieceColor
        get() {
            val name = prefs.getString("player_color", PieceColor.WHITE.name)
            return try { PieceColor.valueOf(name!!) } catch (e: Exception) { PieceColor.WHITE }
        }
        set(value) = prefs.edit().putString("player_color", value.name).apply()

    var engineDepth: Int
        get() = prefs.getInt("engine_depth", 10)
        set(value) = prefs.edit().putInt("engine_depth", value).apply()

    var engineMode: EngineMode
        get() {
            val name = prefs.getString("engine_mode", EngineMode.TERMUX_SOCKET.name)
            return try { EngineMode.valueOf(name!!) } catch (e: Exception) { EngineMode.TERMUX_SOCKET }
        }
        set(value) = prefs.edit().putString("engine_mode", value.name).apply()

    var socketPort: Int
        get() = prefs.getInt("socket_port", 2222)
        set(value) = prefs.edit().putInt("socket_port", value).apply()

    /** Port of the second Stockfish bridge used only for the evaluation bar. */
    var evalPort: Int
        get() = prefs.getInt("eval_port", 2223)
        set(value) = prefs.edit().putInt("eval_port", value).apply()

    /** Command or path, in Termux, of the UCI engine behind the eval bridge. */
    var evalEnginePath: String
        get() = prefs.getString("eval_engine_path", "stockfish")?.takeIf { it.isNotBlank() } ?: "stockfish"
        set(value) = prefs.edit().putString("eval_engine_path", value).apply()

    var isEvalBarEnabled: Boolean
        get() = prefs.getBoolean("is_eval_bar_enabled", true)
        set(value) = prefs.edit().putBoolean("is_eval_bar_enabled", value).apply()

    /** Label moves (Brilliant, Blunder, …) using the eval bridge. */
    var isMoveClassificationEnabled: Boolean
        get() = prefs.getBoolean("is_move_classification_enabled", true)
        set(value) = prefs.edit().putBoolean("is_move_classification_enabled", value).apply()

    /** Site whose pieces the board scanner reads: "lichess" or "chesscom". */
    var scanSite: String
        get() = prefs.getString("scan_site", "lichess") ?: "lichess"
        set(value) = prefs.edit().putString("scan_site", value).apply()

    var customEnginePath: String
        get() = prefs.getString("custom_engine_path", "stockfish") ?: "stockfish"
        set(value) = prefs.edit().putString("custom_engine_path", value).apply()

    var isManuallyVerified: Boolean
        get() = prefs.getBoolean("is_manually_verified", false)
        set(value) = prefs.edit().putBoolean("is_manually_verified", value).apply()

    var selectedOpeningIds: Set<String>
        get() {
            return prefs.getStringSet("selected_openings", null) ?: emptySet()
        }
        set(value) = prefs.edit().putStringSet("selected_openings", value).apply()

    var isOpeningBookEnabled: Boolean
        get() = prefs.getBoolean("is_opening_book_enabled", true)
        set(value) = prefs.edit().putBoolean("is_opening_book_enabled", value).apply()

    /** A game in progress, kept so it survives the app being closed or killed. */
    data class SavedGame(
        val playerColor: PieceColor,
        /** FEN it started from, or null for the standard starting position. */
        val startFen: String?,
        val movesUci: List<String>,
        val lockedOpeningId: String?,
        val isBoardFlipped: Boolean
    )

    var savedGame: SavedGame?
        get() {
            if (!prefs.getBoolean("saved_game", false)) return null
            val color = runCatching {
                PieceColor.valueOf(prefs.getString("saved_game_player_color", null) ?: return null)
            }.getOrNull() ?: return null
            return SavedGame(
                playerColor = color,
                startFen = prefs.getString("saved_game_start_fen", null),
                movesUci = prefs.getString("saved_game_moves", "").orEmpty().split(' ').filter { it.isNotBlank() },
                lockedOpeningId = prefs.getString("saved_game_locked_opening", null),
                isBoardFlipped = prefs.getBoolean("saved_game_flipped", false)
            )
        }
        set(value) {
            val edit = prefs.edit()
            if (value == null) {
                edit.remove("saved_game").remove("saved_game_player_color").remove("saved_game_start_fen")
                    .remove("saved_game_moves").remove("saved_game_locked_opening").remove("saved_game_flipped")
            } else {
                edit.putBoolean("saved_game", true)
                    .putString("saved_game_player_color", value.playerColor.name)
                    .putString("saved_game_start_fen", value.startFen)
                    .putString("saved_game_moves", value.movesUci.joinToString(" "))
                    .putString("saved_game_locked_opening", value.lockedOpeningId)
                    .putBoolean("saved_game_flipped", value.isBoardFlipped)
            }
            edit.apply()
        }

    fun getEngineConfig(): EngineConfig {
        return EngineConfig(
            mode = engineMode,
            depth = engineDepth,
            socketPort = socketPort,
            customEnginePath = customEnginePath,
            isManuallyVerified = isManuallyVerified
        )
    }
}
