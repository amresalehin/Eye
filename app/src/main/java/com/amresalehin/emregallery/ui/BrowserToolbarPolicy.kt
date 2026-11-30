package com.amresalehin.emregallery.ui

/** Navigation affordance shown at the leading edge of the browser address/search bar. */
internal enum class BrowserLeadingAction {
    CLOSE_BROWSER,
    BACK,
    HOME,
    MENU
}

/**
 * Prefer the most useful navigation action for the current browser state.
 * Back takes precedence over Home so the control follows WebView's actual history.
 */
internal fun resolveBrowserLeadingAction(
    hasCloseAction: Boolean,
    canGoBack: Boolean,
    currentUrl: String
): BrowserLeadingAction = when {
    hasCloseAction -> BrowserLeadingAction.CLOSE_BROWSER
    canGoBack -> BrowserLeadingAction.BACK
    currentUrl.isNotBlank() -> BrowserLeadingAction.HOME
    else -> BrowserLeadingAction.MENU
}
