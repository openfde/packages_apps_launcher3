/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.touch

import android.content.Context
import android.os.Handler
import android.view.GestureDetector
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.android.launcher3.Flags
import com.android.launcher3.MotionEventsUtils.isTrackpadMotionEvent
import com.android.launcher3.touch.CustomActionsListener.Companion.ACTION_LAUNCH
import com.android.launcher3.touch.CustomActionsListener.Companion.ACTION_POPUP_MENU
import com.android.launcher3.touch.CustomActionsListener.Companion.ACTION_START_DRAG
import com.android.launcher3.util.TouchUtil
import kotlin.math.abs
import android.util.Log;
/**
 * Handles touch events to trigger custom actions on a view, based on gestures like taps, long
 * presses, and mouse-specific interactions like right clicks and drags.
 *
 * This class uses a [GestureDetector] to interpret touch events and delegates the actual action
 * handling to a [CustomActionsListener] attached to the view. If no [CustomActionsListener] is set,
 * it will fall back to the [defaultTouchHandler].
 *
 * The [defaultTouchHandler] serves as a fallback, executing the view's standard touch processing
 * logic (like `super.onTouchEvent`) when custom actions are not triggered. This ensures that
 * existing touch behaviors are preserved when the custom handler doesn't consume the event.
 *
 * [shouldIgnoreTouchDown] determines whether a touch sequence starting with `ACTION_DOWN` should be
 * ignored entirely. This is typically used to disregard touches in non-interactive areas, such as
 * padding, preventing unwanted gesture detection or default handling.
 *
 * @property view The view to which this touch handler is attached.
 * @property defaultTouchHandler The default touch handler to call if the custom events are not
 *   handled.
 * @property shouldIgnoreTouchDown A function to determine if the initial touch down event should be
 *   ignored.
 */
