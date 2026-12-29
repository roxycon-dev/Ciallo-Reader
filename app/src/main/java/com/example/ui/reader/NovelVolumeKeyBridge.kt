package com.example.ui.reader

import android.view.KeyEvent

/**
 * 电子书阅读器音量键翻页桥：阅读器组合期且满足拦截条件时注册处理器，
 * [com.example.MainActivity] 的 onKeyDown / onKeyUp 优先咨询。
 * 返回 true 表示事件已消费（不弹系统音量条）；阅读器退出（onDispose）、
 * 打开弹窗/设置或正在听书播放时注销，音量键恢复系统原生调节。
 */
object NovelVolumeKeyBridge {
    @Volatile
    var handler: ((isVolumeUp: Boolean, isDownAction: Boolean) -> Boolean)? = null

    /** Activity 层入口：返回 true 表示事件被电子书阅读器消费 */
    fun dispatch(keyCode: Int, isDownAction: Boolean): Boolean {
        val activeHandler = handler ?: return false
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> activeHandler(true, isDownAction)
            KeyEvent.KEYCODE_VOLUME_DOWN -> activeHandler(false, isDownAction)
            else -> false
        }
    }
}
