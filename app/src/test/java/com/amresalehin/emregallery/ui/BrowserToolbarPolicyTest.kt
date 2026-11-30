package com.amresalehin.emregallery.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserToolbarPolicyTest {
    @Test
    fun closeActionTakesPrecedenceWhenBrowserIsPresentedModally() {
        assertEquals(
            BrowserLeadingAction.CLOSE_BROWSER,
            resolveBrowserLeadingAction(true, true, "https://example.com")
        )
    }

    @Test
    fun backIsShownWhenWebViewHasHistory() {
        assertEquals(
            BrowserLeadingAction.BACK,
            resolveBrowserLeadingAction(false, true, "https://example.com")
        )
    }

    @Test
    fun homeIsShownOnAWebsiteWithoutBackHistory() {
        assertEquals(
            BrowserLeadingAction.HOME,
            resolveBrowserLeadingAction(false, false, "https://example.com")
        )
    }

    @Test
    fun hamburgerMenuIsShownOnTheInternalBrowserHome() {
        assertEquals(
            BrowserLeadingAction.MENU,
            resolveBrowserLeadingAction(false, false, "")
        )
    }
}
