package it.homecinema.tv.ui.explorer

import android.os.Build

/** A way of asking for access to the files. */
enum class GrantStep {
    /** The "all files" page of this app. */
    ALL_FILES_APP,

    /** The "all files" page listing every app. */
    ALL_FILES_GENERAL,

    /** The system's permission dialog. */
    MEDIA_PERMISSION,

    /** The page of the app in the system settings. */
    APP_DETAILS,
}

/**
 * The ways to try on [sdk], in order. Some TVs lack some of these pages. [blocked]: the system no longer shows
 * its dialog.
 */
fun grantSteps(sdk: Int, blocked: Boolean): List<GrantStep> = buildList {
    if (sdk >= Build.VERSION_CODES.R) {
        add(GrantStep.ALL_FILES_APP)
        add(GrantStep.ALL_FILES_GENERAL)
    }
    if (!blocked) add(GrantStep.MEDIA_PERMISSION)
    add(GrantStep.APP_DETAILS)
}

/**
 * Whether the answer to the permission dialog was the user's. A dialog closed without choosing comes back like a
 * permanent refusal (not granted, no rationale before or after), and must not be taken for one.
 */
fun answeredDialog(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): Boolean =
    granted || rationaleBefore || rationaleAfter

/**
 * The order to try them in after the page [lastPage] was opened and the access is still missing: the following ones
 * first, as a page that opened and changed nothing may be an empty one.
 */
fun stepsAfter(steps: List<GrantStep>, lastPage: GrantStep?): List<GrantStep> {
    val next = steps.indexOf(lastPage) + 1
    return steps.drop(next) + steps.take(next)
}

/**
 * The page to remember after [opened]. The dialog is not one: it can be shown again until the system blocks it,
 * which changes the access by itself.
 */
fun lastPageAfter(lastPage: GrantStep?, opened: GrantStep): GrantStep? =
    if (opened == GrantStep.MEDIA_PERMISSION) lastPage else opened
