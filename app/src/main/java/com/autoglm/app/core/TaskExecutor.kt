package com.autoglm.app.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import com.autoglm.app.AutoGLMAccessibilityService
import com.autoglm.app.util.FileLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 任务执行器 负责循环执行：截图 → AI 分析 → 执行动作 */
class TaskExecutor(
        private val context: Context,
        private val aiClient: AIClient,
        private val accessibilityService: AutoGLMAccessibilityService,
        private val maxSteps: Int = 50
) {
    companion object {
        private const val TAG = "TaskExecutor"
        private const val STEP_DELAY = 500L // 每步之间的延迟
    }

    private var executionJob: Job? = null
    private val executedActions = mutableListOf<String>()

    private val _status = MutableStateFlow<ExecutionStatus>(ExecutionStatus.Idle)
    val status: StateFlow<ExecutionStatus> = _status

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs

    // 暂停状态
    @Volatile private var isPaused = false

    // 详细日志存储（用于复制）
    private val detailedLogs = StringBuilder()
    private val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    // 悬浮窗状态更新回调
    var onStatusUpdate: ((status: String, action: String) -> Unit)? = null

    // 暂停状态变化回调
    var onPauseStateChanged: ((isPaused: Boolean) -> Unit)? = null

    // 截图时隐藏/显示悬浮窗回调
    var onHideFloatingWindow: (() -> Unit)? = null
    var onShowFloatingWindow: (() -> Unit)? = null

    // 新增日志回调 (用于悬浮窗实时更新)
    var onNewLog: ((LogEntry) -> Unit)? = null

    /** 获取完整日志文本（用于复制） */
    fun getFullLogText(): String = detailedLogs.toString()

    /** 暂停任务 */
    fun pause() {
        if (_status.value is ExecutionStatus.Running && !isPaused) {
            isPaused = true
            addLog(LogType.INFO, "⏸️ Đã tạm dừng tác vụ")
            onPauseStateChanged?.invoke(true)
            onStatusUpdate?.invoke("Đã tạm dừng", "Nhấn Tiếp tục để tiếp tục thực hiện")
        }
    }

    /** 继续任务 */
    fun resume() {
        if (_status.value is ExecutionStatus.Running && isPaused) {
            isPaused = false
            addLog(LogType.INFO, "▶️ Tiếp tục thực hiện tác vụ")
            onPauseStateChanged?.invoke(false)
            onStatusUpdate?.invoke("Đang tiếp tục thực hiện...", "")
        }
    }

    /** 检查是否暂停中 */
    fun isPaused(): Boolean = isPaused

    /** 执行任务 - 在 IO 线程执行避免 ANR */
    suspend fun executeTask(task: String): TaskResult =
            withContext(Dispatchers.IO) {
                if (_status.value is ExecutionStatus.Running) {
                    return@withContext TaskResult.Failed("Tác vụ đang được thực hiện")
                }

                // 重置暂停状态
                isPaused = false

                executedActions.clear()
                _logs.value = emptyList()
                detailedLogs.clear()
                _status.value = ExecutionStatus.Running

                addLog(LogType.INFO, "===== Bắt đầu tác vụ =====")
                addLog(LogType.INFO, "Bắt đầu thực hiện tác vụ: $task")
                addLog(
                        LogType.INFO,
                        "Thời gian: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}"
                )

                try {
                    executionJob = coroutineScope { launch { executeLoop(task) } }
                    executionJob?.join()

                    if (_status.value is ExecutionStatus.Cancelled) {
                        TaskResult.Cancelled
                    } else {
                        _status.value = ExecutionStatus.Completed
                        addLog(LogType.INFO, "===== Hoàn tất tác vụ =====")
                        TaskResult.Success("Tác vụ đã thực hiện xong")
                    }
                } catch (e: CancellationException) {
                    _status.value = ExecutionStatus.Cancelled
                    addLog(LogType.INFO, "Tác vụ đã bị hủy")
                    TaskResult.Cancelled
                } catch (e: Exception) {
                    _status.value = ExecutionStatus.Error(e.message ?: "Lỗi không xác định")
                    addLog(LogType.ERROR, "===== Thực thi thất bại =====")
                    addLog(LogType.ERROR, "Lỗi: ${e.message}")
                    addLog(LogType.ERROR, "Dấu vết ngăn xếp: ${e.stackTraceToString().take(500)}")
                    TaskResult.Failed(e.message ?: "Lỗi không xác định")
                }
            }

    private suspend fun executeLoop(task: String) {
        var stepCount = 0
        var consecutiveFatalErrors = 0 // 连续致命错误计数

        // 先回到主屏幕，避免 AI 看到 AutoGLM 自己的界面
        addLog(LogType.INFO, "Đang về màn hình chính...")
        withContext(Dispatchers.Main) { accessibilityService.performHome() }
        delay(1000) // 等待动画完成
        addLog(LogType.INFO, "Đã về màn hình chính, bắt đầu thực hiện tác vụ")

        while (stepCount < maxSteps && _status.value is ExecutionStatus.Running) {
            // 等待暂停结束
            while (isPaused && _status.value is ExecutionStatus.Running) {
                delay(200)
            }

            stepCount++
            addLog(LogType.INFO, "")
            addLog(LogType.INFO, "--- Bước $stepCount/$maxSteps ---")

            // 1. 截图（只在截图瞬间隐藏悬浮窗）
            addLog(LogType.INFO, "Đang chụp màn hình...")
            onHideFloatingWindow?.invoke()
            delay(30) // 短暂延迟确保悬浮窗已隐藏

            val screenshot = takeScreenshot()

            // 立即恢复悬浮窗显示
            onShowFloatingWindow?.invoke()
            onStatusUpdate?.invoke("Bước $stepCount: đang phân tích", "")

            if (screenshot == null) {
                val hint =
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                            val detail = ScreenCaptureManager.lastError?.let { " Chi tiết: $it" } ?: ""
                            "Không chụp được màn hình. Nhấn Bắt đầu lại để cấp quyền ghi màn hình (MediaProjection), sau đó thử lại.$detail"
                        } else {
                            "Hãy kiểm tra quyền trợ năng"
                        }
                addLog(LogType.ERROR, "Chụp màn hình thất bại: $hint")
                throw Exception("Chụp màn hình thất bại: $hint")
            }
            addLog(LogType.INFO, "Chụp màn hình thành công: ${screenshot.width}x${screenshot.height}")

            // 2. AI 分析
            addLog(LogType.INFO, "Đang gọi AI để phân tích...")
            onStatusUpdate?.invoke("Bước $stepCount: AI đang suy nghĩ...", "Đang phân tích nội dung màn hình")

            val response =
                    try {
                        val startTime = System.currentTimeMillis()
                        val result =
                                aiClient.analyzeScreenAndPlan(screenshot, task, executedActions)
                        val duration = System.currentTimeMillis() - startTime
                        addLog(LogType.INFO, "Thời gian phản hồi của AI: ${duration}ms")
                        // 成功则重置致命错误计数
                        consecutiveFatalErrors = 0
                        result
                    } catch (e: Exception) {
                        addLog(LogType.WARNING, "AI phân tích bị lỗi: ${e.message?.take(100)}")

                        // 检查是否为致命错误（余额不足、额度耗尽等）
                        if (aiClient.isFatalError(e)) {
                            consecutiveFatalErrors++
                            addLog(
                                    LogType.ERROR,
                                    "⚠️ Phát hiện lỗi nghiêm trọng ($consecutiveFatalErrors/3): ${e.message?.take(50)}"
                            )

                            if (consecutiveFatalErrors >= 3) {
                                addLog(LogType.ERROR, "❌ 3 lần lỗi nghiêm trọng liên tiếp, kết thúc tác vụ")
                                addLog(LogType.ERROR, "Hãy kiểm tra số dư API hoặc trạng thái tài khoản")
                                onStatusUpdate?.invoke("Tác vụ kết thúc ⛔", "Vấn đề tài khoản API")
                                break
                            }
                        }

                        onStatusUpdate?.invoke("Bước $stepCount: đang thử lại", "Lần phân tích trước thất bại")

                        // 将错误作为反馈添加到历史，让 AI 知道上次尝试失败了
                        // 排除配置类错误
                        val errorMessage = e.message ?: ""
                        if (!errorMessage.contains("API 配置") && !errorMessage.contains("设置中添加")) {
                            val errorFeedback = "【Thao tác trước đó thất bại】${errorMessage.take(50)}, hãy thử cách khác"
                            executedActions.add(errorFeedback)
                        } else {
                            // 系统配置错误，记录日志但不加入 AI 上下文，并直接终止任务
                            addLog(LogType.ERROR, "Lỗi cấu hình hệ thống: $errorMessage")
                            onStatusUpdate?.invoke("Lỗi cấu hình ⚠️", "Hãy kiểm tra cài đặt")
                            break
                        }

                        // 不直接抛出异常，而是继续下一步尝试
                        addLog(LogType.INFO, "Sẽ tiếp tục thử...")
                        delay(500)
                        continue // 跳过本次循环，重新截图让 AI 重试
                    }

            val action = response.action
            val allActions = response.getAllActions()
            val statusMsg = response.status.ifEmpty { "Đang thực hiện..." }

            // 检查任务是否已取消（用户在 AI 分析期间点击了停止）
            if (_status.value is ExecutionStatus.Cancelled) {
                addLog(LogType.INFO, "Tác vụ đã bị hủy, bỏ qua phản hồi của AI")
                break
            }

            addLog(LogType.ACTION, "AI trả về ${allActions.size} hành động")

            // 输出原始响应以便调试
            response.rawResponse?.let { addLog(LogType.INFO, "Phản hồi thô của AI: $it") }

            if (response.status.isNotEmpty()) {
                addLog(LogType.INFO, "Trạng thái: ${response.status}")
            }

            // 输出 AI 返回的每个动作详情
            allActions.forEachIndexed { index, act ->
                addLog(LogType.INFO, "  Hành động${index + 1}: $act")
            }

            // 记录 AI 思考过程并显示在悬浮窗（如果有）
            response.thinking?.let { think ->
                addLog(LogType.INFO, "💭 AI 思考: $think")
                // 在悬浮窗显示思考内容（截取前30字符）
                val thinkPreview = if (think.length > 30) think.take(30) + "..." else think
                onStatusUpdate?.invoke(statusMsg, "💭 $thinkPreview")
            }

            // 3. 检查是否完成
            if (action is Action.Done) {
                addLog(LogType.INFO, "✅ AI xác định tác vụ đã hoàn tất")
                onStatusUpdate?.invoke("Tác vụ hoàn tất ✅", action.message)
                break
            }

            // 3.5 检查是否请求用户介入
            if (action is Action.AskUser) {
                addLog(LogType.WARNING, "⚠️ AI yêu cầu người dùng can thiệp")
                addLog(LogType.INFO, "Lý do: ${action.reason}")
                if (action.suggestion.isNotEmpty()) {
                    addLog(LogType.INFO, "Gợi ý: ${action.suggestion}")
                }

                // 暂停任务等待用户处理
                isPaused = true
                onPauseStateChanged?.invoke(true)
                onStatusUpdate?.invoke("Cần người dùng can thiệp ⚠️", action.reason)

                // 记录到已执行动作中
                executedActions.add("【Chờ người dùng】${action.reason}")

                // 等待用户恢复
                while (isPaused && _status.value is ExecutionStatus.Running) {
                    delay(200)
                }

                // 用户恢复后，继续循环（重新截图分析）
                addLog(LogType.INFO, "Người dùng đã xử lý, tiếp tục thực hiện...")
                continue
            }

            // 4. 执行动作（点击/滑动操作需要隐藏悬浮窗）
            onStatusUpdate?.invoke(statusMsg, "${allActions.size} thao tác")

            for ((index, actionItem) in allActions.withIndex()) {
                // 跳过 Done 和 AskUser（已处理）
                if (actionItem is Action.Done || actionItem is Action.AskUser) continue

                addLog(LogType.INFO, "执行 hành động ${index + 1}/${allActions.size}: $actionItem")

                // 带隐藏逻辑的执行
                val resultMsg = executeActionWithHide(actionItem)

                if (resultMsg.isEmpty()) {
                    addLog(LogType.INFO, "✓ Thực hiện hành động thành công")
                    executedActions.add(actionItem.toString())
                } else {
                    addLog(LogType.WARNING, "✗ Thực hiện hành động thất bại")
                    val failureMsg =
                            if (actionItem is Action.Launch) {
                                "【Launch失败】$resultMsg"
                            } else {
                                "【Thao tác thất bại】$resultMsg"
                            }
                    executedActions.add(failureMsg)
                    addLog(LogType.INFO, "Đã thêm phản hồi lỗi: $failureMsg")
                }

                // 多操作之间短暂延迟
                if (index < allActions.size - 1) {
                    delay(300)
                }
            }

            onStatusUpdate?.invoke(statusMsg, "Hoàn tất thao tác")

            // 5. 延迟
            addLog(LogType.INFO, "Chờ ${STEP_DELAY}ms...")
            delay(STEP_DELAY)
        }

        if (stepCount >= maxSteps) {
            addLog(LogType.WARNING, "⚠️ Đã đạt giới hạn số bước tối đa ($maxSteps)")
        }
    }

    private suspend fun takeScreenshot(): Bitmap? =
            withContext(Dispatchers.Main) {
                try {
                    accessibilityService.takeScreenshotBitmap()
                } catch (e: Exception) {
                    Log.e(TAG, "Screenshot failed", e)
                    addLog(LogType.ERROR, "Chụp màn hình bị lỗi: ${e.message}")
                    null
                }
            }

    /** 执行动作（带自动隐藏悬浮窗） */
    private suspend fun executeActionWithHide(action: Action): String {
        // 判断是否需要隐藏悬浮窗（点击和滑动类操作）
        val needHide = action is Action.Tap || action is Action.Swipe || action is Action.LongPress

        return withContext(Dispatchers.Main) {
            when (action) {
                is Action.Tap -> {
                    addLog(LogType.INFO, "执行: chạm (${action.x}, ${action.y})")
                    if (needHide) onHideFloatingWindow?.invoke()
                    val result =
                            if (accessibilityService.performTap(action.x, action.y)) ""
                            else "Tap thực thi thất bại"
                    if (needHide) onShowFloatingWindow?.invoke()
                    result
                }
                is Action.Swipe -> {
                    addLog(
                            LogType.INFO,
                            "执行: vuốt (${action.x1},${action.y1})→(${action.x2},${action.y2})"
                    )
                    if (needHide) onHideFloatingWindow?.invoke()
                    val result =
                            if (accessibilityService.performSwipe(
                                            action.x1,
                                            action.y1,
                                            action.x2,
                                            action.y2,
                                            action.duration
                                    )
                            )
                                    ""
                            else "Swipe thực thi thất bại"
                    if (needHide) onShowFloatingWindow?.invoke()
                    result
                }
                is Action.LongPress -> {
                    addLog(LogType.INFO, "执行: nhấn giữ (${action.x}, ${action.y})")
                    if (needHide) onHideFloatingWindow?.invoke()
                    val result =
                            if (accessibilityService.performLongPress(
                                            action.x,
                                            action.y,
                                            action.duration
                                    )
                            )
                                    ""
                            else "LongPress thực thi thất bại"
                    if (needHide) onShowFloatingWindow?.invoke()
                    result
                }
                // 其他操作不需要隐藏悬浮窗
                is Action.Input -> {
                    addLog(LogType.INFO, "执行: nhập \"${action.text}\"")
                    if (accessibilityService.performInput(action.text)) "" else "Input thực thi thất bại"
                }
                is Action.Back -> {
                    addLog(LogType.INFO, "执行: Quay lại")
                    if (accessibilityService.performBack()) "" else "Back thực thi thất bại"
                }
                is Action.Home -> {
                    addLog(LogType.INFO, "执行: Về màn hình chính")
                    if (accessibilityService.performHome()) "" else "Home thực thi thất bại"
                }
                is Action.Wait -> {
                    addLog(LogType.INFO, "执行: chờ ${action.milliseconds}ms")
                    delay(action.milliseconds)
                    ""
                }
                is Action.Launch -> {
                    addLog(LogType.INFO, "执行: khởi chạy ứng dụng \"${action.appName}\"")
                    launchApp(action.appName)
                }
                is Action.Enter -> {
                    addLog(LogType.INFO, "执行: Xác nhận/Enter")
                    if (accessibilityService.performEnter()) "" else "Enter thực thi thất bại"
                }
                is Action.Done -> ""
                is Action.AskUser -> ""
                is Action.TapMark -> "" // 无障碍模式不使用 TapMark
                is Action.TapGrid -> "" // 无障碍模式不使用 TapGrid
            }
        }
    }

    private suspend fun executeAction(action: Action): String =
            withContext(Dispatchers.Main) {
                when (action) {
                    is Action.Tap -> {
                        addLog(LogType.INFO, "执行: chạm (${action.x}, ${action.y})")
                        if (accessibilityService.performTap(action.x, action.y)) "" else "Tap thực thi thất bại"
                    }
                    is Action.Swipe -> {
                        addLog(
                                LogType.INFO,
                                "执行: vuốt (${action.x1},${action.y1})→(${action.x2},${action.y2})"
                        )
                        if (accessibilityService.performSwipe(
                                        action.x1,
                                        action.y1,
                                        action.x2,
                                        action.y2,
                                        action.duration
                                )
                        )
                                ""
                        else "Swipe thực thi thất bại"
                    }
                    is Action.Input -> {
                        addLog(LogType.INFO, "执行: nhập \"${action.text}\"")
                        if (accessibilityService.performInput(action.text)) "" else "Input thực thi thất bại"
                    }
                    is Action.Back -> {
                        addLog(LogType.INFO, "执行: Quay lại")
                        if (accessibilityService.performBack()) "" else "Back thực thi thất bại"
                    }
                    is Action.Home -> {
                        addLog(LogType.INFO, "执行: Về màn hình chính")
                        if (accessibilityService.performHome()) "" else "Home thực thi thất bại"
                    }
                    is Action.Wait -> {
                        addLog(LogType.INFO, "执行: chờ ${action.milliseconds}ms")
                        delay(action.milliseconds)
                        ""
                    }
                    is Action.Launch -> {
                        addLog(LogType.INFO, "执行: khởi chạy ứng dụng \"${action.appName}\"")
                        launchApp(action.appName)
                    }
                    is Action.Enter -> {
                        addLog(LogType.INFO, "执行: Xác nhận/Enter")
                        if (accessibilityService.performEnter()) "" else "Enter thực thi thất bại"
                    }
                    is Action.LongPress -> {
                        addLog(LogType.INFO, "执行: nhấn giữ (${action.x}, ${action.y})")
                        if (accessibilityService.performLongPress(
                                        action.x,
                                        action.y,
                                        action.duration
                                )
                        )
                                ""
                        else "LongPress thực thi thất bại"
                    }
                    is Action.Done -> ""
                    is Action.AskUser -> ""
                    is Action.TapMark -> {
                        // TapMark 主要用于 Shizuku 模式，在 AccessibilityService 模式下转换为普通 Tap
                        addLog(LogType.WARNING, "TapMark không được hỗ trợ ở chế độ không phải Shizuku")
                        "TapMark cần chế độ Shizuku"
                    }
                    is Action.TapGrid -> {
                        // TapGrid 在无障碍模式下不支持
                        addLog(LogType.WARNING, "TapGrid không được hỗ trợ ở chế độ không phải Shizuku")
                        "TapGrid cần chế độ Shizuku"
                    }
                }
            }

    /** 根据应用名称或包名启动应用 */
    private fun launchApp(appName: String): String {
        return try {
            val pm = context.packageManager

            // 1. 尝试作为包名直接启动
            var launchIntent = pm.getLaunchIntentForPackage(appName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return "" // 成功
            }

            // 2. 遍历应用查找
            val installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val fuzzyMatches = mutableListOf<String>()

            for (app in installedApps) {
                val label = pm.getApplicationLabel(app).toString()

                // 2.1 精确匹配 (忽略大小写) - 直接启动
                if (label.equals(appName, ignoreCase = true)) {
                    launchIntent = pm.getLaunchIntentForPackage(app.packageName)
                    if (launchIntent != null) {
                        addLog(LogType.INFO, "Đã tìm thấy ứng dụng khớp chính xác: $label")
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launchIntent)
                        return "" // 成功
                    }
                }

                // 2.2 收集模糊匹配作为建议
                if (label.contains(appName, ignoreCase = true) ||
                                appName.contains(label, ignoreCase = true)
                ) {
                    if (!fuzzyMatches.contains(label)) {
                        fuzzyMatches.add(label)
                    }
                }
            }

            // 3. 处理结果
            if (fuzzyMatches.isNotEmpty()) {
                // 找到相似应用，但没有精确匹配
                val suggestions =
                        fuzzyMatches
                                .sortedBy { Math.abs(it.length - appName.length) }
                                .take(3)
                                .joinToString(", ")
                addLog(LogType.WARNING, "Không tìm thấy kết quả khớp chính xác '$appName', phát hiện các ứng dụng tương tự: $suggestions")
                return "Không tìm thấy ứng dụng khớp hoàn toàn '$appName'. Các ứng dụng tương tự: [$suggestions]. Hãy thử dùng các tên này hoặc tên tiếng Anh/tên hệ thống của ứng dụng."
            }

            // 完全没找到
            addLog(LogType.WARNING, "Không tìm thấy ứng dụng: $appName")
            return "Không tìm thấy ứng dụng '$appName' và cũng không có ứng dụng tương tự. Hãy kiểm tra lại tên ứng dụng hoặc đảm bảo ứng dụng đã được cài đặt."
        } catch (e: Exception) {
            FileLogger.e(TAG, "Launch failed: ${e.message}")
            "Khởi chạy ứng dụng bị lỗi: ${e.message}"
        }
    }

    /** 停止任务 */
    fun stop() {
        executionJob?.cancel()
        _status.value = ExecutionStatus.Cancelled
        addLog(LogType.INFO, "Người dùng đã dừng tác vụ thủ công")
    }

    /** 获取历史动作摘要（用于新指令上下文） */
    fun getHistorySummary(): String {
        // TaskExecutor 暂不记录详细历史，返回空
        return ""
    }

    private fun addLog(type: LogType, message: String) {
        val timestamp = System.currentTimeMillis()
        val timeStr = dateFormat.format(Date(timestamp))

        // 添加到 UI 日志
        val entry = LogEntry(timestamp = timestamp, type = type, message = message)
        _logs.value = _logs.value + entry

        // 触发回调
        onNewLog?.invoke(entry)

        // 添加到详细日志
        val prefix =
                when (type) {
                    LogType.INFO -> "[INFO]"
                    LogType.ACTION -> "[ACTION]"
                    LogType.WARNING -> "[WARN]"
                    LogType.ERROR -> "[ERROR]"
                }
        detailedLogs.appendLine("$timeStr $prefix $message")

        // 同时写入文件日志
        FileLogger.d(TAG, message)
    }
}

/** 执行状态 */
sealed class ExecutionStatus {
    object Idle : ExecutionStatus()
    object Running : ExecutionStatus()
    object Completed : ExecutionStatus()
    object Cancelled : ExecutionStatus()
    data class Error(val message: String) : ExecutionStatus()
}

/** 日志类型 */
enum class LogType {
    INFO,
    ACTION,
    WARNING,
    ERROR
}

/** 日志条目 */
data class LogEntry(val timestamp: Long, val type: LogType, val message: String)
