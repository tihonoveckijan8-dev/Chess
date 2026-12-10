package com.chessrating.app.data

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Square

/**
 * Правила шахмат делегированы chesslib: легальные ходы, шах, мат,
 * пат, рокировка, взятие на проходе и превращение пешки.
 */
class ChessGame {
    private var board = Board()
    val history = mutableListOf<String>()
    var completedGames = 0
        private set

    val status: String
        get() = when {
            board.isMated() -> "Мат"
            board.isStaleMate() -> "Пат"
            board.isDraw() -> "Ничья"
            board.getSideToMove().toString() == "WHITE" -> "Ход белых"
            else -> "Ход чёрных"
        }

    val moveCount: Int get() = history.size
    fun fen(): String = board.getFen()

    /** Applies a standard UCI move returned by Stockfish (for example e7e5). */
    fun playUci(uci: String): Boolean {
        if (uci.length < 4) return false
        val from = uci.substring(0, 2).uppercase()
        val to = uci.substring(2, 4).uppercase()
        return play(from, to)
    }
    val isFinished: Boolean
        get() = board.isMated() || board.isStaleMate() || board.isDraw()

    /** Result from White's perspective: 1.0, 0.0, or 0.5. */
    val whiteScore: Double?
        get() = when {
            !isFinished -> null
            board.isMated() && board.getSideToMove().toString() == "WHITE" -> 0.0
            board.isMated() -> 1.0
            else -> 0.5
        }

    fun reset() {
        board = Board()
        history.clear()
    }

    /**
     * Восстанавливает незавершённую или завершённую партию повторным
     * применением сохранённых координатных ходов от начальной позиции.
     */
    fun restore(savedMoves: List<String>, savedCompletedGames: Int) {
        board = Board()
        history.clear()
        savedMoves.forEach { notation ->
            val squares = notation.split("-")
            if (squares.size == 2) {
                val move = board.legalMoves().firstOrNull {
                    it.from.toString() == squares[0] && it.to.toString() == squares[1]
                }
                if (move != null && board.doMove(move)) history.add(notation)
            }
        }
        completedGames = savedCompletedGames.coerceAtLeast(0)
    }

    fun legalDestinations(from: String): Set<String> =
        board.legalMoves()
            .filter { it.from.toString() == from }
            .map { it.to.toString() }
            .toSet()

    fun hasCurrentSidePiece(square: String): Boolean {
        val piece = board.getPiece(Square.valueOf(square)).toString()
        if (piece == "NONE") return false
        val whiteToMove = board.getSideToMove().toString() == "WHITE"
        return if (whiteToMove) piece.startsWith("WHITE_") else piece.startsWith("BLACK_")
    }

    fun play(from: String, to: String): Boolean {
        val move = board.legalMoves().firstOrNull {
            it.from.toString() == from && it.to.toString() == to
        } ?: return false

        val notation = "${move.from}-${move.to}"
        if (!board.doMove(move)) return false
        history.add(notation)
        if (isFinished) completedGames++
        return true
    }

    fun boardRows(): List<List<Pair<String, String>>> =
        (7 downTo 0).map { rank ->
            (0..7).map { file ->
                val square = "${'A' + file}${rank + 1}"
                square to glyph(board.getPiece(Square.valueOf(square)).toString())
            }
        }

    private fun glyph(piece: String): String = when (piece) {
        "WHITE_KING" -> "♔"
        "WHITE_QUEEN" -> "♕"
        "WHITE_ROOK" -> "♖"
        "WHITE_BISHOP" -> "♗"
        "WHITE_KNIGHT" -> "♘"
        "WHITE_PAWN" -> "♙"
        "BLACK_KING" -> "♚"
        "BLACK_QUEEN" -> "♛"
        "BLACK_ROOK" -> "♜"
        "BLACK_BISHOP" -> "♝"
        "BLACK_KNIGHT" -> "♞"
        "BLACK_PAWN" -> "♟"
        else -> ""
    }
}
