package shelftap.android.ui

import shelftap.android.session.LogoutReason

// The routes of the app and the rules of its one back stack, apart from the NavController so they are tested on the JVM.

internal const val WELCOME = "welcome" // screen A
internal const val CATALOG = "catalog"
internal const val CHECKOUT = "checkout"
internal const val LOGIN = "login"
internal const val CARD_LOGIN = "login/card"
internal const val CCCD_LOGIN = "login/cccd"
internal const val REGISTER = "register"
internal const val FORGOT = "forgot"
internal const val STAFF_LOGIN = "login/staff"
internal const val RECOMMEND = "recommend"

/** The sign-in screens: no side menu beside them. */
internal val AUTH_ROUTES = setOf(WELCOME, LOGIN, CARD_LOGIN, CCCD_LOGIN, REGISTER, FORGOT, STAFF_LOGIN)

/** The two screens drawn over the same shelves, with no bar. */
internal val GATE_ROUTES = setOf(WELCOME, LOGIN)

/** What the back stack needs from a navigator. */
internal interface ScreenStack {
    val current: String?

    /** Goes back to [route] when it is under the current screen; false when it is not in the stack. */
    fun popTo(route: String): Boolean

    fun push(route: String)
}

/**
 * The one way to a screen: one already in the stack is gone back to, any other goes on top. Nothing is ever taken out from under,
 * so back always returns to the screen before.
 */
internal fun ScreenStack.show(route: String) {
    if (current != route && !popTo(route)) push(route)
}

/**
 * The stack an app opens with. Signed out starts at screen A; a forced logout puts the login, with its notice, on top of it. A member,
 * and the search of the saved catalog while offline, start at the catalog.
 */
internal fun startStack(guest: Boolean, reason: LogoutReason?, offline: Boolean = false): List<String> = when {
    !guest || offline -> listOf(CATALOG)
    reason != null -> listOf(WELCOME, LOGIN)
    else -> listOf(WELCOME)
}
