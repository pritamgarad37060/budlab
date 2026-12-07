package com.spizganed.quickbuds.ui

/** Never infer that a Bluetooth output belongs to a chosen device from a name alone. */
internal object BudLabRoutePolicy {
    enum class Verdict { UNKNOWN, MATCH, OTHER_BLUETOOTH, NON_BLUETOOTH }

    fun classify(observed: Boolean, bluetooth: Boolean, address: String?, selected: String?): Verdict =
        when {
            !observed -> Verdict.UNKNOWN
            !bluetooth -> Verdict.NON_BLUETOOTH
            !address.isNullOrBlank() && !selected.isNullOrBlank() &&
                address.equals(selected, ignoreCase = true) -> Verdict.MATCH
            else -> Verdict.OTHER_BLUETOOTH
        }
}
