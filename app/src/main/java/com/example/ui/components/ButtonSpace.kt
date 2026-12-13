package com.example.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.*
import androidx.compose.ui.node.ModifierNodeElement

// Foundation handles Enter and D-pad center. Handle Space once, on key-up,
// without intercepting shortcuts, adding a focus target or changing touch input.
internal fun Modifier.spaceActivation(enabled: Boolean, action: () -> Unit): Modifier =
    if (enabled) then(ButtonSpaceElement(action)) else this

private data class ButtonSpaceElement(val action: () -> Unit) : ModifierNodeElement<ButtonSpaceNode>() {
    override fun create() = ButtonSpaceNode(action)
    override fun update(node: ButtonSpaceNode) { node.action = action }
}

private class ButtonSpaceNode(var action: () -> Unit) :
    Modifier.Node(), KeyInputModifierNode, FocusEventModifierNode {
    private var armed = false
    override fun onFocusEvent(focusState: FocusState) {
        if (!focusState.isFocused) armed = false
    }
    override fun onDetach() { armed = false }
    override fun onKeyEvent(event: KeyEvent) = false
    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (event.key != Key.Spacebar) return false
        if (event.isAltPressed || event.isCtrlPressed || event.isMetaPressed || event.isShiftPressed) {
            armed = false
            return false
        }
        when (event.type) {
            KeyEventType.KeyDown -> if (event.nativeKeyEvent.repeatCount == 0) armed = true
            KeyEventType.KeyUp -> {
                val activate = armed && !event.nativeKeyEvent.isCanceled
                armed = false
                if (activate) action()
            }
            else -> return false
        }
        return true
    }
}
