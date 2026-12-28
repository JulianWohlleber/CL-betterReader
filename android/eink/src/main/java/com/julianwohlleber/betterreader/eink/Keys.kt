package com.julianwohlleber.betterreader.eink

import android.view.KeyEvent

/**
 * Who owns the hardware keys.
 *
 * The rule, which is the owner's and applies to every app of his: **whatever is
 * in front owns the keyboard, and nothing underneath may fire through it.** It
 * is guarded here, once, rather than screen by screen — a screen added later is
 * covered without anyone remembering to cover it.
 *
 * A screen pushes a handler while it is the one on show and pops it when it
 * leaves. Only the top of the stack is offered a key; if it declines, the key
 * goes to the system, never to the screen below. That is the whole mechanism,
 * and it is why the volume rocker turns pages on the reading page and adjusts
 * the volume everywhere else.
 */
class Keys {

    fun interface Handler {
        /** True if this key was used. */
        fun handle(keyCode: Int): Boolean
    }

    private val stack = ArrayList<Handler>()

    fun push(handler: Handler) {
        stack.add(handler)
    }

    fun pop(handler: Handler) {
        stack.remove(handler)
    }

    /** Offer a key to the front-most screen only. */
    fun dispatch(keyCode: Int): Boolean = stack.lastOrNull()?.handle(keyCode) == true

    companion object {
        val PAGE_BACK = setOf(
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_DPAD_LEFT,
        )
        val PAGE_ON = setOf(
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT,
        )
    }
}
