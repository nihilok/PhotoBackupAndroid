package com.photobackup.app.helpers

import android.view.View
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class KeyboardManager(private val scrollView: ScrollView, private val onKeyboardVisibilityChanged: (Boolean, Int) -> Unit) {
    var isKeyboardVisible = false
    fun setupKeyboardListener() {
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { view, insets ->
            val imeInsets = insets.getInsets(WindowInsetsCompat.Type.ime())
            val keyboardHeight = imeInsets.bottom
            val wasKeyboardVisible = isKeyboardVisible
            isKeyboardVisible = keyboardHeight > 0
            if (wasKeyboardVisible != isKeyboardVisible) {
                onKeyboardVisibilityChanged(isKeyboardVisible, keyboardHeight)
            }
            insets
        }
    }
    fun scrollToView(view: View) {
        scrollView.post {
            val location = IntArray(2)
            view.getLocationInWindow(location)
            val viewY = location[1]
            val scrollLocation = IntArray(2)
            scrollView.getLocationInWindow(scrollLocation)
            val scrollViewY = scrollLocation[1]
            val relativeViewTop = viewY - scrollViewY + scrollView.scrollY
            val relativeViewBottom = relativeViewTop + view.height
            val availableHeight = scrollView.height - scrollView.paddingBottom
            val extraPadding = 50
            val targetScrollY = relativeViewTop - extraPadding
            val contentHeight = scrollView.getChildAt(0).height
            val maxScrollY = contentHeight - availableHeight
            val finalScrollY = targetScrollY.coerceIn(0, maxOf(0, maxScrollY))
            val currentScrollY = scrollView.scrollY
            val isViewVisible = relativeViewTop >= currentScrollY + extraPadding &&
                               relativeViewBottom <= currentScrollY + availableHeight - extraPadding
            if (!isViewVisible) {
                scrollView.smoothScrollTo(0, finalScrollY)
            }
        }
    }
}
