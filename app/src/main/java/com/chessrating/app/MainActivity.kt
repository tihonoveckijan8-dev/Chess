package com.chessrating.app

import android.os.Bundle
import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chessrating.app.data.ChessGame
import com.chessrating.app.engine.StockfishEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.chessrating.app.ui.ChessRatingTheme

private data class MoveReviewRow(val ply: Int, val move: String, val evaluation: String, val loss: Int, val verdict: String, val bestAlternative: String?, val evaluationCp: Int)

private fun encodeReview(startScore: Int, rows: List<MoveReviewRow>): String {
    val json = JSONObject().put("startScore", startScore).put("rows", JSONArray().apply {
        rows.forEach { row ->
            put(JSONObject()
                .put("ply", row.ply)
                .put("move", row.move)
                .put("evaluation", row.evaluation)
                .put("loss", row.loss)
                .put("verdict", row.verdict)
                .put("bestAlternative", row.bestAlternative ?: JSONObject.NULL)
                .put("evaluationCp", row.evaluationCp))
        }
    })
    return Base64.encodeToString(json.toString().toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)
}

private fun decodeReview(encoded: String): Pair<Int, List<MoveReviewRow>>? = runCatching {
    val json = JSONObject(String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8))
    val rowsJson = json.getJSONArray("rows")
    val rows = (0 until rowsJson.length()).map { index ->
        val row = rowsJson.getJSONObject(index)
        MoveReviewRow(
            ply = row.getInt("ply"),
            move = row.getString("move"),
            evaluation = row.getString("evaluation"),
            loss = row.getInt("loss"),
            verdict = row.getString("verdict"),
            bestAlternative = row.optString("bestAlternative").takeIf { it.isNotBlank() && it != "null" },
            evaluationCp = row.getInt("evaluationCp")
        )
    }
    json.getInt("startScore") to rows
}.getOrNull()


// WHY: the Storage Access Framework lets the user choose where the report is saved,
// without broad storage permissions or exposing a file:// URI to other apps.
private fun writeReviewPdf(
    context: Context,
    uri: Uri,
    rows: List<MoveReviewRow>,
    startScore: Int,
    playerRating: Int,
    opponentRating: Int
) {
    val document = PdfDocument()
    val width = 595
    val height = 842
    val margin = 44f
    val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(35, 40, 48)
        textSize = 10f
    }
    val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(105, 114, 126)
        textSize = 9f
    }
    val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(28, 43, 68)
        textSize = 19f
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
    }
    val subheading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(42, 66, 104)
        textSize = 12f
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
    }
    val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(55, 102, 190)
        strokeWidth = 2.4f
        style = Paint.Style.STROKE
    }
    var pageNumber = 1
    var page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
    var canvas = page.canvas
    var y = 52f

    fun startNextPage() {
        document.finishPage(page)
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
        canvas = page.canvas
        y = 52f
        canvas.drawText("CHESS RATING · ОТЧЁТ РАЗБОРА", margin, y, subheading)
        y += 28f
    }

    canvas.drawText("CHESS RATING", margin, y, subheading)
    y += 30f
    canvas.drawText("Разбор шахматной партии", margin, y, heading)
    y += 24f
    canvas.drawText("Дата отчёта: " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date()), margin, y, muted)
    y += 24f
    canvas.drawText("Рейтинг игрока: $playerRating    Рейтинг соперника: $opponentRating", margin, y, body)
    y += 28f
    canvas.drawText("Итоги и точность", margin, y, subheading)
    y += 18f

    fun accuracy(white: Boolean): Double {
        val sideRows = rows.filter { (it.ply % 2 == 1) == white }
        return if (sideRows.isEmpty()) 100.0 else
            (100.0 - sideRows.map { it.loss }.average() / 4.0).coerceIn(0.0, 100.0)
    }
    val inaccuracies = rows.count { it.verdict == "Неточность" }
    val mistakes = rows.count { it.verdict == "Ошибка" }
    val blunders = rows.count { it.verdict == "Грубая ошибка" }
    canvas.drawText("Белые: %.1f%%     Чёрные: %.1f%%".format(Locale.US, accuracy(true), accuracy(false)), margin, y, body)
    y += 16f
    canvas.drawText("Неточности: $inaccuracies    Ошибки: $mistakes    Грубые ошибки: $blunders", margin, y, body)
    y += 26f

    canvas.drawText("График оценки (перспектива белых)", margin, y, subheading)
    y += 12f
    val chartValues = listOf(startScore) + rows.map { it.evaluationCp }
    val chartLeft = margin
    val chartTop = y
    val chartWidth = width - margin * 2
    val chartHeight = 94f
    val center = chartTop + chartHeight / 2f
    val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.LTGRAY
        strokeWidth = 0.8f
    }
    canvas.drawLine(chartLeft, center, chartLeft + chartWidth, center, grid)
    if (chartValues.size > 1) {
        val path = Path()
        chartValues.forEachIndexed { index, score ->
            val x = chartLeft + chartWidth * index / (chartValues.size - 1).toFloat()
            val normalized = (score / 500f).coerceIn(-1f, 1f)
            val pointY = center - normalized * (chartHeight / 2f - 5f)
            if (index == 0) path.moveTo(x, pointY) else path.lineTo(x, pointY)
        }
        canvas.drawPath(path, accent)
    }
    y += chartHeight + 22f
    canvas.drawText("Ходы и рекомендации Stockfish", margin, y, subheading)
    y += 20f

    rows.forEach { row ->
        if (y > 770f) startNextPage()
        canvas.drawText(row.move, margin, y, subheading)
        canvas.drawText("${row.verdict} · оценка ${row.evaluation} · потеря %.2f".format(Locale.US, row.loss / 100.0), margin + 145f, y, body)
        y += 15f
        val alternative = row.bestAlternative?.let { "Лучшая альтернатива: $it" } ?: "Лучшая альтернатива: —"
        canvas.drawText(alternative, margin + 10f, y, muted)
        y += 20f
        canvas.drawLine(margin, y, width - margin, y, grid)
        y += 10f
    }
    if (y > 785f) startNextPage()
    y += 8f
    canvas.drawText("Методика: точность — внутренняя учебная оценка по средней потере в сантипешках", margin, y, muted)
    y += 13f
    canvas.drawText("(100 − средняя потеря / 4). Это не метрика FIDE и не точность Chess.com.", margin, y, muted)

    document.finishPage(page)
    try {
        context.contentResolver.openOutputStream(uri)?.use { output ->
            document.writeTo(output)
        } ?: throw IllegalStateException("Не удалось открыть выбранный файл для записи")
    } finally {
        document.close()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChessRatingTheme { ChessRatingApp() } }
    }
}

