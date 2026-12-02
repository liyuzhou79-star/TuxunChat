package com.tuxunchat.android.data

/**
 * Multi-select mode state machine (design card §13.5, cap and
 * pruning §58.2/§58.3), pure and unit-tested: the screens hold the
 * selected id set in Compose state and mutate it only through here.
 */
object MultiSelectLogic {

    /** Hard cap on one selection (§58.2). */
    const val MAX_SELECT = 100

    /** Adds [id] when absent, removes it when present. */
    fun toggle(selected: Set<String>, id: String): Set<String> =
        if (id in selected) selected - id else selected + id

    /** The bottom action bar only acts on a non-empty selection. */
    fun canAct(selected: Set<String>): Boolean = selected.isNotEmpty()

    /** True when no further row may be added (removals always pass). */
    fun atCap(selected: Set<String>): Boolean = selected.size >= MAX_SELECT

    /**
     * Drops ids that are no longer selectable (§58.3 F2): a selected
     * message recalled by its sender, deleted locally, or otherwise
     * reclassified leaves the selection on its own — the count on
     * the top bar is the feedback, no extra prompt.
     */
    fun prune(selected: Set<String>, selectableIds: Set<String>): Set<String> =
        selected intersect selectableIds
}
