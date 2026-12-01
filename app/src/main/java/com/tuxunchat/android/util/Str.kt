package com.tuxunchat.android.util

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes

/**
 * String-resource access for the non-Composable layers (design card
 * §17.4): repositories, notifiers and other plain Kotlin code cannot
 * call `stringResource`, so they go through this holder instead.
 * [init] runs in Application.onCreate with the app context (system
 * locale) and again in MainActivity.onCreate with the activity
 * context, whose configuration carries the user's in-app language
 * choice — after that, every layer resolves the same language.
 */
object Str {

    @Volatile
    private var resources: Resources? = null

    fun init(context: Context) {
        resources = context.resources
    }

    fun get(@StringRes id: Int, vararg args: Any): String {
        val res = resources ?: return ""
        return if (args.isEmpty()) {
            res.getString(id)
        } else {
            res.getString(id, *args)
        }
    }
}
