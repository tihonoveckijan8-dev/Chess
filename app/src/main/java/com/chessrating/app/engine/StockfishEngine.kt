package com.chessrating.app.engine

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Minimal UCI bridge for the bundled Stockfish Android executable.
 * Calls are made from Dispatchers.IO; one engine process is reused per activity.
 */
data class EngineAnalysis(val bestMove: String, val evaluation: String, val depth: Int, val scoreCentipawns: Int? = null, val mateIn: Int? = null)

class StockfishEngine(context: Context) {
    private val binary = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")
    private val workingDirectory = context.filesDir
    private var process: Process? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null

    @Synchronized
    fun bestMove(fen: String, requestedElo: Int): String? {
        if (!ensureStarted()) return null
        val input = writer ?: return null
        val output = reader ?: return null

        input.write("setoption name Threads value 1\n")
        input.write("setoption name Hash value 64\n")
        if (requestedElo < 1320) {
            // Stockfish UCI_Elo starts at 1320; use Skill Level for the lower range.
            val skill = (((requestedElo.coerceIn(100, 1319) - 100) / 1219.0) * 8.0).toInt()
            input.write("setoption name UCI_LimitStrength value false\n")
            input.write("setoption name Skill Level value $skill\n")
        } else {
            input.write("setoption name Skill Level value 20\n")
            input.write("setoption name UCI_LimitStrength value true\n")
            input.write("setoption name UCI_Elo value ${requestedElo.coerceIn(1320, 3000)}\n")
        }
        input.write("position fen $fen\n")
        input.write("go movetime 900\n")
        input.flush()

        while (true) {
            val line = output.readLine() ?: return null
            if (line.startsWith("bestmove ")) {
                val move = line.substringAfter("bestmove ").substringBefore(' ').trim()
                return move.takeUnless { it.isBlank() || it == "0000" }
            }
        }
    }


    @Synchronized
    fun analyze(fen: String, requestedElo: Int, depthLimit: Int = 14, fullStrength: Boolean = false): EngineAnalysis? {
        if (!ensureStarted()) return null
        val input = writer ?: return null
        val output = reader ?: return null

        input.write("setoption name Threads value 1\n")
        input.write("setoption name Hash value 64\n")
        if (fullStrength) {
            input.write("setoption name UCI_LimitStrength value false\n")
            input.write("setoption name Skill Level value 20\n")
        } else if (requestedElo < 1320) {
            val skill = (((requestedElo.coerceIn(100, 1319) - 100) / 1219.0) * 8.0).toInt()
            input.write("setoption name UCI_LimitStrength value false\n")
            input.write("setoption name Skill Level value $skill\n")
        } else {
            input.write("setoption name Skill Level value 20\n")
            input.write("setoption name UCI_LimitStrength value true\n")
            input.write("setoption name UCI_Elo value ${requestedElo.coerceIn(1320, 3000)}\n")
        }
        input.write("position fen $fen\n")
        input.write("go depth ${depthLimit.coerceIn(8, 18)}\n")
        input.flush()

        var depth = 0
        var evaluation = "Оценка не получена"
        var scoreCentipawns: Int? = null
        var mateIn: Int? = null
        while (true) {
            val line = output.readLine() ?: return null
            if (line.startsWith("info ")) {
                val parts = line.split(' ')
                val depthIndex = parts.indexOf("depth")
                if (depthIndex >= 0 && depthIndex + 1 < parts.size) {
                    depth = parts[depthIndex + 1].toIntOrNull() ?: depth
                }
                val scoreIndex = parts.indexOf("score")
                if (scoreIndex >= 0 && scoreIndex + 2 < parts.size) {
                    val value = parts[scoreIndex + 2].toIntOrNull()
                    when (parts[scoreIndex + 1]) {
                        "cp" -> if (value != null) {
                            scoreCentipawns = value
                            mateIn = null
                            val pawns = value / 100.0
                            evaluation = "${if (pawns > 0) "+" else ""}${"%.2f".format(java.util.Locale.US, pawns)}"
                        }
                        "mate" -> if (value != null) {
                            mateIn = value
                            scoreCentipawns = null
                            evaluation = if (value > 0) "Мат в $value" else "Мат у соперника в ${kotlin.math.abs(value)}"
                        }
                    }
                }
            }
            if (line.startsWith("bestmove ")) {
                val move = line.substringAfter("bestmove ").substringBefore(' ').trim()
                if (move.isBlank() || move == "0000") return null
                return EngineAnalysis(move, evaluation.trim(), depth, scoreCentipawns, mateIn)
            }
        }
    }

    private fun ensureStarted(): Boolean {
        if (process?.isAlive == true) return true
        if (!binary.exists()) throw IllegalStateException("Stockfish binary is missing from this APK")
        if (!binary.canExecute()) binary.setExecutable(true, false)
        val started = ProcessBuilder(binary.absolutePath)
            .directory(workingDirectory)
            .redirectErrorStream(true)
            .start()
        process = started
        reader = BufferedReader(InputStreamReader(started.inputStream))
        writer = BufferedWriter(OutputStreamWriter(started.outputStream))

        val input = writer ?: return false
        input.write("uci\n")
        input.flush()
        if (!readUntil("uciok")) return false
        input.write("isready\n")
        input.flush()
        return readUntil("readyok")
    }

    private fun readUntil(expected: String): Boolean {
        val output = reader ?: return false
        while (true) {
            val line = output.readLine() ?: return false
            if (line.trim() == expected) return true
        }
    }

    @Synchronized
    fun close() {
        runCatching {
            writer?.write("quit\n")
            writer?.flush()
        }
        runCatching { process?.destroy() }
        runCatching { reader?.close() }
        runCatching { writer?.close() }
        process = null
        reader = null
        writer = null
    }
}
