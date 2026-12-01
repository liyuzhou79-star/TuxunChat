package com.tuxunchat.android.data

/**
 * Multi-select mode state machine (design card §13.5), pure and
 * unit-tested: the screens hold the selected id set in Compose
 * state and mutate it only through here.
 */
object MultiSelectLogic {

    /** Adds [id] when absent, removes it when present. */
    fun toggle(selected: Set<String>, id: String): Set<String> =
        if (id in selected) selected - id else selected + id

    /** The bottom action bar only acts on a non-empty selection. */
    fun canAct(selected: Set<String>): Boolean = selected.isNotEmpty()

    fun countLabel(selected: Set<String>): String = "已选 ${selected.size} 条"
}