@Composable
private fun ChessRatingApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("chess_rating", 0) }
    val scope = rememberCoroutineScope()
    val engine = remember(context) { StockfishEngine(context) }
    DisposableEffect(engine) { onDispose { engine.close() } }
    val game = remember {
        ChessGame().apply {
            val savedMoves = prefs.getString("saved_moves", "").orEmpty()
                .split(",").filter { it.isNotBlank() }
            restore(savedMoves, prefs.getInt("completed_games", 0))
        }
    }
    fun persistGame() {
        prefs.edit()
            .putString("saved_moves", game.history.joinToString(","))
            .putInt("completed_games", game.completedGames)
            .apply()
    }
    var revision by remember { mutableIntStateOf(0) }
    var myRating by remember { mutableIntStateOf(prefs.getInt("my_rating", 1200)) }
    var opponentRating by remember { mutableIntStateOf(prefs.getInt("opponent_rating", 1200)) }
    var selected by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf("Игра") }
    var showSettings by remember { mutableStateOf(false) }
    var playAgainstComputer by remember { mutableStateOf(prefs.getBoolean("vs_computer", true)) }
    var engineThinking by remember { mutableStateOf(false) }
    var engineStatus by remember { mutableStateOf("Stockfish 19 готов к игре") }
    var analysisBusy by remember { mutableStateOf(false) }
    var analysisResult by remember { mutableStateOf<String?>(null) }
    var reviewBusy by remember { mutableStateOf(false) }
    var reviewProgress by remember { mutableStateOf("") }
    var reviewRows by remember { mutableStateOf<List<MoveReviewRow>>(emptyList()) }
    var reviewStartScore by remember { mutableIntStateOf(0) }
    var exportStatus by remember { mutableStateOf("") }
    val reviewPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            val reportRows = reviewRows.toList()
            val reportStartScore = reviewStartScore
            val reportPlayerRating = myRating
            val reportOpponentRating = opponentRating
            scope.launch {
                exportStatus = "Формирую PDF…"
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        writeReviewPdf(context, uri, reportRows, reportStartScore, reportPlayerRating, reportOpponentRating)
                    }
                }
                exportStatus = if (result.isSuccess) "PDF-отчёт сохранён." else
                    "Не удалось создать PDF: ${result.exceptionOrNull()?.message ?: "ошибка записи"}"
            }
        }
    }
    val reviewReplayGame = remember { ChessGame() }
    var reviewReplayPly by remember { mutableIntStateOf(0) }
    var reviewReplayRevision by remember { mutableIntStateOf(0) }
    var wins by remember { mutableIntStateOf(prefs.getInt("wins", 0)) }
    var losses by remember { mutableIntStateOf(prefs.getInt("losses", 0)) }
    var draws by remember { mutableIntStateOf(prefs.getInt("draws", 0)) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var gameHistory by remember {
        mutableStateOf(prefs.getString("game_history", "").orEmpty().split("\n").filter { it.isNotBlank() })
    }
    // WHY: replay uses a separate board so opening an archived game never changes the live game.
    val replayGame = remember { ChessGame() }
    var replayEntry by remember { mutableStateOf<String?>(null) }
    var replayMoves by remember { mutableStateOf<List<String>>(emptyList()) }
    var replayReviewRows by remember { mutableStateOf<List<MoveReviewRow>>(emptyList()) }
    var replayReviewStartScore by remember { mutableIntStateOf(0) }
    var replayPly by remember { mutableIntStateOf(0) }
    var replayRevision by remember { mutableIntStateOf(0) }
    val archivePgnLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-chess-pgn")
    ) { uri ->
        if (uri != null) {
            val archiveParts = replayEntry.orEmpty().split("|", limit = 5)
            val archivedMoves = replayMoves.toList()
            val archivedSan = replayGame.pgnSan()
            val archivedResult = when (archiveParts.getOrElse(1) { "" }) {
                "Победа" -> "1-0"
                "Поражение" -> "0-1"
                "Ничья" -> "1/2-1/2"
                else -> "*"
            }
            val archivedDate = runCatching {
                val parsed = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).parse(archiveParts.getOrElse(0) { "" })
                if (parsed != null) SimpleDateFormat("yyyy.MM.dd", Locale.US).format(parsed) else "????.??.??"
            }.getOrDefault("????.??.??")
            val pgn = buildString {
                appendLine("[Event \"Chess Rating Archive\"]")
                appendLine("[Site \"Local device\"]")
                appendLine("[Date \"$archivedDate\"]")
                appendLine("[Round \"-\"]")
                appendLine("[White \"Player\"]")
                appendLine("[Black \"Opponent\"]")
                appendLine("[Result \"$archivedResult\"]")
                appendLine()
                append(archivedSan)
                if (isNotEmpty()) append(" ")
                append(archivedResult)
            }
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(pgn.toByteArray(Charsets.UTF_8)) }
                            ?: throw IllegalStateException("Не удалось открыть файл для записи")
                    }
                }
                exportStatus = if (result.isSuccess) "PGN архивной партии сохранён." else
                    "Не удалось сохранить PGN: ${result.exceptionOrNull()?.message ?: "ошибка записи"}"
            }
        }
    }
    var resultProcessed by remember { mutableStateOf(game.isFinished) }
    val clockPresets = listOf("1+0", "3+2", "5+0", "10+0", "15+10")
    var clockPreset by remember { mutableStateOf(prefs.getString("clock_preset", "10+0") ?: "10+0") }
    fun initialClockMillis(preset: String = clockPreset): Long =
        (preset.substringBefore("+").toLongOrNull() ?: 10L) * 60_000L
    fun incrementMillis(preset: String = clockPreset): Long =
        (preset.substringAfter("+", "0").toLongOrNull() ?: 0L) * 1_000L
    var whiteMillis by remember {
        mutableLongStateOf(prefs.getLong("white_clock_ms", initialClockMillis()).coerceAtLeast(0L))
    }
    var blackMillis by remember {
        mutableLongStateOf(prefs.getLong("black_clock_ms", initialClockMillis()).coerceAtLeast(0L))
    }
    var clockStarted by remember {
        mutableStateOf(prefs.getBoolean("clock_started", false) && game.moveCount > 0 && !game.isFinished)
    }
    // WHY: persist remaining time independently from moves so a process restart can resume
    // the same clock instead of silently granting a fresh time control.
    fun persistClock() {
        prefs.edit()
            .putLong("white_clock_ms", whiteMillis)
            .putLong("black_clock_ms", blackMillis)
            .putBoolean("clock_started", clockStarted)
            .putString("clock_preset", clockPreset)
            .apply()
    }

    // WHY: both the human and engine move handlers can observe a terminal position.
    // This guard prevents duplicate rating and statistics updates.
    fun recordResult(score: Double) {
        if (resultProcessed) return
        resultProcessed = true
        clockStarted = false
        persistClock()
        val expected = 1.0 / (1.0 + Math.pow(10.0, (opponentRating - myRating) / 400.0))
        val delta = kotlin.math.round(32.0 * (score - expected)).toInt()
        myRating = (myRating + delta).coerceIn(100, 3000)
        when {
            score > 0.5 -> wins++
            score < 0.5 -> losses++
            else -> draws++
        }
        prefs.edit()
            .putInt("my_rating", myRating)
            .putInt("wins", wins)
            .putInt("losses", losses)
            .putInt("draws", draws)
            .apply()
        val outcome = when {
            score > 0.5 -> "Победа"
            score < 0.5 -> "Поражение"
            else -> "Ничья"
        }
        resultMessage = "$outcome. Изменение ELO: $delta"
        // WHY: keep a compact local archive so completed games survive app restarts.
        val timestamp = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
        val entry = "$timestamp|$outcome|$delta|${game.history.joinToString(",")}"
        gameHistory = (listOf(entry) + gameHistory).take(30)
        prefs.edit().putString("game_history", gameHistory.joinToString("\n")).apply()
    }
    fun finishGameIfNeeded() {
        game.whiteScore?.let(::recordResult)
    }

    // WHY: the clock follows the side to move and pauses while Stockfish is calculating.
    LaunchedEffect(clockStarted, engineThinking, game.status, revision, resultProcessed) {
        while (clockStarted && !engineThinking && !game.isFinished && !resultProcessed) {
            delay(1_000)
            if (game.status == "Ход белых") {
                whiteMillis = (whiteMillis - 1_000L).coerceAtLeast(0L)
                persistClock()
                if (whiteMillis == 0L) recordResult(0.0)
            } else if (game.status == "Ход чёрных") {
                blackMillis = (blackMillis - 1_000L).coerceAtLeast(0L)
                persistClock()
                if (blackMillis == 0L) recordResult(1.0)
            }
        }
    }

    fun formatClock(millis: Long): String {
        val totalSeconds = (millis / 1_000L).coerceAtLeast(0L)
        return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
    }

    val targets = remember(revision, selected) {
        selected?.let(game::legalDestinations).orEmpty()
    }

    Scaffold(
        containerColor = Color(0xFF101216),
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF191D23)) {
                listOf("Игра", "Анализ", "Статистика", "Профиль").forEach { label ->
                    NavigationBarItem(
                        selected = tab == label,
                        onClick = { tab = label },
                        icon = { Text(when (label) { "Игра" -> "♟"; "Анализ" -> "⌕"; "Статистика" -> "▥"; else -> "●" }) },
                        label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color(0xFF8DAAFF),
                            selectedTextColor = Color(0xFF8DAAFF),
                            indicatorColor = Color(0xFF293650),
                            unselectedTextColor = Color(0xFF9AA2AE)
                        )
                    )
                }
            }
        }
    ) { padding ->
        when (tab) {
            "Игра" -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("CHESS RATING", color = Color(0xFF8DAAFF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text("Твоя шахматная арена", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { showSettings = true }) { Text("⚙") }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RatingCard("ТВОЙ РЕЙТИНГ", myRating.toString(), Modifier.weight(1f))
                        RatingCard("СОПЕРНИК", opponentRating.toString(), Modifier.weight(1f))
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Контроль времени", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                clockPresets.forEach { preset ->
                                    Text(
                                        preset,
                                        color = if (clockPreset == preset) Color.White else Color(0xFF9AA2AE),
                                        fontSize = 11.sp,
                                        modifier = Modifier.weight(1f).background(
                                            if (clockPreset == preset) Color(0xFF344A70) else Color(0xFF242A33),
                                            RoundedCornerShape(8.dp)
                                        ).clickable {
                                            if (!clockStarted || game.moveCount == 0) {
                                                clockPreset = preset
                                                whiteMillis = initialClockMillis(preset)
                                                blackMillis = initialClockMillis(preset)
                                                persistClock()
                                            }
                                        }.padding(vertical = 9.dp),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("БЕЛЫЕ", color = Color(0xFF9AA2AE), fontSize = 10.sp)
                                    Text(formatClock(whiteMillis), color = if (game.status == "Ход белых" && clockStarted) Color(0xFF8DAAFF) else Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("ЧЁРНЫЕ", color = Color(0xFF9AA2AE), fontSize = 10.sp)
                                    Text(formatClock(blackMillis), color = if (game.status == "Ход чёрных" && clockStarted) Color(0xFF8DAAFF) else Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Играть против Stockfish", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(if (engineThinking) "Компьютер рассчитывает ход…" else engineStatus, color = Color(0xFF9AA2AE), fontSize = 11.sp)
                            }
                            Switch(
                                checked = playAgainstComputer,
                                onCheckedChange = {
                                    playAgainstComputer = it
                                    prefs.edit().putBoolean("vs_computer", it).apply()
                                    engineStatus = if (it) "Stockfish 19 готов к игре" else "Режим игры вдвоём"
                                },
                                enabled = !engineThinking
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Текущая партия", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(game.status, color = Color(0xFF9AA2AE), fontSize = 12.sp)
                        }
                        TextButton(onClick = {
                            game.reset(); persistGame(); selected = null; engineThinking = false
                            resultProcessed = false; resultMessage = null; clockStarted = false
                            whiteMillis = initialClockMillis(); blackMillis = initialClockMillis()
                            persistClock(); revision++
                        }) { Text("Новая партия") }
                    }
                }
                item {
                    ChessBoard(
                        board = game.boardRows(),
                        selected = selected,
                        legalTargets = targets,
                        onSquare = { square ->
                            if (!engineThinking && !resultProcessed) {
                                if (selected != null && square in targets) {
                                    val movingSide = game.status
                                    val played = game.play(selected!!, square)
                                    if (played) {
                                        if (clockStarted) {
                                            if (movingSide == "Ход белых") whiteMillis += incrementMillis()
                                            else blackMillis += incrementMillis()
                                        } else clockStarted = true
                                        persistClock()
                                        persistGame(); finishGameIfNeeded()
                                    }
                                    selected = null
                                    revision++
                                    if (played && playAgainstComputer && !game.isFinished) {
                                        val positionFen = game.fen()
                                        val targetElo = opponentRating
                                        engineThinking = true
                                        engineStatus = "Stockfish анализирует позицию…"
                                        scope.launch {
                                            val reply = withContext(Dispatchers.IO) {
                                                runCatching { engine.bestMove(positionFen, targetElo) }.getOrNull()
                                            }
                                            if (reply != null && game.playUci(reply)) {
                                                blackMillis += incrementMillis()
                                                persistClock()
                                                persistGame()
                                                finishGameIfNeeded()
                                                engineStatus = "Ход компьютера: ${reply.lowercase()}"
                                            } else {
                                                engineStatus = "Не удалось получить ход Stockfish"
                                            }
                                            engineThinking = false
                                            revision++
                                        }
                                    }
                                } else if (game.hasCurrentSidePiece(square) &&
                                    (!playAgainstComputer || game.status == "Ход белых")) {
                                    selected = square
                                } else selected = null
                            }
                        }
                    )
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("История ходов", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("${game.moveCount} ходов", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            if (game.history.isEmpty()) Text("Сделай первый ход", color = Color(0xFF9AA2AE))
                            game.history.takeLast(10).forEachIndexed { index, move ->
                                Text("${game.history.size - minOf(10, game.history.size) + index + 1}. $move", color = Color.White, modifier = Modifier.padding(vertical = 3.dp))
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            val pgnResult = when {
                                resultMessage?.startsWith("Победа") == true -> "1-0"
                                resultMessage?.startsWith("Поражение") == true -> "0-1"
                                resultMessage?.startsWith("Ничья") == true -> "1/2-1/2"
                                game.whiteScore == 1.0 -> "1-0"
                                game.whiteScore == 0.0 -> "0-1"
                                game.whiteScore == 0.5 -> "1/2-1/2"
                                else -> "*"
                            }
                            val pgnDate = SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date())
                            val pgn = buildString {
                                appendLine("[Event \"Chess Rating\"]")
                                appendLine("[Site \"Local device\"]")
                                appendLine("[Date \"$pgnDate\"]")
                                appendLine("[Round \"-\"]")
                                appendLine("[White \"Player\"]")
                                appendLine("[Black \"${if (playAgainstComputer) "Stockfish" else "Opponent"}\"]")
                                appendLine("[WhiteElo \"$myRating\"]")
                                appendLine("[BlackElo \"$opponentRating\"]")
                                appendLine("[Result \"$pgnResult\"]")
                                appendLine()
                                append(game.pgnSan())
                                append(" $pgnResult")
                            }
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/x-chess-pgn"
                                putExtra(Intent.EXTRA_SUBJECT, "Chess Rating — PGN")
                                putExtra(Intent.EXTRA_TEXT, pgn)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Экспорт партии PGN"))
                        },
                        enabled = game.moveCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Экспортировать PGN") }
                }
            }

            "Анализ" -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text("Анализ позиции", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Text("Stockfish рассчитывает лучший ход и оценку текущей позиции.", color = Color(0xFF9AA2AE), fontSize = 13.sp)
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Текущая позиция", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(game.status, color = Color(0xFF9AA2AE), fontSize = 11.sp)
                            }
                            ChessBoard(
                                board = game.boardRows(),
                                selected = null,
                                legalTargets = emptySet(),
                                onSquare = {}
                            )
                            Text("Ходов: ${game.moveCount} · Сила анализа: ELO $opponentRating", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                        }
                    }
                }
                item {
                    Button(
                        onClick = {
                            if (!analysisBusy && !engineThinking) {
                                analysisBusy = true
                                engineThinking = true
                                analysisResult = null
                                val positionFen = game.fen()
                                val targetElo = opponentRating
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { engine.analyze(positionFen, targetElo) }.getOrNull()
                                    }
                                    analysisResult = if (result != null) {
                                        "Лучший ход: ${result.bestMove.uppercase()}\nОценка: ${result.evaluation} (со стороны хода)\nГлубина: ${result.depth}"
                                    } else {
                                        "Не удалось получить анализ. Проверь доступность Stockfish в APK."
                                    }
                                    analysisBusy = false
                                    engineThinking = false
                                }
                            }
                        },
                        enabled = !analysisBusy && !engineThinking,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (analysisBusy) "Анализирую…" else "Проанализировать позицию")
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("Результат анализа", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                analysisResult ?: "Нажми «Проанализировать позицию», чтобы получить лучший ход и оценку.",
                                color = if (analysisResult == null) Color(0xFF9AA2AE) else Color(0xFFBFD0FF),
                                fontSize = 14.sp,
                                lineHeight = 21.sp
                            )
                        }
                    }
                    Text("Оценка Stockfish показывается с точки зрения стороны, которая должна ходить. Это анализ движка, а не гарантия результата партии.", color = Color(0xFF737E8D), fontSize = 11.sp)
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Разбор всей партии", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text("Stockfish сравнит оценку до и после каждого хода. Анализ выполняется на полной силе движка, глубина 10.", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                        Button(
                            onClick = {
                                if (!reviewBusy && !engineThinking && game.moveCount > 0) {
                                    val fens = game.positionFens()
                                    val moves = game.history.toList()
                                    if (fens.size == moves.size + 1) {
                                        reviewBusy = true
                                        engineThinking = true
                                        reviewRows = emptyList()
                                        reviewStartScore = 0
                                        reviewReplayPly = 0
                                        reviewReplayGame.reset()
                                        reviewReplayRevision++
                                        reviewProgress = "Подготовка анализа…"
                                        scope.launch {
                                            try {
                                                val whiteScores = mutableListOf<Int>()
                                                val evalTexts = mutableListOf<String>()
                                                val bestMoves = mutableListOf<String>()
                                                fens.forEachIndexed { index, fen ->
                                                    reviewProgress = "Анализ позиции ${index + 1} из ${fens.size}"
                                                    val result = withContext(Dispatchers.IO) { engine.analyze(fen, 3000, 10, true) }
                                                        ?: throw IllegalStateException("Stockfish не вернул оценку позиции ${index + 1}")
                                                    val sideScore = result.scoreCentipawns
                                                        ?: result.mateIn?.let { if (it > 0) 10000 else -10000 }
                                                        ?: throw IllegalStateException("Нет числовой оценки для позиции ${index + 1}")
                                                    val whiteScore = if (fen.split(" ").getOrNull(1) == "w") sideScore else -sideScore
                                                    whiteScores.add(whiteScore)
                                                    bestMoves.add(result.bestMove)
                                                    evalTexts.add(if (result.mateIn != null) result.evaluation else "%+.2f".format(Locale.US, whiteScore / 100.0))
                                                }
                                                reviewStartScore = whiteScores.first()
                                                                        val completedRows = moves.mapIndexed { index, move ->
                                                    val rawLoss = if (index % 2 == 0) whiteScores[index] - whiteScores[index + 1] else whiteScores[index + 1] - whiteScores[index]
                                                    val loss = rawLoss.coerceAtLeast(0)
                                                    val verdict = when {
                                                        loss <= 30 -> "Хороший ход"
                                                        loss <= 100 -> "Неточность"
                                                        loss <= 250 -> "Ошибка"
                                                        else -> "Грубая ошибка"
                                                    }
                                                    val side = if (index % 2 == 0) "." else "…"
                                                    val actualUci = move.replace("-", "").lowercase(Locale.US)
                                                    val bestAlternative = bestMoves[index].takeIf { it.lowercase(Locale.US) != actualUci }?.uppercase(Locale.US)
                                                    MoveReviewRow(index + 1, "${index / 2 + 1}$side ${move.replace("-", "–")}", evalTexts[index + 1], loss, verdict, bestAlternative, whiteScores[index + 1])
                                                }
                                                reviewRows = completedRows
                                                if (game.isFinished) {
                                                    val encodedReview = encodeReview(whiteScores.first(), completedRows)
                                                    val moveKey = moves.joinToString(",")
                                                    val archiveIndex = gameHistory.indexOfFirst { archived ->
                                                        archived.split("|", limit = 5).getOrElse(3) { "" } == moveKey
                                                    }
                                                    if (archiveIndex >= 0) {
                                                        val archivedParts = gameHistory[archiveIndex].split("|", limit = 5)
                                                        val updatedEntry = archivedParts.take(4).joinToString("|") + "|" + encodedReview
                                                        gameHistory = gameHistory.toMutableList().also { it[archiveIndex] = updatedEntry }
                                                        prefs.edit().putString("game_history", gameHistory.joinToString("\n")).apply()
                                                        reviewProgress = "Готово: проверено ${moves.size} полуходов. Разбор сохранён в архиве."
                                                    } else {
                                                        reviewProgress = "Анализ завершён, но запись партии в архиве не найдена."
                                                    }
                                                } else {
                                                    reviewProgress = "Готово: проверено ${moves.size} полуходов. Для сохранения завершите партию."
                                                }
                                            } catch (error: Exception) {
                                                reviewProgress = "Ошибка анализа: ${error.message ?: "неизвестная ошибка"}"
                                            } finally {
                                                reviewBusy = false
                                                engineThinking = false
                                            }
                                        }
                                    } else {
                                        reviewProgress = "История ходов повреждена: позиции не совпадают с ходами."
                                    }
                                }
                            },
                            enabled = !reviewBusy && !engineThinking && game.moveCount > 0,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (reviewBusy) "Анализирую партию…" else "Проанализировать всю партию") }
                        if (reviewProgress.isNotBlank()) Text(reviewProgress, color = Color(0xFF8DAAFF), fontSize = 12.sp)
                    }
                }
                if (reviewRows.isNotEmpty()) {
                    item {
                        val inaccuracies = reviewRows.count { it.verdict == "Неточность" }
                        val mistakes = reviewRows.count { it.verdict == "Ошибка" }
                        val blunders = reviewRows.count { it.verdict == "Грубая ошибка" }
                        // WHY: accuracy is a transparent estimate derived from average centipawn loss,
                        // not an official FIDE or platform rating metric.
                        val whiteRows = reviewRows.filter { it.ply % 2 == 1 }
                        val blackRows = reviewRows.filter { it.ply % 2 == 0 }
                        fun averageLoss(rows: List<MoveReviewRow>): Double =
                            if (rows.isEmpty()) 0.0 else rows.map { it.loss }.average()
                        fun estimatedAccuracy(rows: List<MoveReviewRow>): Double =
                            (100.0 - averageLoss(rows) / 4.0).coerceIn(0.0, 100.0)
                        val whiteAccuracy = estimatedAccuracy(whiteRows)
                        val blackAccuracy = estimatedAccuracy(blackRows)
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Итоги разбора", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("Неточности: $inaccuracies · Ошибки: $mistakes · Грубые ошибки: $blunders", color = Color(0xFFBFD0FF), fontSize = 13.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("БЕЛЫЕ", color = Color(0xFF9AA2AE), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        Text("${"%.1f".format(Locale.US, whiteAccuracy)}%", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                        Text("Средняя потеря: ${"%.2f".format(Locale.US, averageLoss(whiteRows) / 100.0)}", color = Color(0xFF9AA2AE), fontSize = 10.sp)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("ЧЁРНЫЕ", color = Color(0xFF9AA2AE), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        Text("${"%.1f".format(Locale.US, blackAccuracy)}%", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                        Text("Средняя потеря: ${"%.2f".format(Locale.US, averageLoss(blackRows) / 100.0)}", color = Color(0xFF9AA2AE), fontSize = 10.sp)
                                    }
                                }
                                Text("Оценочная точность рассчитана по средней потере в сантипешках (100 − потеря/4). Это учебная метрика, не официальный рейтинг. Пороговые категории ходов ориентировочные.", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                Button(
                                    onClick = {
                                        reviewPdfLauncher.launch("ChessRating-review-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.pdf")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Экспортировать разбор в PDF") }
                                if (exportStatus.isNotBlank()) {
                                    Text(exportStatus, color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("График оценки позиции", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("Оценка Stockfish с точки зрения белых. Выше нуля — преимущество белых, ниже — чёрных.", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("+5.0", color = Color(0xFF8FCBA2), fontSize = 10.sp)
                                    Text("0.0", color = Color(0xFF9AA2AE), fontSize = 10.sp)
                                    Text("−5.0", color = Color(0xFFFF9999), fontSize = 10.sp)
                                }
                                val chartValues = listOf(reviewStartScore) + reviewRows.map { it.evaluationCp }
                                EvaluationChart(
                                    values = chartValues,
                                    selectedPly = reviewReplayPly,
                                    onSelectPly = { ply ->
                                        reviewReplayPly = ply
                                        reviewReplayGame.restore(game.history.take(ply), 0)
                                        reviewReplayRevision++
                                    }
                                )
                                Text(
                                    if (reviewReplayPly == 0) "Начальная позиция · ${"%+.2f".format(Locale.US, chartValues.first() / 100.0)}"
                                    else "Полуход $reviewReplayPly · ${"%+.2f".format(Locale.US, chartValues[reviewReplayPly] / 100.0)}",
                                    color = Color(0xFF9AA2AE),
                                    fontSize = 10.sp
                                )
                                Text("Нажми на график, чтобы перейти к позиции.", color = Color(0xFF737E8D), fontSize = 10.sp)
                            }
                        }
                    }
                    item {
                        val selectedReview = reviewRows.firstOrNull { it.ply == reviewReplayPly }
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202833))) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Повтор партии", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("Выбери ход в списке ниже или перемещайся кнопками. Последний ход подсвечен на доске.", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                key(reviewReplayRevision) {
                                    ChessBoard(
                                        board = reviewReplayGame.boardRows(),
                                        selected = null,
                                        legalTargets = emptySet(),
                                        highlightedSquares = if (reviewReplayPly > 0) game.history.getOrNull(reviewReplayPly - 1)?.split("-")?.toSet().orEmpty() else emptySet(),
                                        onSquare = {}
                                    )
                                }
                                Text(
                                    if (reviewReplayPly == 0) "Начальная позиция" else {
                                        val move = game.history.getOrNull(reviewReplayPly - 1).orEmpty().replace("-", "–")
                                        val row = selectedReview
                                        "Полуход $reviewReplayPly из ${game.moveCount}: $move" +
                                            (row?.let { " · ${it.verdict} · потеря ${"%.2f".format(Locale.US, it.loss / 100.0)}" } ?: "")
                                    },
                                    color = Color(0xFFBFD0FF),
                                    fontSize = 12.sp
                                )
                                if (selectedReview?.bestAlternative != null) {
                                    Text("Альтернатива Stockfish: ${selectedReview.bestAlternative}", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    OutlinedButton(
                                        onClick = {
                                            reviewReplayPly = (reviewReplayPly - 1).coerceAtLeast(0)
                                            reviewReplayGame.restore(game.history.take(reviewReplayPly), 0)
                                            reviewReplayRevision++
                                        },
                                        enabled = reviewReplayPly > 0
                                    ) { Text("← Назад") }
                                    OutlinedButton(
                                        onClick = {
                                            reviewReplayPly = 0
                                            reviewReplayGame.reset()
                                            reviewReplayRevision++
                                        },
                                        enabled = reviewReplayPly > 0
                                    ) { Text("К началу") }
                                    Button(
                                        onClick = {
                                            reviewReplayPly = (reviewReplayPly + 1).coerceAtMost(game.moveCount)
                                            reviewReplayGame.restore(game.history.take(reviewReplayPly), 0)
                                            reviewReplayRevision++
                                        },
                                        enabled = reviewReplayPly < game.moveCount
                                    ) { Text("Вперёд →") }
                                }
                            }
                        }
                    }
                    items(reviewRows.size) { index ->
                        val row = reviewRows[index]
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                reviewReplayPly = row.ply
                                reviewReplayGame.restore(game.history.take(reviewReplayPly), 0)
                                reviewReplayRevision++
                            },
                            colors = CardDefaults.cardColors(containerColor = if (reviewReplayPly == row.ply) Color(0xFF293650) else Color(0xFF191D23))
                        ) {
                            val qualityColor = when (row.verdict) {
                                "Грубая ошибка" -> Color(0xFFFF7777)
                                "Ошибка" -> Color(0xFFFFB36B)
                                "Неточность" -> Color(0xFFFFD66B)
                                else -> Color(0xFF8FCBA2)
                            }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(row.move, color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(row.verdict, color = qualityColor, fontSize = 12.sp)
                                        if (row.bestAlternative != null) Text("Лучше: ${row.bestAlternative}", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(row.evaluation, color = Color(0xFFBFD0FF), fontWeight = FontWeight.SemiBold)
                                        Text("Потеря ${"%.2f".format(Locale.US, row.loss / 100.0)}", color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                    }
                                }
                                // WHY: a capped visual scale makes centipawn loss comparable at a glance without hiding the numeric value.
                                Box(Modifier.fillMaxWidth().height(5.dp).background(Color(0xFF303944), RoundedCornerShape(50))) {
                                    Box(Modifier.fillMaxWidth((row.loss / 500f).coerceIn(0f, 1f)).fillMaxHeight().background(qualityColor, RoundedCornerShape(50)))
                                }
                            }
                        }
                    }
                }
            }
            "Статистика" -> Column(
                Modifier.fillMaxSize().padding(padding).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Статистика", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                RatingCard("ЗАВЕРШЁННЫЕ ПАРТИИ", (wins + losses + draws).toString(), Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RatingCard("ПОБЕДЫ", wins.toString(), Modifier.weight(1f))
                    RatingCard("НИЧЬИ", draws.toString(), Modifier.weight(1f))
                    RatingCard("ПОРАЖЕНИЯ", losses.toString(), Modifier.weight(1f))
                }
                RatingCard("ТЕКУЩИЙ РЕЙТИНГ", myRating.toString(), Modifier.fillMaxWidth())
                Text("ПОСЛЕДНИЕ ПАРТИИ", color = Color(0xFF9AA2AE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                if (gameHistory.isEmpty()) {
                    Text("Завершённые партии появятся здесь.", color = Color(0xFF9AA2AE))
                } else {
                    gameHistory.take(10).forEach { entry ->
                        val parts = entry.split("|", limit = 5)
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                replayEntry = entry
                                replayMoves = parts.getOrElse(3) { "" }.split(",").filter { it.isNotBlank() }
                                val savedReview = parts.getOrNull(4)?.let(::decodeReview)
                                replayReviewStartScore = savedReview?.first ?: 0
                                replayReviewRows = savedReview?.second.orEmpty()
                                replayPly = replayMoves.size
                                replayGame.restore(replayMoves, 0)
                                replayRevision++
                            },
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF191D23))
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(parts.getOrElse(1) { "Партия" }, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(parts.getOrElse(0) { "" }, color = Color(0xFF9AA2AE), fontSize = 11.sp)
                                }
                                Text("ELO: ${parts.getOrElse(2) { "0" }} · Ходов: ${replayMovesCount(parts.getOrElse(3) { "" })} · Нажми для просмотра", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                            }
                        }
                    }
                }
                Text("Рейтинг рассчитывается по формуле Elo, K = 32. Архив хранится на устройстве.", color = Color(0xFF9AA2AE))
            }
            else -> Column(
                Modifier.fillMaxSize().padding(padding).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Профиль", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                RatingCard("ЛИЧНЫЙ РЕЙТИНГ", myRating.toString(), Modifier.fillMaxWidth())
                Button(onClick = { showSettings = true }, modifier = Modifier.fillMaxWidth()) { Text("Настроить рейтинги") }
                Text("Приложение рассчитано на автономную работу.", color = Color(0xFF9AA2AE))
            }
        }
    }

    if (replayEntry != null) {
        val replayParts = replayEntry.orEmpty().split("|", limit = 5)
        AlertDialog(
            onDismissRequest = { replayEntry = null },
            containerColor = Color(0xFF20252D),
            title = {
                Column {
                    Text("Просмотр партии", color = Color.White)
                    Text("${replayParts.getOrElse(1) { "" }} · ${replayParts.getOrElse(0) { "" }}", color = Color(0xFF9AA2AE), fontSize = 12.sp)
                }
            },
            text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    key(replayRevision) {
                        ChessBoard(
                            board = replayGame.boardRows(),
                            selected = null,
                            legalTargets = emptySet(),
                            onSquare = {}
                        )
                    }
                    Text(
                        if (replayPly == 0) "Начальная позиция" else "Полуход: $replayPly из ${replayMoves.size}",
                        color = Color(0xFF9AA2AE),
                        fontSize = 12.sp
                    )
                    if (replayReviewRows.isNotEmpty()) {
                        val chartValues = listOf(replayReviewStartScore) + replayReviewRows.map { it.evaluationCp }
                        Text("Сохранённый анализ Stockfish", color = Color(0xFFBFD0FF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        EvaluationChart(
                            values = chartValues,
                            selectedPly = replayPly.coerceIn(0, chartValues.lastIndex),
                            onSelectPly = { ply ->
                                replayPly = ply
                                replayGame.restore(replayMoves.take(ply), 0)
                                replayRevision++
                            }
                        )
                        Text(
                            if (replayPly == 0) "Начальная оценка: ${"%+.2f".format(Locale.US, replayReviewStartScore / 100.0)}"
                            else replayReviewRows.getOrNull(replayPly - 1)?.let { row ->
                                "Оценка: ${row.evaluation} · ${row.verdict} · потеря ${"%.2f".format(Locale.US, row.loss / 100.0)}"
                            } ?: "Оценка позиции недоступна",
                            color = Color(0xFF9AA2AE),
                            fontSize = 11.sp
                        )
                    } else {
                        Text("Для этой партии подробный анализ не сохранён.", color = Color(0xFF737E8D), fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            archivePgnLauncher.launch("ChessRating-archive-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.pgn")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = replayMoves.isNotEmpty()
                    ) { Text("Экспортировать эту партию в PGN") }
                    if (exportStatus.isNotBlank()) {
                        Text(exportStatus, color = Color(0xFF9AA2AE), fontSize = 11.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OutlinedButton(
                            onClick = {
                                replayPly = (replayPly - 1).coerceAtLeast(0)
                                replayGame.restore(replayMoves.take(replayPly), 0)
                                replayRevision++
                            },
                            enabled = replayPly > 0
                        ) { Text("← Назад") }
                        Button(
                            onClick = {
                                replayPly = (replayPly + 1).coerceAtMost(replayMoves.size)
                                replayGame.restore(replayMoves.take(replayPly), 0)
                                replayRevision++
                            },
                            enabled = replayPly < replayMoves.size
                        ) { Text("Вперёд →") }
                    }
                    Text(
                        replayMoves.take(replayPly).takeLast(6).joinToString("  "),
                        color = Color.White,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { replayEntry = null }) { Text("Закрыть") }
            }
        )
    }

    if (resultMessage != null) {
        AlertDialog(
            onDismissRequest = { resultMessage = null },
            containerColor = Color(0xFF20252D),
            title = { Text("Партия завершена", color = Color.White) },
            text = { Text(resultMessage.orEmpty(), color = Color.White) },
            confirmButton = { TextButton(onClick = { resultMessage = null }) { Text("Продолжить") } }
        )
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = Color(0xFF20252D),
            title = { Text("Рейтинги ELO", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Твой рейтинг: $myRating", color = Color.White)
                    Slider(value = myRating.toFloat(), onValueChange = {
                        myRating = it.toInt().coerceIn(100, 3000)
                        prefs.edit().putInt("my_rating", myRating).apply()
                    }, valueRange = 100f..3000f)
                    Text("Рейтинг соперника: $opponentRating", color = Color.White)
                    Slider(value = opponentRating.toFloat(), onValueChange = {
                        opponentRating = it.toInt().coerceIn(100, 3000)
                        prefs.edit().putInt("opponent_rating", opponentRating).apply()
                    }, valueRange = 100f..3000f)
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Готово") } }
        )
    }
}

private fun replayMovesCount(encodedMoves: String): Int =
    encodedMoves.split(",").count { it.isNotBlank() }

@Composable
private fun EvaluationChart(
    values: List<Int>,
    selectedPly: Int,
    onSelectPly: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(150.dp)
            .pointerInput(values.size) {
                detectTapGestures { tap ->
                    if (values.size >= 2 && size.width > 0) {
                        val ply = ((tap.x / size.width) * (values.size - 1))
                            .roundToInt()
                            .coerceIn(0, values.lastIndex)
                        onSelectPly(ply)
                    }
                }
            }
    ) {
        if (values.size < 2) return@Canvas
        val centerY = size.height / 2f
        val halfHeight = size.height / 2f - 8.dp.toPx()
        val maxScore = 500f
        val points = values.mapIndexed { index, score ->
            val x = size.width * index / (values.size - 1).toFloat()
            val normalized = (score / maxScore).coerceIn(-1f, 1f)
            Offset(x, centerY - normalized * halfHeight)
        }
        // WHY: the fixed ±5-pawn range keeps evaluation swings visually comparable between games.
        drawLine(Color(0xFF46515F), Offset(0f, 8.dp.toPx()), Offset(size.width, 8.dp.toPx()), 1.dp.toPx())
        drawLine(Color(0xFF718096), Offset(0f, centerY), Offset(size.width, centerY), 1.dp.toPx())
        drawLine(Color(0xFF46515F), Offset(0f, size.height - 8.dp.toPx()), Offset(size.width, size.height - 8.dp.toPx()), 1.dp.toPx())
        points.zipWithNext().forEach { (start, end) ->
            val midpoint = (start.y + end.y) / 2f
            val lineColor = if (midpoint < centerY) Color(0xFF8FCBA2) else Color(0xFFFF9999)
            drawLine(lineColor, start, end, strokeWidth = 3.dp.toPx())
        }
        points.forEachIndexed { index, point ->
            drawCircle(
                color = if (point.y < centerY) Color(0xFF8FCBA2) else Color(0xFFFF9999),
                radius = if (index == selectedPly) 5.dp.toPx() else 3.dp.toPx(),
                center = point
            )
        }
        // WHY: the cursor makes the selected chart position visibly match the replay board below.
        val selectedX = points[selectedPly.coerceIn(points.indices)].x
        drawLine(
            Color(0xFFBFD0FF),
            Offset(selectedX, 4.dp.toPx()),
            Offset(selectedX, size.height - 4.dp.toPx()),
            strokeWidth = 1.dp.toPx()
        )
    }
}

@Composable
private fun RatingCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2027)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, color = Color(0xFF9AA2AE), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.height(7.dp))
            Text(value, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ChessBoard(
    board: List<List<Pair<String, String>>>,
    selected: String?,
    legalTargets: Set<String>,
    highlightedSquares: Set<String> = emptySet(),
    onSquare: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().aspectRatio(1f).padding(2.dp)) {
        board.forEachIndexed { rowIndex, row ->
            Row(Modifier.weight(1f)) {
                row.forEachIndexed { colIndex, (square, piece) ->
                    val light = (rowIndex + colIndex) % 2 == 0
                    val color = when {
                        square == selected -> Color(0xFF7896D0)
                        square in highlightedSquares -> if (light) Color(0xFFE9C66B) else Color(0xFFC29A42)
                        square in legalTargets -> if (light) Color(0xFFB8C99A) else Color(0xFF77966D)
                        light -> Color(0xFFE7E6DF)
                        else -> Color(0xFF78916F)
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(color).clickable { onSquare(square) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(piece, fontSize = 29.sp, color = if (piece in listOf("♔","♕","♖","♗","♘","♙")) Color.White else Color(0xFF17191D))
                        if (piece.isEmpty() && square in legalTargets) {
                            Box(Modifier.size(10.dp).background(Color(0x88434B3E), RoundedCornerShape(50)))
                        }
                    }
                }
            }
        }
    }
}
