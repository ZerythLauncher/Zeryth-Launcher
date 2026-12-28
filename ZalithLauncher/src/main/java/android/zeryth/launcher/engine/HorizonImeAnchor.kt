/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.engine

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText

/**
 * Zeryth H17: the hidden 1x1 EditText behind Horizon's on-screen keyboard.
 *
 * winit's Android backend never emits `WindowEvent::Ime`, so Horizon's own
 * IME commit path never runs. This view is the IME's real editor: it holds
 * nothing visible, and every edit is forwarded incrementally to the engine
 * through [onText], [onBackspace] and [onEnter] (code-point safe, so emoji and
 * composing text work). The engine drains those calls through the JNI bridge
 * and feeds them into its text-entry path.
 *
 * Used on the UI thread only.
 */
class HorizonImeAnchor(context: Context) : EditText(context) {

    /** Typed/inserted text (code points) to forward to the engine. */
    var onText: ((String) -> Unit)? = null

    /** Number of code points deleted (backspace) to forward to the engine. */
    var onBackspace: ((Int) -> Unit)? = null

    /** The keyboard's action key / Enter to forward to the engine. */
    var onEnter: (() -> Unit)? = null

    /** The mirror's text as last seen by the diff. */
    private var last = ""

    /** True while the view itself replaces its text (no edit goes out). */
    private var muted = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        setTextColor(Color.TRANSPARENT)
        setHighlightColor(Color.TRANSPARENT)
        isCursorVisible = false
        isSingleLine = true
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_DONE
        setPadding(0, 0, 0, 0)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                if (muted) return
                handleChange(s?.toString() ?: "")
            }
        })
        setOnEditorActionListener { _, actionId, event ->
            var enterDown = false
            if (event != null && event.action == KeyEvent.ACTION_DOWN) {
                enterDown = event.keyCode == KeyEvent.KEYCODE_ENTER ||
                    event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            }
            if (enterDown || (event == null && actionId != EditorInfo.IME_ACTION_NONE)) {
                onEnter?.invoke()
                true
            } else {
                false
            }
        }
    }

    /** Clear the mirror's text and composing spans without forwarding edits. */
    fun reset() {
        muted = true
        try {
            setText("")
        } finally {
            muted = false
        }
        last = ""
    }

    /** Current mirror length in UTF-16 units (the view's backing text). */
    private fun mirrorLength(): Int = text?.length ?: 0

    /**
     * Forward a code-point diff between [last] and [text]: the deleted prefix
     * becomes backspaces, the inserted suffix becomes text. This also forwards
     * composing-text edits incrementally.
     */
    private fun handleChange(text: String) {
        val oldPoints = last.codePointCount(0, last.length)
        val newPoints = text.codePointCount(0, text.length)
        var prefix = 0
        var oldIndex = 0
        var newIndex = 0
        while (oldIndex < last.length && newIndex < text.length) {
            val oldPoint = last.codePointAt(oldIndex)
            val newPoint = text.codePointAt(newIndex)
            if (oldPoint != newPoint) break
            oldIndex += Character.charCount(oldPoint)
            newIndex += Character.charCount(newPoint)
            prefix++
        }
        val removed = oldPoints - prefix
        if (removed > 0) {
            onBackspace?.invoke(removed)
        }
        if (newPoints > prefix && newIndex < text.length) {
            val inserted = text.substring(newIndex)
            if (inserted.isNotEmpty()) {
                onText?.invoke(inserted)
            }
        }
        last = text
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, true) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val before = mirrorLength()
                val result = super.deleteSurroundingText(beforeLength, afterLength)
                if (mirrorLength() == before && beforeLength > 0) {
                    // The mirror was empty (or could not delete): the IME still
                    // expects a backspace to reach the engine. When the base did
                    // delete, afterTextChanged already forwarded it.
                    onBackspace?.invoke(beforeLength)
                }
                return result
            }

            override fun deleteSurroundingTextInCodePoints(
                beforeLength: Int,
                afterLength: Int
            ): Boolean {
                val before = mirrorLength()
                val result =
                    super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                if (mirrorLength() == before && beforeLength > 0) {
                    onBackspace?.invoke(beforeLength)
                }
                return result
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            val before = mirrorLength()
                            val result = super.sendKeyEvent(event)
                            if (mirrorLength() == before) {
                                onBackspace?.invoke(1)
                            }
                            return result
                        }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            onEnter?.invoke()
                            return true
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                onEnter?.invoke()
                return true
            }
        }
    }
}
