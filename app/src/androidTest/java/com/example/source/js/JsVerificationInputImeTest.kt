package com.example.source.js

import android.app.Instrumentation
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.FileInputStream

/**
 * 书源验证码输入框必须自动拉起软键盘。
 *
 * 回归背景：JS 书源的 UI.showInputDialog（含图片验证码）此前只调用 EditText.requestFocus()，
 * 系统不会替程序化取得焦点的输入框自动 show IME，表现为「输入框能点、键盘不弹、验证码打不了」。
 *
 * 判定用设备级事实 `dumpsys input_method` 的 mInputShown，而不是
 * InputMethodManager.isAcceptingText —— 后者会被上一次输入会话的残留状态污染（实测撤掉修复也会通过）。
 */
@RunWith(AndroidJUnit4::class)
class JsVerificationInputImeTest {

    @Test
    fun verificationCodeDialogRaisesSoftKeyboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("has_seen_onboarding", true)
            .putBoolean("has_seen_welcome", true)
            .commit()

        // 回到桌面把任何残留的输入会话收起来，保证「弹出前」的状态干净（HOME 会收起 IME）。
        shell(instrumentation, "input keyevent 3")
        Thread.sleep(800)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertFalse("前置条件：开始前软键盘应处于收起状态", inputShown(instrumentation))

            val scope = CoroutineScope(Dispatchers.Main)
            scenario.onActivity { activity ->
                scope.launch {
                    // 对话框会挂起等待用户输入；这里只等它弹出，随后由超时/测试结束收尾。
                    withTimeoutOrNull(15_000) { awaitJsInputDialog(activity, "请输入验证码") }
                }
            }

            var shown = false
            for (attempt in 0 until 60) {
                Thread.sleep(100)
                if (inputShown(instrumentation)) {
                    shown = true
                    break
                }
            }
            assertTrue("验证码输入框应自动弹出软键盘", shown)
        }
    }

    private fun inputShown(instrumentation: Instrumentation): Boolean {
        val output = ByteArrayOutputStream()
        instrumentation.uiAutomation.executeShellCommand("dumpsys input_method").use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.copyTo(output) }
        }
        val dump = output.toString(Charsets.UTF_8.name())
        // 只用 mInputShown：mIsInputViewShown 在 Nexus/Google IME 上即使键盘收起仍为 true，不可用作判据。
        return dump.contains("mInputShown=true")
    }

    private fun shell(instrumentation: Instrumentation, command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
        }
    }
}