class CustomEventsTouchHandler(
    private val view: View,
    private val defaultTouchHandler: (MotionEvent) -> Boolean,
    private val shouldIgnoreTouchDown: (MotionEvent) -> Boolean,
) : GestureDetector.SimpleOnGestureListener(), CustomTouchDelegate {

    private var downX = 0f
    private var downY = 0f

    private val gestureDetector: GestureDetector =
        GestureDetector(view.context, this, Handler(view.context.mainLooper))

    private var isRightClickActive = false

    // Whether the current primary-button mouse gesture has become a drag. Only maintained by the
    // explicit mouse state machine in [handleMouseEvent].
    private var isMouseDrag = false

    override var customActionsListener: CustomActionsListener? = null


    // When true (not enabled by any production code path), the mouse movement of a click-and-drag
    // will NOT start a drag; dragging is then only possible through this view's own long-press
    // handling. When false (default), holding the primary button for MOUSE_DRAG_START_DELAY_MILLIS
    // and then moving starts a drag immediately.

    public var enableMouseLongPressForDrag = false

    /**
     * Processes a touch event.
     *
     * This method detects single-tap, long-press, right-click, and mouse-drag to trigger the
     * appropriate custom actions.
     *
     * @param event The MotionEvent to handle.
     * @return True if the event is handled by this handler, false otherwise.
     */
    override fun onDelegateTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && shouldIgnoreTouchDown(event)) {
            return false
        }

        // Use the custom mouse gestures (click-and-drag to start a drag, right-click menu, ...)
        // whenever this view has an actions listener, regardless of the cursor-driven workflows
        // flag, so that dragging a BubbleTextView icon with the mouse keeps working. Touch and
        // trackpad behaviour still follows the cursor-driven workflows flag.
        val isMouse = isMouseEvent(event)
        if ((!Flags.enableCursorDrivenWorkflows() && !isMouse) || customActionsListener == null) {
            return defaultTouchHandler(event)
        }

        // Mouse events are handled by an explicit state machine ([handleMouseEvent]) instead of the
        // GestureDetector because a trackpad reports the same SOURCE_MOUSE source as a mouse and the
        // two cannot be told apart at the event level. The state machine guarantees that a quick
        // press always delivers exactly one click (ACTION_LAUNCH) on UP, and that a drag is only
        // started when the primary button has actually been HELD for a while (see
        // MOUSE_DRAG_START_DELAY_MILLIS). This keeps fast double-clicks (whose tiny move jitter can
        // exceed the touch slop) from being mistaken for a drag; a misclassified drag swallows the
        // tap, so a double click only registers one click and the app never launches on the second
        // click (previously a fast double-click needed a third click to open).

        if (isMouse) {
            handleMouseEvent(event)
            return true
        }

        // Touch events keep using the GestureDetector for tap and long-press handling.
        gestureDetector.onTouchEvent(event)
        return true
    }

   
    /**
     * Explicit state machine for mouse / trackpad (both reported as SOURCE_MOUSE) gestures.
     *
     * DOWN records the press origin; a MOVE may start a drag only once the primary button has been
     * held longer than [MOUSE_DRAG_START_DELAY_MILLIS] *and* the pointer moved beyond the touch
     * slop, so short presses are never interpreted as drags; UP delivers a click (ACTION_LAUNCH)
     * unless the gesture was a right-click or had already become a drag.
     */

    private fun handleMouseEvent(event: MotionEvent) {
        Log.d("CustomEventsTouchHandler", "handleMouseEvent: $event.actionMasked x ${event.x} y ${event.y}")
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isMouseDrag = false
                if (TouchUtil.isMouseRightClickDownOrMove(event)) {
                    isRightClickActive = true
                    performActions(ACTION_POPUP_MENU)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (isRightClickActive) return
                if (!isMouseDrag && !enableMouseLongPressForDrag && shouldStartMouseDrag(event)) {
                    isMouseDrag = true
                    performActions(ACTION_START_DRAG)
                }
            }

            MotionEvent.ACTION_UP -> {
                if (isRightClickActive) {
                    isRightClickActive = false
                    return
                }
                if (!isMouseDrag) {
                    performActions(ACTION_LAUNCH)
                }
                isMouseDrag = false
            }

            MotionEvent.ACTION_CANCEL -> {
                isRightClickActive = false
                isMouseDrag = false
            }
        }
    }

    override fun onDown(event: MotionEvent): Boolean {
        downX = event.x
        downY = event.y
        if (TouchUtil.isMouseRightClickDownOrMove(event)) {
            isRightClickActive = true
            // Send a CANCEL action so that additional gestures aren't triggered (i.e. long-press).
            val cancelEvent =
                MotionEvent.obtain(event).apply { this.action = MotionEvent.ACTION_CANCEL }
            gestureDetector.onTouchEvent(cancelEvent)
            cancelEvent.recycle()
            performActions(ACTION_POPUP_MENU)
        }
        return true
    }

    override fun onLongPress(event: MotionEvent) {
        if (!isMouseEvent(event)) {
            performActions(ACTION_POPUP_MENU or ACTION_START_DRAG)
        } else if (enableMouseLongPressForDrag) {
            performActions(ACTION_START_DRAG)
        }
    }

    override fun onSingleTapUp(event: MotionEvent): Boolean {
        performActions(ACTION_LAUNCH)
        return true
    }

    private fun performActions(actionMask: Int) {
        customActionsListener?.performActions(view, actionMask)
    }

    private fun shouldStartMouseDrag(event: MotionEvent): Boolean {
        if (
            !isMouseEvent(event) ||
                event.action != MotionEvent.ACTION_MOVE ||
                TouchUtil.isMouseRightClickDownOrMove(event) ||
                isTrackpadMotionEvent(event) ||
                // A drag requires the PRIMARY (left) button to actually be held down. This keeps a
                // trackpad tap-to-click (buttonState == 0, no physical button) from ever being
                // mistaken for a drag because of pointer jitter.
                !event.isButtonPressed(MotionEvent.BUTTON_PRIMARY)
        ) {
            return false
        }
        // The button must also have been held long enough: the small move jitter of a quick
        // click (mouse or trackpad physical click) must not start a drag. Otherwise the mistaken
        // drag would swallow the tap (its UP becomes an ACTION_CANCEL), so a fast double-click
        // would only register one click and never launch (it used to need a third click).

        //鼠标拖拽的起始距离，方便拖拽
        val threshold = mouseDragStartDistance(view.context)
        return abs(event.x - downX) > threshold || abs(event.y - downY) > threshold
    }

    private fun isMouseEvent(event: MotionEvent): Boolean {
        return event.isFromSource(InputDevice.SOURCE_MOUSE)
    }

    companion object {
        /**
         * Minimum time (in ms) the primary mouse button must be held before a mouse movement can
         * start a drag. Presses shorter than this are always treated as clicks (taps), so a fast
         * double click produces two clean clicks which lets the workspace double-click handler
         * launch the app. Holding the button at least this long and then moving starts a drag.
         */

        //减小鼠标拖拽的起始距离，方便拖拽
        internal fun mouseDragStartDistance(context: Context): Float {
            val density = context.resources.displayMetrics.density
            return 2f * density
        }
    }
}
